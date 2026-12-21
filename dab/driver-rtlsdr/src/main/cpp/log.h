/* SPDX-License-Identifier: AGPL-3.0-or-later */
/* Messages of the driver and of librtlsdr: to logcat, and kept (the last ones) for the app's own log. */
#pragma once
#include <stdio.h>
#ifdef __cplusplus
#include <string>
extern "C" {
#endif
void rtldab_log(const char* format, ...) __attribute__((format(printf, 1, 2)));
#ifdef __cplusplus
}
namespace rtldab {
/** What was logged since the last call, one message per line. */
std::string takeLog();
}
#endif
#ifdef RTLDAB_REDIRECT_STDERR   /* librtlsdr is compiled with this file in front: an app's stderr goes nowhere */
#define fprintf(stream, ...) rtldab_log(__VA_ARGS__)
#endif
