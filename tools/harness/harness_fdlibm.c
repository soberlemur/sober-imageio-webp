/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2015 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Contains code adapted from libwebp src/dsp/lossless_enc.c. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
// The fdlibm reference mode (docs/DESIGN.md §3.6). With WEBP_HARNESS_LOG=fdlibm, the harness replaces the two
// libwebp functions that call libm log() (VP8LFastSLog2Slow and VP8LFastLog2Slow, src/dsp/lossless_enc.c) with
// versions that call fdlibm's __ieee754_log, the algorithm of Java's StrictMath.log. Inputs below
// APPROX_LOG_WITH_CORRECTION_MAX, which libwebp computes without log(), still go to the original functions.
//
// With this mode, an encode that differs from the Java port points at a port bug; one that differs only without it
// points at the libm difference.

#include <stdint.h>
#include <string.h>

#include "harness_fdlibm.h"
#include "src/dsp/lossless.h"
#include "src/dsp/lossless_common.h"

/* The function below is fdlibm's e_log.c, with __HI/__LO replaced by explicit word access. */

/* @(#)e_log.c 1.3 95/01/18 */
/*
 * ====================================================
 * Copyright (C) 1993 by Sun Microsystems, Inc. All rights reserved.
 *
 * Developed at SunSoft, a Sun Microsystems, Inc. business.
 * Permission to use, copy, modify, and distribute this
 * software is freely granted, provided that this notice
 * is preserved.
 * ====================================================
 */

static int32_t HighWord(double x) {
  uint64_t bits;
  memcpy(&bits, &x, sizeof(bits));
  return (int32_t)(bits >> 32);
}

static uint32_t LowWord(double x) {
  uint64_t bits;
  memcpy(&bits, &x, sizeof(bits));
  return (uint32_t)bits;
}

static double WithHighWord(double x, int32_t hi) {
  uint64_t bits;
  memcpy(&bits, &x, sizeof(bits));
  bits = ((uint64_t)(uint32_t)hi << 32) | (bits & 0xffffffffull);
  memcpy(&x, &bits, sizeof(bits));
  return x;
}

static const double ln2_hi = 6.93147180369123816490e-01, /* 3fe62e42 fee00000 */
    ln2_lo = 1.90821492927058770002e-10,                 /* 3dea39ef 35793c76 */
    two54 = 1.80143985094819840000e+16,                  /* 43500000 00000000 */
    Lg1 = 6.666666666666735130e-01,                      /* 3FE55555 55555593 */
    Lg2 = 3.999999999940941908e-01,                      /* 3FD99999 9997FA04 */
    Lg3 = 2.857142874366239149e-01,                      /* 3FD24924 94229359 */
    Lg4 = 2.222219843214978396e-01,                      /* 3FCC71C5 1D8E78AF */
    Lg5 = 1.818357216161805012e-01,                      /* 3FC74664 96CB03DE */
    Lg6 = 1.531383769920937332e-01,                      /* 3FC39A09 D078C69F */
    Lg7 = 1.479819860511658591e-01;                      /* 3FC2F112 DF3E5244 */

static const double zero = 0.0;

double HarnessFdlibmLog(double x) {
  double hfsq, f, s, z, R, w, t1, t2, dk;
  int32_t k, hx, i, j;
  uint32_t lx;

  hx = HighWord(x); /* high word of x */
  lx = LowWord(x);  /* low  word of x */

  k = 0;
  if (hx < 0x00100000) { /* x < 2**-1022  */
    if (((hx & 0x7fffffff) | lx) == 0) return -two54 / zero; /* log(+-0)=-inf */
    if (hx < 0) return (x - x) / zero;                       /* log(-#) = NaN */
    k -= 54;
    x *= two54; /* subnormal number, scale up x */
    hx = HighWord(x); /* high word of x */
  }
  if (hx >= 0x7ff00000) return x + x;
  k += (hx >> 20) - 1023;
  hx &= 0x000fffff;
  i = (hx + 0x95f64) & 0x100000;
  x = WithHighWord(x, hx | (i ^ 0x3ff00000)); /* normalize x or x/2 */
  k += (i >> 20);
  f = x - 1.0;
  if ((0x000fffff & (2 + hx)) < 3) { /* |f| < 2**-20 */
    if (f == zero) {
      if (k == 0) return zero;
      dk = (double)k;
      return dk * ln2_hi + dk * ln2_lo;
    }
    R = f * f * (0.5 - 0.33333333333333333 * f);
    if (k == 0) return f - R;
    dk = (double)k;
    return dk * ln2_hi - ((R - dk * ln2_lo) - f);
  }
  s = f / (2.0 + f);
  dk = (double)k;
  z = s * s;
  i = hx - 0x6147a;
  w = z * z;
  j = 0x6b851 - hx;
  t1 = w * (Lg2 + w * (Lg4 + w * Lg6));
  t2 = z * (Lg1 + w * (Lg3 + w * (Lg5 + w * Lg7)));
  i |= j;
  R = t2 + t1;
  if (i > 0) {
    hfsq = 0.5 * f * f;
    if (k == 0) return f - (hfsq - s * (hfsq + R));
    return dk * ln2_hi - ((hfsq - (s * (hfsq + R) + dk * ln2_lo)) - f);
  }
  if (k == 0) return f - s * (f - R);
  return dk * ln2_hi - ((s * (f - R) - dk * ln2_lo) - f);
}

/* End of the fdlibm code. */

static VP8LFastSLog2SlowFunc original_slog2_slow = NULL;
static VP8LFastLog2SlowFunc original_log2_slow = NULL;

// Same expression as the log() branch of FastSLog2Slow_C.
static uint64_t FdlibmFastSLog2Slow(uint32_t v) {
  if (v < APPROX_LOG_WITH_CORRECTION_MAX) return original_slog2_slow(v);
  return (uint64_t)(LOG_2_RECIPROCAL_FIXED_DOUBLE * v * HarnessFdlibmLog((double)v) + .5);
}

// Same expression as the log() branch of FastLog2Slow_C.
static uint32_t FdlibmFastLog2Slow(uint32_t v) {
  if (v < APPROX_LOG_WITH_CORRECTION_MAX) return original_log2_slow(v);
  return (uint32_t)(LOG_2_RECIPROCAL_FIXED_DOUBLE * HarnessFdlibmLog((double)v) + .5);
}

void HarnessUseFdlibmLog(void) {
  // The DSP init runs once per process, so the pointers set here are not overwritten by the encoder's own call.
  VP8LEncDspInit();
  if (original_slog2_slow == NULL) {
    original_slog2_slow = VP8LFastSLog2Slow;
    original_log2_slow = VP8LFastLog2Slow;
    VP8LFastSLog2Slow = FdlibmFastSLog2Slow;
    VP8LFastLog2Slow = FdlibmFastLog2Slow;
  }
}
