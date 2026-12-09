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
 * Ported from libwebp src/enc/vp8l_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import java.util.Arrays;
import java.util.List;

import com.soberlemur.webp.WebPConfig;
import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.Vp8lBitWriter;
import com.soberlemur.webp.internal.encode.EncodeStats;
import com.soberlemur.webp.internal.encode.Progress;
import com.soberlemur.webp.internal.lossless.dsp.FastLog;
import com.soberlemur.webp.internal.picture.ArgbPicture;

import static com.soberlemur.webp.internal.FormatConstants.MAX_PALETTE_SIZE;
import static com.soberlemur.webp.internal.lossless.BackwardReferences.MAX_COLOR_CACHE_BITS;
import static com.soberlemur.webp.internal.lossless.EncoderAnalysis.K_PALETTE;
import static com.soberlemur.webp.internal.lossless.EncoderAnalysis.K_PALETTE_AND_SPATIAL;
import static com.soberlemur.webp.internal.lossless.EncoderAnalysis.K_SPATIAL;
import static com.soberlemur.webp.internal.lossless.EncoderAnalysis.K_SPATIAL_SUB_GREEN;
import static com.soberlemur.webp.internal.lossless.EncoderAnalysis.K_SUB_GREEN;
import static com.soberlemur.webp.internal.lossless.PaletteSorter.K_PALETTE_SORTING_NUM;
import static com.soberlemur.webp.internal.lossless.Vp8lEncoder.K_ENCODER_NEAR_LOSSLESS;
import static com.soberlemur.webp.internal.lossless.Vp8lEncoder.K_ENCODER_NONE;
import static com.soberlemur.webp.internal.lossless.Vp8lEncoder.K_ENCODER_PALETTE;

/**
 * Tries each crunch configuration and keeps the smallest bitstream. Only the {@code thread_level == 0} path is ported:
 * the side thread of libwebp gets the last configurations and wins only when strictly smaller, which gives the same
 * bitstream as trying all configurations in order.
 */
public final class CrunchLoop {

    /**
     * The state EncodeStreamHook keeps across crunch configurations.
     */
    private static final class State {
        private final int bytePosition;
        private final Vp8lBitWriter.Mark bwInit;
        private final Vp8lBitWriter bwBest;
        private long bestSize = -1L;  // ~(size_t)0
        private final int[][] testedPalettes = new int[K_PALETTE_SORTING_NUM][MAX_PALETTE_SIZE];
        private int numTestedPalettes;

        State(Vp8lBitWriter bw) {
            this.bytePosition = bw.numBytes();
            this.bwInit = bw.mark();
            this.bwBest = new Vp8lBitWriter(bw.maxBufferSize());
        }
    }

    private CrunchLoop() {
        // static algorithms only
    }

    /**
     * Encodes the main image stream of {@code picture} into {@code bwMain}, after the image size and alpha header.
     *
     * @param hook  the progress hook, or null
     * @param stats receives the lossless statistics, or null
     * @libwebp src/enc/vp8l_enc.c VP8LEncodeStream
     */
    public static void encodeStream(WebPConfig config, ArgbPicture picture, Vp8lBitWriter bwMain, Progress.Hook hook, EncodeStats stats)
            throws WebPEncodingException {
        final var encMain = new Vp8lEncoder(config, picture);
        // Analyze image (entropy, num_palettes etc)
        final EncoderAnalysis.Result analysis = EncoderAnalysis.encoderAnalyze(encMain);
        encMain.init();
        encodeStreamHook(config, picture, bwMain, encMain, analysis.crunchConfigs(), analysis.redAndBlueTransformedAlwaysZero(), stats,
                hook);
    }

