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

/**
 * The subtract-green and cross-color transform kernels of the encoder.
 */
public final class ColorTransformDsp {

    private ColorTransformDsp() {
        // static kernels only
    }

    /**
     * @libwebp src/dsp/lossless_enc.c VP8LSubtractGreenFromBlueAndRed_C
     */
    public static void subtractGreenFromBlueAndRed(int[] argbData, int offset, int numPixels) {
        for (int i = offset; i < offset + numPixels; ++i) {
            final int argb = argbData[i];
            final int green = (argb >> 8) & 0xff;
            final int newR = (((argb >> 16) & 0xff) - green) & 0xff;
            final int newB = ((argb & 0xff) - green) & 0xff;
            argbData[i] = (argb & 0xff00ff00) | (newR << 16) | newB;
        }
    }

    /**
     * @param colorPred an int8_t
     * @param color     an int8_t
     * @libwebp src/dsp/lossless_enc.c ColorTransformDelta
     */
    public static int colorTransformDelta(int colorPred, int color) {
        return (colorPred * color) >> 5;
    }

    /**
     * @libwebp src/dsp/lossless_enc.c U32ToS8
     */
    public static int u32ToS8(int v) {
        return (byte) v;
    }

    /**
     * @libwebp src/dsp/lossless_enc.c VP8LTransformColor_C
     */
    public static void transformColor(Multipliers m, int[] data, int offset, int numPixels) {
        for (int i = offset; i < offset + numPixels; ++i) {
            final int argb = data[i];
            final int green = u32ToS8(argb >> 8);
            final int red = u32ToS8(argb >> 16);
            int newRed = red & 0xff;
            int newBlue = argb & 0xff;
            newRed -= colorTransformDelta((byte) m.greenToRed(), green);
            newRed &= 0xff;
            newBlue -= colorTransformDelta((byte) m.greenToBlue(), green);
            newBlue -= colorTransformDelta((byte) m.redToBlue(), red);
            newBlue &= 0xff;
            data[i] = (argb & 0xff00ff00) | (newRed << 16) | newBlue;
        }
    }

    /**
     * @param greenToRed a uint8_t
     * @libwebp src/dsp/lossless_enc.c TransformColorRed
     */
    static int transformColorRed(int greenToRed, int argb) {
        final int green = u32ToS8(argb >> 8);
        int newRed = argb >>> 16;
        newRed -= colorTransformDelta((byte) greenToRed, green);
        return newRed & 0xff;
    }

    /**
     * @param greenToBlue a uint8_t
     * @param redToBlue   a uint8_t
     * @libwebp src/dsp/lossless_enc.c TransformColorBlue
     */
    static int transformColorBlue(int greenToBlue, int redToBlue, int argb) {
        final int green = u32ToS8(argb >> 8);
        final int red = u32ToS8(argb >> 16);
        int newBlue = argb & 0xff;
        newBlue -= colorTransformDelta((byte) greenToBlue, green);
        newBlue -= colorTransformDelta((byte) redToBlue, red);
        return newBlue & 0xff;
    }

    /**
     * @libwebp src/dsp/lossless_enc.c VP8LCollectColorRedTransforms_C
     */
    public static void collectColorRedTransforms(int[] argb, int offset, int stride, int tileWidth, int tileHeight, int greenToRed,
            int[] histo) {
        int row = offset;
        for (int y = 0; y < tileHeight; ++y) {
            for (int x = 0; x < tileWidth; ++x) {
                ++histo[transformColorRed(greenToRed & 0xff, argb[row + x])];
            }
            row += stride;
        }
    }

    /**
     * @libwebp src/dsp/lossless_enc.c VP8LCollectColorBlueTransforms_C
     */
    public static void collectColorBlueTransforms(int[] argb, int offset, int stride, int tileWidth, int tileHeight, int greenToBlue,
            int redToBlue, int[] histo) {
        int row = offset;
        for (int y = 0; y < tileHeight; ++y) {
            for (int x = 0; x < tileWidth; ++x) {
                ++histo[transformColorBlue(greenToBlue & 0xff, redToBlue & 0xff, argb[row + x])];
            }
            row += stride;
        }
    }
}
