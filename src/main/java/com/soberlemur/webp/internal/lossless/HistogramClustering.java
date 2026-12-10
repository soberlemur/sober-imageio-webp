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

import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.Progress;
import com.soberlemur.webp.internal.Uint64;
import com.soberlemur.webp.internal.lossless.dsp.BitEntropy;
import com.soberlemur.webp.internal.lossless.dsp.VectorOps;

import java.util.Arrays;

import static com.soberlemur.webp.internal.lossless.Histogram.ALPHA;
import static com.soberlemur.webp.internal.lossless.Histogram.BLUE;
import static com.soberlemur.webp.internal.lossless.Histogram.LITERAL;
import static com.soberlemur.webp.internal.lossless.Histogram.RED;
import static com.soberlemur.webp.internal.lossless.dsp.FastLog.LOG_2_PRECISION_BITS;
import static com.soberlemur.webp.internal.lossless.dsp.FastLog.divRound;

/**
 * Builds the histogram image: the histograms of the image tiles, clustered into the entropy codes of the meta Huffman
 * image.
 */
final class HistogramClustering {

    // Number of partitions for the three dominant (literal, red and blue) symbol costs.
    private static final int NUM_PARTITIONS = 4;
    // The size of the bin-hash corresponding to the three dominant costs.
    private static final int BIN_SIZE = NUM_PARTITIONS * NUM_PARTITIONS * NUM_PARTITIONS;
    // Maximum number of histograms allowed in greedy combining algorithm.
    private static final int MAX_HISTO_GREEDY = 100;
    private static final int MAX_COMBINE_FAILURES = 32;

    private HistogramClustering() {
        // static algorithms only
    }

    /**
     * Construct the histograms from backward references.
     *
     * @libwebp src/enc/histogram_enc.c HistogramBuild
     */
    static void histogramBuild(int xsize, int histoBits, BackwardRefs backwardRefs, HistogramSet imageHisto) {
        int x = 0;
        int y = 0;
        final int histoXsize = subSampleSize(xsize, histoBits);
        imageHisto.clear();
        for (int i = 0; i < backwardRefs.size(); ++i) {
            final long v = backwardRefs.get(i);
            final int ix = (y >> histoBits) * histoXsize + (x >> histoBits);
            imageHisto.histogram(ix).addSinglePixOrCopy(v, false, 0);
            x += PixOrCopy.length(v);
            while (x >= xsize) {
                x -= xsize;
                ++y;
            }
        }
    }

    /**
     * Computes sampled size of 'size' when sampling using 'sampling bits'.
     *
     * @libwebp src/dsp/lossless_common.h VP8LSubSampleSize
     */
    public static int subSampleSize(int size, int samplingBits) {
        return (size + (1 << samplingBits) - 1) >>> samplingBits;
    }

    /**
     * Computes each tile histogram's bit_cost in-place and compacts non-empty tiles to the front while preserving tile
     * order.
     *
     * @libwebp src/enc/histogram_enc.c HistogramAnalyzeInPlace
     */
    static void histogramAnalyzeInPlace(HistogramSet imageHisto) {
        int writeIdx = 0;
        for (int i = 0; i < imageHisto.maxSize(); ++i) {
            final Histogram histo = imageHisto.histogram(i);
            histo.computeCost();
            // Skip the histogram if it is completely empty, which can happen for tiles with no information (when they
            // are skipped because of LZ77). The first histogram is always used.
            if (!histo.isEmpty()) {
                if (writeIdx != i) {
                    imageHisto.swap(writeIdx, i);
                }
                ++writeIdx;
            }
        }
        imageHisto.size(writeIdx);
    }

    /**
     * hout = h1 + h2, with the trivial symbols and uses of the populations.
     *
     * @libwebp src/enc/histogram_enc.c HistogramAdd
     */
    static void histogramAdd(Histogram h1, Histogram h2, Histogram hout) {
        for (int i = 0; i < 5; ++i) {
            final int[] p1 = h1.population(i);
            final int[] p2 = h2.population(i);
            final int[] pout = hout.population(i);
            final int length = hout.populationLength(i);
            if (h2 == hout) {
                if (h1.isUsed(i)) {
                    if (hout.isUsed(i)) {
                        VectorOps.addVectorEq(p1, 0, pout, 0, length);
                    } else {
                        System.arraycopy(p1, 0, pout, 0, length);
                    }
                }
            } else {
                addInto(h1.isUsed(i) ? p1 : null, h2.isUsed(i) ? p2 : null, pout, length);
            }
        }
        for (int i = 0; i < 5; ++i) {
            hout.trivialSymbol(i, h1.trivialSymbol(i) == h2.trivialSymbol(i) ? h1.trivialSymbol(i) : BitEntropy.NON_TRIVIAL_SYM);
            hout.isUsed(i, h1.isUsed(i) || h2.isUsed(i));
        }
    }

