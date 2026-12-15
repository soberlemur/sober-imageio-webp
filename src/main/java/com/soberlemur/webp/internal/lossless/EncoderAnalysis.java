/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2012, 2015 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/vp8l_enc.c, src/dec/common_dec.h. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import java.util.ArrayList;
import java.util.List;

import com.soberlemur.webp.WebPConfig;
import com.soberlemur.webp.internal.lossless.dsp.FastLog;
import com.soberlemur.webp.internal.lossless.dsp.Predictors;
import com.soberlemur.webp.internal.picture.ArgbPicture;

import static com.soberlemur.webp.internal.FormatConstants.MAX_PALETTE_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.MIN_HUFFMAN_BITS;
import static com.soberlemur.webp.internal.FormatConstants.NUM_HUFFMAN_BITS;
import static com.soberlemur.webp.internal.lossless.BackwardReferences.K_LZ77_BOX;
import static com.soberlemur.webp.internal.lossless.BackwardReferences.K_LZ77_NONE;
import static com.soberlemur.webp.internal.lossless.BackwardReferences.K_LZ77_RLE;
import static com.soberlemur.webp.internal.lossless.BackwardReferences.K_LZ77_STANDARD;
import static com.soberlemur.webp.internal.lossless.HistogramClustering.subSampleSize;
import static com.soberlemur.webp.internal.lossless.PaletteSorter.K_MINIMIZE_DELTA;
import static com.soberlemur.webp.internal.lossless.PaletteSorter.K_MIN_LA_FROM_DELTA;
import static com.soberlemur.webp.internal.lossless.PaletteSorter.K_MIN_LA_FROM_ZENG;
import static com.soberlemur.webp.internal.lossless.PaletteSorter.K_MODIFIED_ZENG;
import static com.soberlemur.webp.internal.lossless.PaletteSorter.K_PALETTE_SORTING_NUM;
import static com.soberlemur.webp.internal.lossless.PaletteSorter.K_SORTED_DEFAULT;
import static com.soberlemur.webp.internal.lossless.PaletteSorter.K_UNUSED_PALETTE;
import static com.soberlemur.webp.internal.lossless.PredictorTransform.MAX_TRANSFORM_BITS;
import static com.soberlemur.webp.internal.lossless.dsp.FastLog.LOG_2_PRECISION_BITS;

/**
 * Image analysis: the entropy of the candidate transforms and the list of crunch configurations to try.
 */
final class EncoderAnalysis {

    // These five modes are evaluated and their respective entropy is computed. (EntropyIx)
    static final int K_DIRECT = 0;
    static final int K_SPATIAL = 1;
    static final int K_SUB_GREEN = 2;
    static final int K_SPATIAL_SUB_GREEN = 3;
    static final int K_PALETTE = 4;
    static final int K_PALETTE_AND_SPATIAL = 5;
    static final int K_NUM_ENTROPY_IX = 6;

    // HistoIx
    private static final int K_HISTO_ALPHA = 0;
    private static final int K_HISTO_ALPHA_PRED = 1;
    private static final int K_HISTO_GREEN = 2;
    private static final int K_HISTO_GREEN_PRED = 3;
    private static final int K_HISTO_RED = 4;
    private static final int K_HISTO_RED_PRED = 5;
    private static final int K_HISTO_BLUE = 6;
    private static final int K_HISTO_BLUE_PRED = 7;
    private static final int K_HISTO_RED_SUB_GREEN = 8;
    private static final int K_HISTO_RED_PRED_SUB_GREEN = 9;
    private static final int K_HISTO_BLUE_SUB_GREEN = 10;
    private static final int K_HISTO_BLUE_PRED_SUB_GREEN = 11;
    private static final int K_HISTO_PALETTE = 12;
    private static final int K_HISTO_TOTAL = 13;  // Must be last.

    private static final int NUM_BUCKETS = 256;

    // src/dec/common_dec.h
    static final int MAX_HUFF_IMAGE_SIZE = 2600;
    static final int MAX_HUFFMAN_BITS = MIN_HUFFMAN_BITS + (1 << NUM_HUFFMAN_BITS) - 1;

