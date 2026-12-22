// SPDX-License-Identifier: AGPL-3.0-or-later
// nrsc5's build settings (its CMake writes this file from config.h.in).
#pragma once

#define USE_FAAD2
#define HAVE_STRNDUP
#define LIBRARY_DEBUG_LEVEL 5      // no messages

#ifndef CMPLXF
#define CMPLXF(x, y) __builtin_complex((float)(x), (float)(y))
#endif