    /**
     * pout = p1 + p2, where a null population is unused.
     *
     * @libwebp src/enc/histogram_enc.c part of HistogramAdd
     */
    private static void addInto(int[] p1, int[] p2, int[] pout, int length) {
        if (p1 != null && p2 != null) {
            VectorOps.addVector(p1, 0, p2, 0, pout, 0, length);
        } else if (p1 != null || p2 != null) {
            System.arraycopy(p1 != null ? p1 : p2, 0, pout, 0, length);
        } else {
            Arrays.fill(pout, 0, length, 0);
        }
    }

    /**
     * Performs out = a + b, computing the cost C(a+b) - C(a) - C(b) while comparing to the threshold value
     * 'cost_threshold'. Since the previous score passed is 'cost_threshold', we only need to compare the partial cost
     * against 'cost_threshold + C(a) + C(b)' to possibly bail-out early.
     *
     * @return true if the cost is less than the threshold; otherwise false and the cost is invalid due to early bail-out
     * @libwebp src/enc/histogram_enc.c HistogramAddEval
     */
    static boolean histogramAddEval(Histogram a, Histogram b, Histogram out, long costThreshold) {
        final long sumCost = a.bitCost() + b.bitCost();
        final var combo = new HistogramCost.CombinedCost();
        final boolean ok = HistogramCost.combinedHistogramEntropy(a, b, HistogramCost.saturateAdd(sumCost, costThreshold), combo);
        if (ok) {
            histogramAdd(a, b, out);
            out.updateCost(combo.cost(), combo.costs());
        }
        return ok;
    }

    /**
     * Same as HistogramAddEval(), except that the resulting histogram is not stored. Only the cost C(a+b) - C(a) is
     * evaluated: it is {@code combo.cost() - a.bitCost()}. We omit the term C(b) which is constant over all the
     * evaluations.
     *
     * @return true if the cost is less than the threshold; otherwise false and the cost is invalid due to early bail-out
     * @libwebp src/enc/histogram_enc.c HistogramAddThresh
     */
    static boolean histogramAddThresh(Histogram a, Histogram b, long costThreshold, HistogramCost.CombinedCost combo) {
        return HistogramCost.combinedHistogramEntropy(a, b, HistogramCost.saturateAdd(a.bitCost(), costThreshold), combo);
    }

    /**
     * The structure to keep track of cost range for the three dominant entropy symbols. The costs are uint64 and the
     * minimums start at WEBP_UINT64_MAX, hence the unsigned comparisons.
     *
     * @libwebp src/enc/histogram_enc.c DominantCostRange
     */
    private static final class DominantCostRange {
        private long literalMax;
        private long literalMin;
        private long redMax;
        private long redMin;
        private long blueMax;
        private long blueMin;

        /**
         * @libwebp src/enc/histogram_enc.c DominantCostRangeInit
         */
        DominantCostRange() {
            literalMax = 0;
            literalMin = -1L;
            redMax = 0;
            redMin = -1L;
            blueMax = 0;
            blueMin = -1L;
        }

        /**
         * @libwebp src/enc/histogram_enc.c UpdateDominantCostRange
         */
        void update(Histogram h) {
            literalMax = unsignedMax(literalMax, h.cost(LITERAL));
            literalMin = unsignedMin(literalMin, h.cost(LITERAL));
            redMax = unsignedMax(redMax, h.cost(RED));
            redMin = unsignedMin(redMin, h.cost(RED));
            blueMax = unsignedMax(blueMax, h.cost(BLUE));
            blueMin = unsignedMin(blueMin, h.cost(BLUE));
        }

        private static long unsignedMax(long current, long value) {
            return Long.compareUnsigned(current, value) < 0 ? value : current;
        }

