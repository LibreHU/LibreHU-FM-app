// SPDX-License-Identifier: AGPL-3.0-or-later
#include "receiver.h"
#include <algorithm>
#include <cmath>
#include <pthread.h>
#include <sys/resource.h>
#include "log.h"
#include "rtl-sdr.h"

namespace rtldab {

namespace {
constexpr uint32_t TRANSFER = 32768;               // 8 ms of samples each
constexpr uint32_t TRANSFERS = 32;                 // 256 ms on order: what a busy system may take to come back
constexpr int64_t SETTLE = SAMPLE_RATE / 25;       // 40 ms: samples from before a change of frequency or gain
constexpr float LEVEL = 30;                        // wanted RMS of I and of Q, out of 127: peaks four times that
constexpr int LEVEL_SAMPLES = 2 * Ring::BLOCK;
constexpr int MISSES = 3;                          // searches of 96 ms before a channel counts as empty
constexpr int CHANNEL_ERROR_LIMIT = 12000;         // what a code word beyond repair counts as, per 100 000 bits
constexpr auto IDLE = std::chrono::seconds(3);
constexpr auto STALL = std::chrono::seconds(3);
constexpr size_t FIC_MAX = 64 * FIC_GROUPS * FIC_GROUP_BYTES;    // about six seconds
constexpr size_t MSC_MAX = 256 * 1024;

/** Android's audio priorities (nice values) for the calling thread; where that isn't allowed, nothing happens. */
void threadSetup(const char* name, int nice) {
    pthread_setname_np(pthread_self(), name);
#ifdef __ANDROID__
    setpriority(PRIO_PROCESS, 0, nice);
#else
    (void)nice;
#endif
}

int take(std::deque<uint8_t>& queue, uint8_t* out, int capacity, int unit) {
    const int n = std::min<int>((int)queue.size(), capacity) / unit * unit;
    std::copy_n(queue.begin(), n, out);
    queue.erase(queue.begin(), queue.begin() + n);
    return n;
}
}  // namespace

std::unique_ptr<Receiver> Receiver::open(int fd, bool* unsupported) {
    *unsupported = false;
    rtlsdr_dev_t* device = nullptr;
    const int r = rtlsdr_open_fd(&device, fd);
    if (r < 0 || device == nullptr) { rtldab_log("RTL-SDR: opening failed (%d)", r); return nullptr; }
    static const char* const NAMES[] = {"unknown", "E4000", "FC0012", "FC0013", "FC2580", "R820T", "R828D"};
    const int tuner = rtlsdr_get_tuner_type(device);
    if (tuner <= RTLSDR_TUNER_UNKNOWN || tuner == RTLSDR_TUNER_FC2580 || tuner > RTLSDR_TUNER_R828D) {
        rtldab_log("RTL-SDR: no supported tuner behind the RTL2832U (%d)", tuner);
        rtlsdr_close(device);
        *unsupported = true;
        return nullptr;
    }
    int bad = rtlsdr_set_sample_rate(device, SAMPLE_RATE);
    if (bad == 0) bad = rtlsdr_set_agc_mode(device, 0);
    if (bad < 0) { rtldab_log("RTL-SDR: setup failed (%d)", bad); rtlsdr_close(device); return nullptr; }
    std::unique_ptr<Receiver> receiver(new Receiver(device));
    char maker[256] = "", product[256] = "";
    rtlsdr_get_usb_strings(device, maker, product, nullptr);
    receiver->description_ = std::string("RTL-SDR ") + NAMES[tuner] + " (" + maker + " " + product + ")";
    const int count = rtlsdr_get_tuner_gains(device, nullptr);
    if (count > 1) {
        receiver->gains_.resize(count);
        rtlsdr_get_tuner_gains(device, receiver->gains_.data());
        std::sort(receiver->gains_.begin(), receiver->gains_.end());
        // manual from the start, in the middle: the level decides from the first samples on
        if (rtlsdr_set_tuner_gain_mode(device, 1) < 0) receiver->gains_.clear();
        else {
            receiver->gain_ = receiver->gains_[count * 2 / 3];
            rtlsdr_set_tuner_gain(device, receiver->gain_);
        }
    }
    if (receiver->gains_.empty()) rtlsdr_set_tuner_gain_mode(device, 0);
    return receiver;
}

Receiver::Receiver(rtlsdr_dev* device) : device_(device), worker_([this] { demodulate(); }) {}

Receiver::~Receiver() {
    { std::lock_guard<std::mutex> l(lock_); quit_ = true; }
    wake_.notify_all();
    worker_.join();
    stopStream();
    rtlsdr_close(device_);
}

// --- samples ---------------------------------------------------------------------------------------------------------

bool Receiver::startStream() {
    std::lock_guard<std::mutex> l(streamLock_);
    if (lost_) return false;
    if (streaming_) return true;
    if (usb_.joinable()) usb_.join();
    { std::lock_guard<std::mutex> c(control_); rtlsdr_reset_buffer(device_); feedAntenna(antennaPower_); }
    usbDone_ = false;
    streaming_ = true;
    usb_ = std::thread([this] {
        threadSetup("rtl-usb", -16);
        const int r = rtlsdr_read_async(device_, onSamples, this, TRANSFERS, TRANSFER);
        if (streaming_) { rtldab_log("RTL-SDR: the sample stream broke off (%d)", r); lost_ = true; }
        usbDone_ = true;
        result_.notify_all();
    });
    return true;
}

void Receiver::stopStream(bool onlyIdle) {
    std::lock_guard<std::mutex> l(streamLock_);
    if (!usb_.joinable()) return;
    if (onlyIdle) {
        std::lock_guard<std::mutex> g(lock_);                  // a call may have come in between
        if (audio_ || Clock::now() - lastUse_ <= IDLE) return;
        streaming_ = false;
    }
    streaming_ = false;
    // refused as long as the thread hasn't begun to read, so until it has ended
    while (!usbDone_) { rtlsdr_cancel_async(device_); std::this_thread::sleep_for(std::chrono::milliseconds(5)); }
    usb_.join();
    std::lock_guard<std::mutex> c(control_);
    feedAntenna(false);
}

/** The samples flow (again): from now on when they had stopped, on the frequency the dongle is still tuned to. */
bool Receiver::ensureStream() {
    {
        std::lock_guard<std::mutex> l(lock_);
        lastUse_ = Clock::now();
        if (streaming_) return !lost_;
    }
    if (!startStream()) return false;
    std::lock_guard<std::mutex> l(lock_);
    epoch_++;
    from_ = ring_.written() + SETTLE;
    wake_.notify_all();
    return true;
}

void Receiver::onSamples(unsigned char* data, uint32_t length, void* self) {
    static_cast<Receiver*>(self)->ring_.write(data, length / 2);
}

bool Receiver::adjustGain(int64_t at, bool coarse) {
    if (gains_.empty()) return false;
    // two stretches, the louder one counts: a null symbol (1.3 ms) can't be in both
    float power = 0;
    int clipped = 0;
    for (int part = 0; part < 2; part++) {
        constexpr int N = LEVEL_SAMPLES / 2;
        const uint8_t* p = ring_.at(at + part * N);
        int64_t re = 0, im = 0, square = 0;
        for (int i = 0; i < 2 * N; i += 2) {
            const int a = p[i] - 127, b = p[i + 1] - 127;
            re += a; im += b; square += a * a + b * b;
            clipped += (p[i] == 0) + (p[i] == 255) + (p[i + 1] == 0) + (p[i + 1] == 255);
        }
        power = std::max(power, ((float)square - ((float)re * (float)re + (float)im * (float)im) / N) / (2 * N));
    }
    float rms = std::sqrt(std::max(power, 0.25f));
    // clipping hides the level: from the share of values at the stops, as for noise-like signals (which DAB is)
    const float stopped = (float)clipped / (2 * LEVEL_SAMPLES);
    if (stopped > 0.02f) rms = std::max(rms, stopped > 0.8f ? 500.f : stopped > 0.6f ? 250.f : stopped > 0.3f ? 130.f : 80.f);
    const float wanted = 200.f * std::log10(LEVEL / rms);      // tenths of dB
    // while playing, only when it is far off: every change costs a symbol
    if (std::fabs(wanted) < (coarse ? 25.f : 60.f)) return false;
    int gain = gains_.front();
    for (const int g : gains_) if ((float)g <= (float)gain_ + wanted) gain = g;
    if (gain == gain_) return false;
    std::lock_guard<std::mutex> c(control_);
    if (rtlsdr_set_tuner_gain(device_, gain) < 0) return false;
    gain_ = gain;
    return true;
}

// --- demodulator thread ----------------------------------------------------------------------------------------------

void Receiver::demodulate() {
    threadSetup("rtl-dab", -8);
    unsigned epoch = 0;
    int gainSteps = 0;                                         // left for this tuning
    int64_t start = 0, levelAt = 0;
    int64_t seen = 0;
    auto seenAt = Clock::now();
    std::unique_lock<std::mutex> l(lock_);
    while (!quit_) {
        const auto now = Clock::now();
        if (epoch != epoch_) {
            epoch = epoch_;
            start = from_;
            demodulator_.reset(start);
            if (sub_) sub_->reset();
            gainSteps = 4;
            errors_ = -1;
            signal_ = {};
            seenAt = now;
        }
        if (subChanged_) { subChanged_ = false; sub_ = std::move(newSub_); msc_.clear(); if (sub_) frame_.resize(sub_->frameBytes()); }
        const bool idle = !audio_ && now - lastUse_ > IDLE;
        l.unlock();

        bool wait = true;
        const int64_t written = ring_.written();
        if (!streaming_) seenAt = now;
        if (streaming_ && !lost_) {
            if (written != seen) { seen = written; seenAt = now; }
            else if (now - seenAt > STALL) { rtldab_log("RTL-SDR: no samples any more"); lost_ = true; result_.notify_all(); }
            if (idle) {
                stopStream(true);
            } else if (written - demodulator_.position() > Ring::SIZE - 2 * FRAME) {
                // This thread fell 0.8 s behind: the samples would be overwritten under its hands. The two frames of
                // reserve are the time one step may take.
                overruns_++;
                demodulator_.reset(written);
                if (sub_) sub_->reset();
            } else if (gainSteps > 0) {
                if (written >= start + LEVEL_SAMPLES) {
                    wait = false;
                    if (adjustGain(start, true)) {
                        gainSteps--;
                        start = ring_.written() + SETTLE;
                        demodulator_.reset(start);
                    } else gainSteps = 0;
                    levelAt = start;
                }
            } else {
                const auto r = demodulator_.step(ring_, sub_ ? sub_->symbols() : 0, *this);
                wait = r == Demodulator::Result::NEED_DATA;
                if (r == Demodulator::Result::LOST && sub_) sub_->reset();
                if (r == Demodulator::Result::NO_SIGNAL || r == Demodulator::Result::LOST) {
                    std::lock_guard<std::mutex> g(lock_);
                    if (epoch == epoch_) { misses_++; signal_.tracking = false; result_.notify_all(); }
                }
                if (!wait && demodulator_.position() - levelAt > SAMPLE_RATE / 2) {
                    levelAt = demodulator_.position();
                    // the phase reference and the FIC of the frame just done: its end may not even have arrived yet
                    adjustGain(levelAt - FRAME, false);
                }
            }
        }
        ring_.done(demodulator_.position());
        l.lock();
        if (wait && !quit_ && epoch == epoch_ && !subChanged_) wake_.wait_for(l, std::chrono::milliseconds(streaming_ ? 10 : 200));
    }
}

void Receiver::onSymbol(int symbol, const int8_t* soft) {
    if (symbol <= FIC_SYMBOLS) {
        std::copy_n(soft, SYMBOL_BITS, ficSoft_ + (symbol - 1) * SYMBOL_BITS);
        if (symbol < FIC_SYMBOLS) return;
        uint8_t fibs[FIC_GROUPS * FIC_GROUP_BYTES];
        const int good = ficDecoder_.decode(ficSoft_, fibs);
        const float known = ficDecoder_.sent > 0 ? 1e5f * (float)ficDecoder_.wrong / (float)ficDecoder_.sent : 0;
        const float errors = (known * (float)ficDecoder_.checked + (float)(CHANNEL_ERROR_LIMIT * (FIC_GROUPS - ficDecoder_.checked))) / FIC_GROUPS;
        errors_ = errors_ < 0 ? errors : errors_ + 0.1f * (errors - errors_);
        std::lock_guard<std::mutex> l(lock_);
        if (demodulator_.position() < from_) return;           // tuned away meanwhile
        fic_.insert(fic_.end(), fibs, fibs + good * FIB);
        if (fic_.size() > FIC_MAX) fic_.erase(fic_.begin(), fic_.begin() + (std::ptrdiff_t)(fic_.size() - FIC_MAX));
        signal_ = {true, (int)errors_, demodulator_.snrDb(), demodulator_.frequencyHz(), demodulator_.clockPpm(), gain_, overruns_};
        if (good > 0 && !locked_) { locked_ = true; result_.notify_all(); }
        return;
    }
    if (!sub_) return;
    const int index = (symbol - 1 - FIC_SYMBOLS) % CIF_SYMBOLS;
    sub_->symbol(index, soft);
    if (sub_->symbols() >> (index + 1) != 0) return;           // more of this CIF to come
    if (!sub_->endCif(frame_.data())) return;
    std::lock_guard<std::mutex> l(lock_);
    if (!audio_ || subChanged_ || demodulator_.position() < from_) return;
    if (msc_.size() + frame_.size() <= MSC_MAX) msc_.insert(msc_.end(), frame_.begin(), frame_.end());
}

// --- the caller's side -----------------------------------------------------------------------------------------------

Receiver::Tune Receiver::tune(int khz, int timeoutMs) {
    if (!ensureStream()) return Tune::LOST;
    int r;
    {
        std::lock_guard<std::mutex> c(control_);
        r = rtlsdr_set_center_freq(device_, (uint32_t)khz * 1000u);
        if (r >= 0 && rtlsdr_get_pll_locked(device_) == 0) rtldab_log("RTL-SDR: the tuner's PLL doesn't lock at %d kHz", khz);
    }
    if (r < 0) rtldab_log("RTL-SDR: tuning to %d kHz failed (%d)", khz, r);
    if (lost_) return Tune::LOST;
    if (r < 0) return Tune::NOTHING;
    std::unique_lock<std::mutex> l(lock_);
    epoch_++;
    from_ = ring_.written() + SETTLE;
    locked_ = false;
    misses_ = 0;
    fic_.clear(); msc_.clear();
    signal_ = {};
    lastUse_ = Clock::now();
    wake_.notify_all();
    result_.wait_until(l, lastUse_ + std::chrono::milliseconds(timeoutMs), [this] { return locked_ || misses_ >= MISSES || lost_; });
    lastUse_ = Clock::now();
    return lost_ ? Tune::LOST : locked_ ? Tune::LOCKED : Tune::NOTHING;
}

int Receiver::readFic(uint8_t* out, int capacity) {
    if (!ensureStream()) return -1;
    std::lock_guard<std::mutex> l(lock_);
    return take(fic_, out, capacity, FIB);
}

bool Receiver::startAudio(int startCu, int sizeCu, int option, int level) {
    Protection p;
    const bool ok = option == 2 ? unequalProtection(level, sizeCu, &p) : equalProtection(option, level, sizeCu, &p);
    if (!ok || startCu < 0 || startCu + sizeCu > CIF_CU) {
        rtldab_log("RTL-SDR: sub-channel at %d, %d CU, protection %d/%d not possible", startCu, sizeCu, option, level);
        return false;
    }
    auto sub = std::make_unique<SubchannelDecoder>(startCu, sizeCu, p);
    if (!ensureStream()) return false;
    std::lock_guard<std::mutex> l(lock_);
    newSub_ = std::move(sub);
    subChanged_ = audio_ = true;
    msc_.clear();
    wake_.notify_all();
    return true;
}

void Receiver::stopAudio() {
    std::lock_guard<std::mutex> l(lock_);
    newSub_.reset();
    subChanged_ = true;
    audio_ = false;
    msc_.clear();
    lastUse_ = Clock::now();
}

int Receiver::readMsc(uint8_t* out, int capacity) {
    if (!ensureStream()) return -1;
    std::lock_guard<std::mutex> l(lock_);
    return take(msc_, out, capacity, 1);
}

Receiver::Signal Receiver::signal() {
    std::lock_guard<std::mutex> l(lock_);
    return signal_;
}

void Receiver::antennaPower(bool on) {
    std::lock_guard<std::mutex> c(control_);
    antennaPower_ = on;
    if (streaming_ || !on) feedAntenna(on);
}

void Receiver::feedAntenna(bool on) {
    if (on == feeding_ || lost_) return;
    const int r = rtlsdr_set_bias_tee(device_, on ? 1 : 0);
    rtldab_log("RTL-SDR: antenna power %s (%d)", on ? "on" : "off", r);
    feeding_ = on;                                             // once is enough, also when it failed
}

}  // namespace rtldab
