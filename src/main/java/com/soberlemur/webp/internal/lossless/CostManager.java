/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2017 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/backward_references_cost_enc.c. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import java.util.ArrayDeque;
import java.util.Arrays;

import static com.soberlemur.webp.internal.FormatConstants.MAX_LENGTH;

/**
 * This structure is in charge of managing intervals and costs. It caches the different CostCacheInterval, caches the
 * different GetLengthCost(cost_model, k) in cost_cache and the CostInterval's (whose 'count' is limited by
 * COST_CACHE_INTERVAL_SIZE_MAX).
 * <p>
 * To perform backward reference every pixel at index 'index' is considered and the cost for the MAX_LENGTH following
 * pixels computed. Those following pixels at index 'index' + k (k from 0 to MAX_LENGTH) have a cost of: cost = distance
 * cost at index + GetLengthCost(cost_model, k) and the minimum value is kept. GetLengthCost(cost_model, k) is cached in
 * an array of size MAX_LENGTH. Instead of performing MAX_LENGTH comparisons per pixel, we keep track of the minimal
 * values using intervals of constant cost. An interval is defined by the 'index' of the pixel that generated it and is
 * only useful in a range of indices from 'start' to 'end' (exclusive), i.e. it contains the minimum value for pixels
 * between start and end. Intervals are stored in a linked list and ordered by 'start'. When a new interval has a better
 * value, old intervals are split or removed. There are therefore no overlapping intervals.
 * <p>
 * C keeps 10 intervals in the struct and mallocs the rest; here all intervals come from one free list. Where an
 * interval lives does not change the list, so the result is the same (docs/DESIGN.md §3.3).
 *
 * @libwebp src/enc/backward_references_cost_enc.c CostManager
 */
final class CostManager {

    // Empirical value to avoid high memory consumption but good for performance.
    private static final int COST_CACHE_INTERVAL_SIZE_MAX = 500;
    // If the interval is small enough, no need to deal with the heavy interval logic, just serialize it right away. This
    // constant is empirical.
    private static final int K_SKIP_DISTANCE = 10;

    /**
     * @libwebp src/enc/backward_references_cost_enc.c CostInterval
     */
    private static final class CostInterval {
        private long cost;
        private int start;
        private int end;
        private int index;
        private CostInterval previous;
        private CostInterval next;
    }

    private CostInterval head;
    private int count;  // The number of stored intervals.
    // The GetLengthCost(cost_model, k) are cached in a CostCacheInterval: cost, start, end (exclusive).
    private final long[] cacheIntervalCost;
    private final int[] cacheIntervalStart;
    private final int[] cacheIntervalEnd;
    private final int cacheIntervalsSize;
    // Contains the GetLengthCost(cost_model, k).
    private final long[] costCache = new long[MAX_LENGTH];
    private final long[] costs;
    private final char[] distArray;
    private final ArrayDeque<CostInterval> freeIntervals = new ArrayDeque<>();

    /**
     * @libwebp src/enc/backward_references_cost_enc.c CostManagerInit
     */
    CostManager(char[] distArray, int pixCount, CostModel costModel) {
        final int costCacheSize = Math.min(pixCount, MAX_LENGTH);
        this.distArray = distArray;
        // Fill in the 'cost_cache'.
        for (int i = 0; i < costCacheSize; ++i) {
            costCache[i] = costModel.lengthCost(i);
        }
        int size = 1;
        for (int i = 1; i < costCacheSize; ++i) {
            // Get the number of bound intervals.
            if (costCache[i] != costCache[i - 1]) {
                ++size;
            }
        }
        // With the current cost model, we usually have below 20 intervals. The worst case scenario with a cost model
        // would be if every length has a different cost, hence MAX_LENGTH but that is impossible with the current
        // implementation that spirals around a pixel.
        cacheIntervalsSize = size;
        cacheIntervalCost = new long[size];
        cacheIntervalStart = new int[size];
        cacheIntervalEnd = new int[size];
        // Fill in the 'cache_intervals'. Consecutive values in 'cost_cache' are compared and if a big enough difference
        // is found, a new interval is created and bounded.
        int cur = 0;
        cacheIntervalStart[cur] = 0;
        cacheIntervalEnd[cur] = 1;
        cacheIntervalCost[cur] = costCache[0];
        for (int i = 1; i < costCacheSize; ++i) {
            final long costVal = costCache[i];
            if (costVal != cacheIntervalCost[cur]) {
                ++cur;
                // Initialize an interval.
                cacheIntervalStart[cur] = i;
                cacheIntervalCost[cur] = costVal;
            }
            cacheIntervalEnd[cur] = i + 1;
        }
        // Set the initial 'costs' to INT64_MAX for every pixel as we will keep the minimum.
        costs = new long[pixCount];
        Arrays.fill(costs, Long.MAX_VALUE);
    }

