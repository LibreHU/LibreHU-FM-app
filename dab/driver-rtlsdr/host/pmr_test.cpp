// SPDX-License-Identifier: AGPL-3.0-or-later
// The PMR446 receiver on made-up talkies: pmr_test [the directory for the samples]. Without an argument only the signal
// processing, else also the whole receiver with the made-up dongle, as the app uses it (RTLDAB_FAKE_DIR is set here).
// Meant for the thread and address sanitizers too.
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <functional>
#include <random>
#include <string>
#include <vector>
#include "log.h"
#include "pmr_receiver.h"

using namespace rtldab;
using namespace rtldab::pmr;
using Clock = std::chrono::steady_clock;

static int failures = 0;
static void check(bool ok, const char* what) { printf("%s %s\n", ok ? "ok    " : "FAILED", what); failures += !ok; }
static int ms(Clock::time_point since) { return (int)std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - since).count(); }

/** A transmission: frequency, modulation (instantaneous deviation in Hz at a time in seconds), amplitude, from .. to. */
struct Talk {
    double hz, amplitude, from, to;
    std::function<double(double)> deviation;
    bool moving = false;                // a second path as strong as the first: the signal fades away 20 times a second
    double phase = 0;
};

/** What the dongle with an error of [ppm], tuned to [center], gives of them, and noise. */
static std::vector<uint8_t> samples(double center, double seconds, double ppm, std::vector<Talk> talks, double noise = 6, double hash = 0, double hashHz = 0) {
    const size_t n = (size_t)(seconds * RATE);
    std::vector<uint8_t> out(2 * n);
    std::mt19937 rng(5);
    std::normal_distribution<double> g(0, noise), h(0, 1);
    double hr = 0, hi = 0, hp = 0;
    for (size_t i = 0; i < n; i++) {
        const double t = (double)i / RATE;
        double re = 127.4 + g(rng) + 3, im = 127.4 + g(rng) - 2;          // with the dongle's own carrier in the middle
        for (Talk& k : talks) {
            k.phase += (k.hz * (1 + ppm * 1e-6) - center + k.deviation(t)) / RATE;
            k.phase -= std::floor(k.phase);
            if (t < k.from || t >= k.to) continue;
            const double a = k.moving ? k.amplitude * (std::cos(2 * M_PI * 10 * t) + 0.03) : k.amplitude;
            re += a * std::cos(2 * M_PI * k.phase);
            im += a * std::sin(2 * M_PI * k.phase);
        }
        if (hash > 0) {
            // noise 10 kHz wide, as from a switching supply
            const double a = 1 - std::exp(-2 * M_PI * 5000 / RATE);
            hr += a * (h(rng) - hr); hi += a * (h(rng) - hi);
            hp += (hashHz * (1 + ppm * 1e-6) - center) / RATE; hp -= std::floor(hp);
            const double c = std::cos(2 * M_PI * hp), s = std::sin(2 * M_PI * hp), k = hash / std::sqrt(a / 2);
            re += k * (hr * c - hi * s); im += k * (hr * s + hi * c);
        }
        out[2 * i] = (uint8_t)std::max(0.0, std::min(255.0, std::round(re)));
        out[2 * i + 1] = (uint8_t)std::max(0.0, std::min(255.0, std::round(im)));
    }
    return out;
}

static double hzOf(int channel) { return FIRST_HZ + (channel - 1) * SPACING_HZ; }
/** A voice stands in as a tone of [hz] that comes and goes, with a calling tone below it. */
static std::function<double(double)> tone(double hz, double deviation = 1500, double ctcss = 0) {
    return [=](double t) {
        const bool pause = std::fmod(t, 0.5) > 0.4;
        return (pause ? 0 : deviation * std::sin(2 * M_PI * hz * t)) + (ctcss > 0 ? 300 * std::sin(2 * M_PI * ctcss * t) : 0);
    };
}
static std::function<double(double)> silent() { return [](double) { return 0.0; }; }

/** Power of one frequency in the sound, and (energy) all of it. */
static double power(const std::vector<float>& x, double hz, size_t from = 0, size_t to = ~(size_t)0) {
    double re = 0, im = 0;
    to = std::min(to, x.size());
    for (size_t i = from; i < to; i++) { const double a = 2 * M_PI * hz * (double)i / AUDIO_RATE; re += x[i] * std::cos(a); im += x[i] * std::sin(a); }
    const double n = (double)(to - from);
    return n > 0 ? 2 * (re * re + im * im) / (n * n) : 0;
}
static double energy(const std::vector<float>& x, size_t from = 0, size_t to = ~(size_t)0) {
    double sum = 0;
    to = std::min(to, x.size());
    for (size_t i = from; i < to; i++) sum += (double)x[i] * x[i];
    return to > from ? sum / (double)(to - from) : 0;
}
static double db(double ratio) { return 10 * std::log10(std::max(ratio, 1e-12)); }

