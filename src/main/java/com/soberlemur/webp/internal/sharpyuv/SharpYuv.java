/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2022 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp sharpyuv/sharpyuv.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.sharpyuv;

import static com.soberlemur.webp.internal.sharpyuv.ArgbBytes.byteAt;

/**
 * Sharp RGB to YUV conversion, as libwebp calls it: 8-bit RGB read from a {@code uint32_t} ARGB buffer through
 * {@link ArgbBytes}, 8-bit YUV 4:2:0 output and the default BT.709 transfer function. The 10/12/16-bit input and output
 * paths and the other transfer functions can't be reached from libwebp and are not ported.
 * <p>
 * {@code fixed_y_t} ({@code uint16_t}) and {@code fixed_t} ({@code int16_t}) values share C's single scratch
 * allocation, which is one {@code short[]} here, addressed by offsets; {@code uint16_t} values are read with
 * {@code & 0xffff}.
 */
public final class SharpYuv {

    private static final int K_NUM_ITERATIONS = 4;
    // Max bit depth so that intermediate calculations fit in 16 bits.
    private static final int K_MAX_BIT_DEPTH = 14;
    // libwebp converts 8-bit RGB to 8-bit YUV only (PreprocessARGB)
    private static final int RGB_BIT_DEPTH = 8;
    // Largest array the JVM can allocate: the Java equivalent of the C allocation failing
    private static final long MAX_ARRAY_SIZE = Integer.MAX_VALUE - 8;

    private SharpYuv() {
        // static kernels only
    }

    /**
     * The locals of DoSharpArgbToYuv that describe its single allocation: {@code mem} and the offsets of its regions,
     * in 16-bit units. {@code tmp_buffer} is at offset 0.
     */
    private record Buffers(short[] mem, int w, int h, int bestYBase, int targetYBase, int bestRgbY, int bestUvBase, int targetUvBase,
                           int bestRgbUv) {

        int uvW() {
            return w >> 1;
        }

        int twoW() {
            return 2 * w;
        }

        int threeW() {
            return 3 * w;
        }

        int threeUvW() {
            return 3 * uvW();
        }
    }

    /**
     * Returns the precision shift to use based on the input rgb_bit_depth.
     *
     * @libwebp sharpyuv/sharpyuv.c GetPrecisionShift
     */
    static int getPrecisionShift(int rgbBitDepth) {
        // Try to add 2 bits of precision if it fits in kMaxBitDepth. Otherwise remove bits if needed.
        return ((rgbBitDepth + 2) <= K_MAX_BIT_DEPTH) ? 2 : (K_MAX_BIT_DEPTH - rgbBitDepth);
    }

    /**
     * @libwebp sharpyuv/sharpyuv.c clip_bit_depth
     */
    private static int clipBitDepth(int y, int bitDepth) {
        final int max = (1 << bitDepth) - 1;
        return ((y & ~max) == 0) ? y : (y < 0) ? 0 : max;
    }

    /**
     * The BT.709 branch: libwebp always converts with {@code kSharpYuvTransferFunctionBt709}.
     *
     * @libwebp sharpyuv/sharpyuv.c part of UpdateW
     */
    private static void updateW(short[] mem, int src, int dst, int w, int bitDepth) {
        SharpYuvDsp.updateW709(mem, src, mem, dst, w, bitDepth);
    }

    /**
     * The BT.709 branch: libwebp always converts with {@code kSharpYuvTransferFunctionBt709}.
     *
     * @libwebp sharpyuv/sharpyuv.c part of UpdateChroma
     */
    private static void updateChroma(short[] mem, int src1, int src2, int dst, int uvW, int bitDepth) {
        SharpYuvDsp.updateChroma709(mem, src1, mem, src2, mem, dst, uvW, bitDepth);
    }