    static final int CRUNCH_SUBCONFIGS_MAX = 2;
    // +2 because we add a palette sorting configuration for kPalette and kPaletteAndSpatial.
    static final int CRUNCH_CONFIGS_MAX = K_NUM_ENTROPY_IX + 2 * K_PALETTE_SORTING_NUM;
    // Palette size above which the spatial-sort trial pays off for itself, regardless of AnalyzeEntropy()'s guess.
    private static final int MIN_PALETTE_SIZE_FOR_SPATIAL_SORT = 225;

    private static final int[][] K_HISTO_PAIRS = { //
            { K_HISTO_RED, K_HISTO_BLUE }, //
            { K_HISTO_RED_PRED, K_HISTO_BLUE_PRED }, //
            { K_HISTO_RED_SUB_GREEN, K_HISTO_BLUE_SUB_GREEN }, //
            { K_HISTO_RED_PRED_SUB_GREEN, K_HISTO_BLUE_PRED_SUB_GREEN }, //
            { K_HISTO_RED, K_HISTO_BLUE } };

    /**
     * The result of AnalyzeEntropy.
     *
     * @param minEntropyIx                    the best transform
     * @param redAndBlueAlwaysZero            whether the red and blue components are always zero in the input image
     * @param redAndBlueTransformedAlwaysZero whether the red and blue components are always zero after applying the best
     *                                        transform
     */
    record Entropy(int minEntropyIx, boolean redAndBlueAlwaysZero, boolean redAndBlueTransformedAlwaysZero) {
    }

    /**
     * The result of EncoderAnalyze.
     *
     * @param crunchConfigs                   the configurations to try
     * @param redAndBlueTransformedAlwaysZero as computed by AnalyzeEntropy, false if not computed
     */
    record Result(List<CrunchConfig> crunchConfigs, boolean redAndBlueTransformedAlwaysZero) {

        Result {
            crunchConfigs = List.copyOf(crunchConfigs);
        }
    }

    /**
     * A crunch configuration before its LZ77 sub-configurations are filled in.
     */
    private record Choice(int entropyIdx, int paletteSortingType) {
    }

    private EncoderAnalysis() {
        // static algorithms only
    }

    /**
     * @libwebp src/enc/vp8l_enc.c AddSingleSubGreen
     */
    private static void addSingleSubGreen(int p, int[] r, int[] b) {
        final int green = p >> 8;  // The upper bits are masked away later.
        ++r[((p >> 16) - green) & 0xff];
        ++b[(p - green) & 0xff];
    }

    /**
     * @libwebp src/enc/vp8l_enc.c AddSingle
     */
    private static void addSingle(int p, int[] a, int[] r, int[] g, int[] b) {
        ++a[(p >>> 24) & 0xff];
        ++r[(p >>> 16) & 0xff];
        ++g[(p >>> 8) & 0xff];
        ++b[p & 0xff];
    }

    /**
     * @libwebp src/enc/vp8l_enc.c HashPix
     */
    static int hashPix(int pix) {
        // Note that masking with 0xffffffffu is for preventing an 'unsigned int overflow' warning. Doesn't impact the
        // compiled code.
        return (int) ((((Integer.toUnsignedLong(pix) + (pix >>> 19)) * 0x39c5fba7L) & 0xffffffffL) >>> 24);
    }

