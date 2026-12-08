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
 * Ported from libwebp src/dsp/dsp.h, src/enc/vp8i_enc.h. In this repository libwebp's COPYING, PATENTS and AUTHORS
 * files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy.dsp;

/**
 * Constants of the lossy DSP kernels: the common block stride, the histogram size, the SSIM kernel and the layout of the
 * prediction buffer the intra predictors write into.
 */
public final class DspConstants {

    /** this is the common stride for enc/dec */
    public static final int BPS = 32;
    /** size of histogram used by CollectHistogram. */
    public static final int MAX_COEFF_THRESH = 31;
    /** total size of the kernel: 2 * VP8_SSIM_KERNEL + 1 */
    public static final int VP8_SSIM_KERNEL = 3;

    /** max level (note: max codable is 2047 + 67) */
    public static final int MAX_LEVEL = 2047;
    /** fixed-point precision of the quantizer reciprocals */
    public static final int QFIX = 17;

    // Layout of prediction blocks
    // intra 16x16
    public static final int I16DC16 = 0 * 16 * BPS;
    public static final int I16TM16 = I16DC16 + 16;
    public static final int I16VE16 = 1 * 16 * BPS;
    public static final int I16HE16 = I16VE16 + 16;
    // chroma 8x8, two U/V blocks side by side (hence: 16x8 each)
    public static final int C8DC8 = 2 * 16 * BPS;
    public static final int C8TM8 = C8DC8 + 1 * 16;
    public static final int C8VE8 = 2 * 16 * BPS + 8 * BPS;
    public static final int C8HE8 = C8VE8 + 1 * 16;
    // intra 4x4
    public static final int I4DC4 = 3 * 16 * BPS + 0;
    public static final int I4TM4 = I4DC4 + 4;
    public static final int I4VE4 = I4DC4 + 8;
    public static final int I4HE4 = I4DC4 + 12;
    public static final int I4RD4 = I4DC4 + 16;
    public static final int I4VR4 = I4DC4 + 20;
    public static final int I4LD4 = I4DC4 + 24;
    public static final int I4VL4 = I4DC4 + 28;
    public static final int I4HD4 = 3 * 16 * BPS + 4 * BPS;
    public static final int I4HU4 = I4HD4 + 4;
    public static final int I4TMP = I4HD4 + 8;

    private DspConstants() {
        // constants only
    }
}
