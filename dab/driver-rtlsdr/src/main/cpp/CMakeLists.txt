# SPDX-License-Identifier: AGPL-3.0-or-later
# librtldab.so: DAB reception through RTL2832U dongles. Built by the app (app/src/main/cpp/CMakeLists.txt) and, for the
# tests on a PC, by host/build.sh with a made-up dongle (RTLDAB_FAKE).
cmake_minimum_required(VERSION 3.22.1)
project(rtldab C CXX)

set(USB ${CMAKE_CURRENT_SOURCE_DIR}/third_party/libusb)
set(RTL ${CMAKE_CURRENT_SOURCE_DIR}/third_party/librtlsdr)
option(RTLDAB_FAKE "Recordings instead of a dongle, for tests" OFF)

add_library(rtldab SHARED fft.cpp viterbi.cpp dab.cpp ofdm.cpp log.cpp receiver.cpp jni.cpp)
target_compile_features(rtldab PRIVATE cxx_std_17)
target_compile_options(rtldab PRIVATE -O2 -Wall -Wextra -fvisibility=hidden)
target_include_directories(rtldab PRIVATE ${RTL}/include)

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

    target_link_libraries(rtldab rtldab-rtlsdr log)
    target_link_options(rtldab PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
endif()
