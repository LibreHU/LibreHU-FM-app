// SPDX-License-Identifier: AGPL-3.0-or-later
#include "log.h"
#include <cstdarg>
#include <deque>
#include <mutex>
#ifdef __ANDROID__
#include <android/log.h>
#endif

namespace {
std::mutex mutex;
std::deque<std::string> lines;
}

extern "C" void rtldab_log(const char* format, ...) {
    char text[256];
    va_list args;
    va_start(args, format);
    vsnprintf(text, sizeof text, format, args);
    va_end(args);
    std::string line(text);
    while (!line.empty() && (line.back() == '\n' || line.back() == '\r')) line.pop_back();
    if (line.empty()) return;
#ifdef __ANDROID__
    __android_log_write(ANDROID_LOG_INFO, "LibreHU-RTLDAB", line.c_str());
#endif
    std::lock_guard<std::mutex> lock(mutex);
    lines.push_back(std::move(line));
    if (lines.size() > 60) lines.pop_front();
}

std::string rtldab::takeLog() {
    std::lock_guard<std::mutex> lock(mutex);
    std::string all;
    for (const auto& l : lines) { if (!all.empty()) all += '\n'; all += l; }
    lines.clear();
    return all;
}
