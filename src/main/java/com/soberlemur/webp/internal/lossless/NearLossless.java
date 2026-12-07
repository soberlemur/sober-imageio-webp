/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2014 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/near_lossless_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files
 * are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

/**
 * Near lossless preprocessing in RGB color-space.
 */
final class NearLossless {

    private static final int MIN_DIM_FOR_NEAR_LOSSLESS = 64;

    private NearLossless() {
        // static algorithms only
    }

    /**
     * Quantizes the value up or down to a multiple of 1<<bits (or to 255), choosing the closer one, resolving ties using
     * bankers' rounding.
     *
     * @libwebp src/enc/near_lossless_enc.c FindClosestDiscretized
     */
    static int findClosestDiscretized(int a, int bits) {
        final int mask = (1 << bits) - 1;
        final int biased = a + (mask >> 1) + ((a >> bits) & 1);
        return biased > 0xff ? 0xff : biased & ~mask;
    }

    /**
     * Applies FindClosestDiscretized to all channels of pixel.
     *
     * @libwebp src/enc/near_lossless_enc.c ClosestDiscretizedArgb
     */
    static int closestDiscretizedArgb(int a, int bits) {
        return (findClosestDiscretized(a >>> 24, bits) << 24) | (findClosestDiscretized((a >> 16) & 0xff, bits) << 16)
                | (findClosestDiscretized((a >> 8) & 0xff, bits) << 8) | findClosestDiscretized(a & 0xff, bits);
    }

    /**
     * Checks if distance between corresponding channel values of pixels a and b is within the given limit.
     *
     * @libwebp src/enc/near_lossless_enc.c IsNear
     */
    static boolean isNear(int a, int b, int limit) {
        boolean near = true;
        for (int k = 0; k < 4 && near; ++k) {
            final int delta = ((a >>> (k * 8)) & 0xff) - ((b >>> (k * 8)) & 0xff);
            near = delta < limit && delta > -limit;
        }
        return near;
    }

    /**
     * Check that all pixels in 4-connected neighborhood are smooth.
     *
     * @libwebp src/enc/near_lossless_enc.c IsSmooth
     */
    private static boolean isSmooth(int[] rows, int prevRow, int currRow, int nextRow, int ix, int limit) {
        final int current = rows[currRow + ix];
        return isNear(current, rows[currRow + ix - 1], limit) && isNear(current, rows[currRow + ix + 1], limit)
                && isNear(current, rows[prevRow + ix], limit) && isNear(current, rows[nextRow + ix], limit);
    }

    /**
     * Adjusts pixel values of image with given maximum error. Source and destination can be the same image.
     *
     * @param copyBuffer three rows of xsize pixels
     * @libwebp src/enc/near_lossless_enc.c NearLossless
     */
    private static void nearLossless(int xsize, int ysize, int[] argbSrc, int stride, int limitBits, int[] copyBuffer,
            int[] argbDst) {
        final int limit = 1 << limitBits;
        int prevRow = 0;
        int currRow = prevRow + xsize;
        int nextRow = currRow + xsize;
        System.arraycopy(argbSrc, 0, copyBuffer, currRow, xsize);
        System.arraycopy(argbSrc, stride, copyBuffer, nextRow, xsize);
        int src = 0;
        int dst = 0;
        for (int y = 0; y < ysize; ++y, src += stride, dst += xsize) {
            if (y == 0 || y == ysize - 1) {
                System.arraycopy(argbSrc, src, argbDst, dst, xsize);
            } else {
                System.arraycopy(argbSrc, src + stride, copyBuffer, nextRow, xsize);
                argbDst[dst] = argbSrc[src];
                argbDst[dst + xsize - 1] = argbSrc[src + xsize - 1];
                for (int x = 1; x < xsize - 1; ++x) {
                    if (isSmooth(copyBuffer, prevRow, currRow, nextRow, x, limit)) {
                        argbDst[dst + x] = copyBuffer[currRow + x];
                    } else {
                        argbDst[dst + x] = closestDiscretizedArgb(copyBuffer[currRow + x], limitBits);
                    }
                }
            }
            // Three-way swap.
            final int temp = prevRow;
            prevRow = currRow;
            currRow = nextRow;
            nextRow = temp;
        }
    }

    /**
     * Near lossless preprocessing in RGB color-space.
     *
     * @param argb     the picture pixels
     * @param stride   the picture argb_stride
     * @param argbDst  receives xsize * ysize pixels
     * @libwebp src/enc/near_lossless_enc.c VP8ApplyNearLossless
     */
    static void applyNearLossless(int xsize, int ysize, int[] argb, int stride, int quality, int[] argbDst) {
        final int limitBits = PredictorTransform.nearLosslessBits(quality);
        // For small icon images, don't attempt to apply near-lossless compression.
        if ((xsize < MIN_DIM_FOR_NEAR_LOSSLESS && ysize < MIN_DIM_FOR_NEAR_LOSSLESS) || ysize < 3) {
            for (int i = 0; i < ysize; ++i) {
                System.arraycopy(argb, i * stride, argbDst, i * xsize, xsize);
            }
        } else {
            final var copyBuffer = new int[xsize * 3];
            nearLossless(xsize, ysize, argb, stride, limitBits, copyBuffer, argbDst);
            for (int i = limitBits - 1; i != 0; --i) {
                nearLossless(xsize, ysize, argbDst, xsize, i, copyBuffer, argbDst);
            }
        }
    }
}
