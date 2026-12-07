/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011, 2014 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/webp/encode.h, src/enc/picture_csp_enc.c, src/enc/picture_tools_enc.c. In this repository
 * libwebp's COPYING, PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed
 * under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.picture;

import static java.util.Objects.requireNonNull;

/**
 * A picture in ARGB form, the {@code use_argb == 1} case of {@code WebPPicture}. Pixels are 0xAARRGGBB ints; the
 * array is modified in place by {@link #replaceTransparentPixels(int)}.
 *
 * @param width      the width, in [1, INT_MAX / 4]
 * @param height     the height, in [1, INT_MAX / 4]
 * @param argb       the pixels
 * @param argbStride the distance between rows, in pixels
 * @libwebp src/webp/encode.h WebPPicture
 */
public record ArgbPicture(int width, int height, int[] argb, int argbStride) {

    /**
     * @libwebp src/enc/picture_enc.c WebPValidatePicture
     */
    public ArgbPicture {
        requireNonNull(argb, "argb");
        if (width <= 0 || width > Integer.MAX_VALUE / 4 || height <= 0 || height > Integer.MAX_VALUE / 4) {
            throw new IllegalArgumentException("Invalid picture dimensions " + width + "x" + height);
        }
        if (argbStride < width || (long) argbStride * (height - 1) + width > argb.length) {
            throw new IllegalArgumentException("The pixel array does not hold " + width + "x" + height + " pixels with stride " + argbStride);
        }
    }

    /**
     * Checking for the presence of non-opaque alpha.
     *
     * @return true if the picture has an alpha other than 0xff
     * @libwebp src/enc/picture_csp_enc.c WebPPictureHasTransparency
     * @libwebp src/enc/picture_csp_enc.c CheckNonOpaque
     */
    public boolean hasTransparency() {
        boolean nonOpaque = false;
        for (int y = 0; y < height && !nonOpaque; ++y) {
            nonOpaque = AlphaProcessing.hasAlpha32b(argb, y * argbStride, width);
        }
        return nonOpaque;
    }

    /**
     * Replace transparent pixels (alpha == 0) with 'color', forcing its alpha to 0.
     *
     * @libwebp src/enc/picture_tools_enc.c WebPReplaceTransparentPixels
     */
    public void replaceTransparentPixels(int color) {
        final int transparent = color & 0xffffff;  // force alpha=0
        for (int y = 0; y < height; ++y) {
            AlphaProcessing.alphaReplace(argb, y * argbStride, width, transparent);
        }
    }
}