    /**
     * @libwebp sharpyuv/sharpyuv.c StoreGray
     */
    private static void storeGray(short[] mem, int rgb, int y, int w) {
        int i = 0;
        do {
            mem[y + i] = (short) SharpYuvDsp.rgbToGray(mem[rgb + 0 * w + i] & 0xffff, mem[rgb + 1 * w + i] & 0xffff, mem[rgb + 2 * w + i] & 0xffff);
        } while (++i < w);
    }

    /**
     * @libwebp sharpyuv/sharpyuv.c Filter2
     */
    private static int filter2(int a, int b, int w0, int bitDepth) {
        final int v0 = (a * 3 + b + 2) >> 2;
        return clipBitDepth(v0 + w0, bitDepth);
    }

    /**
     * The {@code rgb_bit_depth == 8} branch, reading the samples through {@link ArgbBytes}.
     *
     * @libwebp sharpyuv/sharpyuv.c part of ImportOneRow
     */
    private static void importOneRow(int[] rgb, int rPtr, int gPtr, int bPtr, int rgbStep, int picWidth, short[] mem, int dst) {
        // Convert the rgb_step from a number of bytes to a number of uint8_t or uint16_t values depending the bit depth.
        final int step = rgbStep;
        final int w = (picWidth + 1) & ~1;
        final int shift = getPrecisionShift(RGB_BIT_DEPTH);
        int i = 0;
        do {
            final int off = i * step;
            mem[dst + i + 0 * w] = (short) SharpYuvGamma.shift(byteAt(rgb, rPtr + off), shift);
            mem[dst + i + 1 * w] = (short) SharpYuvGamma.shift(byteAt(rgb, gPtr + off), shift);
            mem[dst + i + 2 * w] = (short) SharpYuvGamma.shift(byteAt(rgb, bPtr + off), shift);
        } while (++i < picWidth);

        if ((picWidth & 1) != 0) {  // replicate rightmost pixel
            mem[dst + picWidth + 0 * w] = mem[dst + picWidth + 0 * w - 1];
            mem[dst + picWidth + 1 * w] = mem[dst + picWidth + 1 * w - 1];
            mem[dst + picWidth + 2 * w] = mem[dst + picWidth + 2 * w - 1];
        }
    }

    /**
     * @libwebp sharpyuv/sharpyuv.c InterpolateTwoRows
     */
    private static void interpolateTwoRows(short[] mem, int bestY, int prevUv, int curUv, int nextUv, int w, int out1, int out2, int bitDepth) {
        final int uvW = w >> 1;
        final int len = (w - 1) >> 1;  // length to filter
        int k = 3;
        while (k-- > 0) {  // process each R/G/B segments in turn
            // special boundary case for i==0
            mem[out1] = (short) filter2(mem[curUv], mem[prevUv], mem[bestY] & 0xffff, bitDepth);
            mem[out2] = (short) filter2(mem[curUv], mem[nextUv], mem[bestY + w] & 0xffff, bitDepth);

            SharpYuvDsp.filterRow(mem, curUv, mem, prevUv, len, mem, bestY + 0 + 1, mem, out1 + 1, bitDepth);
            SharpYuvDsp.filterRow(mem, curUv, mem, nextUv, len, mem, bestY + w + 1, mem, out2 + 1, bitDepth);

            // special boundary case for i == w - 1 when w is even
            if ((w & 1) == 0) {
                mem[out1 + w - 1] = (short) filter2(mem[curUv + uvW - 1], mem[prevUv + uvW - 1], mem[bestY + w - 1 + 0] & 0xffff, bitDepth);
                mem[out2 + w - 1] = (short) filter2(mem[curUv + uvW - 1], mem[nextUv + uvW - 1], mem[bestY + w - 1 + w] & 0xffff, bitDepth);
            }
            out1 += w;
            out2 += w;
            prevUv += uvW;
            curUv += uvW;
            nextUv += uvW;
        }
    }