static std::vector<float> demodulate(const std::vector<uint8_t>& iq, double hz, float* purity = nullptr) {
    Voice v;
    std::vector<float> out;
    v.start(hz);
    for (size_t i = 0; i + 2 * PIECE <= iq.size(); i += 2 * PIECE) v.run(&iq[i], PIECE, out);
    if (purity) *purity = v.purity();
    return out;
}

static void processing() {
    const auto steady = [](double hz, double dev) { return [=](double t) { return dev * std::sin(2 * M_PI * hz * t); }; };
    {
        float purity = 0;
        const auto x = demodulate(samples(CENTER_HZ, 1, 0, {{hzOf(3), 20, 0, 9, steady(1000, 1500)}}), hzOf(3) - CENTER_HZ, &purity);
        const double all = energy(x, 12000), wanted = power(x, 1000, 12000);
        printf("       1 kHz: %.1f dB over everything else, level %.2f, %.1f s, purity %.2f\n", db(wanted / (all - wanted)), std::sqrt(all), (double)x.size() / AUDIO_RATE, purity);
        check(db(wanted / (all - wanted)) > 25 && std::sqrt(all) > 0.2, "a strong talkie sounds clean");
        check(purity > 0.9, "and is recognised as FM");
        check(std::abs((double)x.size() - AUDIO_RATE) < 300, "at 24 kHz");
    }
    {
        // 12 dB over the noise in the channel: amplitude^2 against 2 * 36 * 11000 / 960000
        const double a = std::sqrt(std::pow(10, 1.2) * 72 * 11000 / RATE);
        float purity = 0;
        const auto x = demodulate(samples(CENTER_HZ, 1, 0, {{hzOf(9), a, 0, 9, steady(1000, 1500)}}), hzOf(9) - CENTER_HZ, &purity);
        const double all = energy(x, 12000), wanted = power(x, 1000, 12000);
        printf("       weak (12 dB): 1 kHz %.1f dB over everything else, purity %.2f\n", db(wanted / (all - wanted)), purity);
        check(db(wanted / (all - wanted)) > 12 && purity > 0.75, "a weak one is understandable");
        demodulate(samples(CENTER_HZ, 1, 0, {}), hzOf(9) - CENTER_HZ, &purity);
        printf("       noise alone: purity %.2f\n", purity);
        check(purity < 0.6, "noise is not FM");
    }
    {
        const auto x = demodulate(samples(CENTER_HZ, 1, 0, {{hzOf(5), 15, 0, 9, steady(1000, 1500)}, {hzOf(6), 100, 0, 9, steady(700, 2000)}}), hzOf(5) - CENTER_HZ);
        const double wanted = power(x, 1000, 12000), other = power(x, 700, 12000);
        printf("       next channel 16 dB stronger: %.1f dB below the wanted one\n", db(wanted / other));
        check(db(wanted / other) > 25, "the next channel stays out");
    }
    {
        const auto x = demodulate(samples(CENTER_HZ, 1, 0, {{hzOf(1), 20, 0, 9, [](double t) { return 1500 * std::sin(2 * M_PI * 1000 * t) + 400 * std::sin(2 * M_PI * 127.3 * t); }}}), hzOf(1) - CENTER_HZ);
        printf("       calling tone 127.3 Hz: %.1f dB below the voice\n", db(power(x, 1000, 12000) / power(x, 127.3, 12000)));
        check(db(power(x, 1000, 12000) / power(x, 127.3, 12000)) > 35, "the calling tone is not heard");
    }
    {
        // a quiet and a loud microphone
        const double quiet = std::sqrt(energy(demodulate(samples(CENTER_HZ, 1, 0, {{hzOf(2), 20, 0, 9, steady(1000, 500)}}), hzOf(2) - CENTER_HZ), 12000));
        const double loud = std::sqrt(energy(demodulate(samples(CENTER_HZ, 1, 0, {{hzOf(2), 20, 0, 9, steady(1000, 2500)}}), hzOf(2) - CENTER_HZ), 12000));
        printf("       level: quiet microphone %.2f, loud %.2f (14 dB apart on air)\n", quiet, loud);
        check(loud / quiet < 1.6 && loud < 0.75, "quiet and loud microphones sound alike");
    }
    {
        for (const double shift : {0.0, 2000.0, -2000.0}) {
            Spectrum s;
            const auto iq = samples(CENTER_HZ + shift, 0.02, 0, {{hzOf(4), 12, 0, 9, steady(900, 1500)}, {hzOf(12), 12, 0, 9, silent()}});
            s.add(iq.data(), SLOT);
            const auto l = levels(s, 0);
            int over = 0;
            for (int c = 0; c < CHANNELS; c++) over += l[c].snr > 4;
            printf("       %+.0f Hz: channel 4 %.1f dB at %+.0f Hz, channel 12 %.1f dB at %+.0f Hz; %d channels above the noise\n", -shift, db(l[3].snr), l[3].offset, db(l[11].snr), l[11].offset, over);
            check(l[3].snr > 50 && l[11].snr > 50 && std::abs(l[3].offset + shift) < 500 && std::abs(l[11].offset + shift) < 300, "the watch finds both, and how far off they are");
            check(l[11].narrow && !l[3].narrow, "and tells a bare carrier from a voice");
        }
        Spectrum s;
        const auto iq = samples(CENTER_HZ, 2, 0, {});
        float most = 0;
        for (size_t i = 0; i + 2 * SLOT <= iq.size(); i += 2 * SLOT) { s.clear(); s.add(&iq[i], SLOT); for (const Level& l : levels(s, 0)) most = std::max(most, l.snr); }
        printf("       noise: at most %.1f dB on a channel (%.2f)\n", db(most), most);
        check(most < 1.5, "and nobody in the noise");
    }
}

