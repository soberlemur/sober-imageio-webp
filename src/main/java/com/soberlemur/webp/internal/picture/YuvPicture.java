/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011, 2014 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/webp/encode.h, src/enc/picture_enc.c, src/enc/picture_csp_enc.c,
 * src/enc/picture_tools_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.picture;

import java.util.Arrays;

/**
 * A picture in YUV(A) 4:2:0 form, the {@code use_argb == 0} case of {@code WebPPicture}. The planes are modified in
 * place by the transparent-area cleanup.
 *
 * @param width    the width, at least 1
 * @param height   the height, at least 1
 * @param y        the luma plane
 * @param yStride  the luma stride
 * @param u        the U plane, ((width + 1) / 2) x ((height + 1) / 2)
 * @param v        the V plane
 * @param uvStride the chroma stride
 * @param a        the alpha plane, or null for the WEBP_YUV420 colorspace (no alpha)
 * @param aStride  the alpha stride, 0 without alpha
 * @libwebp src/webp/encode.h part of WebPPicture
 */
public record YuvPicture(int width, int height, byte[] y, int yStride, byte[] u, byte[] v, int uvStride, byte[] a, int aStride) {

    // Largest array the JVM can allocate: the Java equivalent of WebPSafeMalloc failing
    private static final long MAX_ARRAY_SIZE = Integer.MAX_VALUE - 8;
    // Block size of the transparent-area cleanup
    private static final int SIZE = 8;
    private static final int SIZE2 = SIZE / 2;

    /**
     * Allocates the planes with the strides of libwebp: the width for luma and alpha, half the width, rounded up, for
     * chroma.
     *
     * @param hasAlpha true for the WEBP_YUV420A colorspace
     * @throws OutOfMemoryError if a plane is larger than the largest Java array (VP8_ENC_ERROR_OUT_OF_MEMORY)
     * @libwebp src/enc/picture_enc.c WebPPictureAllocYUVA
     */
    public static YuvPicture allocate(int width, int height, boolean hasAlpha) {
        final int yStride = width;
        final int uvWidth = (width + 1) >> 1;
        final int uvHeight = (height + 1) >> 1;
        final int uvStride = uvWidth;
        final int aWidth = hasAlpha ? width : 0;
        final int aStride = aWidth;
        final int ySize = planeSize(yStride, height);
        final int uvSize = planeSize(uvStride, uvHeight);
        final byte[] a = hasAlpha ? new byte[planeSize(aStride, height)] : null;
        return new YuvPicture(width, height, new byte[ySize], yStride, new byte[uvSize], new byte[uvSize], uvStride, a, aStride);
    }

    private static int planeSize(int stride, int rows) {
        final long size = (long) stride * rows;
        if (size > MAX_ARRAY_SIZE) {
            throw new OutOfMemoryError("Cannot allocate a YUV plane of " + size + " bytes");
        }
        return (int) size;
    }

    /**
     * Checking for the presence of non-opaque alpha.
     *
     * @return true if the picture has an alpha plane with a value other than 0xff
     * @libwebp src/enc/picture_csp_enc.c part of WebPPictureHasTransparency
     */
    public boolean hasTransparency() {
        boolean nonOpaque = false;
        if (a != null) {
            for (int j = 0; j < height && !nonOpaque; ++j) {
                nonOpaque = AlphaProcessing.hasAlpha8b(a, j * aStride, width);
            }
        }
        return nonOpaque;
    }