    /**
     * Always succeeds, C's return value is dropped.
     *
     * @libwebp sharpyuv/sharpyuv.c ConvertWRGBToYUV
     */
    private static void convertWrgbToYuv(short[] mem, int bestY, int bestUv, byte[] y, int yStride, byte[] u, int uStride, byte[] v, int vStride,
            int width, int height, SharpYuvConversionMatrix yuvMatrix) {
        final int bestUvBase = bestUv;
        final int w = (width + 1) & ~1;
        final int h = (height + 1) & ~1;
        final int uvW = w >> 1;
        final int uvH = h >> 1;
        final int threeUvW = 3 * uvW;
        final int sfix = getPrecisionShift(RGB_BIT_DEPTH);
        int yPtr = 0;
        int uPtr = 0;
        int vPtr = 0;

        bestUv = bestUvBase;
        int j = 0;
        do {
            SharpYuvDsp.convertRowY(mem, bestY, mem, bestUv, width, uvW, yuvMatrix.rgbToY(), sfix, y, yPtr);
            bestY += w;
            bestUv += ((j & 1) != 0) ? threeUvW : 0;
            if (j + 1 < height) {
                yPtr += yStride;
            }
        } while (++j < height);

        bestUv = bestUvBase;
        j = 0;
        do {
            // Note r, g and b values here are off by W, but a constant offset on all
            // 3 components doesn't change the value of u and v with a YCbCr matrix.
            SharpYuvDsp.convertRowUv(mem, bestUv, uvW, yuvMatrix.rgbToU(), yuvMatrix.rgbToV(), sfix, u, uPtr, v, vPtr);
            bestUv += threeUvW;
            if (j + 1 < uvH) {
                uPtr += uStride;
                vPtr += vStride;
            }
        } while (++j < uvH);
    }

    /**
     * The overflow-checked size computations of C ({@code SafeMulSize}, {@code SafeAddSize}) and its allocation become
     * a {@code long} total checked against the largest array size.
     *
     * @return false if the scratch buffer can't be allocated
     * @libwebp sharpyuv/sharpyuv.c DoSharpArgbToYuv
     */
    private static boolean doSharpArgbToYuv(int[] rgb, int rPtr, int gPtr, int bPtr, int rgbStep, int rgbStride, byte[] y, int yStride, byte[] u,
            int uStride, byte[] v, int vStride, int width, int height, SharpYuvConversionMatrix yuvMatrix) {
        // we expand the right/bottom border if needed
        final int w = (width + 1) & ~1;
        final int h = (height + 1) & ~1;
        final long uvW = w >> 1;
        final long uvH = h >> 1;
        final int yBitDepth = RGB_BIT_DEPTH + getPrecisionShift(RGB_BIT_DEPTH);
        final long twoW = 2L * w;
        final long threeW = 3L * w;
        final long tmpBufferSize = threeW * 2;
        final long bestYBaseSize = (long) w * h;
        final long threeUvW = uvW * 3;
        final long bestUvBaseSize = threeUvW * uvH;
        final long targetYBaseSize = bestYBaseSize;
        final long bestRgbYSize = twoW;
        final long targetUvBaseSize = bestUvBaseSize;
        final long bestRgbUvSize = threeUvW;
        final long totalNmemb = tmpBufferSize + bestYBaseSize + targetYBaseSize + bestRgbYSize + bestUvBaseSize + targetUvBaseSize + bestRgbUvSize;
        final boolean ok = totalNmemb <= MAX_ARRAY_SIZE;
        if (ok) {
            final long diffYThreshold = 3L * w * h;
            final int bestYBase = (int) tmpBufferSize;
            final int targetYBase = (int) (bestYBase + bestYBaseSize);
            final int bestRgbY = (int) (targetYBase + targetYBaseSize);
            final int bestUvBase = (int) (bestRgbY + bestRgbYSize);
            final int targetUvBase = (int) (bestUvBase + bestUvBaseSize);
            final int bestRgbUv = (int) (targetUvBase + targetUvBaseSize);
            final var buffers = new Buffers(new short[(int) totalNmemb], w, h, bestYBase, targetYBase, bestRgbY, bestUvBase, targetUvBase, bestRgbUv);

            importRows(buffers, rgb, rPtr, gPtr, bPtr, rgbStep, rgbStride, width, height, yBitDepth);

            // Iterate and resolve clipping conflicts.
            long prevDiffYSum = -1L;  // ~(uint64_t)0
            boolean done = false;
            for (int iter = 0; iter < K_NUM_ITERATIONS && !done; ++iter) {
                final long diffYSum = iterate(buffers, yBitDepth);
                // test exit condition
                done = Long.compareUnsigned(diffYSum, diffYThreshold) < 0 || (iter > 0 && Long.compareUnsigned(diffYSum, prevDiffYSum) > 0);
                prevDiffYSum = diffYSum;
            }

            // final reconstruction
            convertWrgbToYuv(buffers.mem(), bestYBase, bestUvBase, y, yStride, u, uStride, v, vStride, width, height, yuvMatrix);
        }
        return ok;
    }

