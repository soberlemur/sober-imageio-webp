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
 * Ported from libwebp src/enc/backward_references_enc.c, src/enc/backward_references_enc.h. In this repository
 * libwebp's COPYING, PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed
 * under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import java.util.Arrays;

/**
 * The sequence of backward references. libwebp stores them in a chain of fixed-size blocks with a free list; here they
 * are one growable {@code long[]} of packed {@link PixOrCopy} (docs/DESIGN.md §3.3). Blocks only change memory use, no
 * algorithm reads across them, so the order and content are the same. The {@code VP8LRefsCursor} iteration becomes an
 * index loop over {@link #size()} and {@link #get(int)}.
 *
 * @libwebp src/enc/backward_references_enc.h VP8LBackwardRefs
 */
public final class BackwardRefs {

    private static final int MIN_BLOCK_SIZE = 256;  // minimum block size for backward references

    private long[] refs;
    private int size;

    /**
     * @param blockSize the common block size (typically, width * height / MAX_REFS_BLOCK_PER_IMAGE), here the initial
     *                  capacity
     * @libwebp src/enc/backward_references_enc.c VP8LBackwardRefsInit
     */
    public BackwardRefs(int blockSize) {
        this.refs = new long[Math.max(blockSize, MIN_BLOCK_SIZE)];
    }

    /**
     * @libwebp src/enc/backward_references_enc.c VP8LClearBackwardRefs
     */
    public void clear() {
        size = 0;
    }

    /**
     * @libwebp src/enc/backward_references_enc.c VP8LBackwardRefsCursorAdd
     */
    public void add(long v) {
        if (size == refs.length) {
            refs = Arrays.copyOf(refs, refs.length * 2);
        }
        refs[size++] = v;
    }

    /**
     * Copies the references of {@code from} into this.
     *
     * @libwebp src/enc/backward_references_enc.c BackwardRefsClone
     */
    public void cloneFrom(BackwardRefs from) {
        if (refs.length < from.size) {
            refs = new long[from.refs.length];
        }
        System.arraycopy(from.refs, 0, refs, 0, from.size);
        size = from.size;
    }

    /**
     * Swaps the content of two VP8LBackwardRefs.
     *
     * @libwebp src/enc/backward_references_enc.c BackwardRefsSwap
     */
    public void swap(BackwardRefs other) {
        final long[] tmpRefs = refs;
        final int tmpSize = size;
        refs = other.refs;
        size = other.size;
        other.refs = tmpRefs;
        other.size = tmpSize;
    }

    public int size() {
        return size;
    }

    public long get(int index) {
        return refs[index];
    }

    void set(int index, long v) {
        refs[index] = v;
    }
}
