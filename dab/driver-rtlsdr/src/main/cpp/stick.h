// SPDX-License-Identifier: AGPL-3.0-or-later
#pragma once
#include <cstdint>
#include <string>

struct rtlsdr_dev;

namespace rtldab {

/** What the receivers (DAB+, HD Radio, PMR446) have in common: opening the dongle, and the size of its USB transfers. */
constexpr uint32_t TRANSFER = 32768;               // 16384 samples: 8 to 17 ms each
constexpr uint32_t TRANSFERS = 32;                 // 256 ms on order at least: what a busy system may take to come back

/**
 * The dongle behind Android's usbfs descriptor [fd], set to [sampleRate]. Null when it can't be used (see the log);
 * [unsupported]: because of what it is, so trying again is no use.
 */
rtlsdr_dev* openStick(int fd, uint32_t sampleRate, std::string* description, bool* unsupported);

/** Name and Android audio priority (nice value) of the calling thread; where that isn't allowed, nothing happens. */
void threadSetup(const char* name, int nice);

}  // namespace rtldab