        private static long unsignedMin(long current, long value) {
            return Long.compareUnsigned(current, value) > 0 ? value : current;
        }

        /**
         * @libwebp src/enc/histogram_enc.c GetHistoBinIndex
         */
        int binIndex(Histogram h, boolean lowEffort) {
            int binId = binIdForEntropy(literalMin, literalMax, h.cost(LITERAL));
            if (!lowEffort) {
                binId = binId * NUM_PARTITIONS + binIdForEntropy(redMin, redMax, h.cost(RED));
                binId = binId * NUM_PARTITIONS + binIdForEntropy(blueMin, blueMax, h.cost(BLUE));
            }
            return binId;
        }
    }

    /**
     * @libwebp src/enc/histogram_enc.c GetBinIdForEntropy
     */
    static int binIdForEntropy(long min, long max, long val) {
        final long range = max - min;
        int binId = 0;
        if (range != 0) {
            final long delta = val - min;
            binId = (int) ((NUM_PARTITIONS - 1e-6) * Uint64.toDouble(delta) / Uint64.toDouble(range));
        }
        return binId;
    }

    /**
     * Partition histograms to different entropy bins for three dominant (literal, red and blue) symbol costs and compute
     * the histogram aggregate bit_cost.
     *
     * @libwebp src/enc/histogram_enc.c HistogramAnalyzeEntropyBin
     */
    static void histogramAnalyzeEntropyBin(HistogramSet imageHisto, boolean lowEffort) {
        final int histoSize = imageHisto.size();
        final var costRange = new DominantCostRange();
        // Analyze the dominant (literal, red and blue) entropy costs.
        for (int i = 0; i < histoSize; ++i) {
            costRange.update(imageHisto.histogram(i));
        }
        // bin-hash histograms on three of the dominant (literal, red and blue) symbol costs and store the resulting
        // bin_id for each histogram.
        for (int i = 0; i < histoSize; ++i) {
            imageHisto.histogram(i).binId(costRange.binIndex(imageHisto.histogram(i), lowEffort));
        }
    }

    /**
     * Merges some histograms with same bin_id together if it's advantageous. Sets the remaining histograms to NULL.
     * 'combine_cost_factor' has to be divided by 100.
     *
     * @libwebp src/enc/histogram_enc.c HistogramCombineEntropyBin
     */
    static void histogramCombineEntropyBin(HistogramSet imageHisto, Histogram tmpHisto, int numBins, int combineCostFactor,
            boolean lowEffort) {
        Histogram curCombo = tmpHisto;
        // position of the histogram that accumulates all histograms with the same bin_id
        final int[] binFirst = new int[BIN_SIZE];
        // number of combine failures per bin_id
        final int[] numCombineFailures = new int[BIN_SIZE];
        Arrays.fill(binFirst, 0, numBins, -1);
        for (int idx = 0; idx < imageHisto.size();) {
            final int binId = imageHisto.histogram(idx).binId();
            final int first = binFirst[binId];
            if (first == -1) {
                binFirst[binId] = idx;
                ++idx;
            } else if (lowEffort) {
                histogramAdd(imageHisto.histogram(idx), imageHisto.histogram(first), imageHisto.histogram(first));
                imageHisto.removeHistogram(idx);
            } else {
                // try to merge #idx into #first (both share the same bin_id)
                final long bitCost = imageHisto.histogram(idx).bitCost();
                final long bitCostThresh = -divRound(bitCost * combineCostFactor, 100);
                if (histogramAddEval(imageHisto.histogram(first), imageHisto.histogram(idx), curCombo, bitCostThresh)) {
                    if (tryCombine(curCombo, imageHisto.histogram(idx), imageHisto.histogram(first))
                            || numCombineFailures[binId] >= MAX_COMBINE_FAILURES) {
                        // move the (better) merged histogram to its final slot
                        final Histogram swap = imageHisto.histogram(first);
                        imageHisto.histogram(first, curCombo);
                        curCombo = swap;
                        imageHisto.removeHistogram(idx);
                    } else {
                        ++numCombineFailures[binId];
                        ++idx;
                    }
                } else {
                    ++idx;
                }
            }
        }
        if (lowEffort) {
            // for low_effort case, update the final cost when everything is merged
            for (int idx = 0; idx < imageHisto.size(); ++idx) {
                imageHisto.histogram(idx).computeCost();
            }
        }
    }

