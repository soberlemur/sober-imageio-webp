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
 * Ported from libwebp src/enc/vp8i_enc.h. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy.dsp;

/**
 * A quantization matrix. The C {@code uint16_t} and {@code uint32_t} arrays are {@code int[16]}; every value fits in
 * 31 bits. The accessors return the arrays themselves, element writes go through them.
 *
 * @libwebp src/enc/vp8i_enc.h VP8Matrix
 */
public final class Vp8Matrix {

    private final int[] q = new int[16];  // quantizer steps
    private final int[] iq = new int[16];  // reciprocals, fixed point.
    private final int[] bias = new int[16];  // rounding bias
    private final int[] zthresh = new int[16];  // value below which a coefficient is zeroed
    private final int[] sharpen = new int[16];  // frequency boosters for slight sharpening

    /**
     * Copies every array of {@code other}, as the struct copy {@code *this = *other}.
     */
    public void copyFrom(Vp8Matrix other) {
        System.arraycopy(other.q, 0, q, 0, 16);
        System.arraycopy(other.iq, 0, iq, 0, 16);
        System.arraycopy(other.bias, 0, bias, 0, 16);
        System.arraycopy(other.zthresh, 0, zthresh, 0, 16);
        System.arraycopy(other.sharpen, 0, sharpen, 0, 16);
    }

    public int[] q() {
        return q;
    }

    public int[] iq() {
        return iq;
    }

    public int[] bias() {
        return bias;
    }

    public int[] zthresh() {
        return zthresh;
    }

    public int[] sharpen() {
        return sharpen;
    }
}