/** An FM broadcast station: loud programme with bass, pilot tone. */
static std::function<double(double)> broadcast(int seed) {
    return [=](double t) {
        const double beat = 0.55 + 0.45 * std::sin(2 * M_PI * (1.3 + 0.2 * seed) * t);
        return beat * (32000 * std::sin(2 * M_PI * (55 + 7 * seed) * t) + 12000 * std::sin(2 * M_PI * (430 + 60 * seed) * t) + 8000 * std::sin(2 * M_PI * 3100 * t)) +
               6000 * std::sin(2 * M_PI * 19000 * t);
    };
}

static std::vector<uint8_t> window(int i, double ppm, bool stations) {
    const double c = Calibration::windowHz(i);
    std::vector<Talk> on;
    // one place beside the middle, one further out, of different strength; and a pirate off the grid
    if (stations) on = {{c - 150000, 40, 0, 9, broadcast(i)}, {c + 250000, 15, 0, 9, broadcast(i + 5)}};
    if (stations && i == 1) on.push_back({c + 33000, 25, 0, 9, broadcast(3)});
    return samples(c, 0.3, ppm, on);
}

static void calibration() {
    for (const double ppm : {0.0, 47.0, -73.0}) {
        Calibration k;
        int used = 0;
        for (int i = 0; i < Calibration::WINDOWS && !k.done(); i++, used++) {
            const auto iq = window(i, ppm, true);
            k.begin(i);
            for (int p = 0; p < Calibration::SLOTS * SLOT / PIECE; p++) k.add(&iq[2 * PIECE * p]);
            k.end();
        }
        printf("       %+.0f ppm: measured %+.1f with %d stations in %d windows: %.0f Hz at 446 MHz\n", ppm, k.error() * 1e6, k.stations(), used, std::abs(k.error() * 1e6 - ppm) * 446);
        check(k.done() && std::abs(k.error() * 1e6 - ppm) < 3, "the dongle's frequency error comes from the broadcast stations");
    }
    Calibration k;
    for (int i = 0; i < 3; i++) {
        const auto iq = window(i, 0, false);
        k.begin(i);
        for (int p = 0; p < Calibration::SLOTS * SLOT / PIECE; p++) k.add(&iq[2 * PIECE * p]);
        k.end();
    }
    check(k.stations() == 0 && k.error() == 0, "without a station there is no answer rather than a wrong one");
}

// --- the whole receiver ----------------------------------------------------------------------------------------------

struct Heard {
    std::vector<float> sound;
    std::vector<int> order;             // the channels heard, one after another
    uint32_t busy = 0;                  // all that were
    bool gone = false;
    int first = -1;                     // ms until the first sound data
};