    /**
     * Import RGB samples to W/RGB representation.
     *
     * @libwebp sharpyuv/sharpyuv.c part of DoSharpArgbToYuv
     */
    private static void importRows(Buffers buffers, int[] rgb, int rPtr, int gPtr, int bPtr, int rgbStep, int rgbStride, int width, int height,
            int yBitDepth) {
        final short[] mem = buffers.mem();
        final int w = buffers.w();
        final int src1 = 0;
        final int src2 = buffers.threeW();
        int bestY = buffers.bestYBase();
        int targetY = buffers.targetYBase();
        int bestUv = buffers.bestUvBase();
        int targetUv = buffers.targetUvBase();
        for (int j = 0; j < height; j += 2) {
            final boolean isLastRow = (j == height - 1);

            // prepare two rows of input
            importOneRow(rgb, rPtr, gPtr, bPtr, rgbStep, width, mem, src1);
            if (isLastRow) {
                System.arraycopy(mem, src1, mem, src2, buffers.threeW());
            } else {
                importOneRow(rgb, rPtr + rgbStride, gPtr + rgbStride, bPtr + rgbStride, rgbStep, width, mem, src2);
            }
            storeGray(mem, src1, bestY + 0, w);
            storeGray(mem, src2, bestY + w, w);

            updateW(mem, src1, targetY, w, yBitDepth);
            updateW(mem, src2, targetY + w, w, yBitDepth);
            updateChroma(mem, src1, src2, targetUv, buffers.uvW(), yBitDepth);
            System.arraycopy(mem, targetUv, mem, bestUv, buffers.threeUvW());
            bestY += buffers.twoW();
            bestUv += buffers.threeUvW();
            targetY += buffers.twoW();
            targetUv += buffers.threeUvW();
            if (height - j > 2) {
                rPtr += 2 * rgbStride;
                gPtr += 2 * rgbStride;
                bPtr += 2 * rgbStride;
            }
        }
    }

