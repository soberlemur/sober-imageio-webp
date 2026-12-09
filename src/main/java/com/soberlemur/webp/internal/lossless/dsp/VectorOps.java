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
 * Ported from libwebp src/dsp/lossless_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless.dsp;

import java.util.Arrays;

/**
 * Vector kernels of the lossless encoder.
 */
public final class VectorOps {

    private VectorOps() {
        // static kernels only
    }

    /**
     * @libwebp src/dsp/lossless_enc.c AddVector_C
     */
    public static void addVector(int[] a, int aOffset, int[] b, int bOffset, int[] out, int outOffset, int size) {
        for (int i = 0; i < size; ++i) {
            out[outOffset + i] = a[aOffset + i] + b[bOffset + i];
        }
    }

    /**
     * @libwebp src/dsp/lossless_enc.c AddVectorEq_C
     */
    public static void addVectorEq(int[] a, int aOffset, int[] out, int outOffset, int size) {
        for (int i = 0; i < size; ++i) {
            out[outOffset + i] += a[aOffset + i];
        }
    }

    /**
     * @return the first index where array1 and array2 are different
     * @libwebp src/dsp/lossless_enc.c VectorMismatch_C
     */
    public static int vectorMismatch(int[] array1, int offset1, int[] array2, int offset2, int length) {
        // Arrays.mismatch compares several pixels per instruction where C's loop compares one; the result is the same
        final int mismatch = Arrays.mismatch(array1, offset1, offset1 + length, array2, offset2, offset2 + length);
        return (mismatch < 0) ? length : mismatch;
    }

    /**
     * Bundles multiple (1, 2, 4 or 8) pixels into a single pixel.
     *
     * @param row uint8_t palette indices
     * @libwebp src/dsp/lossless_enc.c VP8LBundleColorMap_C
     */
    public static void bundleColorMap(byte[] row, int rowOffset, int width, int xbits, int[] dst, int dstOffset) {
        if (xbits > 0) {
            final int bitDepth = 1 << (3 - xbits);
            final int mask = (1 << xbits) - 1;
            int code = 0xff000000;
            for (int x = 0; x < width; ++x) {
                final int xsub = x & mask;
                if (xsub == 0) {
                    code = 0xff000000;
                }
                code |= (row[rowOffset + x] & 0xff) << (8 + bitDepth * xsub);
                dst[dstOffset + (x >> xbits)] = code;
            }
        } else {
            for (int x = 0; x < width; ++x) {
                dst[dstOffset + x] = 0xff000000 | ((row[rowOffset + x] & 0xff) << 8);
            }
        }
    }
}
