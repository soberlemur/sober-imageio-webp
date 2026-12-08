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
 * Ported from libwebp src/dsp/dsp.h. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy.dsp;

/**
 * The summary of a DCT-coefficient histogram. We only need to store max_value and last_non_zero, not the distribution.
 *
 * @libwebp src/dsp/dsp.h VP8Histogram
 */
public final class Vp8Histogram {

    private int maxValue;
    private int lastNonZero;

    public int maxValue() {
        return maxValue;
    }

    public void maxValue(int maxValue) {
        this.maxValue = maxValue;
    }

    public int lastNonZero() {
        return lastNonZero;
    }

    public void lastNonZero(int lastNonZero) {
        this.lastNonZero = lastNonZero;
    }
}
