/* SPDX-License-Identifier: AGPL-3.0-or-later */
/* The part of FFTW's interface nrsc5 uses, over our own transform of 2048 points (fft.h): forward, single precision. */
#pragma once
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
typedef float fftwf_complex[2];
#else
#include <complex.h>
typedef float complex fftwf_complex;
#endif

typedef struct rtldab_fft_plan *fftwf_plan;
#define FFTW_FORWARD (-1)
#define FFTW_ESTIMATE (1U << 6)

fftwf_complex *fftwf_alloc_complex(size_t n);
void fftwf_free(void *p);
/** Another size than 2048 (nrsc5 has one for AM, which this app doesn't receive) gives a plan whose result is zero. */
fftwf_plan fftwf_plan_dft_1d(int n, fftwf_complex *in, fftwf_complex *out, int sign, unsigned flags);
void fftwf_execute(const fftwf_plan plan);
void fftwf_destroy_plan(fftwf_plan plan);

#ifdef __cplusplus
}
#endif