static Heard listen(PmrReceiver& r, int time, double seconds = 1e9) {
    Heard h;
    std::vector<int16_t> pcm(4096);
    int channel = -1;
    for (const auto t = Clock::now(); ms(t) < time;) {
        if (!r.wait(50)) { h.gone = true; break; }
        const auto s = r.signal();
        if (s.channel != channel) { channel = s.channel; if (channel >= 0) h.order.push_back(channel + 1); }
        h.busy |= s.busy;
        for (int n; (n = r.readAudio(pcm.data(), (int)pcm.size())) > 0;) {
            if (h.first < 0) h.first = ms(t);
            for (int i = 0; i < n; i++) h.sound.push_back((float)pcm[i] / 32000);
        }
        if ((double)h.sound.size() >= seconds * AUDIO_RATE) break;
    }
    return h;
}
static std::string list(const std::vector<int>& v) { std::string s; for (int i : v) s += (s.empty() ? "" : ", ") + std::to_string(i); return s.empty() ? "nobody" : s; }

static void write(const std::string& dir, double hz, const std::vector<uint8_t>& iq) {
    std::ofstream(dir + "/" + std::to_string((int)std::lround(hz / 1000)) + ".iq", std::ios::binary).write(reinterpret_cast<const char*>(iq.data()), (std::streamsize)iq.size());
}

/** Lengths (s) of the pieces of sound between zeros of more than 50 ms, and their starts. */
static std::vector<std::pair<double, double>> pieces(const std::vector<float>& x) {
    std::vector<std::pair<double, double>> p;
    int64_t start = -1, last = -1;
    for (int64_t i = 0; i <= (int64_t)x.size(); i++) {
        const bool on = i < (int64_t)x.size() && x[(size_t)i] != 0;
        if (on) { if (start < 0) start = i; last = i; }
        else if (start >= 0 && (i - last > AUDIO_RATE / 20 || i == (int64_t)x.size())) { p.push_back({(double)start / AUDIO_RATE, (double)(last - start) / AUDIO_RATE}); start = -1; }
    }
    return p;
}

