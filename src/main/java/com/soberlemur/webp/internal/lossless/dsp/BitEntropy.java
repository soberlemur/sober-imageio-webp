/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2012, 2015 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/lossless.h, src/dsp/lossless_enc.c. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossless.dsp;

/**
 * Small struct to hold bit entropy results.
 *
 * @libwebp src/dsp/lossless.h VP8LBitEntropy
 */
public final class BitEntropy {

    /** {@code nonzero_code} of a population that has more than one non-zero symbol. */
    public static final int NON_TRIVIAL_SYM = 0xffff;

    private long entropy;  // entropy (uint64)
    private int sum;  // sum of the population (uint32)
    private int nonzeros;  // number of non-zero elements in the population
    private int maxVal;  // maximum value in the population (uint32)
    private int nonzeroCode;  // index of the last non-zero in the population (uint32)

    /**
     * @libwebp src/dsp/lossless_enc.c VP8LBitEntropyInit
     */
    public void init() {
        entropy = 0;
        sum = 0;
        nonzeros = 0;
        maxVal = 0;
        nonzeroCode = NON_TRIVIAL_SYM;
    }

    public long entropy() {
        return entropy;
    }

    public void entropy(long entropy) {
        this.entropy = entropy;
    }

    public int sum() {
        return sum;
    }

    public void sum(int sum) {
        this.sum = sum;
    }

    public int nonzeros() {
        return nonzeros;
    }

    public void nonzeros(int nonzeros) {
        this.nonzeros = nonzeros;
    }

    public int maxVal() {
        return maxVal;
    }

    public void maxVal(int maxVal) {
        this.maxVal = maxVal;
    }

    public int nonzeroCode() {
        return nonzeroCode;
    }

    public void nonzeroCode(int nonzeroCode) {
        this.nonzeroCode = nonzeroCode;
    }
}
