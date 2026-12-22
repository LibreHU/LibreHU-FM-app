// SPDX-License-Identifier: AGPL-3.0-or-later
#include "stick.h"
#include <pthread.h>
#include <sys/resource.h>
#include "log.h"
#include "rtl-sdr.h"

namespace rtldab {

void threadSetup(const char* name, int nice) {
    pthread_setname_np(pthread_self(), name);
#ifdef __ANDROID__
    setpriority(PRIO_PROCESS, 0, nice);
#else
    (void)nice;
#endif
}

rtlsdr_dev* openStick(int fd, uint32_t sampleRate, std::string* description, bool* unsupported) {
    *unsupported = false;
    rtlsdr_dev_t* device = nullptr;
    const int r = rtlsdr_open_fd(&device, fd);
    if (r < 0 || device == nullptr) { rtldab_log("RTL-SDR: opening failed (%d)", r); return nullptr; }
    static const char* const NAMES[] = {"unknown", "E4000", "FC0012", "FC0013", "FC2580", "R820T", "R828D"};
    const int tuner = rtlsdr_get_tuner_type(device);
    if (tuner <= RTLSDR_TUNER_UNKNOWN || tuner == RTLSDR_TUNER_FC2580 || tuner > RTLSDR_TUNER_R828D) {
        rtldab_log("RTL-SDR: no supported tuner behind the RTL2832U (%d)", tuner);
        rtlsdr_close(device);
        *unsupported = true;
        return nullptr;
    }
    const int bad = rtlsdr_set_sample_rate(device, sampleRate);
    if (bad < 0) { rtldab_log("RTL-SDR: setup failed (%d)", bad); rtlsdr_close(device); return nullptr; }
    char maker[256] = "", product[256] = "";
    rtlsdr_get_usb_strings(device, maker, product, nullptr);
    *description = std::string("RTL-SDR ") + NAMES[tuner] + " (" + maker + " " + product + ")";
    return device;
}

}  // namespace rtldab
