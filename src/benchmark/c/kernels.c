/*
 * Created on 09/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Contains code adapted from libwebp src/enc/quant_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS
 * files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */

// The loops of com.soberlemur.webp.benchmark.KernelBenchmark in C, on the libwebp reference build (-O2, no SIMD; see
// docs/PROGRESS.md, phase 7). Built against the build directory of tools/reference/build.sh:
//
//   R=~/.cache/imageio-webp/reference/<commit>
//   gcc -O2 -DNDEBUG -ffp-contract=off -std=c11 -DHAVE_CONFIG_H -I$R/src/pristine -I$R/src/pristine/src \
//       -I$R/build/pristine src/benchmark/c/kernels.c $R/build/pristine/libwebp.a $R/build/pristine/libsharpyuv.a \
//       -lm -lpthread -o kernels
//
// It prints, for each kernel, the best time of a pass over the BLOCKS blocks, in microseconds as JMH reports them.
#define _POSIX_C_SOURCE 199309L
#include <stdio.h>
#include <stdint.h>
#include <time.h>
#include "src/dsp/dsp.h"
#include "src/enc/vp8i_enc.h"

#define BLOCKS 4096
// kWeightY of quant_enc.c
static const uint16_t kWeights[16] = { 38, 32, 20, 9, 32, 28, 17, 7, 20, 17, 10, 4, 9, 7, 4, 2 };
static uint8_t a[BLOCKS * 16], b[BLOCKS * 16], dst[BLOCKS * 16];
static int16_t coeffs[BLOCKS * 16], levels[BLOCKS * 16];
static VP8Matrix matrix;
static volatile int sink;

static uint32_t xorshift(uint32_t x) {
  x ^= x << 13;
  x ^= x >> 17;
  return x ^ (x << 5);
}

static int offset(int block) { return (block / (BPS / 4)) * 4 * BPS + (block % (BPS / 4)) * 4; }

static double now(void) {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return t.tv_sec * 1e6 + t.tv_nsec / 1e3;
}

#define BENCH(name, body)                                     \
  do {                                                        \
    double best = 1e30;                                       \
    for (int round = 0; round < 10; ++round) {                \
      const double start = now();                             \
      for (int pass = 0; pass < 200; ++pass) { body }         \
      const double us = (now() - start) / 200;                \
      if (us < best) best = us;                               \
    }                                                         \
    printf("%-14s %8.2f us/op\n", name, best);                \
  } while (0)

int main(void) {
  uint32_t seed = 1;
  for (int i = 0; i < BLOCKS * 16; i++) {
    seed = xorshift(seed);
    a[i] = (uint8_t)seed;
    seed = xorshift(seed);
    // b is a around a: a prediction or a reconstruction of a
    const int v = a[i] + (int)(seed & 15) - 8;
    b[i] = (uint8_t)(v < 0 ? 0 : v > 255 ? 255 : v);
  }
  // a matrix with the formulas of ExpandMatrix in quant_enc.c, for q 24 (DC) and 30 (AC)
  for (int i = 0; i < 16; i++) {
    matrix.q[i] = (i == 0) ? 24 : 30;
    matrix.iq[i] = (1 << 17) / matrix.q[i];
    matrix.bias[i] = ((i == 0) ? 96 : 110) << 9;
    matrix.zthresh[i] = ((1 << 17) - 1 - matrix.bias[i]) / matrix.iq[i];
    matrix.sharpen[i] = (i == 0) ? 0 : (60 * matrix.q[i]) >> 11;
  }
  VP8EncDspInit();
  // the coefficients of the residuals, as quantizeBlock and iTransform get them in an encode
  for (int i = 0; i < BLOCKS; i++) VP8FTransform(a + offset(i), b + offset(i), coeffs + 16 * i);
  BENCH("tDisto4x4", {
    int sum = 0;
    for (int i = 0; i < BLOCKS; i++) sum += VP8TDisto4x4(a + offset(i), b + offset(i), kWeights);
    sink = sum;
  });
  BENCH("sse4x4", {
    int sum = 0;
    for (int i = 0; i < BLOCKS; i++) sum += VP8SSE4x4(a + offset(i), b + offset(i));
    sink = sum;
  });
  BENCH("fTransform", {
    for (int i = 0; i < BLOCKS; i++) VP8FTransform(a + offset(i), b + offset(i), coeffs + 16 * i);
    sink = coeffs[5];
  });
  BENCH("iTransform", {
    for (int i = 0; i < BLOCKS; i++) VP8ITransform(b + offset(i), coeffs + 16 * i, dst + offset(i), 0);
    sink = dst[5];
  });
  BENCH("quantizeBlock", {
    int nz = 0;
    for (int i = 0; i < BLOCKS; i++) nz += VP8EncQuantizeBlock(coeffs + 16 * i, levels + 16 * i, &matrix);
    sink = nz;
  });
  return 0;
}
