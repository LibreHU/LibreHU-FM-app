// SPDX-License-Identifier: AGPL-3.0-or-later
#include "hd_receiver.h"
#include <algorithm>
#include <chrono>
#include <cstdio>
#include "log.h"
#include "rtl-sdr.h"
#include "stick.h"
extern "C" {
#include "nrsc5.h"
}

namespace rtldab {

namespace {
using Clock = std::chrono::steady_clock;
constexpr int64_t SETTLE = HdReceiver::SAMPLE_RATE / 25;       // 40 ms: samples from before the change of frequency
constexpr auto STALL = std::chrono::seconds(3);
constexpr size_t EVENTS_MAX = 64 * 1024;
constexpr size_t AUDIO_MAX = 4 * 44100 * 2;                    // four seconds: nobody reads any more
constexpr size_t TEXT_MAX = 256;

/** One field: what a station sends must not look like the end of a field or of a line. */
void field(std::string& line, const char* text) {
    line += '\t';
    if (text == nullptr) return;
    for (size_t n = 0; *text != 0 && n < TEXT_MAX; text++, n++) line += (unsigned char)*text < ' ' ? ' ' : *text;
}
void field(std::string& line, unsigned number) { line += '\t'; line += std::to_string(number); }
}  // namespace

std::unique_ptr<HdReceiver> HdReceiver::open(int fd, bool* unsupported) {
    std::string description;
    rtlsdr_dev_t* const device = openStick(fd, SAMPLE_RATE, &description, unsupported);
    if (device == nullptr) return nullptr;
    // The digital sidebands are 20 dB and more below the FM signal between them: the tuner's and the RTL2832U's own
    // gain controls keep up with a car's changing reception, both on.
    int bad = rtlsdr_set_tuner_gain_mode(device, 0);
    if (bad == 0) bad = rtlsdr_set_agc_mode(device, 1);
    if (bad < 0) { rtldab_log("HD Radio: setup failed (%d)", bad); rtlsdr_close(device); return nullptr; }
    std::unique_ptr<HdReceiver> receiver(new HdReceiver(device));
    receiver->description_ = std::move(description);
    return receiver;
}

HdReceiver::HdReceiver(rtlsdr_dev* device) : device_(device), worker_([this] { decode(); }) {}

HdReceiver::~HdReceiver() {
    { std::lock_guard<std::mutex> l(lock_); quit_ = true; }
    wake_.notify_all();
    worker_.join();
    stopStream();
    rtlsdr_close(device_);
}

// --- samples ---------------------------------------------------------------------------------------------------------

bool HdReceiver::startStream() {
    std::lock_guard<std::mutex> l(streamLock_);
    if (lost_) return false;
    if (streaming_) return true;
    if (usb_.joinable()) usb_.join();
    rtlsdr_reset_buffer(device_);
    usbDone_ = false;
    streaming_ = true;
    usb_ = std::thread([this] {
        threadSetup("hd-usb", -16);
        const int r = rtlsdr_read_async(device_, onSamples, this, TRANSFERS, TRANSFER);
        if (streaming_) { rtldab_log("HD Radio: the sample stream broke off (%d)", r); lost_ = true; }
        usbDone_ = true;
        ready_.notify_all();
    });
    return true;
}

void HdReceiver::stopStream() {
    std::lock_guard<std::mutex> l(streamLock_);
    if (!usb_.joinable()) return;
    streaming_ = false;
    // refused as long as the thread hasn't begun to read, so until it has ended
    while (!usbDone_) { rtlsdr_cancel_async(device_); std::this_thread::sleep_for(std::chrono::milliseconds(5)); }
    usb_.join();
}

void HdReceiver::onSamples(unsigned char* data, uint32_t length, void* self) {
    static_cast<HdReceiver*>(self)->ring_.write(data, length / 2);
}

// --- decoder thread --------------------------------------------------------------------------------------------------

void HdReceiver::decode() {
    threadSetup("hd-decode", -8);
    if (nrsc5_open_pipe(&decoder_) != 0 || decoder_ == nullptr) { rtldab_log("HD Radio: no decoder"); lost_ = true; return; }
    nrsc5_set_mode(decoder_, NRSC5_MODE_FM);
    nrsc5_set_callback(decoder_, onEvent, this);
    int64_t at = 0, seen = 0;
    auto seenAt = Clock::now();
    std::unique_lock<std::mutex> l(lock_);
    while (!quit_) {
        const auto now = Clock::now();
        if (decoding_ != epoch_) {
            // reset first: the last words on the station before are still that tuning's, and dropped
            l.unlock();
            nrsc5_reset(decoder_);
            l.lock();
            decoding_ = epoch_;
            at = from_;
            seenAt = now;
        }
        nrsc5_set_audio_off(decoder_, program_ < 0 ? ~0u : ~(1u << program_));
        l.unlock();

        bool wait = true;
        const int64_t written = ring_.written();
        if (!streaming_) seenAt = now;
        else if (written != seen) { seen = written; seenAt = now; }
        else if (now - seenAt > STALL && !lost_) { rtldab_log("HD Radio: no samples any more"); lost_ = true; ready_.notify_all(); }
        if (streaming_ && !lost_) {
            if (written - at > Ring::SIZE - 4 * Ring::BLOCK - TRANSFER / 2) {
                // More than a second behind: the samples are about to be overwritten. The decoder starts over.
                at = written;
                nrsc5_reset(decoder_);
                std::lock_guard<std::mutex> g(lock_);
                signal_.overruns++;
            } else if (written - at >= Ring::BLOCK) {
                nrsc5_pipe_samples_cu8(decoder_, ring_.at(at), 2 * Ring::BLOCK);
                at += Ring::BLOCK;
                wait = false;
            }
        }
        ring_.done(at);
        l.lock();
        if (wait && !quit_ && decoding_ == epoch_) wake_.wait_for(l, std::chrono::milliseconds(streaming_ ? 10 : 200));
    }
    l.unlock();
    nrsc5_set_callback(decoder_, nullptr, nullptr);
    nrsc5_close(decoder_);
}

void HdReceiver::onEvent(const nrsc5_event_t* event, void* self) { static_cast<HdReceiver*>(self)->event(*event); }

void HdReceiver::event(const nrsc5_event_t& e) {
    std::lock_guard<std::mutex> l(lock_);
    if (decoding_ != epoch_) return;                           // tuned away meanwhile
    std::string line;
    switch (e.event) {
        case NRSC5_EVENT_SYNC: {
            signal_.synced = true;
            char hz[24];
            snprintf(hz, sizeof hz, "%.0f", (double)e.sync.freq_offset);
            line = "sync"; field(line, hz);
            break;
        }
        case NRSC5_EVENT_LOST_SYNC: signal_.synced = false; line = "lost"; break;
        case NRSC5_EVENT_MER: signal_.merLower = e.mer.lower; signal_.merUpper = e.mer.upper; return;
        case NRSC5_EVENT_BER: signal_.ber = e.ber.cber; return;
        case NRSC5_EVENT_AUDIO:
            if ((int)e.audio.program != program_ || audio_.size() + e.audio.count > AUDIO_MAX) return;
            audio_.insert(audio_.end(), e.audio.data, e.audio.data + e.audio.count);
            ready_.notify_all();
            return;
        case NRSC5_EVENT_AUDIO_SERVICE:
            line = "service"; field(line, e.audio_service.program); field(line, e.audio_service.type);
            field(line, e.audio_service.access == NRSC5_ACCESS_PUBLIC ? 0u : 1u);
            break;
        case NRSC5_EVENT_STATION_NAME: line = "name"; field(line, e.station_name.name); break;
        case NRSC5_EVENT_STATION_SLOGAN: line = "slogan"; field(line, e.station_slogan.slogan); break;
        case NRSC5_EVENT_STATION_MESSAGE: line = "message"; field(line, e.station_message.message); break;
        case NRSC5_EVENT_ID3:
            line = "id3"; field(line, e.id3.program); field(line, e.id3.title); field(line, e.id3.artist); field(line, e.id3.album);
            break;
        default: return;
    }
    if (events_.size() + line.size() >= EVENTS_MAX) return;
    events_ += line;
    events_ += '\n';
    ready_.notify_all();
}

// --- the caller's side -----------------------------------------------------------------------------------------------

bool HdReceiver::tune(int khz) {
    if (lost_) return false;
    const int r = rtlsdr_set_center_freq(device_, (uint32_t)khz * 1000u);
    if (r < 0) { rtldab_log("HD Radio: tuning to %d kHz failed (%d)", khz, r); return false; }
    if (!startStream()) return false;
    std::lock_guard<std::mutex> l(lock_);
    epoch_++;
    from_ = ring_.written() + SETTLE;
    events_.clear();
    audio_.clear();
    signal_ = {false, 0, 0, 0, signal_.overruns};
    wake_.notify_all();
    return true;
}

void HdReceiver::pause() {
    stopStream();
    std::lock_guard<std::mutex> l(lock_);
    epoch_++;
    from_ = ring_.written();
    events_.clear();
    audio_.clear();
    signal_ = {false, 0, 0, 0, signal_.overruns};
}

void HdReceiver::play(int program) {
    std::lock_guard<std::mutex> l(lock_);
    program_ = program >= 0 && program < PROGRAMS ? program : -1;
    audio_.clear();
}

bool HdReceiver::wait(int timeoutMs) {
    std::unique_lock<std::mutex> l(lock_);
    ready_.wait_for(l, std::chrono::milliseconds(timeoutMs), [this] { return lost_ || !events_.empty() || !audio_.empty(); });
    return !lost_;
}

int HdReceiver::readEvents(uint8_t* out, int capacity) {
    std::lock_guard<std::mutex> l(lock_);
    size_t n = std::min(events_.size(), (size_t)std::max(capacity, 0));
    if (n < events_.size()) { const size_t end = events_.rfind('\n', n == 0 ? 0 : n - 1); n = end == std::string::npos ? 0 : end + 1; }
    std::copy_n(events_.begin(), n, out);
    events_.erase(0, n);
    return (int)n;
}

int HdReceiver::readAudio(int16_t* out, int capacity) {
    std::lock_guard<std::mutex> l(lock_);
    const size_t n = std::min(audio_.size(), (size_t)std::max(capacity, 0)) / 2 * 2;
    std::copy_n(audio_.begin(), n, out);
    audio_.erase(audio_.begin(), audio_.begin() + (std::ptrdiff_t)n);
    return (int)n;
}

HdReceiver::Signal HdReceiver::signal() {
    std::lock_guard<std::mutex> l(lock_);
    return signal_;
}

}  // namespace rtldab
