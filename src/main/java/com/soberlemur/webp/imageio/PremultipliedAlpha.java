/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2012 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp imageio/tiffdec.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.imageio;

/**
 * Un-premultiplication of 8-bit ARGB rows, as cwebp's TIFF reader does it for associated alpha. The code is "taken from
 * dsp/alpha_processing" in libwebp, with a clamp to 255.
 */
final class PremultipliedAlpha {

    private static final int MFIX = 24;  // 24bit fixed-point arithmetic
    private static final long HALF = (1L << MFIX) >> 1;
    private static final long UINT32_MASK = 0xffffffffL;

    private PremultipliedAlpha() {
        // pure functions only
    }

    /**
     * Unmultiply Argb data, in place.
     *
     * @libwebp imageio/tiffdec.c MultARGBRow
     */
    static void multArgbRow(int[] argb, int offset, int width) {
        for (int x = offset; x < offset + width; ++x) {
            final int alpha = argb[x] >>> 24;
            if (alpha < 255) {
                if (alpha == 0) {  // alpha == 0
                    argb[x] = 0;
                } else {
                    final long scale = getScale(alpha);
                    argb[x] = alpha << 24 | unmult((argb[x] >>> 16) & 0xff, scale) << 16 | unmult((argb[x] >>> 8) & 0xff, scale) << 8
                            | unmult(argb[x] & 0xff, scale);
                }
            }
        }
    }

    /**
     * The product is computed in {@code uint32_t} as in C, so it wraps around when a colour sample is larger than alpha
     * (invalid premultiplied data) and the clamp catches only part of those cases.
     *
     * @libwebp imageio/tiffdec.c Unmult
     */
    private static int unmult(int x, long mult) {
        final long v = ((x * mult + HALF) & UINT32_MASK) >>> MFIX;
        return (v > 255) ? 255 : (int) v;
    }

    /**
     * @libwebp imageio/tiffdec.c GetScale
     */
    private static long getScale(int a) {
        return (255L << MFIX) / a;
    }
}
