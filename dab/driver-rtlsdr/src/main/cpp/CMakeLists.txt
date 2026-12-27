# SPDX-License-Identifier: AGPL-3.0-or-later
# librtldab.so: DAB, HD Radio and PMR446 reception through RTL2832U dongles. Built by the app
# (app/src/main/cpp/CMakeLists.txt) and, for the tests on a PC, by host/build.sh with a made-up dongle (RTLDAB_FAKE).
cmake_minimum_required(VERSION 3.22.1)
project(rtldab C CXX)

set(USB ${CMAKE_CURRENT_SOURCE_DIR}/third_party/libusb)
set(RTL ${CMAKE_CURRENT_SOURCE_DIR}/third_party/librtlsdr)
option(RTLDAB_FAKE "Recordings instead of a dongle, for tests" OFF)

set(HDC ${CMAKE_CURRENT_SOURCE_DIR}/third_party/faad2)
set(NRSC5 ${CMAKE_CURRENT_SOURCE_DIR}/third_party/nrsc5)

# HD Radio: nrsc5 (the receiver) and FAAD2 with nrsc5's HDC patch (the sound). Messages are off in both.
file(GLOB HDC_SOURCES ${HDC}/libfaad/*.c)
add_library(rtldab-hdc STATIC ${HDC_SOURCES})
target_include_directories(rtldab-hdc PRIVATE ${HDC}/libfaad PUBLIC ${HDC}/include)
target_compile_definitions(rtldab-hdc PRIVATE HDC_SUPPORT APPLY_DRC HAVE_LRINTF=1 HAVE_INTTYPES_H=1 HAVE_MEMCPY=1
    HAVE_STRING_H=1 HAVE_STRINGS_H=1 HAVE_SYS_STAT_H=1 HAVE_SYS_TYPES_H=1 PACKAGE_VERSION="2.11.2")
target_compile_options(rtldab-hdc PRIVATE -O2 -w -fvisibility=hidden -fPIC)

add_library(rtldab-nrsc5 STATIC
    ${NRSC5}/src/acquire.c ${NRSC5}/src/conv_dec.c ${NRSC5}/src/decode.c ${NRSC5}/src/firdecim_cf32.c
    ${NRSC5}/src/frame.c ${NRSC5}/src/here_images.c ${NRSC5}/src/input.c ${NRSC5}/src/nrsc5.c ${NRSC5}/src/output.c
    ${NRSC5}/src/pids.c ${NRSC5}/src/rs_decode.c ${NRSC5}/src/rs_init.c ${NRSC5}/src/rtltcp.c ${NRSC5}/src/sync.c
    ${NRSC5}/src/unicode.c)
target_include_directories(rtldab-nrsc5 PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/hd ${RTL}/include PUBLIC ${NRSC5}/include)
target_compile_definitions(rtldab-nrsc5 PRIVATE _GNU_SOURCE HAVE_FAAD2 GIT_COMMIT_HASH="7f91760")
target_compile_options(rtldab-nrsc5 PRIVATE -std=gnu11 -O3 -w -fvisibility=hidden -fPIC)
if(ANDROID_ABI STREQUAL "armeabi-v7a")
    target_compile_definitions(rtldab-nrsc5 PRIVATE HAVE_NEON)
endif()
target_link_libraries(rtldab-nrsc5 PUBLIC rtldab-hdc)

add_library(rtldab SHARED fft.cpp viterbi.cpp dab.cpp ofdm.cpp log.cpp stick.cpp receiver.cpp jni.cpp
    hd/fftw3.cpp hd_receiver.cpp hd_jni.cpp pmr_dsp.cpp pmr_receiver.cpp pmr_jni.cpp)
target_compile_features(rtldab PRIVATE cxx_std_17)
target_compile_options(rtldab PRIVATE -O2 -Wall -Wextra -fvisibility=hidden)
target_include_directories(rtldab PRIVATE ${RTL}/include)
target_link_libraries(rtldab rtldab-nrsc5 m)

if(RTLDAB_FAKE)
    find_package(JNI REQUIRED)
    find_package(Threads REQUIRED)
    target_include_directories(rtldab PRIVATE ${JNI_INCLUDE_DIRS})
    target_sources(rtldab PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/../../../host/fake_rtlsdr.cpp)
    target_link_libraries(rtldab Threads::Threads)
else()
    add_library(rtldab-usb STATIC
        ${USB}/libusb/core.c ${USB}/libusb/descriptor.c ${USB}/libusb/hotplug.c ${USB}/libusb/io.c
        ${USB}/libusb/strerror.c ${USB}/libusb/sync.c ${USB}/libusb/os/events_posix.c ${USB}/libusb/os/threads_posix.c
        ${USB}/libusb/os/linux_usbfs.c ${USB}/libusb/os/linux_netlink.c)
    target_include_directories(rtldab-usb PRIVATE ${USB}/android ${USB}/libusb/os PUBLIC ${USB}/libusb)
    target_compile_options(rtldab-usb PRIVATE -O2 -fvisibility=hidden)

    add_library(rtldab-rtlsdr STATIC
        ${RTL}/src/librtlsdr.c ${RTL}/src/tuner_e4k.c ${RTL}/src/tuner_fc0012.c ${RTL}/src/tuner_fc0013.c
        ${RTL}/src/tuner_r82xx.c)
    target_include_directories(rtldab-rtlsdr PRIVATE ${RTL}/include)
    target_compile_definitions(rtldab-rtlsdr PRIVATE RTLDAB_REDIRECT_STDERR)
    target_compile_options(rtldab-rtlsdr PRIVATE -O2 -fvisibility=hidden -include ${CMAKE_CURRENT_SOURCE_DIR}/log.h)
    target_link_libraries(rtldab-rtlsdr PUBLIC rtldab-usb)

    target_link_libraries(rtldab-nrsc5 PRIVATE rtldab-rtlsdr)
    target_link_libraries(rtldab rtldab-rtlsdr log)
    target_link_options(rtldab PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
endif()