static void receiver(const std::string& dir) {
    setenv("RTLDAB_FAKE_DIR", dir.c_str(), 1);
    const double speed = getenv("RTLDAB_FAKE_SPEED") ? atof(getenv("RTLDAB_FAKE_SPEED")) : 1;
    const auto wait = [&](double seconds) { return (int)(seconds * 1000 / speed); };
    constexpr double PPM = 38;                     // 17 kHz at 446 MHz: more than a channel
    for (int i = 0; i < 4; i++) write(dir, Calibration::windowHz(i), window(i, PPM, true));
    // 12 s: channel 3 speaks, 1 s later its answer; then 8 from a moving car, with 11 at the same time; then 16, weak. All the time: a
    // bare carrier on 13 and noise as strong on 6.
    const std::vector<Talk> talks = {
        {hzOf(3) + 700, 20, 1.0, 2.5, tone(1000, 1500, 88.5)}, {hzOf(3) - 900, 12, 3.5, 4.5, tone(1300)},
        {hzOf(8), 30, 6.0, 7.5, tone(800), true}, {hzOf(11), 10, 5.9, 8.4, tone(1700)},
        {hzOf(16), 3.6, 10.0, 11.5, tone(1000)}, {hzOf(13) + 300, 10, 0, 99, silent()}};
    write(dir, CENTER_HZ, samples(CENTER_HZ, 12, PPM, talks, 6, 3.2, hzOf(6)));
    bool unsupported;
    check(PmrReceiver::open(-1, &unsupported) == nullptr && !unsupported, "a bad descriptor doesn't open");
    { auto r = PmrReceiver::open(3, &unsupported); check(r != nullptr, "opens, and closes without a use"); }
    auto r = PmrReceiver::open(3, &unsupported);
    check(r->play(PmrReceiver::ALL, 0), "plays");
    Heard h = listen(*r, wait(40), 11.9);
    auto s = r->signal();
    printf("       first sound after %d ms; %.1f ppm from %d stations; heard: %s; busy %05x; overruns %d\n", h.first, s.ppm, s.stations, list(h.order).c_str(), h.busy, s.overruns);
    for (const auto& p : pieces(h.sound)) printf("       sound at %.2f s for %.2f s\n", p.first, p.second);
    check(std::abs(s.ppm - PPM) < 3 && s.stations >= 3, "the frequency error is measured first");
    check(h.order == std::vector<int>({3, 3, 8, 11, 16}) || h.order == std::vector<int>({3, 3, 8, 16}), "all channels: each call is heard, the first of two at a time");
    check((h.busy & (1u << 5)) == 0, "the disturbance on channel 6 is not a call");
    const auto p = pieces(h.sound);
    bool short_ = p.size() >= 4;
    if (short_) short_ = std::abs(p[0].second - 1.5) < 0.09 && std::abs(p[1].second - 1.0) < 0.09;
    check(short_, "from the first word to the last, without a tail of noise");
    // it waits 2 s for another answer on channel 3 first
    check(p.size() == 4 && std::abs(p[2].second - 1.0) < 0.12, "in one piece from a moving car, too");
    if (p.size() >= 2) {
        const size_t from = (size_t)((p[0].first + 0.55) * AUDIO_RATE), to = from + AUDIO_RATE * 3 / 10;
        const double all = energy(h.sound, from, to), wanted = power(h.sound, 1000, from, to);
        printf("       the first call: %.1f dB over everything else\n", db(wanted / (all - wanted)));
        check(db(wanted / (all - wanted)) > 25, "and clean, 700 Hz beside its channel");
    }
    // one channel
    check(r->play(10, 0), "channel 11 alone");
    h = listen(*r, wait(30), 12);
    printf("       heard: %s; busy %05x\n", list(h.order).c_str(), h.busy);
    check(!h.order.empty() && std::all_of(h.order.begin(), h.order.end(), [](int c) { return c == 11; }), "only that one is heard");
    check((h.busy >> 2 & 1) && (h.busy >> 7 & 1) && !(h.busy >> 12 & 1), "the others are seen, the bare carrier is not");
    // quick changes, as with a finger on the list
    for (int i = 0; i < 40; i++) { r->play(i % 17 - 1, 0); listen(*r, i % 7); if (i % 9 == 8) r->pause(); }
    r->pause();
    h = listen(*r, 300);
    check(h.sound.empty() && h.busy == 0 && !r->signal().listening, "silent while paused");
    auto t = Clock::now();
    r->play(PmrReceiver::ALL, 0);
    h = listen(*r, wait(5), 0.5);
    printf("       again after %d ms (nothing measured any more)\n", ms(t));
    check(h.sound.size() > 0 && h.first < wait(0.4) + 300, "goes on after a pause, at once");
    r.reset();
    {
        // nothing to measure with: the value from last time
        setenv("RTLDAB_FAKE_DIR", "/nowhere", 1);
        auto q = PmrReceiver::open(3, &unsupported);
        t = Clock::now();
        q->play(PmrReceiver::ALL, 12.5);
        h = listen(*q, wait(12), 1);
        printf("       no broadcast station: sound after %d ms with %.1f ppm\n", h.first, q->signal().ppm);
        check(std::abs(q->signal().ppm - 12.5) < 0.1 && q->signal().stations == 0, "without a station the last known error serves");
        check(h.order.empty() && energy(h.sound) == 0, "and an empty band is silent");
        setenv("RTLDAB_FAKE_DIR", dir.c_str(), 1);
    }
    {
        setenv("RTLDAB_FAKE_LOSE", "1.5", 1);
        auto q = PmrReceiver::open(3, &unsupported);
        q->play(PmrReceiver::ALL, 0);
        check(listen(*q, 6000).gone, "a dongle pulled out is noticed");
        check(!q->play(PmrReceiver::ALL, 0), "and stays lost");
        unsetenv("RTLDAB_FAKE_LOSE");
    }
}

/** Processor time for one second of samples: the watch alone, and with a channel's sound. */
static void cost() {
    const auto iq = samples(CENTER_HZ, 1, 0, {{hzOf(3), 20, 0, 9, tone(1000)}});
    float sink = 0;
    auto t = Clock::now();
    for (int n = 0; n < 5; n++) { Spectrum s; for (size_t i = 0; i + 2 * SLOT <= iq.size(); i += 2 * SLOT) { s.clear(); s.add(&iq[i], SLOT); sink += levels(s, 0)[2].snr; } }
    const double watch = std::chrono::duration<double, std::milli>(Clock::now() - t).count() / 5;
    t = Clock::now();
    for (int n = 0; n < 5; n++) sink += demodulate(iq, hzOf(3) - CENTER_HZ)[100];
    printf("       processor time per second: watch %.1f ms, sound %.1f ms (%.0f)\n", watch, std::chrono::duration<double, std::milli>(Clock::now() - t).count() / 5, sink);
}

int main(int argc, char** argv) {
    processing();
    cost();
    calibration();
    if (argc > 1) receiver(argv[1]);
    printf("%s\n", takeLog().c_str());
    printf("%d failures\n", failures);
    return failures != 0;
}
