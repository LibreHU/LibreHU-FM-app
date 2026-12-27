// SPDX-License-Identifier: AGPL-3.0-or-later
#pragma once
#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>
#include "pmr_dsp.h"
#include "ring.h"

struct rtlsdr_dev;

namespace rtldab {

/**
 * An analogue PMR446 receiver behind an RTL2832U dongle. The 16 channels are watched all at once; the sound is that of
 * the channel chosen, or of whichever somebody speaks on. It runs 0.2 s behind the watch, so a call is heard from its
 * first word and ends without the burst of noise other receivers let through. Two threads of its own, as HdReceiver.
 */
class PmrReceiver final {
public:
    static constexpr int ALL = -1;

    /** As Receiver::open(). */
    static std::unique_ptr<PmrReceiver> open(int fd, bool* unsupported);
    ~PmrReceiver();

    const std::string& description() const { return description_; }

    /**
     * Listens to the channel (0..15), or to ALL. [ppm]: the dongle's frequency error found last time, in case no
     * broadcast station can be received to measure it now. False: the dongle is gone.
     */
    bool play(int channel, double ppm);
    /** Stops the samples (2 MB/s over USB); play() starts them again. */
    void pause();

    /** Waits until there is something to read, up to [timeoutMs]. False: the dongle is gone. */
    bool wait(int timeoutMs);
    /** Sound: 24 kHz, mono, 16 bits, without a gap while it listens: zeros as long as nobody speaks. */
    int readAudio(int16_t* out, int capacity);

    struct Signal {
        bool listening;                 // false: not yet, the dongle's frequency error is being measured
        uint32_t busy;                  // bit n: somebody speaks on channel n
        int channel;                    // heard now, -1: none
        float snr;                      // dB, of that one
        float ppm;                      // the dongle's frequency error
        int stations;                   // broadcast stations it comes from, 0: not measured
        int overruns;                   // times the decoder was too slow for the samples
    };
    Signal signal();

private:
    explicit PmrReceiver(rtlsdr_dev* device);

    struct Channel {
        int64_t from = -1, last = -1;   // first and last slot of the transmission
        int run = 0;                    // slots in a row strong enough to begin one
        int64_t voice = -1;             // last slot with a voice on the carrier
        int64_t refused = -1;           // a disturbance: not looked at again until this slot
        bool checked = false;           // it is FM
        pmr::Level now;
        double offset = 0, weight = 0;  // where the signal lies, averaged over its beginning
    };

    bool startStream();
    void stopStream();
    static void onSamples(unsigned char* data, uint32_t length, void* self);
    void decode();
    bool tune(double hz);
    void watch();
    void verify(int channel);
    void slot();
    int pick(int64_t at) const;
    double middle(int channel) const;
    /** Somebody transmits; somebody speaks (a carrier alone may be anything). */
    bool live(const Channel& c) const { return c.last >= 0 && slot_ - c.last <= LAG; }
    bool speaks(const Channel& c) const;
    static constexpr int LAG = 12;                 // slots the sound is behind the watch: 0.2 s

    rtlsdr_dev* const device_;
    std::string description_;
    std::mutex streamLock_;                        // start / stop of the USB thread
    std::thread usb_;
    std::atomic<bool> streaming_{false}, usbDone_{true}, lost_{false};
    Ring ring_;

    std::mutex lock_;                              // everything down to the sound
    std::condition_variable wake_, ready_;
    bool quit_ = false;
    bool wanted_ = false;
    unsigned epoch_ = 0;                           // counts the starts: what an earlier one received is dropped
    int choice_ = ALL;
    double ppm_ = 0;
    std::vector<int16_t> audio_;
    Signal signal_{false, 0, -1, 0, 0, 0, 0};

    // the decoder thread's own
    unsigned decoding_ = 0;
    int64_t at_ = 0;                               // next sample
    int64_t slot_ = 0;                             // slot the watch is on, counted from first_
    int64_t first_ = 0;
    int chosen_ = ALL;
    double shift_ = 0, drift_ = 0;                 // frequency error at 446 MHz, Hz; its part since the measurement
    pmr::Spectrum spectrum_;
    std::array<Channel, pmr::CHANNELS> channels_;
    pmr::Voice voice_, trial_;
    int heard_ = -1;                               // channel whose sound is on
    bool sounding_ = false;
    int64_t quietSince_ = 0;                       // slot the last transmission ended in
    std::vector<float> sound_;
    std::thread worker_;
};

}  // namespace rtldab