    /**
     * Computes whether the red and blue components are always zero in the input image, and whether they are always
     * zero after applying the best transform.
     *
     * @libwebp src/enc/vp8l_enc.c AnalyzeEntropy
     */
    static Entropy analyzeEntropy(int[] argb, int width, int height, int argbStride, boolean usePalette, int paletteSize,
            int[] paletteSorted, int transformBits) {
        Entropy result;
        if (usePalette && paletteSize <= 16) {
            // In the case of small palettes, we pack 2, 4 or 8 pixels together. In practice, small palettes are better
            // than any other transform.
            boolean redAndBlueAlwaysZero = true;
            for (int i = 0; i < paletteSize && redAndBlueAlwaysZero; ++i) {
                redAndBlueAlwaysZero = (paletteSorted[i] & 0x00ff00ff) == 0;
            }
            result = new Entropy(K_PALETTE, redAndBlueAlwaysZero, true);
        } else {
            final int[][] histo = buildHistograms(argb, width, height, argbStride);
            final int minEntropyIx = minEntropyIx(histo, width, height, usePalette, paletteSize, transformBits);
            // Every skipped pixel above equals an earlier pixel (pix_prev or prev_row[x]), so argb[0] together with
            // kHistoRed and kHistoBlue cover all distinct colors in the image.
            boolean redAndBlueAlwaysZero = (argb[0] & 0x00ff00ff) == 0;
            for (int i = 1; redAndBlueAlwaysZero && i < NUM_BUCKETS; ++i) {
                redAndBlueAlwaysZero = (histo[K_HISTO_RED][i] | histo[K_HISTO_BLUE][i]) == 0;
            }
            // Let's check if the histogram of the chosen entropy mode has non-zero red and blue values. If all are
            // zero, we can later skip the cross color optimization.
            final int[] redHisto = histo[K_HISTO_PAIRS[minEntropyIx][0]];
            final int[] blueHisto = histo[K_HISTO_PAIRS[minEntropyIx][1]];
            boolean redAndBlueTransformedAlwaysZero = true;
            for (int i = 1; i < NUM_BUCKETS && redAndBlueTransformedAlwaysZero; ++i) {
                redAndBlueTransformedAlwaysZero = (redHisto[i] | blueHisto[i]) == 0;
            }
            result = new Entropy(minEntropyIx, redAndBlueAlwaysZero, redAndBlueTransformedAlwaysZero);
        }
        return result;
    }

    /**
     * @return the kHistoTotal histograms of the pixels that differ from both their left and top neighbors
     * @libwebp src/enc/vp8l_enc.c part of AnalyzeEntropy
     */
    private static int[][] buildHistograms(int[] argb, int width, int height, int argbStride) {
        final var histo = new int[K_HISTO_TOTAL][NUM_BUCKETS];
        int prevRow = -1;
        int currRow = 0;
        int pixPrev = argb[0];  // Skip the first pixel.
        for (int y = 0; y < height; ++y) {
            for (int x = 0; x < width; ++x) {
                final int pix = argb[currRow + x];
                final int pixDiff = Predictors.subPixels(pix, pixPrev);
                pixPrev = pix;
                if (pixDiff != 0 && (prevRow < 0 || pix != argb[prevRow + x])) {
                    addSingle(pix, histo[K_HISTO_ALPHA], histo[K_HISTO_RED], histo[K_HISTO_GREEN], histo[K_HISTO_BLUE]);
                    addSingle(pixDiff, histo[K_HISTO_ALPHA_PRED], histo[K_HISTO_RED_PRED], histo[K_HISTO_GREEN_PRED],
                            histo[K_HISTO_BLUE_PRED]);
                    addSingleSubGreen(pix, histo[K_HISTO_RED_SUB_GREEN], histo[K_HISTO_BLUE_SUB_GREEN]);
                    addSingleSubGreen(pixDiff, histo[K_HISTO_RED_PRED_SUB_GREEN], histo[K_HISTO_BLUE_PRED_SUB_GREEN]);
                    // Approximate the palette by the entropy of the multiplicative hash.
                    ++histo[K_HISTO_PALETTE][hashPix(pix)];
                }
            }
            prevRow = currRow;
            currRow += argbStride;
        }
        return histo;
    }

