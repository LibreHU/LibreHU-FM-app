// SPDX-License-Identifier: AGPL-3.0-or-later
#include "fftw3.h"
#include <cstdlib>
#include <cstring>
#include "../fft.h"

using rtldab::Fft2048;

struct rtldab_fft_plan {
    int n;
    fftwf_complex *in, *out;
    Fft2048 fft;
    rtldab::Split<Fft2048::N> from, to;
};

fftwf_complex* fftwf_alloc_complex(size_t n) { return static_cast<fftwf_complex*>(std::malloc(n * sizeof(fftwf_complex))); }
void fftwf_free(void* p) { std::free(p); }

fftwf_plan fftwf_plan_dft_1d(int n, fftwf_complex* in, fftwf_complex* out, int, unsigned) {
    auto* plan = new rtldab_fft_plan;
    plan->n = n; plan->in = in; plan->out = out;
    return plan;
}

void fftwf_destroy_plan(fftwf_plan plan) { delete plan; }

void fftwf_execute(const fftwf_plan plan) {
    if (plan->n != Fft2048::N) { std::memset(plan->out, 0, sizeof(fftwf_complex) * (size_t)plan->n); return; }
    for (int i = 0; i < Fft2048::N; i++) { plan->from.re[i] = plan->in[i][0]; plan->from.im[i] = plan->in[i][1]; }
    plan->fft.run(plan->from.re, plan->from.im, plan->to.re, plan->to.im);
    for (int i = 0; i < Fft2048::N; i++) { plan->out[i][0] = plan->to.re[i]; plan->out[i][1] = plan->to.im[i]; }
}
