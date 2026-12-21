// SPDX-License-Identifier: AGPL-3.0-or-later
// The receiver with the made-up dongle, as the app uses it: receiver_test <kHz with an ensemble> <start CU> <size CU>
// <option> <level> <bytes per logical frame>. Meant for the thread and address sanitizers too.
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <thread>
#include <vector>
#include "log.h"
#include "receiver.h"

using namespace rtldab;
using Clock = std::chrono::steady_clock;

static int failures = 0;
static void check(bool ok, const char* what) { printf("%s %s\n", ok ? "ok    " : "FAILED", what); failures += !ok; }
static int ms(Clock::time_point since) { return (int)std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - since).count(); }

/** Reads for [time] ms like the engine does; the sub-channel bytes, -1 when the dongle went away. */
static long listen(Receiver& r, int time, long* fibs = nullptr) {
    uint8_t buffer[8192];
    long bytes = 0;
    for (const auto t = Clock::now(); ms(t) < time;) {
        const int f = r.readFic(buffer, sizeof buffer), m = r.readMsc(buffer, sizeof buffer);
        if (f < 0 || m < 0) return -1;
        if (fibs) *fibs += f / 32;
        bytes += m;
        r.signal();
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }
    return bytes;
}

int main(int argc, char** argv) {
    if (argc < 7) { fprintf(stderr, "usage: see the top of receiver_test.cpp\n"); return 2; }
    const int khz = atoi(argv[1]), start = atoi(argv[2]), size = atoi(argv[3]), option = atoi(argv[4]), level = atoi(argv[5]), frame = atoi(argv[6]);
    bool unsupported;
    check(Receiver::open(-1, &unsupported) == nullptr && !unsupported, "a bad descriptor doesn't open");
    { auto r = Receiver::open(3, &unsupported); check(r != nullptr, "opens, and closes without a use"); }
    {
        auto r = Receiver::open(3, &unsupported);
        auto t = Clock::now();
        check(r->tune(174928, 1500) == Receiver::Tune::NOTHING, "an empty channel");
        printf("       after %d ms\n", ms(t));
        t = Clock::now();
        check(r->tune(khz, 1500) == Receiver::Tune::LOCKED, "an ensemble");
        printf("       after %d ms\n", ms(t));
        long fibs = 0;
        listen(*r, 1000, &fibs);
        check(fibs > 80, "FIBs (125 a second)");
        check(!r->startAudio(800, 96, 0, 2), "a sub-channel outside the frame is refused");
        check(r->startAudio(start, size, option, level), "the sub-channel starts");
        const long bytes = listen(*r, 2000);
        check(bytes % frame == 0 && bytes > 50L * frame && bytes < 84L * frame, "its data (83 frames in two seconds at most, 16 to begin)");
        const auto s = r->signal();
        printf("       %ld bytes; errors %d, %.1f dB, %.0f Hz, %.1f ppm, gain %d, overruns %d\n", bytes, s.errors, s.snrDb, s.frequencyHz, s.clockPpm, s.gain, s.overruns);
        for (int i = 0; i < 6; i++) { r->startAudio(start, size, option, level); listen(*r, 20 * i); r->stopAudio(); r->tune(i % 2 ? khz : 180064, 300); }
        r->stopAudio();
        std::this_thread::sleep_for(std::chrono::milliseconds(3600));      // idle: the samples stop
        t = Clock::now();
        r->startAudio(start, size, option, level);
        check(listen(*r, 1500) > 0, "goes on after a long pause, without tuning");
        // away in the middle of things
        r->antennaPower(true);
        std::thread other([&] { r->antennaPower(false); });
        other.join();
    }
    {
        setenv("RTLDAB_FAKE_LOSE", "1.5", 1);
        auto r = Receiver::open(3, &unsupported);
        r->tune(khz, 1500);
        r->startAudio(start, size, option, level);
        check(listen(*r, 5000) == -1, "a dongle pulled out is noticed");
        check(r->tune(khz, 1500) == Receiver::Tune::LOST, "and stays lost");
        unsetenv("RTLDAB_FAKE_LOSE");
    }
    printf("%s\n", takeLog().c_str());
    printf("%d failures\n", failures);
    return failures != 0;
}
