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

import com.soberlemur.webp.internal.lossless.dsp.BitEntropy;
import com.soberlemur.webp.internal.lossless.dsp.Entropy;
import com.soberlemur.webp.internal.lossless.dsp.PrefixCodes;
import com.soberlemur.webp.internal.lossless.dsp.Streaks;

import java.util.Arrays;

import static com.soberlemur.webp.internal.FormatConstants.NUM_DISTANCE_CODES;
import static com.soberlemur.webp.internal.FormatConstants.NUM_LENGTH_CODES;
import static com.soberlemur.webp.internal.FormatConstants.NUM_LITERAL_CODES;
import static com.soberlemur.webp.internal.lossless.dsp.FastLog.LOG_2_PRECISION_BITS;

/**
 * A simple container for histograms of data. Populations are uint32 counts in {@code int[]}.
 *
 * @libwebp src/enc/histogram_enc.h VP8LHistogram
 */
final class Histogram {

    // Enum to meaningfully access the elements of the Histogram arrays (HistogramIndex).
    public static final int LITERAL = 0;
    public static final int RED = 1;
    public static final int BLUE = 2;
    public static final int ALPHA = 3;
    public static final int DISTANCE = 4;

    // 'literal' contains green literal, palette-code and copy-length-prefix histogram
    private final int[] literal;
    private final int[] red = new int[NUM_LITERAL_CODES];
    private final int[] blue = new int[NUM_LITERAL_CODES];
    private final int[] alpha = new int[NUM_LITERAL_CODES];
    // Backward reference prefix-code histogram.
    private final int[] distance = new int[NUM_DISTANCE_CODES];
    private int paletteCodeBits;
    // The following members are only used within VP8LGetHistoImageSymbols.
    // Index of the unique value of a histogram if any, VP8L_NON_TRIVIAL_SYM otherwise.
    private final int[] trivialSymbol = new int[5];
    private long bitCost;  // Cached value of total bit cost.
    // Cached values of entropy costs: literal, red, blue, alpha, distance
    private final long[] costs = new long[5];
    private final boolean[] isUsed = new boolean[5];  // 5 for literal, red, blue, alpha, distance
    private int binId;  // entropy bin index.

    /**
     * Allocate and initialize histogram object with specified 'cache_bits'. The arrays are not cleared, as in C where
     * they are uninitialized: callers clear them before use.
     *
     * @libwebp src/enc/histogram_enc.c VP8LAllocateHistogram
     */
    public Histogram(int cacheBits) {
        this.literal = new int[numCodes(cacheBits)];
        init(cacheBits, false);
    }

    /**
     * @libwebp src/enc/histogram_enc.h VP8LHistogramNumCodes
     */
    public static int numCodes(int paletteCodeBits) {
        return NUM_LITERAL_CODES + NUM_LENGTH_CODES + ((paletteCodeBits > 0) ? (1 << paletteCodeBits) : 0);
    }

    /**
     * @libwebp src/enc/histogram_enc.c HistogramStatsClear
     */
    private void statsClear() {
        for (int i = 0; i < 5; ++i) {
            trivialSymbol[i] = BitEntropy.NON_TRIVIAL_SYM;
            // By default, the histogram is assumed to be used.
            isUsed[i] = true;
        }
        bitCost = 0;
        Arrays.fill(costs, 0);
    }

    /**
     * Zeroes the arrays for the current palette code bits and resets the stats.
     *
     * @libwebp src/enc/histogram_enc.c HistogramClear
     */
    void clear() {
        zeroAll(numCodes(paletteCodeBits));
        statsClear();
    }

    /**
     * {@code memset(0)} of the struct and of the first {@code literalSize} literal entries, keeping palette_code_bits.
     */
    void zeroAll(int literalSize) {
        Arrays.fill(literal, 0, Math.min(literalSize, literal.length), 0);
        Arrays.fill(red, 0);
        Arrays.fill(blue, 0);
        Arrays.fill(alpha, 0);
        Arrays.fill(distance, 0);
        Arrays.fill(trivialSymbol, 0);
        bitCost = 0;
        Arrays.fill(costs, 0);
        Arrays.fill(isUsed, false);
        binId = 0;
    }

