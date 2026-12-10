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
 * Ported from libwebp src/enc/histogram_enc.c, src/enc/histogram_enc.h. In this repository libwebp's COPYING,
 * PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the
 * BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

/**
 * Collection of histograms with fixed capacity, allocated as one big memory chunk. {@code slots} are the histograms in
 * memory order; {@code histograms} is the array of pointers that the clustering reorders, which
 * {@link #clear()} resets to memory order like {@code HistogramSetResetPointers}.
 *
 * @libwebp src/enc/histogram_enc.h VP8LHistogramSet
 */
final class HistogramSet {

    private final Histogram[] slots;
    private final Histogram[] histograms;
    private int size;  // number of slots currently in use
    private final int maxSize;  // maximum capacity

    /**
     * Allocate an array of pointer to histograms, allocated and initialized using 'cache_bits'.
     *
     * @libwebp src/enc/histogram_enc.c VP8LAllocateHistogramSet
     */
    public HistogramSet(int size, int cacheBits) {
        this.slots = new Histogram[size];
        for (int i = 0; i < size; ++i) {
            slots[i] = new Histogram(cacheBits);
        }
        this.histograms = slots.clone();
        this.maxSize = size;
        this.size = size;
    }

    /**
     * Set the histograms in set to 0.
     *
     * @libwebp src/enc/histogram_enc.c VP8LHistogramSetClear
     */
    public void clear() {
        final int cacheBits = histograms[0].paletteCodeBits();
        for (int i = 0; i < maxSize; ++i) {
            histograms[i] = slots[i];
            slots[i].zeroAll(Histogram.numCodes(cacheBits));
            slots[i].paletteCodeBits(cacheBits);
        }
        size = maxSize;
    }

    /**
     * Removes the histogram 'i' from 'set'.
     *
     * @libwebp src/enc/histogram_enc.c HistogramSetRemoveHistogram
     */
    void removeHistogram(int i) {
        histograms[i] = histograms[size - 1];
        --size;
    }

    /**
     * Swaps the histograms at positions 'i' and 'j'.
     *
     * @libwebp src/enc/histogram_enc.c HistogramSwap
     */
    void swap(int i, int j) {
        final Histogram tmp = histograms[i];
        histograms[i] = histograms[j];
        histograms[j] = tmp;
    }

    public Histogram histogram(int i) {
        return histograms[i];
    }

    void histogram(int i, Histogram histogram) {
        histograms[i] = histogram;
    }

    public int size() {
        return size;
    }

    void size(int size) {
        this.size = size;
    }

    public int maxSize() {
        return maxSize;
    }
}
