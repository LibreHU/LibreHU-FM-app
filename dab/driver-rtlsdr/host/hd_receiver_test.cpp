// SPDX-License-Identifier: AGPL-3.0-or-later
// The HD Radio receiver with the made-up dongle, as the app uses it: hd_receiver_test <kHz with an HD station>.
// Meant for the thread and address sanitizers too.
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <set>
#include <string>
#include <thread>
#include <vector>
#include "hd_receiver.h"
#include "log.h"

using namespace rtldab;
using Clock = std::chrono::steady_clock;

static int failures = 0;
static void check(bool ok, const char* what) { printf("%s %s\n", ok ? "ok    " : "FAILED", what); failures += !ok; }
static int ms(Clock::time_point since) { return (int)std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - since).count(); }

struct Heard {
    std::string events;
    long values = 0;
    double square = 0;
    int longestGap = 0;                 // ms between two pieces of sound
    bool gone = false;
    double seconds() const { return (double)values / 2 / 44100; }
    double rms() const { return values ? std::sqrt(square / (double)values) : 0; }
    bool has(const std::string& line) const { return ("\n" + events).find("\n" + line) != std::string::npos; }
};

/** Reads for [time] ms at most like the app does, until a line starts with [until] or [seconds] of sound came. */
static Heard listen(HdReceiver& r, int time, const char* until = nullptr, double seconds = 1e9) {
    Heard h;
    uint8_t text[8192];
    std::vector<int16_t> pcm(8192);
    auto last = Clock::now();
    for (const auto t = Clock::now(); ms(t) < time;) {
        if (!r.wait(50)) { h.gone = true; break; }
        for (int n; (n = r.readEvents(text, sizeof text)) > 0;) h.events.append(reinterpret_cast<char*>(text), (size_t)n);
        for (int n; (n = r.readAudio(pcm.data(), (int)pcm.size())) > 0;) {
            if (h.values > 0) h.longestGap = std::max(h.longestGap, ms(last));
            last = Clock::now();
            h.values += n;
            for (int i = 0; i < n; i++) h.square += (double)pcm[i] * pcm[i];
        }
        if ((until && h.has(until)) || h.seconds() >= seconds) break;
    }
    return h;
}

int main(int argc, char** argv) {
    if (argc < 2) { fprintf(stderr, "usage: see the top of hd_receiver_test.cpp\n"); return 2; }
    const int khz = atoi(argv[1]);
    const double speed = getenv("RTLDAB_FAKE_SPEED") ? atof(getenv("RTLDAB_FAKE_SPEED")) : 1;
    const auto wait = [&](double seconds) { return (int)(seconds * 1000 / speed); };
    bool unsupported;
    check(HdReceiver::open(-1, &unsupported) == nullptr && !unsupported, "a bad descriptor doesn't open");
    { auto r = HdReceiver::open(3, &unsupported); check(r != nullptr, "opens, and closes without a use"); }
    {
        auto r = HdReceiver::open(3, &unsupported);
        check(r->tune(88100), "tunes to a frequency without a station");
        const Heard nothing = listen(*r, wait(6));
        check(nothing.events.empty() && nothing.values == 0 && !r->signal().synced, "and receives nothing there");
        auto t = Clock::now();
        r->tune(khz);
        Heard h = listen(*r, wait(25), "service\t1");
        printf("       first program after %d ms:\n%s", ms(t), h.events.c_str());
        check(h.has("sync") && h.has("service\t0\t") && h.has("service\t1\t"), "an HD station announces its programs");
        check(h.values == 0, "no sound before a program is chosen");
        r->play(0);
        h = listen(*r, wait(20), nullptr, 5);
        const auto s = r->signal();
        printf("       HD1: %.1f s, level %.0f, longest gap %d ms; MER %.1f / %.1f dB, wrong bits %.5f, overruns %d\n", h.seconds(), h.rms(), h.longestGap, s.merLower, s.merUpper, s.ber, s.overruns);
        check(h.seconds() >= 5 && h.rms() > 500, "HD1 sounds");
        r->play(1);
        h = listen(*r, wait(20), nullptr, 5);
        printf("       HD2: %.1f s, level %.0f, longest gap %d ms\n", h.seconds(), h.rms(), h.longestGap);
        check(h.seconds() >= 5 && h.rms() > 500, "HD2 sounds");
        r->tune(88100);
        h = listen(*r, wait(3));
        check(h.events.empty() && h.values == 0, "tuned away: nothing of the station before arrives any more");
        // quick changes, as with a finger on the scale
        for (int i = 0; i < 20; i++) { r->tune(i % 2 ? khz : 88100); r->play(i % 3 - 1); listen(*r, i); }
        r->pause();
        check(listen(*r, 300).events.empty(), "silent while paused");
        r->play(0);
        r->tune(khz);
        check(listen(*r, wait(25), nullptr, 1).seconds() >= 1, "goes on after a pause");
        // away in the middle of things
    }
    {
        setenv("RTLDAB_FAKE_LOSE", "1.5", 1);
        auto r = HdReceiver::open(3, &unsupported);
        r->tune(khz);
        check(listen(*r, 5000).gone, "a dongle pulled out is noticed");
        check(!r->tune(khz), "and stays lost");
        unsetenv("RTLDAB_FAKE_LOSE");
    }
    printf("%s\n", takeLog().c_str());
    printf("%d failures\n", failures);
    return failures != 0;
}
