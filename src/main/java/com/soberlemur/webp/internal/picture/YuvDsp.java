/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2010 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/yuv.c, src/dsp/yuv.h. In this repository libwebp's COPYING, PATENTS and AUTHORS files
 * are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.picture;

import java.util.Arrays;

import static com.soberlemur.webp.internal.sharpyuv.ArgbBytes.byteAt;

/**
 * RGB to YUV conversion kernels of the encoder, plain-C versions. The YUV to RGB samplers and the ARGB to YUV converters
 * of src/dsp/yuv.c are decoder-only. Source pointers are byte offsets into the {@code uint8_t} view of an {@code int[]}
 * buffer ({@link com.soberlemur.webp.internal.sharpyuv.ArgbBytes}).
 * <p>
 * The exact naming is Y'CbCr, following the ITU-R BT.601 standard.
 * <pre>
 * Y = 0.2568 * R + 0.5041 * G + 0.0979 * B + 16
 * U = -0.1482 * R - 0.2910 * G + 0.4392 * B + 128
 * V = 0.4392 * R - 0.3678 * G - 0.0714 * B + 128
 * </pre>
 * We use 16bit fixed point operations for RGB-&gt;YUV conversion (YUV_FIX).
 */
final class YuvDsp {

    static final int YUV_FIX = 16;  // fixed-point precision for RGB->YUV
    static final int YUV_HALF = 1 << (YUV_FIX - 1);

    private YuvDsp() {
        // static kernels only
    }

    /**
     * Stub functions that can be called with various rounding values:
     *
     * @libwebp src/dsp/yuv.h VP8ClipUV
     */
    static int clipUv(int uv, int rounding) {
        uv = (uv + rounding + (128 << (YUV_FIX + 2))) >> (YUV_FIX + 2);
        return ((uv & ~0xff) == 0) ? uv : (uv < 0) ? 0 : 255;
    }

    /**
     * @libwebp src/dsp/yuv.h VP8RGBToY
     */
    static int rgbToY(int r, int g, int b, int rounding) {
        final int luma = 16839 * r + 33059 * g + 6420 * b;
        return (luma + rounding + (16 << YUV_FIX)) >> YUV_FIX;  // no need to clip
    }

    /**
     * @libwebp src/dsp/yuv.h VP8RGBToU
     */
    static int rgbToU(int r, int g, int b, int rounding) {
        final int u = -9719 * r - 19081 * g + 28800 * b;
        return clipUv(u, rounding);
    }

    /**
     * @libwebp src/dsp/yuv.h VP8RGBToV
     */
    static int rgbToV(int r, int g, int b, int rounding) {
        final int v = +28800 * r - 24116 * g - 4684 * b;
        return clipUv(v, rounding);
    }

    /**
     * @libwebp src/dsp/yuv.c ConvertRGBToY_C
     */
    static void convertRgbToY(int[] rgb, int rgbPtr, byte[] y, int yOff, int width, int step) {
        for (int i = 0; i < width; ++i, rgbPtr += step) {
            y[yOff + i] = (byte) rgbToY(byteAt(rgb, rgbPtr), byteAt(rgb, rgbPtr + 1), byteAt(rgb, rgbPtr + 2), YUV_HALF);
        }
    }

    /**
     * @libwebp src/dsp/yuv.c ConvertBGRToY_C
     */
    static void convertBgrToY(int[] bgr, int bgrPtr, byte[] y, int yOff, int width, int step) {
        for (int i = 0; i < width; ++i, bgrPtr += step) {
            y[yOff + i] = (byte) rgbToY(byteAt(bgr, bgrPtr + 2), byteAt(bgr, bgrPtr + 1), byteAt(bgr, bgrPtr), YUV_HALF);
        }
    }

    /**
     * @param rgb the accumulated R/G/B(/A) values, 4 per output sample
     * @libwebp src/dsp/yuv.c WebPConvertRGBA32ToUV_C
     */
    static void convertRgba32ToUv(int[] rgb, byte[] u, int uOff, byte[] v, int vOff, int width) {
        for (int i = 0, p = 0; i < width; i += 1, p += 4) {
            final int r = rgb[p];
            final int g = rgb[p + 1];
            final int b = rgb[p + 2];
            u[uOff + i] = (byte) rgbToU(r, g, b, YUV_HALF << 2);
            v[vOff + i] = (byte) rgbToV(r, g, b, YUV_HALF << 2);
        }
    }