    /**
     * Try to merge two histograms only if the combo is a trivial one or the two candidate histograms are already
     * non-trivial. For some images, 'try_combine' turns out to be false for a lot of histogram pairs. In that case, we
     * fallback to combining histograms as usual to avoid increasing the header size.
     *
     * @libwebp src/enc/histogram_enc.c part of HistogramCombineEntropyBin
     */
    private static boolean tryCombine(Histogram curCombo, Histogram idx, Histogram first) {
        return (isTrivial(curCombo, RED) && isTrivial(curCombo, BLUE) && isTrivial(curCombo, ALPHA))
                || (hasNonTrivialColor(idx) && hasNonTrivialColor(first));
    }

    private static boolean isTrivial(Histogram h, int index) {
        return h.trivialSymbol(index) != BitEntropy.NON_TRIVIAL_SYM;
    }

    private static boolean hasNonTrivialColor(Histogram h) {
        return !isTrivial(h, RED) || !isTrivial(h, BLUE) || !isTrivial(h, ALPHA);
    }

    /**
     * Implement a Lehmer random number generator with a multiplicative constant of 48271 and a modulo constant of
     * 2^31 - 1.
     *
     * @param seed the uint32 state
     * @return the new state, which is also the random value
     * @libwebp src/enc/histogram_enc.c MyRand
     */
    static int myRand(int seed) {
        return (int) ((Integer.toUnsignedLong(seed) * 48271L) % 2147483647L);
    }

    /**
     * Combines histograms by continuously choosing the one with the highest cost reduction.
     *
     * @libwebp src/enc/histogram_enc.c HistogramCombineGreedy
     */
    static void histogramCombineGreedy(HistogramSet imageHisto) {
        final int imageHistoSize = imageHisto.size();
        // Priority queue of histogram pairs.
        final var histoQueue = new HistoQueue(imageHistoSize * imageHistoSize);
        // Initialize the queue.
        for (int i = 0; i < imageHistoSize; ++i) {
            for (int j = i + 1; j < imageHistoSize; ++j) {
                histoQueue.push(imageHisto, i, j, 0);
            }
        }
        while (histoQueue.size() > 0) {
            final HistoQueue.Pair head = histoQueue.get(0);
            final int idx1 = head.idx1();
            final int idx2 = head.idx2();
            histogramAdd(imageHisto.histogram(idx2), imageHisto.histogram(idx1), imageHisto.histogram(idx1));
            imageHisto.histogram(idx1).updateCost(head.costCombo(), head.costs());
            // Remove merged histogram.
            imageHisto.removeHistogram(idx2);
            // Remove pairs intersecting the just combined best pair.
            for (int i = 0; i < histoQueue.size();) {
                final HistoQueue.Pair p = histoQueue.get(i);
                if (p.idx1() == idx1 || p.idx2() == idx1 || p.idx1() == idx2 || p.idx2() == idx2) {
                    histoQueue.popPair(i);
                } else {
                    HistoQueue.fixPair(imageHisto.size(), idx2, p);
                    histoQueue.updateHead(i);
                    ++i;
                }
            }
            // Push new pairs formed with combined histogram to the queue.
            for (int i = 0; i < imageHisto.size(); ++i) {
                if (i != idx1) {
                    histoQueue.push(imageHisto, idx1, i, 0);
                }
            }
        }
    }

    /**
     * Perform histogram aggregation using a stochastic approach.
     *
     * @return true if a greedy approach needs to be performed afterwards
     * @libwebp src/enc/histogram_enc.c HistogramCombineStochastic
     */
    static boolean histogramCombineStochastic(HistogramSet imageHisto, int minClusterSize) {
        int seed = 1;
        int triesWithNoSuccess = 0;
        final int outerIters = imageHisto.size();
        final int numTriesNoSuccess = outerIters / 2;
        boolean doGreedy = true;
        if (imageHisto.size() >= minClusterSize) {
            // Priority queue of histogram pairs. Its size of 'kHistoQueueSize' impacts the quality of the compression and
            // the speed: the smaller the faster but the worse for the compression.
            final var histoQueue = new HistoQueue(9);
            // Collapse similar histograms in 'image_histo'.
            for (int iter = 0; iter < outerIters && imageHisto.size() >= minClusterSize
                    && ++triesWithNoSuccess < numTriesNoSuccess; ++iter) {
                seed = pickRandomPairs(imageHisto, histoQueue, seed);
                if (histoQueue.size() != 0) {
                    mergeBestPair(imageHisto, histoQueue);
                    triesWithNoSuccess = 0;
                }
            }
            doGreedy = imageHisto.size() <= minClusterSize;
        }
        return doGreedy;
    }