    long[] costs() {
        return costs;
    }

    /**
     * Given the cost and the position that define an interval, update the cost at pixel 'i' if it is smaller than the
     * previously computed value.
     *
     * @libwebp src/enc/backward_references_cost_enc.c UpdateCost
     */
    private void updateCost(int i, int position, long cost) {
        final int k = i - position;
        if (costs[i] > cost) {
            costs[i] = cost;
            distArray[i] = (char) (k + 1);
        }
    }

    /**
     * Given the cost and the position that define an interval, update the cost for all the pixels between 'start' and
     * 'end' excluded.
     *
     * @libwebp src/enc/backward_references_cost_enc.c UpdateCostPerInterval
     */
    private void updateCostPerInterval(int start, int end, int position, long cost) {
        for (int i = start; i < end; ++i) {
            updateCost(i, position, cost);
        }
    }

    /**
     * Given two intervals, make 'prev' be the previous one of 'next' in 'manager'.
     *
     * @libwebp src/enc/backward_references_cost_enc.c ConnectIntervals
     */
    private void connectIntervals(CostInterval prev, CostInterval next) {
        if (prev != null) {
            prev.next = next;
        } else {
            head = next;
        }
        if (next != null) {
            next.previous = prev;
        }
    }

    /**
     * Pop an interval in the manager.
     *
     * @libwebp src/enc/backward_references_cost_enc.c PopInterval
     */
    private void popInterval(CostInterval interval) {
        if (interval != null) {
            connectIntervals(interval.previous, interval.next);
            freeIntervals.push(interval);
            --count;
        }
    }

    /**
     * Update the cost at index i by going over all the stored intervals that overlap with i. If 'do_clean_intervals' is
     * set, intervals that end before 'i' will be popped.
     *
     * @libwebp src/enc/backward_references_cost_enc.c UpdateCostAtIndex
     */
    void updateCostAtIndex(int i, boolean doCleanIntervals) {
        CostInterval current = head;
        while (current != null && current.start <= i) {
            final CostInterval next = current.next;
            if (current.end <= i) {
                if (doCleanIntervals) {
                    // We have an outdated interval, remove it.
                    popInterval(current);
                }
            } else {
                updateCost(i, current.index, current.cost);
            }
            current = next;
        }
    }

    /**
     * Given a current orphan interval and its previous interval, before it was orphaned (which can be NULL), set it at
     * the right place in the list of intervals using the 'start' ordering and the previous interval as a hint.
     *
     * @libwebp src/enc/backward_references_cost_enc.c PositionOrphanInterval
     */
    private void positionOrphanInterval(CostInterval current, CostInterval hint) {
        CostInterval previous = hint == null ? head : hint;
        while (previous != null && current.start < previous.start) {
            previous = previous.previous;
        }
        while (previous != null && previous.next != null && previous.next.start < current.start) {
            previous = previous.next;
        }
        if (previous != null) {
            connectIntervals(current, previous.next);
        } else {
            connectIntervals(current, head);
        }
        connectIntervals(previous, current);
    }

