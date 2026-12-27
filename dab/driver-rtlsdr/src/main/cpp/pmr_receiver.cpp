// SPDX-License-Identifier: AGPL-3.0-or-later
#include "pmr_receiver.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include "log.h"
#include "rtl-sdr.h"
#include "stick.h"

namespace rtldab {

using namespace pmr;

namespace {
using Clock = std::chrono::steady_clock;
constexpr auto STALL = std::chrono::seconds(3);
constexpr int64_t SETTLE = RATE / 20;              // 50 ms: samples from before the change of frequency
constexpr size_t AUDIO_MAX = 4 * AUDIO_RATE;       // four seconds: nobody reads any more
constexpr int per(double seconds) { return (int)(seconds * RATE / SLOT); }

constexpr float OPEN = 6.3f, KEEP = 2.5f;          // 8 dB over the noise to begin, 4 dB to go on
constexpr int BEGIN = 3;                           // slots in a row to begin: 50 ms
constexpr float PURE = 0.65f;                      // 0.5 is noise, 0.7 FM 5 dB over the noise, 1 clean FM
constexpr int AGAIN = per(10);                     // noise taken for a signal is looked at again after this time
constexpr int STILL = per(2);                      // a carrier without a voice for so long makes room for another channel
constexpr int LOOK = 6;                            // slots a transmission is looked at to tell FM from noise
constexpr int REPLY = per(2);                      // the answer mostly comes on the same channel: waited for
constexpr int FADE = AUDIO_RATE / 200;             // 5 ms
constexpr auto FRESH = std::chrono::minutes(10);   // how long a measured frequency error serves, or its lack
constexpr double DRIFT = 3000;                     // Hz the talkies may move it by as the dongle warms up
}  // namespace

std::unique_ptr<PmrReceiver> PmrReceiver::open(int fd, bool* unsupported) {
    std::string description;
    rtlsdr_dev_t* const device = openStick(fd, RATE, &description, unsupported);
    if (device == nullptr) return nullptr;
    // Talkies are heard from the next seat and from a kilometre away: both gain controls on, as for HD Radio.
    int bad = rtlsdr_set_tuner_gain_mode(device, 0);
    if (bad == 0) bad = rtlsdr_set_agc_mode(device, 1);
    if (bad < 0) { rtldab_log("PMR: setup failed (%d)", bad); rtlsdr_close(device); return nullptr; }
    std::unique_ptr<PmrReceiver> receiver(new PmrReceiver(device));
    receiver->description_ = std::move(description);
    return receiver;
}

PmrReceiver::PmrReceiver(rtlsdr_dev* device) : device_(device), worker_([this] { decode(); }) {}

PmrReceiver::~PmrReceiver() {
    { std::lock_guard<std::mutex> l(lock_); quit_ = true; }
    wake_.notify_all();
    worker_.join();
    stopStream();
    rtlsdr_close(device_);
}

// --- samples ---------------------------------------------------------------------------------------------------------

bool PmrReceiver::startStream() {
    std::lock_guard<std::mutex> l(streamLock_);
    if (lost_) return false;
    if (streaming_) return true;
    if (usb_.joinable()) usb_.join();
    rtlsdr_reset_buffer(device_);
    usbDone_ = false;
    streaming_ = true;
    usb_ = std::thread([this] {
        threadSetup("pmr-usb", -16);
        const int r = rtlsdr_read_async(device_, onSamples, this, TRANSFERS, TRANSFER);
        if (streaming_) { rtldab_log("PMR: the sample stream broke off (%d)", r); lost_ = true; }
        usbDone_ = true;
        ready_.notify_all();
    });
    return true;
}

void PmrReceiver::stopStream() {
    std::lock_guard<std::mutex> l(streamLock_);
    if (!usb_.joinable()) return;
    streaming_ = false;
    // refused as long as the thread hasn't begun to read, so until it has ended
    while (!usbDone_) { rtlsdr_cancel_async(device_); std::this_thread::sleep_for(std::chrono::milliseconds(5)); }
    usb_.join();
}

void PmrReceiver::onSamples(unsigned char* data, uint32_t length, void* self) {
    static_cast<PmrReceiver*>(self)->ring_.write(data, length / 2);
}

// --- decoder thread --------------------------------------------------------------------------------------------------

bool PmrReceiver::tune(double hz) {
    const int r = rtlsdr_set_center_freq(device_, (uint32_t)std::lround(hz));
    if (r < 0) { rtldab_log("PMR: tuning to %.3f MHz failed (%d)", hz / 1e6, r); return false; }
    at_ = ring_.written() + SETTLE;
    return true;
}

void PmrReceiver::decode() {
    threadSetup("pmr-decode", -8);
    enum { REST, MEASURE, LISTEN } phase = REST;
    Calibration calibration;
    int window = 0, pieces = 0;
    double error = 0;
    int64_t seen = 0;
    auto seenAt = Clock::now(), measuredAt = seenAt - 2 * FRESH;
    const auto fail = [&](const char* why) { rtldab_log("PMR: %s", why); lost_ = true; ready_.notify_all(); };

    const auto listen = [&](double known) {
        if (phase == MEASURE) {
            measuredAt = Clock::now();
            error = calibration.stations() > 0 ? calibration.error() : known * 1e-6;
            drift_ = 0;
            rtldab_log("PMR: the dongle is %.1f ppm off (%d broadcast stations)", error * 1e6, calibration.stations());
        }
        shift_ = error * CENTER_HZ + drift_;
        if (!tune(CENTER_HZ)) return false;
        phase = LISTEN;
        first_ = at_; slot_ = 0; pieces = 0;
        channels_.fill(Channel());
        heard_ = -1; sounding_ = false; quietSince_ = -REPLY;
        spectrum_.clear();
        std::lock_guard<std::mutex> g(lock_);
        if (decoding_ == epoch_) { signal_.listening = true; signal_.ppm = (float)(error * 1e6); signal_.stations = calibration.stations(); }
        return true;
    };

    std::unique_lock<std::mutex> l(lock_);
    while (!quit_) {
        const bool fresh = decoding_ != epoch_, wanted = wanted_ && !lost_;
        const double known = ppm_;
        decoding_ = epoch_;
        chosen_ = choice_;
        l.unlock();

        const auto now = Clock::now();
        bool wait = true;
        if (!wanted) {
            if (phase != REST) stopStream();
            phase = REST;
        } else if (fresh || phase == REST) {
            seenAt = now;
            // tuned first: nothing of the frequency before is on its way then
            if (now - measuredAt < FRESH) { if (!startStream() || !listen(known)) fail("no start"); }
            else {
                window = pieces = 0;
                calibration = Calibration();
                calibration.begin(0);
                phase = MEASURE;
                if (!startStream() || !tune(Calibration::windowHz(0))) fail("no start");
            }
        } else {
            const int64_t written = ring_.written();
            if (written != seen) { seen = written; seenAt = now; }
            else if (now - seenAt > STALL) fail("no samples any more");
            const int64_t behind = phase == LISTEN ? (int64_t)(LAG + 1) * SLOT : 0;
            if (written - at_ + behind > Ring::SIZE - 4 * Ring::BLOCK - TRANSFER / 2) {
                // Two seconds behind: the samples are about to be overwritten. The watch starts over.
                at_ = first_ = written;
                slot_ = 0; pieces = 0;
                channels_.fill(Channel());
                heard_ = -1; sounding_ = false; quietSince_ = -REPLY;
                spectrum_.clear();
                if (phase == MEASURE) calibration.begin(window);
                std::lock_guard<std::mutex> g(lock_);
                signal_.overruns++;
            } else if (written - at_ >= PIECE) {
                wait = false;
                const uint8_t* const iq = ring_.at(at_);
                if (phase == MEASURE) calibration.add(iq);
                else spectrum_.add(iq, PIECE);
                at_ += PIECE;
                pieces++;
                if (phase == MEASURE && pieces == Calibration::SLOTS * SLOT / PIECE) {
                    calibration.end();
                    pieces = 0;
                    if (calibration.done() || ++window == Calibration::WINDOWS) { if (!listen(known)) fail("no tuning"); }
                    else {
                        calibration.begin(window);
                        if (!tune(Calibration::windowHz(window))) fail("no tuning");
                    }
                } else if (phase == LISTEN && pieces == SLOT / PIECE) {
                    pieces = 0;
                    slot();
                    slot_++;
                }
            }
        }
        ring_.done(phase == LISTEN ? std::max(first_, at_ - (LAG + 1) * SLOT) : at_);
        l.lock();
        if (wait && !quit_ && decoding_ == epoch_) wake_.wait_for(l, std::chrono::milliseconds(wanted ? 10 : 200));
    }
}

bool PmrReceiver::speaks(const Channel& c) const { return live(c) && c.checked && c.voice >= c.from && slot_ - c.voice < STILL; }

/** Where the signal of a channel lies, from the centre of the samples. */
double PmrReceiver::middle(int channel) const {
    const Channel& c = channels_[channel];
    return FIRST_HZ + channel * SPACING_HZ - CENTER_HZ + shift_ + (c.weight > 0 ? c.offset / c.weight : 0);
}

/** Is it FM, or a disturbance as strong? */
void PmrReceiver::verify(int channel) {
    Channel& c = channels_[channel];
    std::vector<float> nothing;
    trial_.start(middle(channel));
    for (int64_t s = std::max(c.from + 1, slot_ - LAG); s < c.last; s++)
        for (int p = 0; p < SLOT; p += PIECE) trial_.run(ring_.at(first_ + s * SLOT + p), PIECE, nothing);
    c.checked = trial_.purity() >= PURE;
    if (c.checked) return;
    c.refused = slot_ + AGAIN;
    rtldab_log("PMR: noise on channel %d (%.2f)", channel + 1, trial_.purity());
}

/** One more slot of the spectrum: who transmits. */
void PmrReceiver::watch() {
    const auto level = levels(spectrum_, shift_);
    spectrum_.clear();
    float strongest = 0;
    for (const Level& v : level) strongest = std::max(strongest, v.power);
    for (int i = 0; i < CHANNELS; i++) {
        Channel& c = channels_[i];
        c.now = level[i];
        // A talkie close by is also heard beside its channel: 25 dB weaker on the next one, 40 further away.
        float beside = 0, near = 0;
        for (int d : {-2, -1, 1, 2}) {
            if (i + d < 0 || i + d >= CHANNELS) continue;
            (std::abs(d) == 1 ? beside : near) = std::max(std::abs(d) == 1 ? beside : near, level[i + d].power);
        }
        const bool own = c.now.power > beside * 0.0032f && c.now.power > near * 1e-4f && c.now.power > strongest * 3.2e-5f;
        const float snr = own ? c.now.snr : 0;
        if (live(c)) {
            if (snr >= KEEP) c.last = slot_;
        } else if (snr >= OPEN) {
            if (c.run == 0) { c.offset = c.weight = 0; c.checked = false; }
            if (++c.run == BEGIN) {
                c.from = slot_ - BEGIN + 1; c.last = slot_; c.run = 0;
                c.refused = -1;
            }
        } else c.run = 0;
        const bool on = c.run > 0 || c.last == slot_;
        // where the signal lies: known by the time the sound gets there
        if (on && (c.run > 0 || slot_ - c.from <= LAG)) { c.offset += c.now.offset * c.now.power; c.weight += c.now.power; }
        if (on && !c.now.narrow) c.voice = slot_;
        if (live(c) && !c.checked && c.voice >= c.from && slot_ - c.from >= LOOK && slot_ >= c.refused) verify(i);
        if (c.checked && slot_ - c.from == LAG + 2 && c.now.snr > 10) {
            // The dongle drifts as it warms up: the talkies, 1 kHz off at most, show it on the average.
            const double step = c.offset / std::max(c.weight, 1e-9) / 4;
            if (std::abs(drift_ + step) < DRIFT) {
                drift_ += step; shift_ += step;
                for (Channel& o : channels_) o.offset -= step * o.weight;
            }
        }
    }
}

/** The channel to listen to from slot [at] on, -1: none. */
int PmrReceiver::pick(int64_t at) const {
    int best = -1;
    for (int i = 0; i < CHANNELS; i++) {
        const Channel& c = channels_[i];
        if (chosen_ != ALL && i != chosen_) continue;
        if (!speaks(c) || at <= c.from || at >= c.last) continue;
        if (chosen_ == ALL && heard_ >= 0 && i != heard_ && at - quietSince_ < REPLY) continue;
        if (best < 0 || c.now.power > channels_[best].now.power) best = i;
    }
    return best;
}

/** The slot at [slot_] is complete: the watch looks at it, and the sound LAG slots before it is made. */
void PmrReceiver::slot() {
    watch();
    const int64_t at = slot_ - LAG;
    size_t samples = (size_t)((at + 1) * SLOT / 40 - at * SLOT / 40);
    sound_.clear();
    if (at > 0) {
        if (sounding_) {
            const Channel& c = channels_[heard_];
            // Ended (its last slot may be cut off in the middle), or another choice.
            if (at >= c.last || !speaks(c) || (chosen_ != ALL && chosen_ != heard_)) { sounding_ = false; quietSince_ = at; }
        }
        bool begins = false;
        if (!sounding_) {
            const int next = pick(at);
            if (next >= 0) {
                heard_ = next;
                sounding_ = begins = true;
                voice_.start(middle(next));
                // the filters fill with the end of the slot before
                voice_.run(ring_.at(first_ + at * SLOT - PIECE), PIECE, sound_);
                sound_.clear();
            }
        }
        if (sounding_) {
            const Channel& c = channels_[heard_];
            for (int p = 0; p < SLOT; p += PIECE) voice_.run(ring_.at(first_ + at * SLOT + p), PIECE, sound_);
            const int n = (int)sound_.size(), fade = std::min(FADE, n);
            if (begins) for (int i = 0; i < fade; i++) sound_[i] *= (float)i / FADE;
            if (at + 1 >= c.last) for (int i = 0; i < fade; i++) sound_[n - 1 - i] *= (float)i / FADE;
            samples = sound_.size();
        }
    }
    uint32_t busy = 0;
    for (int i = 0; i < CHANNELS; i++) if (speaks(channels_[i])) busy |= 1u << i;

    std::lock_guard<std::mutex> g(lock_);
    if (decoding_ != epoch_) return;                           // stopped or started again meanwhile
    signal_.busy = busy;
    signal_.channel = sounding_ ? heard_ : -1;
    signal_.snr = sounding_ ? 10 * std::log10(std::max(channels_[heard_].now.snr, 0.1f)) : 0;
    if (audio_.size() + samples <= AUDIO_MAX) {
        if (sound_.empty()) audio_.insert(audio_.end(), samples, 0);
        else for (const float v : sound_) audio_.push_back((int16_t)std::lround(std::max(-1.f, std::min(1.f, v)) * 32000));
    }
    ready_.notify_all();
}

// --- the caller's side -----------------------------------------------------------------------------------------------

bool PmrReceiver::play(int channel, double ppm) {
    if (lost_) return false;
    std::lock_guard<std::mutex> l(lock_);
    choice_ = channel >= 0 && channel < CHANNELS ? channel : ALL;
    if (!wanted_) {
        wanted_ = true;
        ppm_ = ppm;
        epoch_++;
        audio_.clear();
        signal_ = {false, 0, -1, 0, signal_.ppm, signal_.stations, signal_.overruns};
    }
    wake_.notify_all();
    return true;
}

void PmrReceiver::pause() {
    std::lock_guard<std::mutex> l(lock_);
    wanted_ = false;
    epoch_++;
    audio_.clear();
    signal_ = {false, 0, -1, 0, signal_.ppm, signal_.stations, signal_.overruns};
    wake_.notify_all();
}

bool PmrReceiver::wait(int timeoutMs) {
    std::unique_lock<std::mutex> l(lock_);
    ready_.wait_for(l, std::chrono::milliseconds(timeoutMs), [this] { return lost_ || !audio_.empty(); });
    return !lost_;
}

int PmrReceiver::readAudio(int16_t* out, int capacity) {
    std::lock_guard<std::mutex> l(lock_);
    const size_t n = std::min(audio_.size(), (size_t)std::max(capacity, 0));
    std::copy_n(audio_.begin(), n, out);
    audio_.erase(audio_.begin(), audio_.begin() + (std::ptrdiff_t)n);
    return (int)n;
}

PmrReceiver::Signal PmrReceiver::signal() {
    std::lock_guard<std::mutex> l(lock_);
    return signal_;
}

}  // namespace rtldab