    /**
     * Pick random samples: choose two different histograms at random and try to combine them.
     *
     * @return the new random seed
     * @libwebp src/enc/histogram_enc.c part of HistogramCombineStochastic
     */
    private static int pickRandomPairs(HistogramSet imageHisto, HistoQueue histoQueue, int initialSeed) {
        int seed = initialSeed;
        long bestCost = (histoQueue.size() == 0) ? 0 : histoQueue.get(0).costDiff();
        final int size = imageHisto.size();
        final int randRange = (size - 1) * size;
        // (image_histo->size) / 2 was chosen empirically. Less means faster but worse compression.
        final int numTries = size / 2;
        for (int j = 0; size >= 2 && j < numTries; ++j) {
            seed = myRand(seed);
            final int tmp = Integer.remainderUnsigned(seed, randRange);
            final int idx1 = Integer.divideUnsigned(tmp, size - 1);
            int idx2 = Integer.remainderUnsigned(tmp, size - 1);
            if (idx2 >= idx1) {
                ++idx2;
            }
            // Calculate cost reduction on combination.
            final long currCost = histoQueue.push(imageHisto, idx1, idx2, bestCost);
            if (currCost < 0) {  // found a better pair?
                bestCost = currCost;
                // Empty the queue if we reached full capacity.
                if (histoQueue.size() == histoQueue.maxSize()) {
                    break;
                }
            }
        }
        return seed;
    }

    /**
     * Merge the best histograms, remove best_idx2 from the queue and update each pair that deals with best_idx1,
     * best_idx2 or image_histo_size.
     *
     * @libwebp src/enc/histogram_enc.c part of HistogramCombineStochastic
     */
    private static void mergeBestPair(HistogramSet imageHisto, HistoQueue histoQueue) {
        final HistoQueue.Pair head = histoQueue.get(0);
        final int bestIdx1 = head.idx1();
        final int bestIdx2 = head.idx2();
        histogramAdd(imageHisto.histogram(bestIdx2), imageHisto.histogram(bestIdx1), imageHisto.histogram(bestIdx1));
        imageHisto.histogram(bestIdx1).updateCost(head.costCombo(), head.costs());
        imageHisto.removeHistogram(bestIdx2);
        for (int j = 0; j < histoQueue.size();) {
            final HistoQueue.Pair p = histoQueue.get(j);
            final boolean isIdx1Best = p.idx1() == bestIdx1 || p.idx1() == bestIdx2;
            final boolean isIdx2Best = p.idx2() == bestIdx1 || p.idx2() == bestIdx2;
            boolean popped;
            if (isIdx1Best && isIdx2Best) {
                // The front pair could have been duplicated by a random pick so check for it all the time nevertheless.
                popped = true;
            } else if (isIdx1Best || isIdx2Best) {
                // Any pair containing one of the two best indices should only refer to best_idx1. Its cost should also be
                // updated.
                HistoQueue.fixPair(bestIdx2, bestIdx1, p);
                // Re-evaluate the cost of an updated pair.
                popped = !HistoQueue.updatePair(imageHisto.histogram(p.idx1()), imageHisto.histogram(p.idx2()), 0, p);
            } else {
                popped = false;
            }
            if (popped) {
                histoQueue.popPair(j);
            } else {
                HistoQueue.fixPair(imageHisto.size(), bestIdx2, p);
                histoQueue.updateHead(j);
                ++j;
            }
        }
    }