    /**
     * Downsamples the Y/U/V planes two rows at a time; an odd last row is left to
     * {@link #importYuvaFromRgbaLastLine}. The destination planes start at index 0.
     *
     * @param hasAlpha true if there is an alpha value that is not 0xff
     * @libwebp src/dsp/yuv.c ImportYUVAFromRGBA_C
     */
    static void importYuvaFromRgba(int[] rgb, int rPtr, int gPtr, int bPtr, int aPtr, int step, int rgbStride, boolean hasAlpha, int width,
            int height, int[] tmpRgb, int yStride, int uStride, int vStride, int aStride, byte[] dstY, byte[] dstU, byte[] dstV, byte[] dstA) {
        final boolean isRgb = (rPtr < bPtr);  // otherwise it's bgr
        final int uvWidth = (width + 1) >> 1;
        int dstYPtr = 0;
        int dstUPtr = 0;
        int dstVPtr = 0;
        int dstAPtr = 0;

        hasAlpha &= dstA != null;

        // Downsample Y/U/V planes, two rows at a time
        for (int y = 0; y < (height >> 1); ++y) {
            boolean rowsHaveAlpha = hasAlpha;
            if (isRgb) {
                convertRgbToY(rgb, rPtr, dstY, dstYPtr, width, step);
                convertRgbToY(rgb, rPtr + rgbStride, dstY, dstYPtr + yStride, width, step);
            } else {
                convertBgrToY(rgb, bPtr, dstY, dstYPtr, width, step);
                convertBgrToY(rgb, bPtr + rgbStride, dstY, dstYPtr + yStride, width, step);
            }
            dstYPtr += 2 * yStride;
            if (hasAlpha) {
                rowsHaveAlpha &= !AlphaProcessing.extractAlpha(rgb, aPtr, rgbStride, width, 2, dstA, dstAPtr, aStride);
                dstAPtr += 2 * aStride;
            } else if (dstA != null) {
                for (int i = 0; i < 2; ++i, dstAPtr += aStride) {
                    Arrays.fill(dstA, dstAPtr, dstAPtr + width, (byte) 0xff);
                }
            }

            // Collect averaged R/G/B(/A)
            if (rowsHaveAlpha) {
                RgbAccumulation.accumulateRgba(rgb, rPtr, gPtr, bPtr, aPtr, rgbStride, tmpRgb, width);
            } else {
                RgbAccumulation.accumulateRgb(rgb, rPtr, gPtr, bPtr, step, rgbStride, tmpRgb, width);
            }
            // Convert to U/V
            convertRgba32ToUv(tmpRgb, dstU, dstUPtr, dstV, dstVPtr, uvWidth);
            dstUPtr += uStride;
            dstVPtr += vStride;
            rPtr += 2 * rgbStride;
            bPtr += 2 * rgbStride;
            gPtr += 2 * rgbStride;
            if (hasAlpha) {
                aPtr += 2 * rgbStride;
            }
        }
    }

    /**
     * Converts the odd last row, averaging it with itself ({@code rgb_stride} 0).
     *
     * @libwebp src/dsp/yuv.c ImportYUVAFromRGBALastLine_C
     */
    static void importYuvaFromRgbaLastLine(int[] rgb, int rPtr, int gPtr, int bPtr, int aPtr, int step, boolean hasAlpha, int width,
            int[] tmpRgb, byte[] dstY, int dstYPtr, byte[] dstU, int dstUPtr, byte[] dstV, int dstVPtr, byte[] dstA, int dstAPtr) {
        final boolean isRgb = (rPtr < bPtr);  // otherwise it's bgr
        final int uvWidth = (width + 1) >> 1;
        boolean rowHasAlpha = hasAlpha && dstA != null;

        if (isRgb) {
            convertRgbToY(rgb, rPtr, dstY, dstYPtr, width, step);
        } else {
            convertBgrToY(rgb, bPtr, dstY, dstYPtr, width, step);
        }
        if (rowHasAlpha) {
            rowHasAlpha &= !AlphaProcessing.extractAlpha(rgb, aPtr, 0, width, 1, dstA, dstAPtr, 0);
        } else if (dstA != null) {
            Arrays.fill(dstA, dstAPtr, dstAPtr + width, (byte) 0xff);
        }

        // Collect averaged R/G/B(/A)
        if (rowHasAlpha) {
            RgbAccumulation.accumulateRgba(rgb, rPtr, gPtr, bPtr, aPtr, 0, tmpRgb, width);
        } else {
            // Collect averaged R/G/B
            RgbAccumulation.accumulateRgb(rgb, rPtr, gPtr, bPtr, step, 0, tmpRgb, width);
        }
        convertRgba32ToUv(tmpRgb, dstU, dstUPtr, dstV, dstVPtr, uvWidth);
    }
}
