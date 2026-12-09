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
 * Ported from libwebp src/enc/alpha_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.alpha;

import com.soberlemur.webp.internal.bits.Vp8BitWriter;
import com.soberlemur.webp.internal.encode.EncodeStats;

/**
 * Small struct to hold the result of a filter mode compression attempt. A new instance is in the state of an
 * uninitialized C struct: call {@link #init()} or let {@code EncodeAlphaInternal} fill it.
 *
 * @libwebp src/enc/alpha_enc.c FilterTrial
 */
final class FilterTrial {

    private long score;  // size_t
    private Vp8BitWriter bw;
    private final EncodeStats stats = new EncodeStats();

    /**
     * @param maxBufferSize the size the buffer of the bit writer can't exceed
     */
    FilterTrial(int maxBufferSize) {
        this.bw = new Vp8BitWriter(maxBufferSize);
    }

    /**
     * @libwebp src/enc/alpha_enc.c InitFilterTrial
     */
    void init() {
        score = 0xFFFFFFFFL;  // (size_t)~0U
        bw.init(0);
        stats.clear();
    }

    /**
     * The struct copy {@code *this = *other}: the stats are copied, the bit writer is shared as C shares its buffer.
     */
    void copyFrom(FilterTrial other) {
        score = other.score;
        bw = other.bw;
        stats.copyFrom(other.stats);
    }

    long score() {
        return score;
    }

    void score(long score) {
        this.score = score;
    }

    Vp8BitWriter bw() {
        return bw;
    }

    EncodeStats stats() {
        return stats;
    }
}
