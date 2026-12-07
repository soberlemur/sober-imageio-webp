/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2012 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/lossless.h. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless.dsp;

import java.util.Arrays;

/**
 * Small struct to hold counters of zero and non-zero streaks.
 *
 * @libwebp src/dsp/lossless.h VP8LStreaks
 */
public final class Streaks {

    private final int[] counts = new int[2];  // index: 0=zero streak, 1=non-zero streak
    private final int[] streaks = new int[4];  // [zero/non-zero][streak<3 / streak>=3], as [2 * kind + long]

    void clear() {
        Arrays.fill(counts, 0);
        Arrays.fill(streaks, 0);
    }

    /**
     * @param kind 0 for zero streaks, 1 for non-zero streaks
     */
    public int counts(int kind) {
        return counts[kind];
    }

    /**
     * @param kind       0 for zero streaks, 1 for non-zero streaks
     * @param longStreak 1 for streaks longer than 3, 0 otherwise
     */
    public int streaks(int kind, int longStreak) {
        return streaks[2 * kind + longStreak];
    }

    void add(int kind, int streak) {
        final int longStreak = streak > 3 ? 1 : 0;
        counts[kind] += longStreak;
        streaks[2 * kind + longStreak] += streak;
    }
}
