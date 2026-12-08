/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy.dsp;

import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.BPS;

/**
 * Block copy between buffers of stride {@link DspConstants#BPS}.
 */
public final class BlockCopy {

    private BlockCopy() {
        // static kernels only
    }

    /**
     * @libwebp src/dsp/enc.c Copy
     */
    private static void copy(byte[] src, int srcOff, byte[] dst, int dstOff, int w, int h) {
        int srcPos = srcOff;
        int dstPos = dstOff;
        for (int y = 0; y < h; ++y) {
            System.arraycopy(src, srcPos, dst, dstPos, w);
            srcPos += BPS;
            dstPos += BPS;
        }
    }

    /**
     * @libwebp src/dsp/enc.c Copy4x4_C
     */
    public static void copy4x4(byte[] src, int srcOff, byte[] dst, int dstOff) {
        copy(src, srcOff, dst, dstOff, 4, 4);
    }

    /**
     * @libwebp src/dsp/enc.c Copy16x8_C
     */
    public static void copy16x8(byte[] src, int srcOff, byte[] dst, int dstOff) {
        copy(src, srcOff, dst, dstOff, 16, 8);
    }
}
