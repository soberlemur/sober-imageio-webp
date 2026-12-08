/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2013 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/alpha_processing.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files
 * are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.picture;

import static com.soberlemur.webp.internal.sharpyuv.ArgbBytes.byteAt;

/**
 * Alpha channel kernels on ARGB pixels and alpha planes.
 */
public final class AlphaProcessing {

    private AlphaProcessing() {
        // static kernels only
    }

    /**
     * @return true if one of the {@code length} pixels has an alpha other than 0xff
     * @libwebp src/dsp/alpha_processing.c HasAlpha32b_C
     */
    static boolean hasAlpha32b(int[] argb, int offset, int length) {
        boolean hasAlpha = false;
        for (int x = 0; x < length && !hasAlpha; ++x) {
            hasAlpha = (argb[offset + x] >>> 24) != 0xff;
        }
        return hasAlpha;
    }

    /**
     * @return true if one of the {@code length} alpha values is other than 0xff
     * @libwebp src/dsp/alpha_processing.c HasAlpha8b_C
     */
    static boolean hasAlpha8b(byte[] src, int offset, int length) {
        boolean hasAlpha = false;
        for (int x = 0; x < length && !hasAlpha; ++x) {
            hasAlpha = src[offset + x] != (byte) 0xff;
        }
        return hasAlpha;
    }

    /**
     * Copies the alpha bytes of {@code width} x {@code height} pixels to an alpha plane. {@code argbPtr} and
     * {@code argbStride} are byte offsets into the {@code uint8_t} view of {@code argb}
     * ({@link com.soberlemur.webp.internal.sharpyuv.ArgbBytes}), with
     * {@code argbPtr} on the alpha byte of the first pixel.
     *
     * @return true if every alpha value is 0xff
     * @libwebp src/dsp/alpha_processing.c ExtractAlpha_C
     */
    static boolean extractAlpha(int[] argb, int argbPtr, int argbStride, int width, int height, byte[] alpha, int alphaPtr, int alphaStride) {
        int alphaMask = 0xff;
        for (int j = 0; j < height; ++j) {
            for (int i = 0; i < width; ++i) {
                final int alphaValue = byteAt(argb, argbPtr + 4 * i);
                alpha[alphaPtr + i] = (byte) alphaValue;
                alphaMask &= alphaValue;
            }
            argbPtr += argbStride;
            alphaPtr += alphaStride;
        }
        return alphaMask == 0xff;
    }

    /**
     * Replaces the fully transparent pixels with {@code color}.
     *
     * @libwebp src/dsp/alpha_processing.c AlphaReplace_C
     */
    static void alphaReplace(int[] src, int offset, int length, int color) {
        for (int x = 0; x < length; ++x) {
            if ((src[offset + x] >>> 24) == 0) {
                src[offset + x] = color;
            }
        }
    }
}
