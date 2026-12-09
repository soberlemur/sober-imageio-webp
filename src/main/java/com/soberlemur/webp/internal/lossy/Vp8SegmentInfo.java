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
package com.soberlemur.webp.internal.lossy;

import com.soberlemur.webp.internal.lossy.dsp.Vp8Matrix;

/**
 * Segment features: quantization matrices, susceptibilities, filter strength and the lambdas of the rate-distortion
 * scores.
 *
 * @libwebp src/enc/vp8i_enc.h VP8SegmentInfo
 */
final class Vp8SegmentInfo {

    private final Vp8Matrix y1 = new Vp8Matrix();  // quantization matrices
    private final Vp8Matrix y2 = new Vp8Matrix();
    private final Vp8Matrix uv = new Vp8Matrix();
    // quant-susceptibility, range [-127,127]. Zero is neutral. Lower values indicate a lower risk of blurriness.
    private int alpha;
    private int beta;  // filter-susceptibility, range [0,255].
    private int quant;  // final segment quantizer.
    private int fstrength;  // final in-loop filtering strength
    private int maxEdge;  // max edge delta (for filtering strength)
    private int minDisto;  // minimum distortion required to trigger filtering record
    // reactivities
    private int lambdaI16;
    private int lambdaI4;
    private int lambdaUv;
    private int lambdaMode;
    private int tlambda;
    private int lambdaTrellisI16;
    private int lambdaTrellisI4;
    private int lambdaTrellisUv;
    // lambda values for distortion-based evaluation
    private long i4Penalty;  // penalty for using Intra4

    /**
     * Copies every field of {@code other}, as the struct copy {@code *this = *other}.
     */
    void copyFrom(Vp8SegmentInfo other) {
        y1.copyFrom(other.y1);
        y2.copyFrom(other.y2);
        uv.copyFrom(other.uv);
        alpha = other.alpha;
        beta = other.beta;
        quant = other.quant;
        fstrength = other.fstrength;
        maxEdge = other.maxEdge;
        minDisto = other.minDisto;
        lambdaI16 = other.lambdaI16;
        lambdaI4 = other.lambdaI4;
        lambdaUv = other.lambdaUv;
        lambdaMode = other.lambdaMode;
        tlambda = other.tlambda;
        lambdaTrellisI16 = other.lambdaTrellisI16;
        lambdaTrellisI4 = other.lambdaTrellisI4;
        lambdaTrellisUv = other.lambdaTrellisUv;
        i4Penalty = other.i4Penalty;
    }

    Vp8Matrix y1() {
        return y1;
    }

    Vp8Matrix y2() {
        return y2;
    }

    Vp8Matrix uv() {
        return uv;
    }

    int alpha() {
        return alpha;
    }

    void alpha(int alpha) {
        this.alpha = alpha;
    }

    int beta() {
        return beta;
    }

    void beta(int beta) {
        this.beta = beta;
    }

    int quant() {
        return quant;
    }

    void quant(int quant) {
        this.quant = quant;
    }

    int fstrength() {
        return fstrength;
    }

    void fstrength(int fstrength) {
        this.fstrength = fstrength;
    }

    int maxEdge() {
        return maxEdge;
    }

    void maxEdge(int maxEdge) {
        this.maxEdge = maxEdge;
    }

    int minDisto() {
        return minDisto;
    }

    void minDisto(int minDisto) {
        this.minDisto = minDisto;
    }

    int lambdaI16() {
        return lambdaI16;
    }

    void lambdaI16(int lambdaI16) {
        this.lambdaI16 = lambdaI16;
    }

    int lambdaI4() {
        return lambdaI4;
    }

    void lambdaI4(int lambdaI4) {
        this.lambdaI4 = lambdaI4;
    }

    int lambdaUv() {
        return lambdaUv;
    }

    void lambdaUv(int lambdaUv) {
        this.lambdaUv = lambdaUv;
    }

    int lambdaMode() {
        return lambdaMode;
    }

    void lambdaMode(int lambdaMode) {
        this.lambdaMode = lambdaMode;
    }

    int tlambda() {
        return tlambda;
    }

    void tlambda(int tlambda) {
        this.tlambda = tlambda;
    }

    int lambdaTrellisI16() {
        return lambdaTrellisI16;
    }

    void lambdaTrellisI16(int lambdaTrellisI16) {
        this.lambdaTrellisI16 = lambdaTrellisI16;
    }

    int lambdaTrellisI4() {
        return lambdaTrellisI4;
    }

    void lambdaTrellisI4(int lambdaTrellisI4) {
        this.lambdaTrellisI4 = lambdaTrellisI4;
    }

    int lambdaTrellisUv() {
        return lambdaTrellisUv;
    }

    void lambdaTrellisUv(int lambdaTrellisUv) {
        this.lambdaTrellisUv = lambdaTrellisUv;
    }

    long i4Penalty() {
        return i4Penalty;
    }

    void i4Penalty(long i4Penalty) {
        this.i4Penalty = i4Penalty;
    }
}
