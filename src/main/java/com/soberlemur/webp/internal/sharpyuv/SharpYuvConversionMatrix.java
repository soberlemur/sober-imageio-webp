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
 * Ported from libwebp sharpyuv/sharpyuv.h, sharpyuv/sharpyuv_csp.c. In this repository libwebp's COPYING, PATENTS
 * and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause
 * license in LICENSE.
 */
package com.soberlemur.webp.internal.sharpyuv;

/**
 * RGB to YUV conversion matrix, in 16 bit fixed point.
 * <pre>
 * y_ = rgb_to_y[0] * r + rgb_to_y[1] * g + rgb_to_y[2] * b + rgb_to_y[3]
 * u_ = rgb_to_u[0] * r + rgb_to_u[1] * g + rgb_to_u[2] * b + rgb_to_u[3]
 * v_ = rgb_to_v[0] * r + rgb_to_v[1] * g + rgb_to_v[2] * b + rgb_to_v[3]
 * </pre>
 * Then the values are divided by 1&lt;&lt;16 and rounded. The accessors return the arrays themselves.
 *
 * @param rgbToY the 4 luma coefficients
 * @param rgbToU the 4 U coefficients
 * @param rgbToV the 4 V coefficients
 * @libwebp sharpyuv/sharpyuv.h SharpYuvConversionMatrix
 */
public record SharpYuvConversionMatrix(int[] rgbToY, int[] rgbToU, int[] rgbToV) {

    /**
     * Matrices are in YUV_FIX fixed point precision. WebP's matrix, similar but not identical to kRec601LimitedMatrix.
     * Derived using the following formulas:
     * <pre>
     * Y = 0.2569 * R + 0.5044 * G + 0.0979 * B + 16
     * U = -0.1483 * R - 0.2911 * G + 0.4394 * B + 128
     * V = 0.4394 * R - 0.3679 * G - 0.0715 * B + 128
     * </pre>
     *
     * @libwebp sharpyuv/sharpyuv_csp.c kWebpMatrix
     */
    private static final int[][] K_WEBP_MATRIX = { //
            { 16839, 33059, 6420, 16 << 16 }, //
            { -9719, -19081, 28800, 128 << 16 }, //
            { 28800, -24116, -4684, 128 << 16 } };

    /**
     * Returns a copy of the matrix for {@code kSharpYuvMatrixWebp}, the only predefined colorspace libwebp uses, so the
     * static table is never handed out.
     *
     * @libwebp sharpyuv/sharpyuv_csp.c part of SharpYuvGetConversionMatrix
     */
    public static SharpYuvConversionMatrix webp() {
        return new SharpYuvConversionMatrix(K_WEBP_MATRIX[0].clone(), K_WEBP_MATRIX[1].clone(), K_WEBP_MATRIX[2].clone());
    }

    /**
     * @return a deep copy, the {@code memcpy(&scaled_matrix, yuv_matrix, sizeof(scaled_matrix))} of C
     */
    SharpYuvConversionMatrix copy() {
        return new SharpYuvConversionMatrix(rgbToY.clone(), rgbToU.clone(), rgbToV.clone());
    }
}