    /**
     * Find the best cluster in 'clusters' for every tile by streaming 'refs' one tile row at a time, writing cluster
     * assignments to 'symbols' and recomputing the final histograms in 'out'. Note: we assume that
     * clusters->histograms[]->bit_cost is already up-to-date.
     *
     * @libwebp src/enc/histogram_enc.c HistogramRemapStreaming
     */
    static void histogramRemapStreaming(int xsize, int histogramBits, int histoXsize, int histoYsize, int cacheBits, BackwardRefs refs,
            HistogramSet clusters, HistogramSet out, int[] symbols) {
        final var rowHistos = new HistogramSet(histoXsize, cacheBits);
        final var combo = new HistogramCost.CombinedCost();
        int x = 0;
        int y = 0;
        int c = 0;
        out.clear();
        out.size(clusters.size());
        for (int ty = 0; ty < histoYsize; ++ty) {
            final int yEnd = (ty + 1) << histogramBits;
            if (c < refs.size() && y < yEnd) {
                rowHistos.clear();
                while (c < refs.size() && y < yEnd) {
                    while (c < refs.size() && x < xsize) {
                        final long v = refs.get(c);
                        rowHistos.histogram(x >> histogramBits).addSinglePixOrCopy(v, false, 0);
                        x += PixOrCopy.length(v);
                        ++c;
                    }
                    while (x >= xsize) {
                        x -= xsize;
                        ++y;
                    }
                }
                for (int tx = 0; tx < histoXsize; ++tx) {
                    remapTile(ty * histoXsize + tx, rowHistos.histogram(tx), clusters, out, symbols, combo);
                }
            } else {
                for (int tx = 0; tx < histoXsize; ++tx) {
                    final int i = ty * histoXsize + tx;
                    symbols[i] = symbols[i - 1];
                }
            }
        }
    }

    /**
     * Assigns tile 'i', of histogram 'h', to its best cluster and adds 'h' to that cluster's histogram in 'out'.
     *
     * @libwebp src/enc/histogram_enc.c part of HistogramRemapStreaming
     */
    private static void remapTile(int i, Histogram h, HistogramSet clusters, HistogramSet out, int[] symbols,
            HistogramCost.CombinedCost combo) {
        h.computeCost();
        if (h.isEmpty()) {
            // Arbitrarily set to the previous value if unused to help future LZ77. Tile 0 always contains pixel (0, 0)
            // and is never empty.
            symbols[i] = symbols[i - 1];
        } else {
            int bestOut = 0;
            long bestBits = HistogramCost.WEBP_INT64_MAX;
            for (int k = 0; k < clusters.size(); ++k) {
                if (histogramAddThresh(clusters.histogram(k), h, bestBits, combo)) {
                    bestBits = combo.cost() - clusters.histogram(k).bitCost();
                    bestOut = k;
                }
            }
            symbols[i] = bestOut;
            histogramAdd(h, out.histogram(bestOut), out.histogram(bestOut));
        }
    }

    /**
     * @libwebp src/enc/histogram_enc.c GetCombineCostFactor
     */
    static int combineCostFactor(int histoSize, int quality) {
        int combineCostFactor = 16;
        if (quality < 90) {
            if (histoSize > 256) {
                combineCostFactor /= 2;
            }
            if (histoSize > 512) {
                combineCostFactor /= 2;
            }
            if (histoSize > 1024) {
                combineCostFactor /= 2;
            }
            if (quality <= 50) {
                combineCostFactor /= 2;
            }
        }
        return combineCostFactor;
    }

    /**
     * Builds the histogram image.
     *
     * @param histogramSymbols receives the cluster index of each tile
     * @return the histograms of the clusters
     * @libwebp src/enc/histogram_enc.c VP8LGetHistoImageSymbols
     */
    public static HistogramSet histoImageSymbols(int xsize, int ysize, BackwardRefs refs, int quality, boolean lowEffort, int histogramBits,
            int cacheBits, int[] histogramSymbols, Progress progress, int percentRange) throws WebPEncodingException {
        final int histoXsize = histogramBits != 0 ? subSampleSize(xsize, histogramBits) : 1;
        final int histoYsize = histogramBits != 0 ? subSampleSize(ysize, histogramBits) : 1;
        final int imageHistoRawSize = histoXsize * histoYsize;
        // The full tile set is released when clusterTiles returns, before the remapped output set is allocated.
        final HistogramSet clusters = clusterTiles(xsize, imageHistoRawSize, refs, quality, lowEffort, histogramBits, cacheBits);
        HistogramSet outHisto = clusters;
        if (clusters.size() == 1) {
            Arrays.fill(histogramSymbols, 0, imageHistoRawSize, 0);
        } else {
            outHisto = new HistogramSet(clusters.size(), cacheBits);
            histogramRemapStreaming(xsize, histogramBits, histoXsize, histoYsize, cacheBits, refs, clusters, outHisto, histogramSymbols);
        }
        progress.report(progress.percent() + percentRange);
        return outHisto;
    }

