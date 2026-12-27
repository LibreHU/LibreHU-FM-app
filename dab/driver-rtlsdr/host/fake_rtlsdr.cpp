// SPDX-License-Identifier: AGPL-3.0-or-later
// A made-up dongle for the tests on a PC: the librtlsdr calls the receiver uses, fed from recordings.
// RTLDAB_FAKE_DIR holds <kHz>.iq files (unsigned 8-bit I/Q at the rate the receiver asks for: 2.048 MS/s for DAB,
// 1.488375 MS/s for HD Radio, 960 kS/s for PMR446; played in a loop); other frequencies give noise.
// RTLDAB_FAKE_SPEED: times real time (default 1). RTLDAB_FAKE_LOSE: the dongle vanishes after so many seconds.
// The gain works: recordings are taken as made with 29.7 dB.
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <mutex>
#include <random>
#include <string>
#include <thread>
#include <vector>
#include "../src/main/cpp/log.h"
#include "rtl-sdr.h"

struct rtlsdr_dev {
    std::mutex lock;
    std::vector<uint8_t> file;
    size_t at = 0;
    int gain = 297;
    double rate = 2048000;
    std::atomic<bool> running{false}, cancel{false};
    double sent = 0;
};

static double setting(const char* name, double otherwise) { const char* v = getenv(name); return v ? atof(v) : otherwise; }

extern "C" {
int rtlsdr_open_fd(rtlsdr_dev_t** dev, int fd) { if (fd < 0) return -22; *dev = new rtlsdr_dev; return 0; }
int rtlsdr_close(rtlsdr_dev_t* dev) { delete dev; return 0; }
enum rtlsdr_tuner rtlsdr_get_tuner_type(rtlsdr_dev_t*) { return RTLSDR_TUNER_R820T; }
int rtlsdr_set_sample_rate(rtlsdr_dev_t* dev, uint32_t rate) { dev->rate = rate; return rate == 2048000 || rate == 1488375 || rate == 960000 ? 0 : -1; }
int rtlsdr_set_agc_mode(rtlsdr_dev_t*, int) { return 0; }
int rtlsdr_get_usb_strings(rtlsdr_dev_t*, char* m, char* p, char*) { snprintf(m, 256, "Fake"); snprintf(p, 256, "RTL2838"); return 0; }
int rtlsdr_get_tuner_gains(rtlsdr_dev_t*, int* gains) {
    static const int G[] = {0, 9, 14, 27, 37, 77, 87, 125, 144, 157, 166, 197, 207, 229, 254, 280, 297, 328, 338, 364, 372, 386, 402, 421, 434, 439, 445, 480, 496};
    if (gains) std::copy(std::begin(G), std::end(G), gains);
    return (int)(sizeof G / sizeof *G);
}
int rtlsdr_set_tuner_gain_mode(rtlsdr_dev_t*, int) { return 0; }
int rtlsdr_set_tuner_gain(rtlsdr_dev_t* dev, int gain) { std::lock_guard<std::mutex> l(dev->lock); dev->gain = gain; return 0; }
int rtlsdr_reset_buffer(rtlsdr_dev_t*) { return 0; }
int rtlsdr_get_pll_locked(rtlsdr_dev_t*) { return 1; }
int rtlsdr_set_bias_tee(rtlsdr_dev_t*, int) { return 0; }
int rtlsdr_set_center_freq(rtlsdr_dev_t* dev, uint32_t hz) {
    const char* dir = getenv("RTLDAB_FAKE_DIR");
    std::vector<uint8_t> file;
    if (dir) {
        std::ifstream in(std::string(dir) + "/" + std::to_string(hz / 1000) + ".iq", std::ios::binary);
        if (in) {
            in.seekg(0, std::ios::end); file.resize((size_t)in.tellg()); in.seekg(0);
            in.read(reinterpret_cast<char*>(file.data()), (std::streamsize)file.size());
        }
    }
    std::lock_guard<std::mutex> l(dev->lock);
    dev->file = std::move(file);
    dev->at = 0;
    return 0;
}
int rtlsdr_read_async(rtlsdr_dev_t* dev, rtlsdr_read_async_cb_t cb, void* ctx, uint32_t, uint32_t length) {
    const double speed = setting("RTLDAB_FAKE_SPEED", 1), lose = setting("RTLDAB_FAKE_LOSE", 0);
    std::mt19937 rng(7);
    std::vector<uint8_t> noise(1 << 20), out(length);
    std::normal_distribution<float> g(127.4f, 4.f);
    for (auto& v : noise) v = (uint8_t)std::min(255.f, std::max(0.f, g(rng)));
    dev->cancel = false;
    dev->running = true;
    auto due = std::chrono::steady_clock::now();
    int r = 0;
    while (!dev->cancel) {
        {
            std::lock_guard<std::mutex> l(dev->lock);
            const std::vector<uint8_t>& from = dev->file.empty() ? noise : dev->file;
            const float k = std::pow(10.f, (float)(dev->gain - 297) / 200.f);
            uint8_t scaled[256];
            for (int i = 0; i < 256; i++) scaled[i] = (uint8_t)std::min(255.f, std::max(0.f, std::round(((float)i - 127.4f) * k + 127.4f)));
            for (uint32_t i = 0; i < length; i++) {
                out[i] = scaled[from[dev->at]];
                if (++dev->at < from.size()) continue;
                dev->at = 0;
                if (!dev->file.empty()) rtldab_log("the recording starts over (a gap for the decoder)");
            }
        }
        cb(out.data(), length, ctx);
        dev->sent += length / 2 / dev->rate;
        if (lose > 0 && dev->sent > lose) { r = -1; break; }
        due += std::chrono::microseconds((int64_t)(length / 2 / dev->rate * 1e6 / speed));
        std::this_thread::sleep_until(due);
    }
    dev->running = false;
    return r;
}
// what nrsc5 calls for a dongle of its own, which it never has here
int rtlsdr_open(rtlsdr_dev_t**, uint32_t) { return -1; }
int rtlsdr_read_sync(rtlsdr_dev_t*, void*, int, int*) { return -1; }
int rtlsdr_set_offset_tuning(rtlsdr_dev_t*, int) { return -1; }
int rtlsdr_set_direct_sampling(rtlsdr_dev_t*, int) { return -1; }
int rtlsdr_set_freq_correction(rtlsdr_dev_t*, int) { return -1; }
uint32_t rtlsdr_get_center_freq(rtlsdr_dev_t*) { return 0; }
int rtlsdr_get_tuner_gain(rtlsdr_dev_t*) { return 0; }
int rtlsdr_cancel_async(rtlsdr_dev_t* dev) { if (!dev->running) return -2; dev->cancel = true; return 0; }
}
