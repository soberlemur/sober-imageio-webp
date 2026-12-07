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
 * Ported from libwebp src/enc/vp8l_enc.c, src/enc/vp8li_enc.h, src/enc/backward_references_enc.h. In this repository
 * libwebp's COPYING, PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed
 * under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import com.soberlemur.webp.WebPConfig;
import com.soberlemur.webp.internal.picture.ArgbPicture;

import static com.soberlemur.webp.internal.FormatConstants.MAX_PALETTE_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.MIN_TRANSFORM_BITS;
import static com.soberlemur.webp.internal.lossless.HistogramClustering.subSampleSize;

/**
 * The lossless encoder state. C's single {@code transform_mem} allocation holds three arrays here ({@code argb}, the
 * predictor scratch and {@code transform_data}, DESIGN.md §3.3): no reader crosses their boundaries and the predictor
 * reads only scratch cells it wrote in the same call. C's capacity accounting is kept because a reallocation resets
 * {@code argb_content}.
 *
 * @libwebp src/enc/vp8li_enc.h VP8LEncoder
 */
final class Vp8lEncoder {

    // VP8LEncoderARGBContent
    static final int K_ENCODER_NONE = 0;
    static final int K_ENCODER_ARGB = 1;
    static final int K_ENCODER_NEAR_LOSSLESS = 2;
    static final int K_ENCODER_PALETTE = 3;

    private static final int MAX_REFS_BLOCK_PER_IMAGE = 16;
    private static final int WEBP_ALIGN_CST = 31;

    private final WebPConfig config;  // user configuration and parameters
    private final ArgbPicture pic;  // input picture.

    private int[] argb = new int[0];  // Transformed argb image data.
    private int argbContent;  // Content type of the argb buffer.
    private PredictorTransform.Scratch argbScratch;  // Scratch memory for argb rows (used for prediction).
    private int[] transformData = new int[0];  // Scratch memory for transform data.
    private long transformMemSize;  // Currently allocated memory size.

    private int currentWidth;  // Corresponds to packed image width.

    // Encoding parameters derived from quality parameter.
    private int histoBits;
    private int predictorTransformBits;  // <= MAX_TRANSFORM_BITS
    private int crossColorTransformBits;  // <= MAX_TRANSFORM_BITS
    private int cacheBits;  // If equal to 0, don't use color cache.

    // Encoding parameters derived from image characteristics.
    private boolean useCrossColor;
    private boolean useSubtractGreen;
    private boolean usePredict;
    private boolean usePalette;
    private int paletteSize;
    private final int[] palette = new int[MAX_PALETTE_SIZE];
    // Sorted version of palette for cache purposes.
    private final int[] paletteSorted = new int[MAX_PALETTE_SIZE];

    // Some 'scratch' (potentially large) objects.
    private final BackwardRefs[] refs = new BackwardRefs[4];  // Backward Refs array for temporaries.
    private HashChain hashChain;  // HashChain data for constructing backward references.

    /**
     * @libwebp src/enc/vp8l_enc.c VP8LEncoderNew
     */
    Vp8lEncoder(WebPConfig config, ArgbPicture picture) {
        this.config = config;
        this.pic = picture;
        this.argbContent = K_ENCODER_NONE;
    }

    /**
     * @libwebp src/enc/vp8l_enc.c EncoderInit
     */
    void init() {
        final int pixCnt = pic.width() * pic.height();
        // we round the block size up, so we're guaranteed to have at most MAX_REFS_BLOCK_PER_IMAGE blocks used:
        final int refsBlockSize = (pixCnt - 1) / MAX_REFS_BLOCK_PER_IMAGE + 1;
        hashChain = new HashChain(pixCnt);
        for (int i = 0; i < 4; ++i) {
            refs[i] = new BackwardRefs(refsBlockSize);
        }
    }

