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
 * Ported from libwebp src/enc/vp8i_enc.h, src/enc/quant_enc.c. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import static com.soberlemur.webp.internal.lossy.Vp8Constants.MAX_COST;

/**
 * Handy transient struct to accumulate score and info during RD-optimization and mode evaluation. The level arrays are
 * flattened: block {@code n} of {@code y_ac_levels} and {@code uv_levels} starts at {@code 16 * n}; {@code derr[ch][i]}
 * is at {@code 3 * ch + i}.
 *
 * @libwebp src/enc/vp8i_enc.h VP8ModeScore
 */
final class Vp8ModeScore {

    static final int RD_DISTO_MULT = 256;  // distortion multiplier (equivalent of lambda)

    private long d;  // Distortion
    private long sd;  // spectral distortion
    private long h;  // header bits
    private long r;  // rate
    private long score;
    private final short[] yDcLevels = new short[16];  // Quantized levels for luma-DC, luma-AC, chroma.
    private final short[] yAcLevels = new short[16 * 16];
    private final short[] uvLevels = new short[(4 + 4) * 16];
    private int modeI16;  // mode number for intra16 prediction
    private final int[] modesI4 = new int[16];  // mode numbers for intra4 predictions
    private int modeUv;  // mode number of chroma prediction
    private int nz;  // non-zero blocks
    private final byte[] derr = new byte[2 * 3];  // DC diffusion errors for U/V for blocks #1/2/3

    /**
     * Init the common fields in score.
     *
     * @libwebp src/enc/quant_enc.c InitScore
     */
    void initScore() {
        d = 0;
        sd = 0;
        r = 0;
        h = 0;
        nz = 0;
        score = MAX_COST;
    }

    /**
     * Copy the common fields of {@code src}.
     *
     * @libwebp src/enc/quant_enc.c CopyScore
     */
    void copyScore(Vp8ModeScore src) {
        d = src.d;
        sd = src.sd;
        r = src.r;
        h = src.h;
        nz = src.nz;  // note that nz is not accumulated, but just copied.
        score = src.score;
    }

    /**
     * Add the common fields of {@code src}.
     *
     * @libwebp src/enc/quant_enc.c AddScore
     */
    void addScore(Vp8ModeScore src) {
        d += src.d;
        sd += src.sd;
        r += src.r;
        h += src.h;
        nz |= src.nz;  // here, new nz bits are accumulated.
        score += src.score;
    }

    /**
     * @libwebp src/enc/quant_enc.c SetRDScore
     */
    void setRdScore(int lambda) {
        score = (r + h) * lambda + RD_DISTO_MULT * (d + sd);
    }

    /**
     * Copies every field of {@code other}, as {@code memcpy(this, other, sizeof(*this))}.
     */
    void copyFrom(Vp8ModeScore other) {
        copyScore(other);
        System.arraycopy(other.yDcLevels, 0, yDcLevels, 0, yDcLevels.length);
        System.arraycopy(other.yAcLevels, 0, yAcLevels, 0, yAcLevels.length);
        System.arraycopy(other.uvLevels, 0, uvLevels, 0, uvLevels.length);
        modeI16 = other.modeI16;
        System.arraycopy(other.modesI4, 0, modesI4, 0, modesI4.length);
        modeUv = other.modeUv;
        System.arraycopy(other.derr, 0, derr, 0, derr.length);
    }

    long d() {
        return d;
    }

    void d(long d) {
        this.d = d;
    }

    long sd() {
        return sd;
    }

    void sd(long sd) {
        this.sd = sd;
    }

    long h() {
        return h;
    }

    void h(long h) {
        this.h = h;
    }

    long r() {
        return r;
    }

    void r(long r) {
        this.r = r;
    }

    long score() {
        return score;
    }

    void score(long score) {
        this.score = score;
    }

    short[] yDcLevels() {
        return yDcLevels;
    }

    short[] yAcLevels() {
        return yAcLevels;
    }

    short[] uvLevels() {
        return uvLevels;
    }

    int modeI16() {
        return modeI16;
    }

    void modeI16(int modeI16) {
        this.modeI16 = modeI16;
    }

    int[] modesI4() {
        return modesI4;
    }

    int modeUv() {
        return modeUv;
    }

    void modeUv(int modeUv) {
        this.modeUv = modeUv;
    }

    int nz() {
        return nz;
    }

    void nz(int nz) {
        this.nz = nz;
    }

    byte[] derr() {
        return derr;
    }
}