    /**
     * @libwebp src/enc/vp8l_enc.c EncodeStreamHook
     */
    static void encodeStreamHook(WebPConfig config, ArgbPicture picture, Vp8lBitWriter bw, Vp8lEncoder enc, List<CrunchConfig> crunchConfigs,
            boolean redAndBlueTransformedAlwaysZero, EncodeStats stats, Progress.Hook hook) throws WebPEncodingException {
        final int numCrunchConfigs = crunchConfigs.size();
        final var progress = new Progress(hook);
        progress.percent(2);  // for WebPProgressHook
        final var state = new State(bw);

        // Can't fail: bwBest has the limit of bw, which holds no more than that. libwebp gets here only when an allocation
        // fails.
        if (!state.bwBest.init(0) || (numCrunchConfigs > 1 && !bw.cloneInto(state.bwBest))) {
            throw new WebPEncodingException(WebPEncodingError.OUT_OF_MEMORY);
        }

        for (int idx = 0; idx < numCrunchConfigs; ++idx) {
            final int entropyIdx = crunchConfigs.get(idx).entropyIdx();
            int remainingPercent = 97 / numCrunchConfigs;
            enc.usePalette((entropyIdx == K_PALETTE) || (entropyIdx == K_PALETTE_AND_SPATIAL));
            enc.useSubtractGreen((entropyIdx == K_SUB_GREEN) || (entropyIdx == K_SPATIAL_SUB_GREEN));
            enc.usePredict((entropyIdx == K_SPATIAL) || (entropyIdx == K_SPATIAL_SUB_GREEN) || (entropyIdx == K_PALETTE_AND_SPATIAL));
            // When using a palette, R/B==0, hence no need to test for cross-color.
            if (config.method() == 0 || enc.usePalette()) {
                enc.useCrossColor(false);
            } else {
                enc.useCrossColor(!redAndBlueTransformedAlwaysZero && enc.usePredict());
            }
            // Reset any parameter in the encoder that is set in the previous iteration.
            enc.cacheBits(0);
            enc.refs()[0].clear();
            enc.refs()[1].clear();

            // Apply near-lossless preprocessing.
            final boolean useNearLossless = (config.nearLossless() < 100) && !enc.usePalette() && !enc.usePredict();
            if (useNearLossless) {
                enc.allocateTransformBuffer(picture.width(), picture.height());
                if (enc.argbContent() != K_ENCODER_NEAR_LOSSLESS) {
                    NearLossless.applyNearLossless(picture.width(), picture.height(), picture.argb(), picture.argbStride(),
                            config.nearLossless(), enc.argb());
                }
                enc.argbContent(K_ENCODER_NEAR_LOSSLESS);
            } else {
                enc.argbContent(K_ENCODER_NONE);
            }

            // Encode palette
            boolean isDuplicate = false;
            if (enc.usePalette()) {
                PaletteSorter.paletteSort(crunchConfigs.get(idx).paletteSortingType(),
                        new PaletteSorter.Picture(picture.argb(), picture.width(), picture.height(), picture.argbStride()),
                        enc.paletteSorted(), enc.paletteSize(), enc.palette());
                if (idx == 0 || crunchConfigs.get(idx).entropyIdx() != crunchConfigs.get(idx - 1).entropyIdx()) {
                    state.numTestedPalettes = 0;
                }
                isDuplicate = isTestedPalette(state, enc);
                if (isDuplicate) {
                    progress.report(progress.percent() + remainingPercent);
                } else {
                    System.arraycopy(enc.palette(), 0, state.testedPalettes[state.numTestedPalettes], 0, enc.paletteSize());
                    ++state.numTestedPalettes;
                    final int percentRange = remainingPercent / 4;
                    PaletteEncoder.encodePalette(bw, config.method() == 0, enc, percentRange, progress);
                    remainingPercent -= percentRange;
                    PaletteEncoder.mapImageFromPalette(enc);
                    // If using a color cache, do not have it bigger than the number of colors.
                    if (enc.paletteSize() < (1 << MAX_COLOR_CACHE_BITS)) {
                        enc.cacheBits(FastLog.bitsLog2Floor(enc.paletteSize()) + 1);
                    }
                }
            }
            if (!isDuplicate) {
                crunch(config, picture, bw, enc, crunchConfigs.get(idx), stats, progress, state, remainingPercent);
                // Reset the bit writer for the following iteration if any.
                if (numCrunchConfigs > 1) {
                    bw.reset(state.bwInit);
                }
            }
        }
        state.bwBest.swap(bw);
    }

