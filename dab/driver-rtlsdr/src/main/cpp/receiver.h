// SPDX-License-Identifier: AGPL-3.0-or-later
#pragma once
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <deque>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>
#include "dab.h"
#include "ofdm.h"
#include "ring.h"

struct rtlsdr_dev;

namespace rtldab {

/**
 * A DAB receiver behind an RTL2832U dongle. Two threads of its own: one takes the samples from USB into a one-second
 * ring, the other sets the gain, demodulates and decodes. The caller's calls are short, except tune(), which waits for
 * the first valid FIB. Without calls for a while and without audio, the samples stop flowing (4 MB/s and a third of
 * the USB host's interrupts for nothing otherwise); the next call starts them again.
 */
class Receiver final : private Demodulator::Sink {
public:
    /**
     * [fd]: Android's usbfs descriptor, which stays the caller's. Null when the dongle can't be used (see the log);
     * [unsupported]: because of what it is, so trying again is no use.
     */
    static std::unique_ptr<Receiver> open(int fd, bool* unsupported);
    ~Receiver() override;

    const std::string& description() const { return description_; }

    enum class Tune { LOCKED, NOTHING, LOST };
    /** Waits up to [timeoutMs] for the ensemble on [khz]; gives up sooner where there is clearly none. */
    Tune tune(int khz, int timeoutMs);

    /** Valid FIBs since the last call, up to [capacity] bytes. -1: the dongle is gone. */
    int readFic(uint8_t* out, int capacity);
    /** Starts decoding a sub-channel. [option]: 0 EEP-A, 1 EEP-B, 2 UEP; [level]: 0..3 or the UEP index. */
    bool startAudio(int startCu, int sizeCu, int option, int level);
    void stopAudio();
    /** Sub-channel bytes since the last call, whole logical frames up to [capacity]. -1: the dongle is gone. */
    int readMsc(uint8_t* out, int capacity);

    struct Signal {
        bool tracking;
        int errors;        // coded bits received wrong, per 100 000 (smoothed over about a second)
        float snrDb, frequencyHz, clockPpm;
        int gain;          // tenths of dB, -1 = the tuner's own
        int overruns;
    };
    Signal signal();

    /** Power for an active antenna over its cable (4.5 V), only while samples flow. Off unless asked for. */
    void antennaPower(bool on);

private:
    explicit Receiver(rtlsdr_dev* device);

    using Clock = std::chrono::steady_clock;

    bool startStream();
    void stopStream(bool onlyIdle = false);
    bool ensureStream();
    void feedAntenna(bool on);
    static void onSamples(unsigned char* data, uint32_t length, void* self);
    void demodulate();
    void onSymbol(int symbol, const int8_t* soft) override;
    /** Looks at the level around sample [at]; true when the gain was changed. */
    bool adjustGain(int64_t at, bool coarse);

    rtlsdr_dev* const device_;
    std::string description_;
    std::vector<int> gains_;                       // tenths of dB, ascending; empty: automatic
    std::mutex control_;                           // register access: one sequence at a time
    std::mutex streamLock_;                        // start / stop of the USB thread
    std::thread usb_;
    std::atomic<bool> streaming_{false};           // samples are asked for
    std::atomic<bool> usbDone_{true};              // the USB thread's work has ended
    std::atomic<bool> lost_{false};
    std::atomic<int> gain_{-1};
    bool antennaPower_ = false, feeding_ = false;  // wanted, done (under control_)

    Ring ring_;

    std::mutex lock_;                              // everything down to the queues
    std::condition_variable wake_, result_;
    bool quit_ = false;
    unsigned epoch_ = 0;                           // counts the tunings (and restarts of the stream)
    int64_t from_ = 0;                             // first sample of this one
    bool locked_ = false;
    int misses_ = 0;                               // fruitless searches
    bool subChanged_ = false;
    std::unique_ptr<SubchannelDecoder> newSub_;
    bool audio_ = false;
    Clock::time_point lastUse_ = Clock::now();
    std::deque<uint8_t> fic_, msc_;
    Signal signal_{};

    // the demodulator thread's own
    Demodulator demodulator_;
    FicDecoder ficDecoder_;
    std::unique_ptr<SubchannelDecoder> sub_;
    int8_t ficSoft_[FIC_SYMBOLS * SYMBOL_BITS];
    std::vector<uint8_t> frame_;
    float errors_ = -1;
    int overruns_ = 0;
    std::thread worker_;
};

}  // namespace rtldab
