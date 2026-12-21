#!/bin/sh
# SPDX-License-Identifier: AGPL-3.0-or-later
# Builds and runs the decoder's checks on a PC, and builds librtldab.so with a made-up dongle for the JVM tests:
#   host/build.sh <output directory>
set -e
here=$(cd "$(dirname "$0")" && pwd)
out=${1:?output directory}
cpp="$here/../src/main/cpp"
mkdir -p "$out"
g++ -std=c++17 -O2 -Wall -Wextra "$cpp/fft.cpp" "$cpp/viterbi.cpp" "$cpp/dab.cpp" "$here/selftest.cpp" -o "$out/selftest"
"$out/selftest"
g++ -std=c++17 -O2 -Wall -Wextra "$cpp/fft.cpp" "$cpp/viterbi.cpp" "$cpp/dab.cpp" "$cpp/ofdm.cpp" "$here/decode_iq.cpp" -o "$out/decode_iq"
g++ -std=c++17 -O2 -Wall -Wextra -I"$cpp" -I"$cpp/third_party/librtlsdr/include" "$cpp/fft.cpp" "$cpp/viterbi.cpp" \
    "$cpp/dab.cpp" "$cpp/ofdm.cpp" "$cpp/log.cpp" "$cpp/receiver.cpp" "$here/fake_rtlsdr.cpp" "$here/receiver_test.cpp" \
    -pthread -o "$out/receiver_test"
cmake -S "$cpp" -B "$out/fake" -DRTLDAB_FAKE=ON -DCMAKE_BUILD_TYPE=Release $RTLDAB_CMAKE_ARGS > "$out/cmake.log"
cmake --build "$out/fake" -j