    /**
     * One iteration of the clipping conflict resolution. {@code two_w} and {@code three_uv_w} always fit in an
     * {@code int} here, so the split calls C makes otherwise are left out.
     *
     * @return the sum of the absolute luma differences, {@code diff_y_sum}
     * @libwebp sharpyuv/sharpyuv.c part of DoSharpArgbToYuv
     */
    private static long iterate(Buffers buffers, int yBitDepth) {
        final short[] mem = buffers.mem();
        final int w = buffers.w();
        final int src1 = 0;
        final int src2 = buffers.threeW();
        int curUv = buffers.bestUvBase();
        int prevUv = buffers.bestUvBase();
        long diffYSum = 0;
        int bestY = buffers.bestYBase();
        int bestUv = buffers.bestUvBase();
        int targetY = buffers.targetYBase();
        int targetUv = buffers.targetUvBase();
        int j = 0;
        do {
            final int nextUv = curUv + ((j < buffers.h() - 2) ? buffers.threeUvW() : 0);
            interpolateTwoRows(mem, bestY, prevUv, curUv, nextUv, w, src1, src2, yBitDepth);
            prevUv = curUv;
            curUv = nextUv;

            updateW(mem, src1, buffers.bestRgbY(), w, yBitDepth);
            updateW(mem, src2, buffers.bestRgbY() + w, w, yBitDepth);
            updateChroma(mem, src1, src2, buffers.bestRgbUv(), buffers.uvW(), yBitDepth);

            // update two rows of Y and one row of RGB
            diffYSum += SharpYuvDsp.updateY(mem, targetY, mem, buffers.bestRgbY(), mem, bestY, buffers.twoW(), yBitDepth);
            SharpYuvDsp.updateRgb(mem, targetUv, mem, buffers.bestRgbUv(), mem, bestUv, buffers.threeUvW());

            bestY += buffers.twoW();
            bestUv += buffers.threeUvW();
            targetY += buffers.twoW();
            targetUv += buffers.threeUvW();
            j += 2;
        } while (j < buffers.h());
        return diffYSum;
    }

    /**
     * Converts RGB to YUV420 using a downsampling algorithm that minimizes artefacts caused by chroma subsampling. The
     * pointers of C are byte offsets: {@code rPtr}, {@code gPtr}, {@code bPtr}, {@code rgbStep} and {@code rgbStride}
     * address the {@code uint8_t} view of {@code rgb} (see {@link ArgbBytes}); the output planes start at index 0.
     * The RGB and YUV bit depths are 8, and {@code SharpYuvOptionsInit} picks the BT.709 transfer function.
     *
     * @return false if the scratch buffer can't be allocated
     * @libwebp sharpyuv/sharpyuv.c SharpYuvConvert
     */
    public static boolean convert(int[] rgb, int rPtr, int gPtr, int bPtr, int rgbStep, int rgbStride, byte[] y, int yStride, byte[] u, int uStride,
            byte[] v, int vStride, int width, int height, SharpYuvConversionMatrix yuvMatrix) {
        return convertWithOptions(rgb, rPtr, gPtr, bPtr, rgbStep, rgbStride, y, yStride, u, uStride, v, vStride, width, height, yuvMatrix);
    }

    /**
     * The parameter checks of C always pass for libwebp's call (8-bit depths, BT.709, strides of a valid picture) and
     * are left out.
     *
     * @libwebp sharpyuv/sharpyuv.c part of SharpYuvConvertWithOptions
     */
    private static boolean convertWithOptions(int[] rgb, int rPtr, int gPtr, int bPtr, int rgbStep, int rgbStride, byte[] y, int yStride, byte[] u,
            int uStride, byte[] v, int vStride, int width, int height, SharpYuvConversionMatrix yuvMatrix) {
        final int sfix = getPrecisionShift(RGB_BIT_DEPTH);
        // Add scaling factor to go from rgb_bit_depth to yuv_bit_depth, to the
        // rgb->yuv conversion matrix.
        final var scaledMatrix = yuvMatrix.copy();  // rgb_bit_depth == yuv_bit_depth
        // Also incorporate precision change scaling.
        scaledMatrix.rgbToY()[3] = SharpYuvGamma.shift(yuvMatrix.rgbToY()[3], sfix);
        scaledMatrix.rgbToU()[3] = SharpYuvGamma.shift(yuvMatrix.rgbToU()[3], sfix);
        scaledMatrix.rgbToV()[3] = SharpYuvGamma.shift(yuvMatrix.rgbToV()[3], sfix);

        return doSharpArgbToYuv(rgb, rPtr, gPtr, bPtr, rgbStep, rgbStride, y, yStride, u, uStride, v, vStride, width, height, scaledMatrix);
    }
}