    /**
     * Allocates the memory for argb (W x H) buffer, 2 rows of context for prediction and transform data. Flags
     * influencing the memory allocated: enc->transform_bits, enc->use_predict, enc->use_cross_color.
     *
     * @libwebp src/enc/vp8l_enc.c AllocateTransformBuffer
     */
    void allocateTransformBuffer(int width, int height) {
        final long imageSize = (long) width * height;
        // VP8LResidualImage needs room for 2 scanlines of uint32 pixels with an extra pixel in each, plus 2 regular
        // scanlines of bytes.
        final long argbScratchSize = usePredict ? (width + 1) * 2L + (width * 2L + 4 - 1) / 4 : 0;
        final long transformDataSize = (usePredict || useCrossColor)
                ? (long) subSampleSize(width, MIN_TRANSFORM_BITS) * subSampleSize(height, MIN_TRANSFORM_BITS)
                : 0;
        final long maxAlignmentInWords = (WEBP_ALIGN_CST + 4 - 1) / 4;
        final long memSize = imageSize + maxAlignmentInWords + argbScratchSize + maxAlignmentInWords + transformDataSize;
        if (transformMemSize == 0 || memSize > transformMemSize) {
            clearTransformBuffer();
            transformMemSize = memSize;
            argbContent = K_ENCODER_NONE;
        }
        if (argb.length < imageSize) {
            argb = new int[(int) imageSize];
        }
        if (usePredict && (argbScratch == null || argbScratch.width() != width)) {
            argbScratch = new PredictorTransform.Scratch(width);
        }
        if (transformData.length < transformDataSize) {
            transformData = new int[(int) transformDataSize];
        }
        currentWidth = width;
    }

    /**
     * @libwebp src/enc/vp8l_enc.c ClearTransformBuffer
     */
    private void clearTransformBuffer() {
        transformMemSize = 0;
    }

    /**
     * @libwebp src/enc/vp8l_enc.c MakeInputImageCopy
     */
    void makeInputImageCopy() {
        final int width = pic.width();
        final int height = pic.height();
        allocateTransformBuffer(width, height);
        if (argbContent != K_ENCODER_ARGB) {
            int dst = 0;
            int src = 0;
            for (int y = 0; y < height; ++y) {
                System.arraycopy(pic.argb(), src, argb, dst, width);
                dst += width;
                src += pic.argbStride();
            }
            argbContent = K_ENCODER_ARGB;
        }
    }

    WebPConfig config() {
        return config;
    }

    ArgbPicture pic() {
        return pic;
    }

    int[] argb() {
        return argb;
    }

    int argbContent() {
        return argbContent;
    }

    void argbContent(int argbContent) {
        this.argbContent = argbContent;
    }

    PredictorTransform.Scratch argbScratch() {
        return argbScratch;
    }

    int[] transformData() {
        return transformData;
    }

    int currentWidth() {
        return currentWidth;
    }

    int histoBits() {
        return histoBits;
    }

    void histoBits(int histoBits) {
        this.histoBits = histoBits;
    }

    int predictorTransformBits() {
        return predictorTransformBits;
    }

    void predictorTransformBits(int bits) {
        this.predictorTransformBits = bits;
    }

    int crossColorTransformBits() {
        return crossColorTransformBits;
    }

    void crossColorTransformBits(int bits) {
        this.crossColorTransformBits = bits;
    }

    int cacheBits() {
        return cacheBits;
    }

    void cacheBits(int cacheBits) {
        this.cacheBits = cacheBits;
    }

    boolean useCrossColor() {
        return useCrossColor;
    }

    void useCrossColor(boolean useCrossColor) {
        this.useCrossColor = useCrossColor;
    }

    boolean useSubtractGreen() {
        return useSubtractGreen;
    }

    void useSubtractGreen(boolean useSubtractGreen) {
        this.useSubtractGreen = useSubtractGreen;
    }

    boolean usePredict() {
        return usePredict;
    }

    void usePredict(boolean usePredict) {
        this.usePredict = usePredict;
    }

    boolean usePalette() {
        return usePalette;
    }

    void usePalette(boolean usePalette) {
        this.usePalette = usePalette;
    }

    int paletteSize() {
        return paletteSize;
    }

    void paletteSize(int paletteSize) {
        this.paletteSize = paletteSize;
    }

    int[] palette() {
        return palette;
    }

    int[] paletteSorted() {
        return paletteSorted;
    }

    BackwardRefs[] refs() {
        return refs;
    }

    HashChain hashChain() {
        return hashChain;
    }
}
