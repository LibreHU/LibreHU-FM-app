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
#include "ring.h"

struct rtlsdr_dev;
struct nrsc5_t;
struct nrsc5_event_t;

namespace rtldab {

/**
 * An HD Radio (NRSC-5, FM band) receiver behind an RTL2832U dongle, decoded by nrsc5. Two threads of its own: one
 * takes the samples from USB into a ring, the other decodes. The caller tunes, waits, and reads what was received; no
 * call takes long. What an earlier tuning received never reaches the caller after tune().
 */
class HdReceiver final {
public:
    static constexpr int SAMPLE_RATE = 1488375;
    static constexpr int PROGRAMS = 8;

    /** As Receiver::open(). */
    static std::unique_ptr<HdReceiver> open(int fd, bool* unsupported);
    ~HdReceiver();

    const std::string& description() const { return description_; }

    /** Listens on [khz] from now on. False: the dongle is gone, or doesn't take the frequency. */
    bool tune(int khz);
    /** Stops the samples (3 MB/s over USB, and the decoding); tune() starts them again. */
    void pause();
    /** The program (0 = HD1) to decode the sound of; -1: none. */
    void play(int program);

    /** Waits until there is something to read, up to [timeoutMs]. False: the dongle is gone. */
    bool wait(int timeoutMs);
    /**
     * What was received since the last call: whole lines, fields separated by tabs, UTF-8 as sent by the station.
     *   sync <Hz off>, lost, service <program> <type> <0 public, 1 restricted>, name <station>, slogan <text>,
     *   message <text>, id3 <program> <title> <artist> <album>
     */
    int readEvents(uint8_t* out, int capacity);
    /** Sound of the program: 44.1 kHz, stereo, 16 bits. The number of values, whole pairs. */
    int readAudio(int16_t* out, int capacity);

    struct Signal {
        bool synced;
        float merLower, merUpper;       // dB
        float ber;
        int overruns;                   // times the decoder was too slow for the samples
    };
    Signal signal();

private:
    explicit HdReceiver(rtlsdr_dev* device);

    bool startStream();
    void stopStream();
    static void onSamples(unsigned char* data, uint32_t length, void* self);
    void decode();
    static void onEvent(const nrsc5_event_t* event, void* self);
    void event(const nrsc5_event_t& event);

    rtlsdr_dev* const device_;
    std::string description_;
    std::mutex streamLock_;                        // start / stop of the USB thread
    std::thread usb_;
    std::atomic<bool> streaming_{false}, usbDone_{true}, lost_{false};
    Ring ring_;

    std::mutex lock_;                              // everything down to the queues
    std::condition_variable wake_, ready_;
    bool quit_ = false;
    unsigned epoch_ = 0;                           // counts the tunings
    int64_t from_ = 0;                             // first sample of this one
    int program_ = -1;
    std::string events_;
    std::vector<int16_t> audio_;
    Signal signal_{};

    // the decoder thread's own
    nrsc5_t* decoder_ = nullptr;
    unsigned decoding_ = 0;                        // the tuning the decoder is on
    std::thread worker_;
};

}  // namespace rtldab
