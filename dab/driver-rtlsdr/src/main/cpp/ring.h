// SPDX-License-Identifier: AGPL-3.0-or-later
#pragma once
#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <memory>

namespace rtldab {

/**
 * One second of I/Q samples (two unsigned bytes each), one writer and one reader, addressed by the sample's number
 * since the start. The first samples are repeated behind the last ones, so a block of up to BLOCK samples is always
 * in one piece.
 */
class Ring {
public:
    static constexpr int64_t SIZE = 1 << 21;
    static constexpr int64_t BLOCK = 4096;

    Ring() : data_(new uint8_t[2 * (SIZE + BLOCK)]) { std::memset(data_.get(), 128, 2 * (SIZE + BLOCK)); }

    void write(const uint8_t* iq, int64_t samples) {
        int64_t at = written_.load(std::memory_order_relaxed);
        (void)read_.load(std::memory_order_acquire);           // what done() is for
        while (samples > 0) {
            const int64_t offset = at & (SIZE - 1);
            const int64_t n = std::min(samples, SIZE - offset);
            std::memcpy(&data_[2 * offset], iq, 2 * n);
            if (offset < BLOCK) std::memcpy(&data_[2 * (SIZE + offset)], iq, 2 * std::min(n, BLOCK - offset));
            at += n; iq += 2 * n; samples -= n;
            written_.store(at, std::memory_order_release);
        }
    }

    int64_t written() const { return written_.load(std::memory_order_acquire); }
    /**
     * The reader's word that it is through with everything before [at]. The writer doesn't wait for it (a late reader
     * loses samples, not the dongle): it orders the two threads' accesses, so that a checker sees real races only.
     */
    void done(int64_t at) { read_.store(at, std::memory_order_release); }
    /** Up to BLOCK samples from number [at] on; valid while written() - at stays below SIZE. */
    const uint8_t* at(int64_t at) const { return &data_[2 * (at & (SIZE - 1))]; }

private:
    std::unique_ptr<uint8_t[]> data_;
    std::atomic<int64_t> written_{0}, read_{0};
};

}  // namespace rtldab