    /**
     * Clean up fully transparent area to help compressibility: flattens the 8x8 blocks whose alpha is all 0 and
     * smoothens the luma of the transparent pixels of the other blocks. Does nothing without an alpha plane. The
     * {@code use_argb} branch of C is not needed: {@code WebPEncode} always cleans up a YUV(A) picture.
     *
     * @libwebp src/enc/picture_tools_enc.c part of WebPCleanupTransparentArea
     */
    public void cleanupTransparentArea() {
        if (a != null) {
            int aPtr = 0;
            int yPtr = 0;
            int uPtr = 0;
            int vPtr = 0;
            int y;
            // note: we ignore the left-overs on right/bottom, except for SmoothenBlock().
            for (y = 0; y + SIZE <= height; y += SIZE) {
                cleanupBlockRow(aPtr, yPtr, uPtr, vPtr);
                aPtr += SIZE * aStride;
                yPtr += SIZE * yStride;
                uPtr += SIZE2 * uvStride;
                vPtr += SIZE2 * uvStride;
            }
            if (y < height) {
                final int subHeight = height - y;
                int x;
                for (x = 0; x + SIZE <= width; x += SIZE) {
                    smoothenBlock(a, aPtr + x, aStride, y(), yPtr + x, yStride, SIZE, subHeight);
                }
                if (x < width) {
                    smoothenBlock(a, aPtr + x, aStride, y(), yPtr + x, yStride, width - x, subHeight);
                }
            }
        }
    }

    /**
     * One row of 8x8 blocks. C keeps {@code values} across rows, but each row resets them before use.
     *
     * @libwebp src/enc/picture_tools_enc.c part of WebPCleanupTransparentArea
     */
    private void cleanupBlockRow(int aPtr, int yPtr, int uPtr, int vPtr) {
        final int[] values = new int[3];
        boolean needReset = true;
        int x;
        for (x = 0; x + SIZE <= width; x += SIZE) {
            if (smoothenBlock(a, aPtr + x, aStride, y, yPtr + x, yStride, SIZE, SIZE)) {
                if (needReset) {
                    values[0] = y[yPtr + x] & 0xff;
                    values[1] = u[uPtr + (x >> 1)] & 0xff;
                    values[2] = v[vPtr + (x >> 1)] & 0xff;
                    needReset = false;
                }
                flatten(y, yPtr + x, values[0], yStride, SIZE);
                flatten(u, uPtr + (x >> 1), values[1], uvStride, SIZE2);
                flatten(v, vPtr + (x >> 1), values[2], uvStride, SIZE2);
            } else {
                needReset = true;
            }
        }
        if (x < width) {
            smoothenBlock(a, aPtr + x, aStride, y, yPtr + x, yStride, width - x, SIZE);
        }
    }

    /**
     * @libwebp src/enc/picture_tools_enc.c Flatten
     */
    private static void flatten(byte[] ptr, int off, int v, int stride, int size) {
        for (int y = 0; y < size; ++y) {
            Arrays.fill(ptr, off, off + size, (byte) v);
            off += stride;
        }
    }

    /**
     * Smoothen the luma components of transparent pixels. Return true if the whole block is transparent.
     *
     * @libwebp src/enc/picture_tools_enc.c SmoothenBlock
     */
    private static boolean smoothenBlock(byte[] alpha, int aPtr, int aStride, byte[] luma, int yPtr, int yStride, int width, int height) {
        int sum = 0;
        int count = 0;
        int alphaPtr = aPtr;
        int lumaPtr = yPtr;
        for (int y = 0; y < height; ++y) {
            for (int x = 0; x < width; ++x) {
                if (alpha[alphaPtr + x] != 0) {
                    ++count;
                    sum += luma[lumaPtr + x] & 0xff;
                }
            }
            alphaPtr += aStride;
            lumaPtr += yStride;
        }
        if (count > 0 && count < width * height) {
            final byte avgU8 = (byte) (sum / count);
            alphaPtr = aPtr;
            lumaPtr = yPtr;
            for (int y = 0; y < height; ++y) {
                for (int x = 0; x < width; ++x) {
                    if (alpha[alphaPtr + x] == 0) {
                        luma[lumaPtr + x] = avgU8;
                    }
                }
                alphaPtr += aStride;
                lumaPtr += yStride;
            }
        }
        return count == 0;
    }
}
