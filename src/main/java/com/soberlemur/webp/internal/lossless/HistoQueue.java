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
 * Ported from libwebp src/enc/histogram_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are
 * in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

/**
 * Histogram pairs priority queue. The queue holds {@code max_size + 1} pair structs, the last one being used as
 * temporary data; every C struct assignment is a {@link Pair#copyFrom(Pair)}.
 *
 * @libwebp src/enc/histogram_enc.c HistoQueue
 */
final class HistoQueue {

    /**
     * Pair of histograms. Negative idx1 value means that pair is out-of-date.
     *
     * @libwebp src/enc/histogram_enc.c HistogramPair
     */
    static final class Pair {
        private int idx1;
        private int idx2;
        private long costDiff;
        private final HistogramCost.CombinedCost combo = new HistogramCost.CombinedCost();

        void copyFrom(Pair other) {
            idx1 = other.idx1;
            idx2 = other.idx2;
            costDiff = other.costDiff;
            combo.copyFrom(other.combo);
        }

        int idx1() {
            return idx1;
        }

        int idx2() {
            return idx2;
        }

        long costDiff() {
            return costDiff;
        }

        long costCombo() {
            return combo.cost();
        }

        long[] costs() {
            return combo.costs();
        }
    }

    private final Pair[] queue;
    private int size;
    private final int maxSize;
    private final Pair tmp = new Pair();

    /**
     * We allocate max_size + 1 because the last element at index "size" is used as temporary data (and it could be up
     * to max_size).
     *
     * @libwebp src/enc/histogram_enc.c HistoQueueInit
     */
    HistoQueue(int maxSize) {
        this.maxSize = maxSize;
        this.queue = new Pair[maxSize + 1];
        for (int i = 0; i < queue.length; ++i) {
            queue[i] = new Pair();
        }
    }

    int size() {
        return size;
    }

    int maxSize() {
        return maxSize;
    }

    Pair get(int index) {
        return queue[index];
    }

    /**
     * Pop a specific pair in the queue by replacing it with the last one and shrinking the queue.
     *
     * @libwebp src/enc/histogram_enc.c HistoQueuePopPair
     */
    void popPair(int index) {
        queue[index].copyFrom(queue[size - 1]);
        --size;
    }

    /**
     * Check whether a pair in the queue should be updated as head or not.
     *
     * @libwebp src/enc/histogram_enc.c HistoQueueUpdateHead
     */
    void updateHead(int index) {
        final Pair pair = queue[index];
        if (pair.costDiff < queue[0].costDiff) {
            // Replace the best pair.
            tmp.copyFrom(queue[0]);
            queue[0].copyFrom(pair);
            pair.copyFrom(tmp);
        }
    }

    /**
     * Replaces the bad_id with good_id in the pair.
     *
     * @libwebp src/enc/histogram_enc.c HistoQueueFixPair
     */
    static void fixPair(int badId, int goodId, Pair pair) {
        if (pair.idx1 == badId) {
            pair.idx1 = goodId;
        }
        if (pair.idx2 == badId) {
            pair.idx2 = goodId;
        }
        if (pair.idx1 > pair.idx2) {
            final int swap = pair.idx1;
            pair.idx1 = pair.idx2;
            pair.idx2 = swap;
        }
    }

    /**
     * Update the cost diff and combo of a pair of histograms. This needs to be called when the histograms have been
     * merged with a third one.
     *
     * @return true if the cost diff is less than the threshold; otherwise false and the cost is invalid due to early
     * bail-out
     * @libwebp src/enc/histogram_enc.c HistoQueueUpdatePair
     */
    static boolean updatePair(Histogram h1, Histogram h2, long costThreshold, Pair pair) {
        final long sumCost = h1.bitCost() + h2.bitCost();
        final boolean ok = HistogramCost.combinedHistogramEntropy(h1, h2, HistogramCost.saturateAdd(sumCost, costThreshold),
                pair.combo);
        if (ok) {
            pair.costDiff = pair.combo.cost() - sumCost;
        }
        return ok;
    }

    /**
     * Create a pair from indices "idx1" and "idx2" provided its cost is inferior to "threshold", a negative entropy.
     *
     * @return the cost of the pair, or 0 if it superior to threshold
     * @libwebp src/enc/histogram_enc.c HistoQueuePush
     */
    long push(HistogramSet set, int index1, int index2, long threshold) {
        long result = 0;
        // Stop here if the queue is full.
        if (size != maxSize) {
            final Pair pair = queue[size];  // the temporary element at index "size"
            pair.idx1 = Math.min(index1, index2);
            pair.idx2 = Math.max(index1, index2);
            // Do not even consider the pair if it does not improve the entropy.
            if (updatePair(set.histogram(pair.idx1), set.histogram(pair.idx2), threshold, pair)) {
                // C returns its local copy, which updateHead below may swap out of this slot
                result = pair.costDiff;
                ++size;
                updateHead(size - 1);
            }
        }
        return result;
    }
}