    /**
     * Merging 2..8 clusters to 1 omits the histogram_image sub-stream header (~33 bits for k=2, ~48+3*k bits for k>=3)
     * and skips HistogramRemapStreaming(): evaluates the k-&gt;1 collapse against a conservative lower bound on the
     * histogram_image header and tile bits, so that marginal small-cluster splits collapse to 1.
     *
     * @libwebp src/enc/histogram_enc.c part of VP8LGetHistoImageSymbols
     */
    private static void collapseSmallSplit(HistogramSet imageHisto, int cacheBits) {
        final int k = imageHisto.size();
        final long himgOverhead = (long) (k == 2 ? 33 : 48 + 3 * k) << LOG_2_PRECISION_BITS;
        if (k == 2) {
            if (histogramAddEval(imageHisto.histogram(1), imageHisto.histogram(0), imageHisto.histogram(0), himgOverhead)) {
                imageHisto.removeHistogram(1);
            }
        } else {
            final var merged = new Histogram(cacheBits);
            long sumCost = imageHisto.histogram(0).bitCost();
            merged.copyFrom(imageHisto.histogram(0));
            for (int i = 1; i < k; ++i) {
                sumCost += imageHisto.histogram(i).bitCost();
                histogramAdd(imageHisto.histogram(i), merged, merged);
            }
            merged.computeCost();
            if (Long.compareUnsigned(merged.bitCost(), sumCost + himgOverhead) < 0) {
                imageHisto.histogram(0).copyFrom(merged);
                imageHisto.size(1);
            }
        }
    }

    /**
     * Builds the histograms of the tiles, combines them and returns a compact copy of the surviving clusters.
     *
     * @libwebp src/enc/histogram_enc.c part of VP8LGetHistoImageSymbols
     */
    private static HistogramSet clusterTiles(int xsize, int imageHistoRawSize, BackwardRefs refs, int quality, boolean lowEffort,
            int histogramBits, int cacheBits) {
        final var imageHisto = new HistogramSet(imageHistoRawSize, cacheBits);
        // Don't attempt linear bin-partition heuristic for histograms of small sizes (as bin_map will be very sparse) and
        // maximum quality q==100 (to preserve the compression gains at that level).
        final int entropyCombineNumBins = lowEffort ? NUM_PARTITIONS : BIN_SIZE;
        // Construct the histograms directly into image_histo and analyze in-place.
        histogramBuild(xsize, histogramBits, refs, imageHisto);
        histogramAnalyzeInPlace(imageHisto);
        final boolean entropyCombine = (imageHisto.size() > entropyCombineNumBins * 2) && (quality < 100);
        if (entropyCombine) {
            final int combineCostFactor = combineCostFactor(imageHistoRawSize, quality);
            histogramAnalyzeEntropyBin(imageHisto, lowEffort);
            // Collapse histograms with similar entropy.
            histogramCombineEntropyBin(imageHisto, new Histogram(cacheBits), entropyCombineNumBins, combineCostFactor, lowEffort);
        }
        // Don't combine the histograms using stochastic and greedy heuristics for low-effort compression mode.
        if (!lowEffort || !entropyCombine) {
            // cubic ramp between 1 and MAX_HISTO_GREEDY:
            final int thresholdSize = (int) (1 + divRound((long) quality * quality * quality * (MAX_HISTO_GREEDY - 1),
                    100 * 100 * 100));
            if (histogramCombineStochastic(imageHisto, thresholdSize)) {
                histogramCombineGreedy(imageHisto);
            }
        }
        if (imageHisto.size() >= 2 && imageHisto.size() <= 8) {
            collapseSmallSplit(imageHisto, cacheBits);
        }
        // Compact surviving clusters and release the full tile set before remapping.
        final int outSize = imageHisto.size();
        final var outHisto = new HistogramSet(outSize, cacheBits);
        for (int i = 0; i < outSize; ++i) {
            outHisto.histogram(i).copyFrom(imageHisto.histogram(i));
        }
        return outHisto;
    }
}
