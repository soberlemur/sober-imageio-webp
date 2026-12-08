/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011, 2015 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/vp8i_enc.h, src/dec/common_dec.h. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.BPS;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.QFIX;

/**
 * Constants of the VP8 encoder: prediction modes, probability table sizes, rate-distortion levels and the layout of
 * the iterator's sample and prediction caches.
 */
public final class Vp8Constants {

    // intra prediction modes
    public static final int B_DC_PRED = 0;  // 4x4 modes
    public static final int B_TM_PRED = 1;
    public static final int B_VE_PRED = 2;
    public static final int B_HE_PRED = 3;
    public static final int B_RD_PRED = 4;
    public static final int B_VR_PRED = 5;
    public static final int B_LD_PRED = 6;
    public static final int B_VL_PRED = 7;
    public static final int B_HD_PRED = 8;
    public static final int B_HU_PRED = 9;
    public static final int NUM_BMODES = B_HU_PRED + 1 - B_DC_PRED;  // = 10
    // Luma16 or UV modes
    public static final int DC_PRED = B_DC_PRED;
    public static final int V_PRED = B_VE_PRED;
    public static final int H_PRED = B_HE_PRED;
    public static final int TM_PRED = B_TM_PRED;
    public static final int NUM_PRED_MODES = 4;

    public static final int NUM_MB_SEGMENTS = 4;
    public static final int MAX_NUM_PARTITIONS = 8;
    // Probabilities
    public static final int NUM_TYPES = 4;  // 0: i16-AC,  1: i16-DC,  2:chroma-AC,  3:i4-AC
    public static final int NUM_BANDS = 8;
    public static final int NUM_CTX = 3;
    public static final int NUM_PROBAS = 11;

    public static final int MAX_LF_LEVELS = 64;  // Maximum loop filter level
    public static final int MAX_VARIABLE_LEVEL = 67;  // last (inclusive) level with variable cost

    // Rate-distortion optimization levels
    public static final int RD_OPT_NONE = 0;  // no rd-opt
    public static final int RD_OPT_BASIC = 1;  // basic scoring (no trellis)
    public static final int RD_OPT_TRELLIS = 2;  // perform trellis-quant on the final decision only
    public static final int RD_OPT_TRELLIS_ALL = 3;  // trellis-quant for every scoring (much slower)

    // YUV-cache parameters. Cache is 32-bytes wide (= one cacheline).
    // The original or reconstructed samples can be accessed using VP8Scan[].
    // The predicted blocks can be accessed using offsets to 'yuv_p' and
    // the arrays VP8*ModeOffsets[].
    // * YUV Samples area ('yuv_in'/'yuv_out'/'yuv_out2')
    //   (see VP8Scan[] for accessing the blocks, along with
    //   Y_OFF_ENC/U_OFF_ENC/V_OFF_ENC):
    //             +----+----+
    //  Y_OFF_ENC  |YYYY|UUVV|
    //  U_OFF_ENC  |YYYY|UUVV|
    //  V_OFF_ENC  |YYYY|....| <- 25% wasted U/V area
    //             |YYYY|....|
    //             +----+----+
    // * Prediction area ('yuv_p', size = PRED_SIZE_ENC)
    //   Intra16 predictions (16x16 block each, two per row):
    //         |I16DC16|I16TM16|
    //         |I16VE16|I16HE16|
    //   Chroma U/V predictions (16x8 block each, two per row):
    //         |C8DC8|C8TM8|
    //         |C8VE8|C8HE8|
    //   Intra 4x4 predictions (4x4 block each)
    //         |I4DC4 I4TM4 I4VE4 I4HE4|I4RD4 I4VR4 I4LD4 I4VL4|
    //         |I4HD4 I4HU4 I4TMP .....|.......................| <- ~31% wasted
    public static final int YUV_SIZE_ENC = BPS * 16;
    public static final int PRED_SIZE_ENC = 32 * BPS + 16 * BPS + 8 * BPS;  // I16+Chroma+I4 preds
    public static final int Y_OFF_ENC = 0;
    public static final int U_OFF_ENC = 16;
    public static final int V_OFF_ENC = 16 + 8;

    // The offsets of the prediction blocks (I16DC16 to I4TMP), MAX_LEVEL and QFIX are in DspConstants.

    // Note that MAX_COST is not the maximum allowed by sizeof(score_t),
    // in order to allow overflowing computations.
    public static final long MAX_COST = 0x7fffffffffffffL;

    // quality below which error-diffusion is enabled
    public static final int ERROR_DIFFUSION_QUALITY = 98;

    private Vp8Constants() {
        // constants only
    }

    /**
     * @libwebp src/enc/vp8i_enc.h BIAS
     */
    public static int bias(int b) {
        return b << (QFIX - 8);
    }
}