    /**
     * @return true if the palette of {@code enc} was already tried for the current entropy index
     * @libwebp src/enc/vp8l_enc.c part of EncodeStreamHook
     */
    private static boolean isTestedPalette(State state, Vp8lEncoder enc) {
        boolean isDuplicate = false;
        final int size = enc.paletteSize();
        for (int p = 0; p < state.numTestedPalettes && !isDuplicate; ++p) {
            isDuplicate = Arrays.equals(state.testedPalettes[p], 0, size, enc.palette(), 0, size);
        }
        return isDuplicate;
    }

    /**
     * Applies the transforms, writes the transform data, encodes the transformed image and keeps the bitstream if it
     * is the smallest so far.
     *
     * @libwebp src/enc/vp8l_enc.c part of EncodeStreamHook
     */
    private static void crunch(WebPConfig config, ArgbPicture picture, Vp8lBitWriter bw, Vp8lEncoder enc, CrunchConfig crunchConfig,
            EncodeStats stats, Progress progress, State state, int remainingPercentIn) throws WebPEncodingException {
        final int quality = (int) config.quality();
        final boolean lowEffort = (config.method() == 0);
        final int height = picture.height();
        int remainingPercent = remainingPercentIn;
        int predictorTransformBits = 0;
        int crossColorTransformBits = 0;
        // In case image is not packed.
        if (enc.argbContent() != K_ENCODER_NEAR_LOSSLESS && enc.argbContent() != K_ENCODER_PALETTE) {
            enc.makeInputImageCopy();
        }

        // Apply transforms and write transform data.
        if (enc.useSubtractGreen()) {
            TransformWriter.applySubtractGreen(enc, enc.currentWidth(), height, bw);
        }
        if (enc.usePredict()) {
            final int percentRange = remainingPercent / 3;
            predictorTransformBits = TransformWriter.applyPredictFilter(enc, enc.currentWidth(), height, quality, lowEffort,
                    enc.useSubtractGreen(), bw, percentRange, progress);
            remainingPercent -= percentRange;
        }
        if (enc.useCrossColor()) {
            final int percentRange = remainingPercent / 2;
            crossColorTransformBits = TransformWriter.applyCrossColorFilter(enc, enc.currentWidth(), height, quality, lowEffort, bw,
                    percentRange, progress);
            remainingPercent -= percentRange;
        }
        bw.putBits(0, 1);  // No more transforms.

        // Encode and write the transformed image.
        final ImageEncoder.Result result = ImageEncoder.encodeImageInternal(bw, enc.argb(), enc.hashChain(), enc.refs(),
                enc.currentWidth(), height, quality, lowEffort, crunchConfig, enc.cacheBits(), enc.histoBits(), state.bytePosition,
                progress, remainingPercent);
        enc.cacheBits(result.cacheBits());

        // If we are better than what we already have.
        if (Long.compareUnsigned(bw.numBytes(), state.bestSize) < 0) {
            state.bestSize = bw.numBytes();
            // Store the BitWriter.
            bw.swap(state.bwBest);
            // Update the stats.
            if (stats != null) {
                int features = 0;
                if (enc.usePredict()) {
                    features |= 1;
                }
                if (enc.useCrossColor()) {
                    features |= 2;
                }
                if (enc.useSubtractGreen()) {
                    features |= 4;
                }
                if (enc.usePalette()) {
                    features |= 8;
                }
                stats.losslessFeatures(features);
                stats.histogramBits(enc.histoBits());
                stats.transformBits(predictorTransformBits);
                stats.crossColorTransformBits(crossColorTransformBits);
                stats.cacheBits(enc.cacheBits());
                stats.paletteSize(enc.paletteSize());
                stats.losslessSize((int) (state.bestSize - state.bytePosition));
                stats.losslessHdrSize(result.hdrSize());
                stats.losslessDataSize(result.dataSize());
            }
        }
    }
}