    /**
     * Insert an interval in the list contained in the manager by starting at 'interval_in' as a hint. The intervals are
     * sorted by 'start' value.
     *
     * @libwebp src/enc/backward_references_cost_enc.c InsertInterval
     */
    private void insertInterval(CostInterval intervalIn, long cost, int position, int start, int end) {
        if (start < end) {
            if (count >= COST_CACHE_INTERVAL_SIZE_MAX) {
                // Serialize the interval if we cannot store it.
                updateCostPerInterval(start, end, position, cost);
            } else {
                final CostInterval intervalNew = freeIntervals.isEmpty() ? new CostInterval() : freeIntervals.pop();
                intervalNew.cost = cost;
                intervalNew.index = position;
                intervalNew.start = start;
                intervalNew.end = end;
                positionOrphanInterval(intervalNew, intervalIn);
                ++count;
            }
        }
    }

    /**
     * Given a new cost interval defined by its start at position, its length value and distance_cost, add its
     * contributions to the previous intervals and costs. If handling the interval or one of its subintervals becomes to
     * heavy, its contribution is added to the costs right away.
     *
     * @libwebp src/enc/backward_references_cost_enc.c PushInterval
     */
    void pushInterval(long distanceCost, int position, int len) {
        if (len < K_SKIP_DISTANCE) {
            for (int j = position; j < position + len; ++j) {
                final int k = j - position;
                final long costTmp = distanceCost + costCache[k];
                if (costs[j] > costTmp) {
                    costs[j] = costTmp;
                    distArray[j] = (char) (k + 1);
                }
            }
        } else {
            CostInterval interval = head;
            for (int i = 0; i < cacheIntervalsSize && cacheIntervalStart[i] < len; ++i) {
                // Define the intersection of the ith interval with the new one.
                final int end = position + Math.min(cacheIntervalEnd[i], len);
                final long cost = distanceCost + cacheIntervalCost[i];
                interval = mergeInterval(interval, cost, position, position + cacheIntervalStart[i], end);
            }
        }
    }

    /**
     * Merges [start, end) at 'cost' into the intervals from 'first' on, then inserts what remains of it.
     *
     * @return the interval to continue from
     * @libwebp src/enc/backward_references_cost_enc.c part of PushInterval
     */
    private CostInterval mergeInterval(CostInterval first, long cost, int position, int initialStart, int end) {
        CostInterval interval = first;
        int start = initialStart;
        boolean stop = false;
        while (!stop && interval != null && interval.start < end) {
            final CostInterval intervalNext = interval.next;
            if (start >= interval.end) {
                // Make sure we have some overlap
                interval = intervalNext;
            } else if (cost >= interval.cost) {
                // When intervals are represented, the lower, the better. If we are worse than what we already have, add
                // whatever we have so far up to interval.
                final int startNew = interval.end;
                insertInterval(interval, cost, position, start, interval.start);
                start = startNew;
                stop = start >= end;
                if (!stop) {
                    interval = intervalNext;
                }
            } else {
                interval = replaceWorse(interval, intervalNext, start, end);
            }
        }
        // Insert the remaining interval from start to end.
        insertInterval(interval, cost, position, start, end);
        return interval;
    }

    /**
     * The new interval [start, end) is better than 'interval': remove, shrink or split the old one. Where C breaks out of
     * the walk, the returned interval starts at or after 'end', which ends the walk too.
     *
     * @return the interval to continue from
     * @libwebp src/enc/backward_references_cost_enc.c part of PushInterval
     */
    private CostInterval replaceWorse(CostInterval interval, CostInterval intervalNext, int start, int end) {
        CostInterval result;
        if (start <= interval.start) {
            if (interval.end <= end) {
                // We can safely remove the old interval as it is fully included.
                popInterval(interval);
                result = intervalNext;
            } else {
                interval.start = end;
                result = interval;
            }
        } else if (end < interval.end) {
            // We have to split the old interval as it fully contains the new one.
            final int endOriginal = interval.end;
            interval.end = start;
            insertInterval(interval, interval.cost, interval.index, end, endOriginal);
            result = interval.next;
        } else {
            interval.end = start;
            result = intervalNext;
        }
        return result;
    }
}