    /**
     * Struct copy of {@code src} into this, which must have the same palette code bits.
     *
     * @libwebp src/enc/histogram_enc.c HistogramCopy
     */
    void copyFrom(Histogram src) {
        final int literalSize = numCodes(paletteCodeBits);
        System.arraycopy(src.red, 0, red, 0, NUM_LITERAL_CODES);
        System.arraycopy(src.blue, 0, blue, 0, NUM_LITERAL_CODES);
        System.arraycopy(src.alpha, 0, alpha, 0, NUM_LITERAL_CODES);
        System.arraycopy(src.distance, 0, distance, 0, NUM_DISTANCE_CODES);
        paletteCodeBits = src.paletteCodeBits;
        System.arraycopy(src.trivialSymbol, 0, trivialSymbol, 0, 5);
        bitCost = src.bitCost;
        System.arraycopy(src.costs, 0, costs, 0, 5);
        System.arraycopy(src.isUsed, 0, isUsed, 0, 5);
        binId = src.binId;
        System.arraycopy(src.literal, 0, literal, 0, literalSize);
    }

    /**
     * Create the histogram from the backward references. If palette_code_bits is >= 0, initialize the histogram with
     * this value.
     *
     * @libwebp src/enc/histogram_enc.c VP8LHistogramCreate
     */
    public void create(BackwardRefs refs, int newPaletteCodeBits) {
        if (newPaletteCodeBits >= 0) {
            paletteCodeBits = newPaletteCodeBits;
        }
        clear();
        storeRefs(refs, false, 0);
    }

    /**
     * Set the palette_code_bits and reset the stats. If init_arrays is true, the arrays are also filled with 0's.
     *
     * @libwebp src/enc/histogram_enc.c VP8LHistogramInit
     */
    public void init(int newPaletteCodeBits, boolean initArrays) {
        paletteCodeBits = newPaletteCodeBits;
        if (initArrays) {
            clear();
        } else {
            statsClear();
        }
    }

    /**
     * @param planeCodes   true to apply VP8LDistanceToPlaneCode to the distances, the only distance modifier libwebp
     *                     uses
     * @param planeCodesXsize the image width passed to VP8LDistanceToPlaneCode
     * @libwebp src/enc/histogram_enc.c HistogramAddSinglePixOrCopy
     */
    void addSinglePixOrCopy(long v, boolean planeCodes, int planeCodesXsize) {
        if (PixOrCopy.isLiteral(v)) {
            ++alpha[PixOrCopy.literal(v, 3)];
            ++red[PixOrCopy.literal(v, 2)];
            ++literal[PixOrCopy.literal(v, 1)];
            ++blue[PixOrCopy.literal(v, 0)];
        } else if (PixOrCopy.isCacheIdx(v)) {
            final int literalIx = NUM_LITERAL_CODES + NUM_LENGTH_CODES + PixOrCopy.cacheIdx(v);
            ++literal[literalIx];
        } else {
            ++literal[NUM_LITERAL_CODES + PrefixCodes.code(PixOrCopy.length(v))];
            final int dist = planeCodes ? BackwardReferences.distanceToPlaneCode(planeCodesXsize, PixOrCopy.distance(v))
                    : PixOrCopy.distance(v);
            ++distance[PrefixCodes.code(dist)];
        }
    }

    /**
     * Collect all the references into a histogram (without reset).
     *
     * @libwebp src/enc/histogram_enc.c VP8LHistogramStoreRefs
     */
    public void storeRefs(BackwardRefs refs, boolean planeCodes, int planeCodesXsize) {
        for (int i = 0; i < refs.size(); i++) {
            addSinglePixOrCopy(refs.get(i), planeCodes, planeCodesXsize);
        }
    }