    /**
     * @return the EntropyIx with the smallest estimated entropy
     * @libwebp src/enc/vp8l_enc.c part of AnalyzeEntropy
     */
    private static int minEntropyIx(int[][] histo, int width, int height, boolean usePalette, int paletteSize,
            int transformBits) {
        final var entropyComp = new long[K_HISTO_TOTAL];
        final var entropy = new long[K_NUM_ENTROPY_IX];
        final int lastModeToAnalyze = usePalette ? K_PALETTE : K_SPATIAL_SUB_GREEN;
        // Let's add one zero to the predicted histograms. The zeros are removed too efficiently by the pix_diff == 0
        // comparison, at least one of the zeros is likely to exist.
        ++histo[K_HISTO_RED_PRED_SUB_GREEN][0];
        ++histo[K_HISTO_BLUE_PRED_SUB_GREEN][0];
        ++histo[K_HISTO_RED_PRED][0];
        ++histo[K_HISTO_GREEN_PRED][0];
        ++histo[K_HISTO_BLUE_PRED][0];
        ++histo[K_HISTO_ALPHA_PRED][0];
        for (int i = 0; i < K_HISTO_TOTAL; ++i) {
            entropyComp[i] = HistogramCost.bitsEntropy(histo[i], NUM_BUCKETS);
        }
        entropy[K_DIRECT] = entropyComp[K_HISTO_ALPHA] + entropyComp[K_HISTO_RED] + entropyComp[K_HISTO_GREEN]
                + entropyComp[K_HISTO_BLUE];
        entropy[K_SPATIAL] = entropyComp[K_HISTO_ALPHA_PRED] + entropyComp[K_HISTO_RED_PRED]
                + entropyComp[K_HISTO_GREEN_PRED] + entropyComp[K_HISTO_BLUE_PRED];
        entropy[K_SUB_GREEN] = entropyComp[K_HISTO_ALPHA] + entropyComp[K_HISTO_RED_SUB_GREEN]
                + entropyComp[K_HISTO_GREEN] + entropyComp[K_HISTO_BLUE_SUB_GREEN];
        entropy[K_SPATIAL_SUB_GREEN] = entropyComp[K_HISTO_ALPHA_PRED] + entropyComp[K_HISTO_RED_PRED_SUB_GREEN]
                + entropyComp[K_HISTO_GREEN_PRED] + entropyComp[K_HISTO_BLUE_PRED_SUB_GREEN];
        entropy[K_PALETTE] = entropyComp[K_HISTO_PALETTE];

        // When including transforms, there is an overhead in bits from storing them. This overhead is small but matters
        // for small images. For spatial, there are 14 transformations.
        final long tiles = (long) subSampleSize(width, transformBits) * subSampleSize(height, transformBits);
        entropy[K_SPATIAL] += tiles * Integer.toUnsignedLong(FastLog.fastLog2(14));
        // For color transforms: 24 as only 3 channels are considered in a ColorTransformElement.
        entropy[K_SPATIAL_SUB_GREEN] += tiles * Integer.toUnsignedLong(FastLog.fastLog2(24));
        // For palettes, add the cost of storing the palette. We empirically estimate the cost of a compressed entry as
        // 8 bits. The palette is differential-coded when compressed hence a much lower cost than sizeof(uint32_t)*8.
        entropy[K_PALETTE] += (paletteSize * 8L) << LOG_2_PRECISION_BITS;

        int minEntropyIx = K_DIRECT;
        for (int i = K_DIRECT + 1; i <= lastModeToAnalyze; ++i) {
            if (Long.compareUnsigned(entropy[minEntropyIx], entropy[i]) > 0) {
                minEntropyIx = i;
            }
        }
        return minEntropyIx;
    }

    /**
     * Clamp histogram and transform bits.
     *
     * @libwebp src/enc/vp8l_enc.c ClampBits
     */
    static int clampBits(int width, int height, int bitsIn, int minBits, int maxBits, int imageSizeMax) {
        int bits = (bitsIn < minBits) ? minBits : Math.min(bitsIn, maxBits);
        int imageSize = subSampleSize(width, bits) * subSampleSize(height, bits);
        while (bits < maxBits && imageSize > imageSizeMax) {
            ++bits;
            imageSize = subSampleSize(width, bits) * subSampleSize(height, bits);
        }
        // In case the bits reduce the image too much, choose the smallest value setting the histogram image size to 1.
        boolean reduce = true;
        while (reduce && bits > minBits && imageSize == 1) {
            imageSize = subSampleSize(width, bits - 1) * subSampleSize(height, bits - 1);
            if (imageSize != 1) {
                reduce = false;
            } else {
                --bits;
            }
        }
        return bits;
    }

