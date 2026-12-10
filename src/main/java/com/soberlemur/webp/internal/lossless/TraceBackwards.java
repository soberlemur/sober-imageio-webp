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

import static com.soberlemur.webp.internal.lossless.dsp.FastLog.divRound;

/**
 * Cost-based backward references: the shortest path through the image where each step is a literal, a cache index or a
 * copy from the hash chain, weighted by a cost model built from initial references.
 */
final class TraceBackwards {

    private TraceBackwards() {
        // static algorithms only
    }

    /**
     * @libwebp src/enc/backward_references_cost_enc.c AddSingleLiteralWithCostModel
     */
    private static void addSingleLiteralWithCostModel(int[] argb, ColorCache hashers, CostModel costModel, int idx,
            boolean useColorCache, long prevCost, long[] cost, char[] distArray) {
        long costVal = prevCost;
        final int color = argb[idx];
        final int ix = useColorCache ? hashers.contains(color) : -1;
        if (ix >= 0) {
            // use_color_cache is true and hashers contains color
            costVal += divRound(costModel.cacheCost(ix) * 68, 100);
        } else {
            if (useColorCache) {
                hashers.insert(color);
            }
            costVal += divRound(costModel.literalCost(color) * 82, 100);
        }
        if (cost[idx] > costVal) {
            cost[idx] = costVal;
            distArray[idx] = 1;  // only one is inserted.
        }
    }

    /**
     * @libwebp src/enc/backward_references_cost_enc.c BackwardReferencesHashChainDistanceOnly
     */
    static void hashChainDistanceOnly(int xsize, int ysize, int[] argb, int cacheBits, HashChain hashChain, BackwardRefs refs,
            char[] distArray) {
        final int pixCount = xsize * ysize;
        final boolean useColorCache = cacheBits > 0;
        final var costModel = new CostModel(cacheBits);
        final ColorCache hashers = useColorCache ? new ColorCache(cacheBits) : null;
        costModel.build(xsize, cacheBits, refs);
        final var costManager = new CostManager(distArray, pixCount, costModel);
        final long[] costs = costManager.costs();
        int offsetPrev = -1;
        int lenPrev = -1;
        long offsetCost = -1;
        // initialized with 'impossible' value, which C tests as true
        int firstOffsetIsConstant = -1;
        int reach = 0;
        // We loop one pixel at a time, but store all currently best points to non-processed locations from this point.
        distArray[0] = 0;
        // Add first pixel as literal.
        addSingleLiteralWithCostModel(argb, hashers, costModel, 0, useColorCache, 0, costs, distArray);
        for (int i = 1; i < pixCount; ++i) {
            final long prevCost = costs[i - 1];
            final int offset = hashChain.findOffset(i);
            final int len = hashChain.findLength(i);
            // Try adding the pixel as a literal.
            addSingleLiteralWithCostModel(argb, hashers, costModel, i, useColorCache, prevCost, costs, distArray);
            // If we are dealing with a non-literal.
            if (len >= 2) {
                if (offset != offsetPrev) {
                    final int code = BackwardReferences.distanceToPlaneCode(xsize, offset);
                    offsetCost = costModel.distanceCost(code);
                    firstOffsetIsConstant = 1;
                    costManager.pushInterval(prevCost + offsetCost, i, len);
                } else {
                    // Instead of considering all contributions from a pixel i by calling:
                    // PushInterval(cost_manager, prev_cost + offset_cost, i, len);
                    // we optimize these contributions in case offset_cost stays the same for consecutive pixels. This
                    // describes a set of pixels similar to a previous set (e.g. constant color regions).
                    if (firstOffsetIsConstant != 0) {
                        reach = i - 1 + lenPrev - 1;
                        firstOffsetIsConstant = 0;
                    }
                    if (i + len - 1 > reach) {
                        reach = extendSameOffset(hashChain, costManager, offset, offsetCost, i, reach);
                    }
                }
            }
            costManager.updateCostAtIndex(i, true);
            offsetPrev = offset;
            lenPrev = len;
        }
    }