    /**
     * @return the population of {@code index}, as GetPopulationInfo
     * @libwebp src/enc/histogram_enc.c GetPopulationInfo
     */
    int[] population(int index) {
        return switch (index) {
            case LITERAL -> literal;
            case RED -> red;
            case BLUE -> blue;
            case ALPHA -> alpha;
            default -> distance;
        };
    }

    /**
     * @return the length of the population of {@code index}, as GetPopulationInfo
     */
    int populationLength(int index) {
        return switch (index) {
            case LITERAL -> numCodes(paletteCodeBits);
            case DISTANCE -> NUM_DISTANCE_CODES;
            default -> NUM_LITERAL_CODES;
        };
    }

    /**
     * Estimates the Entropy + Huffman + other block overhead size cost.
     *
     * @libwebp src/enc/histogram_enc.c VP8LHistogramEstimateBits
     */
    public long estimateBits() {
        long cost = 0;
        for (int i = 0; i < 5; ++i) {
            cost += HistogramCost.populationCost(population(i), populationLength(i));
        }
        cost += Integer.toUnsignedLong(Entropy.extraCost(literal, NUM_LITERAL_CODES, NUM_LENGTH_CODES)
                + Entropy.extraCost(distance, 0, NUM_DISTANCE_CODES)) << LOG_2_PRECISION_BITS;
        return cost;
    }

    /**
     * Computes the cost of each population, with its trivial symbol and use, and the total bit cost.
     *
     * @libwebp src/enc/histogram_enc.c ComputeHistogramCost
     */
    void computeCost() {
        // No need to add the extra cost for length and distance as it is a constant that does not influence the
        // histograms.
        final var bitEntropy = new BitEntropy();
        final var stats = new Streaks();
        for (int i = 0; i < 5; ++i) {
            Entropy.getEntropyUnrefined(population(i), 0, populationLength(i), bitEntropy, stats);
            // PopulationCost with trivial_sym and is_used
            trivialSymbol[i] = (bitEntropy.nonzeros() == 1) ? bitEntropy.nonzeroCode() & 0xffff : BitEntropy.NON_TRIVIAL_SYM;
            // The histogram is used if there is at least one non-zero streak.
            isUsed[i] = stats.streaks(1, 0) != 0 || stats.streaks(1, 1) != 0;
            costs[i] = HistogramCost.bitsEntropyRefine(bitEntropy) + HistogramCost.finalHuffmanCost(stats);
        }
        bitCost = costs[LITERAL] + costs[RED] + costs[BLUE] + costs[ALPHA] + costs[DISTANCE];
    }

    /**
     * @libwebp src/enc/histogram_enc.c UpdateHistogramCost
     */
    void updateCost(long newBitCost, long[] newCosts) {
        bitCost = newBitCost;
        System.arraycopy(newCosts, 0, costs, 0, 5);
    }

    public int[] literal() {
        return literal;
    }

    public int[] red() {
        return red;
    }

    public int[] blue() {
        return blue;
    }

    public int[] alpha() {
        return alpha;
    }

    public int[] distance() {
        return distance;
    }

    public int paletteCodeBits() {
        return paletteCodeBits;
    }

    void paletteCodeBits(int bits) {
        this.paletteCodeBits = bits;
    }

    int trivialSymbol(int index) {
        return trivialSymbol[index];
    }

    void trivialSymbol(int index, int symbol) {
        trivialSymbol[index] = symbol;
    }

    long bitCost() {
        return bitCost;
    }

    long cost(int index) {
        return costs[index];
    }

    boolean isUsed(int index) {
        return isUsed[index];
    }

    /**
     * @return whether none of the five populations is used, as for a tile whose pixels are all covered by copies that
     *         start in earlier tiles
     */
    boolean isEmpty() {
        return !isUsed[LITERAL] && !isUsed[RED] && !isUsed[BLUE] && !isUsed[ALPHA] && !isUsed[DISTANCE];
    }

    void isUsed(int index, boolean used) {
        isUsed[index] = used;
    }

    int binId() {
        return binId;
    }

    void binId(int id) {
        this.binId = id;
    }
}