    /**
     * @libwebp src/enc/vp8l_enc.c GetHistoBits
     */
    static int histoBits(int method, boolean usePalette, int width, int height) {
        // Make tile size a function of encoding method (Range: 0 to 6).
        final int histoBits = (usePalette ? 9 : 7) - method;
        return clampBits(width, height, histoBits, MIN_HUFFMAN_BITS, MAX_HUFFMAN_BITS, MAX_HUFF_IMAGE_SIZE);
    }

    /**
     * @libwebp src/enc/vp8l_enc.c GetTransformBits
     */
    static int transformBits(int method, int histoBits) {
        final int maxTransformBits;
        if (method < 4) {
            maxTransformBits = 6;
        } else if (method > 4) {
            maxTransformBits = 4;
        } else {
            maxTransformBits = 5;
        }
        return Math.min(histoBits, maxTransformBits);
    }

    /**
     * Appends one crunch_config per PaletteSorting method compatible with entropy_idx.
     * <ul>
     * <li>MinLA refinements: kPaletteAndSpatial only (they need a predictor).</li>
     * <li>kModifiedZeng: optional (win is small, &lt;~3% of images). Reserved for -z 9.</li>
     * </ul>
     *
     * @libwebp src/enc/vp8l_enc.c AddPaletteSortingConfigs
     */
    private static void addPaletteSortingConfigs(int entropyIdx, boolean includeModifiedZeng, List<Choice> crunchConfigs) {
        for (int sortingMethod = 0; sortingMethod < K_PALETTE_SORTING_NUM; ++sortingMethod) {
            // TODO(vrabaud) kSortedDefault should be tested. It is omitted for now for backward compatibility.
            final boolean skip = sortingMethod == K_UNUSED_PALETTE || sortingMethod == K_SORTED_DEFAULT
                    || (sortingMethod == K_MODIFIED_ZENG && !includeModifiedZeng)
                    || ((sortingMethod == K_MIN_LA_FROM_ZENG || sortingMethod == K_MIN_LA_FROM_DELTA)
                    && entropyIdx != K_PALETTE_AND_SPATIAL);
            if (!skip) {
                crunchConfigs.add(new Choice(entropyIdx, sortingMethod));
            }
        }
    }