    /**
     * We can only be go further with the same offset if the previous length was maxed, hence len_prev == len ==
     * MAX_LENGTH. Already consider the pixel at "reach" to add intervals that are better than whatever we add.
     *
     * @return the new reach
     * @libwebp src/enc/backward_references_cost_enc.c part of BackwardReferencesHashChainDistanceOnly
     */
    private static int extendSameOffset(HashChain hashChain, CostManager costManager, int offset, long offsetCost, int i, int reach) {
        // Figure out the last consecutive pixel within [i, reach + 1] with the same offset.
        int j = i;
        int lenJ = 0;
        boolean found = false;
        while (!found && j <= reach) {
            if (hashChain.findOffset(j + 1) != offset) {
                lenJ = hashChain.findLength(j);
                found = true;
            } else {
                lenJ = hashChain.findLength(j + 1);
                ++j;
            }
        }
        // Update the cost at j - 1 and j.
        costManager.updateCostAtIndex(j - 1, false);
        costManager.updateCostAtIndex(j, false);
        costManager.pushInterval(costManager.costs()[j - 1] + offsetCost, j, lenJ);
        return j + lenJ - 1;
    }

    /**
     * We pack the path at the end of dist_array and return the index of this part of the array. Example: dist_array =
     * [1x2xx3x2] => packed [1x2x1232], chosen_path = [1232].
     *
     * @return the index where the chosen path starts; it ends at the end of the array
     * @libwebp src/enc/backward_references_cost_enc.c TraceBackwards
     */
    static int traceBackwards(char[] distArray, int distArraySize) {
        int path = distArraySize;
        int cur = distArraySize - 1;
        while (cur >= 0) {
            final char k = distArray[cur];
            --path;
            distArray[path] = k;
            cur -= k;
        }
        return path;
    }

    /**
     * @libwebp src/enc/backward_references_cost_enc.c BackwardReferencesHashChainFollowChosenPath
     */
    static void hashChainFollowChosenPath(int[] argb, int cacheBits, char[] chosenPath, int chosenPathStart, int chosenPathEnd,
            HashChain hashChain, BackwardRefs refs) {
        final boolean useColorCache = cacheBits > 0;
        final ColorCache hashers = useColorCache ? new ColorCache(cacheBits) : null;
        int i = 0;
        refs.clear();
        for (int ix = chosenPathStart; ix < chosenPathEnd; ++ix) {
            final int len = chosenPath[ix];
            if (len != 1) {
                final int offset = hashChain.findOffset(i);
                refs.add(PixOrCopy.createCopy(offset, len));
                if (useColorCache) {
                    hashers.insert(argb, i, i + len);
                }
                i += len;
            } else {
                final int idx = useColorCache ? hashers.contains(argb[i]) : -1;
                long v;
                if (idx >= 0) {
                    // use_color_cache is true and hashers contains argb[i]: push pixel as a color cache index
                    v = PixOrCopy.createCacheIdx(idx);
                } else {
                    if (useColorCache) {
                        hashers.insert(argb[i]);
                    }
                    v = PixOrCopy.createLiteral(argb[i]);
                }
                refs.add(v);
                ++i;
            }
        }
    }

    /**
     * @libwebp src/enc/backward_references_cost_enc.c VP8LBackwardReferencesTraceBackwards
     */
    static void backwardReferencesTraceBackwards(int xsize, int ysize, int[] argb, int cacheBits, HashChain hashChain,
            BackwardRefs refsSrc, BackwardRefs refsDst) {
        final int distArraySize = xsize * ysize;
        final var distArray = new char[distArraySize];
        hashChainDistanceOnly(xsize, ysize, argb, cacheBits, hashChain, refsSrc, distArray);
        final int chosenPathStart = traceBackwards(distArray, distArraySize);
        hashChainFollowChosenPath(argb, cacheBits, distArray, chosenPathStart, distArraySize, hashChain, refsDst);
    }
}