    /**
     * Analyzes the image (entropy, num_palettes etc) and sets the palette and the bit sizes of the encoder.
     *
     * @libwebp src/enc/vp8l_enc.c EncoderAnalyze
     */
    static Result encoderAnalyze(Vp8lEncoder enc) {
        final ArgbPicture pic = enc.pic();
        final int width = pic.width();
        final int height = pic.height();
        final WebPConfig config = enc.config();
        final int method = config.method();
        final boolean lowEffort = (config.method() == 0);
        // If set to 0, analyze the cache with the computed cache value. If 1, also analyze with no-cache.
        boolean doNoCache = false;
        boolean redAndBlueTransformedAlwaysZero = false;
        final var choices = new ArrayList<Choice>(CRUNCH_CONFIGS_MAX);
        final int nLz77s;

        // Check whether a palette is possible.
        enc.paletteSize(Palette.colorPalette(pic.argb(), width, height, pic.argbStride(), enc.paletteSorted()));
        final boolean usePalette = (enc.paletteSize() <= MAX_PALETTE_SIZE);
        if (!usePalette) {
            enc.paletteSize(0);
        }

        if (usePalette && enc.paletteSize() == 1) {
            return oneColorConfig(enc);
        }

        // Empirical bit sizes.
        enc.histoBits(histoBits(method, usePalette, pic.width(), pic.height()));
        final int transformBits = transformBits(method, enc.histoBits());
        enc.predictorTransformBits(transformBits);
        enc.crossColorTransformBits(transformBits);

        if (lowEffort) {
            // AnalyzeEntropy is somewhat slow.
            choices.add(new Choice(usePalette ? K_PALETTE : K_SPATIAL_SUB_GREEN, usePalette ? K_SORTED_DEFAULT : K_UNUSED_PALETTE));
            nLz77s = 1;
        } else {
            // Try out multiple LZ77 on images with few colors.
            nLz77s = (enc.paletteSize() > 0 && enc.paletteSize() <= 16) ? 2 : 1;
            final Entropy entropy = analyzeEntropy(pic.argb(), width, height, pic.argbStride(), usePalette, enc.paletteSize(),
                    enc.paletteSorted(), transformBits);
            redAndBlueTransformedAlwaysZero = entropy.redAndBlueTransformedAlwaysZero();
            if (method == 6 && config.quality() == 100) {
                doNoCache = true;
                // Go brute force on all transforms.
                bruteForceChoices(usePalette, entropy.redAndBlueAlwaysZero(), choices);
            } else {
                // Only choose the guessed best transform.
                choices.add(new Choice(entropy.minEntropyIx(), usePalette ? K_MINIMIZE_DELTA : K_UNUSED_PALETTE));
                if (method >= 4 && config.quality() >= 50) {
                    if (method == 5) {
                        // Test with and without color cache.
                        doNoCache = true;
                    }
                    if (usePalette && (entropy.minEntropyIx() == K_PALETTE
                            || enc.paletteSize() >= MIN_PALETTE_SIZE_FOR_SPATIAL_SORT)) {
                        addPaletteSortingConfigs(K_PALETTE_AND_SPATIAL, false, choices);
                    }
                }
            }
        }
        // Fill in the different LZ77s.
        final var subConfigs = new ArrayList<CrunchConfig.SubConfig>(CRUNCH_SUBCONFIGS_MAX);
        for (int j = 0; j < nLz77s; ++j) {
            subConfigs.add(new CrunchConfig.SubConfig((j == 0) ? K_LZ77_STANDARD | K_LZ77_RLE : K_LZ77_BOX, doNoCache));
        }
        final var crunchConfigs = new ArrayList<CrunchConfig>(choices.size());
        for (Choice choice : choices) {
            crunchConfigs.add(new CrunchConfig(choice.entropyIdx(), choice.paletteSortingType(), subConfigs));
        }
        return new Result(crunchConfigs, redAndBlueTransformedAlwaysZero);
    }

    /**
     * Encode 1-color images directly as pure literals (kLZ77None): kSubGreen for gray with G > 1 (zeros out R and B to
     * save 11 bits -> 30 bytes), and kDirect otherwise (28..32 bytes).
     *
     * @libwebp src/enc/vp8l_enc.c part of EncoderAnalyze
     */
    private static Result oneColorConfig(Vp8lEncoder enc) {
        final int c = enc.paletteSorted()[0];
        final int g = (c >> 8) & 0xff;
        final boolean isGray = ((c >> 16) & 0xff) == g && (c & 0xff) == g && g > 1;
        final var subConfig = new CrunchConfig.SubConfig(K_LZ77_NONE, false);
        enc.histoBits(MAX_HUFFMAN_BITS);
        enc.predictorTransformBits(MAX_TRANSFORM_BITS);
        enc.crossColorTransformBits(MAX_TRANSFORM_BITS);
        return new Result(List.of(new CrunchConfig(isGray ? K_SUB_GREEN : K_DIRECT, K_UNUSED_PALETTE, List.of(subConfig))), isGray);
    }

    /**
     * @libwebp src/enc/vp8l_enc.c part of EncoderAnalyze
     */
    private static void bruteForceChoices(boolean usePalette, boolean redAndBlueAlwaysZero, List<Choice> choices) {
        for (int i = 0; i < K_NUM_ENTROPY_IX; ++i) {
            // Subtracting green when red and blue are already always 0 only duplicates the negated green channel into
            // red and blue.
            final boolean skip = (i == K_SUB_GREEN || i == K_SPATIAL_SUB_GREEN) && redAndBlueAlwaysZero;
            final boolean isPalette = i == K_PALETTE || i == K_PALETTE_AND_SPATIAL;
            // We can only apply kPalette or kPaletteAndSpatial if we can indeed use a palette.
            if (!skip && (!isPalette || usePalette)) {
                if (usePalette && isPalette) {
                    addPaletteSortingConfigs(i, true, choices);
                } else {
                    choices.add(new Choice(i, K_UNUSED_PALETTE));
                }
            }
        }
    }
}
