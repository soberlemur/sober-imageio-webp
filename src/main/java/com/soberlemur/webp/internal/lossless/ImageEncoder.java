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

import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.Progress;
import com.soberlemur.webp.internal.bits.Vp8lBitWriter;
import com.soberlemur.webp.internal.lossless.dsp.PrefixCodes;

import static com.soberlemur.webp.internal.FormatConstants.CODE_LENGTH_CODES;
import static com.soberlemur.webp.internal.FormatConstants.MIN_HUFFMAN_BITS;
import static com.soberlemur.webp.internal.FormatConstants.NUM_LENGTH_CODES;
import static com.soberlemur.webp.internal.lossless.BackwardReferences.K_LZ77_NONE;
import static com.soberlemur.webp.internal.lossless.BackwardReferences.K_LZ77_RLE;
import static com.soberlemur.webp.internal.lossless.BackwardReferences.K_LZ77_STANDARD;
import static com.soberlemur.webp.internal.lossless.BackwardReferences.MAX_COLOR_CACHE_BITS;
import static com.soberlemur.webp.internal.lossless.EncoderAnalysis.MAX_HUFFMAN_BITS;
import static com.soberlemur.webp.internal.lossless.HistogramClustering.subSampleSize;

/**
 * Encodes an ARGB image (main image, transform image or histogram image) as entropy-coded references.
 */
final class ImageEncoder {

    private static final int[] LITERAL_ORDER = { 1, 2, 0, 3 };
    private static final int[] K_CHANNEL_SHIFTS = { 8, 16, 0, 24 };

    /**
     * The outputs of EncodeImageInternal.
     *
     * @param cacheBits the color cache bits of the smallest encoding
     * @param hdrSize   the size of its header (Huffman image and codes)
     * @param dataSize  the size of its entropy-coded data
     */
    record Result(int cacheBits, int hdrSize, int dataSize) {
    }

    private ImageEncoder() {
        // static algorithms only
    }

    /**
     * @libwebp src/enc/vp8l_enc.c StoreImageToBitMask
     */
    static void storeImageToBitMask(Vp8lBitWriter bw, int width, int histoBits, BackwardRefs refs, int[] histogramSymbols,
            HuffmanTreeCode[] huffmanCodes) throws WebPEncodingException {
        final int histoXsize = histoBits != 0 ? subSampleSize(width, histoBits) : 1;
        final int tileMask = (histoBits == 0) ? 0 : -(1 << histoBits);
        // x and y trace the position in the image.
        int x = 0;
        int y = 0;
        int tileX = x & tileMask;
        int tileY = y & tileMask;
        int histogramIx = (histogramSymbols[0] >> 8) & 0xffff;
        int codes = 5 * histogramIx;
        for (int i = 0; i < refs.size(); ++i) {
            final long v = refs.get(i);
            if ((tileX != (x & tileMask)) || (tileY != (y & tileMask))) {
                tileX = x & tileMask;
                tileY = y & tileMask;
                histogramIx = (histogramSymbols[(y >> histoBits) * histoXsize + (x >> histoBits)] >> 8) & 0xffff;
                codes = 5 * histogramIx;
            }
            if (PixOrCopy.isLiteral(v)) {
                for (int k = 0; k < 4; ++k) {
                    final int code = PixOrCopy.literal(v, LITERAL_ORDER[k]);
                    HuffmanCodeWriter.writeHuffmanCode(bw, huffmanCodes[codes + k], code);
                }
            } else if (PixOrCopy.isCacheIdx(v)) {
                final int code = PixOrCopy.cacheIdx(v);
                final int literalIx = 256 + NUM_LENGTH_CODES + code;
                HuffmanCodeWriter.writeHuffmanCode(bw, huffmanCodes[codes], literalIx);
            } else {
                final int distance = PixOrCopy.distance(v);
                final int len = PixOrCopy.length(v);
                HuffmanCodeWriter.writeHuffmanCodeWithExtraBits(bw, huffmanCodes[codes], 256 + PrefixCodes.code(len),
                        PrefixCodes.extraBitsValue(len), PrefixCodes.extraBits(len));
                // Don't write the distance with the extra bits code since the distance can be up to 18 bits of extra
                // bits, and the prefix 15 bits, totaling to 33, and our PutBits only supports up to 32 bits.
                HuffmanCodeWriter.writeHuffmanCode(bw, huffmanCodes[codes + 4], PrefixCodes.code(distance));
                bw.putBits(PrefixCodes.extraBitsValue(distance), PrefixCodes.extraBits(distance));
            }
            x += PixOrCopy.length(v);
            while (x >= width) {
                x -= width;
                ++y;
            }
        }
        if (bw.error()) {
            throw new WebPEncodingException(WebPEncodingError.OUT_OF_MEMORY);
        }
    }

    /**
     * Special case of EncodeImageInternal() for cache-bits=0, histo_bits=31.
     *
     * @param refsArray two backward refs, the first receives the references
     * @libwebp src/enc/vp8l_enc.c EncodeImageNoHuffman
     */
    static void encodeImageNoHuffman(Vp8lBitWriter bw, int[] argb, HashChain hashChain, BackwardRefs[] refsArray, int width,
            int height, int quality, boolean lowEffort, Progress progress, int percentRange) throws WebPEncodingException {
        final var histogramSymbols = new int[1];  // only one tree, one symbol
        final var huffTree = new HuffmanTree(3 * CODE_LENGTH_CODES);

        // Calculate backward references from ARGB image.
        hashChain.fill(quality, argb, width, height, lowEffort, progress, percentRange / 2);
        final int cacheBits = BackwardReferences.getBackwardReferences(width, height, argb, quality, false,
                K_LZ77_STANDARD | K_LZ77_RLE, 0, false, hashChain, refsArray, progress, percentRange - percentRange / 2);
        final BackwardRefs refs = refsArray[0];
        final var histogramImage = new HistogramSet(1, cacheBits);
        histogramImage.clear();

        // Build histogram image and symbols from backward references.
        histogramImage.histogram(0).storeRefs(refs, false, 0);

        // Create Huffman bit lengths and codes for each histogram image.
        final HuffmanTreeCode[] huffmanCodes = HuffmanCodeWriter.huffBitLengthsAndCodes(histogramImage);

        // No color cache, no Huffman image.
        bw.putBits(0, 1);

        // Find maximum number of symbols for the huffman tree-set.
        int maxTokens = 0;
        for (int i = 0; i < 5; ++i) {
            maxTokens = Math.max(maxTokens, huffmanCodes[i].numSymbols());
        }
        final var tokens = new HuffmanTreeTokens(maxTokens);

        // Store Huffman codes.
        for (int i = 0; i < 5; ++i) {
            HuffmanCodeWriter.storeHuffmanCode(bw, huffTree, tokens, huffmanCodes[i]);
            HuffmanCodeWriter.clearHuffmanTreeIfOnlyOneSymbol(huffmanCodes[i]);
        }

        // Store actual literals.
        storeImageToBitMask(bw, width, 0, refs, histogramSymbols, huffmanCodes);
    }

    /**
     * Encodes the image with each LZ77 sub-configuration, with and without color cache if requested, and keeps the
     * smallest result in {@code bw}.
     *
     * @param refsArray   four backward refs used as temporaries
     * @param cacheBitsIn if different from zero, the cache bits set during the palette analysis
     * @libwebp src/enc/vp8l_enc.c EncodeImageInternal
     */
    static Result encodeImageInternal(Vp8lBitWriter bw, int[] argb, HashChain hashChain, BackwardRefs[] refsArray, int width,
            int height, int quality, boolean lowEffort, CrunchConfig config, int cacheBitsIn, int histogramBitsIn,
            int initBytePosition, Progress progress, int percentRangeIn) throws WebPEncodingException {
        if (config.subConfigs().size() == 1 && config.subConfigs().getFirst().lz77() == K_LZ77_NONE) {
            return encodeOneColorImage(bw, argb[0], initBytePosition, progress, percentRangeIn);
        }
        final int histogramImageXysize = subSampleSize(width, histogramBitsIn) * subSampleSize(height, histogramBitsIn);
        int remainingPercent = percentRangeIn;
        int percentStart = progress.percent();
        final var huffTree = new HuffmanTree(3 * CODE_LENGTH_CODES);
        final var histogramArgb = new int[histogramImageXysize];
        final Vp8lBitWriter.Mark bwInit = bw.mark();
        final var bwBest = new Vp8lBitWriter(bw.maxBufferSize());
        long bwSizeBest = -1L;  // ~(size_t)0
        // This and the clone below can't fail: bwBest has the limit of bw, which holds no more than that. libwebp gets
        // here only when an allocation fails.
        if (!bwBest.init(0)) {
            throw new WebPEncodingException(WebPEncodingError.OUT_OF_MEMORY);
        }
        // histogram image hash chain
        final var hashChainHistogram = new HashChain(histogramImageXysize);
        final BackwardRefs[] histogramRefs = Arrays.copyOfRange(refsArray, 2, 4);
        Result result = new Result(cacheBitsIn, 0, 0);

        final int percentRange = remainingPercent / 5;
        hashChain.fill(quality, argb, width, height, lowEffort, progress, percentRange);
        percentStart += percentRange;
        remainingPercent -= percentRange;

        // If the value is different from zero, it has been set during the palette analysis.
        final int cacheBitsInit = (cacheBitsIn == 0) ? MAX_COLOR_CACHE_BITS : cacheBitsIn;
        // If several iterations will happen, clone into bw_best.
        if ((config.subConfigs().size() > 1 || config.subConfigs().getFirst().doNoCache()) && !bw.cloneInto(bwBest)) {
            throw new WebPEncodingException(WebPEncodingError.OUT_OF_MEMORY);
        }

        for (CrunchConfig.SubConfig subConfig : config.subConfigs()) {
            int iRemainingPercent = remainingPercent / config.subConfigs().size();
            int iPercentRange = iRemainingPercent / 4;
            iRemainingPercent -= iPercentRange;

            final int cacheBitsBest = BackwardReferences.getBackwardReferences(width, height, argb, quality, lowEffort, subConfig.lz77(),
                    cacheBitsInit, subConfig.doNoCache(), hashChain, refsArray, progress, iPercentRange);

            // Speed-up: no need to study the no-cache case if it was already studied in i_cache == 0.
            for (int iCache = 0; iCache < (subConfig.doNoCache() ? 2 : 1) && !(iCache == 1 && cacheBitsBest == 0); ++iCache) {
                final int cacheBitsTmp = (iCache == 0) ? cacheBitsBest : 0;
                int histogramBits = histogramBitsIn;

                // Reset the bit writer for this iteration.
                bw.reset(bwInit);

                // Build histogram image and symbols from backward references.
                iPercentRange = iRemainingPercent / 3;
                iRemainingPercent -= iPercentRange;
                final HistogramSet histogramImage = HistogramClustering.histoImageSymbols(width, height, refsArray[iCache], quality,
                        lowEffort, histogramBits, cacheBitsTmp, histogramArgb, progress, iPercentRange);
                // Create Huffman bit lengths and codes for each histogram image.
                final HuffmanTreeCode[] huffmanCodes = HuffmanCodeWriter.huffBitLengthsAndCodes(histogramImage);

                // Color Cache parameters.
                if (cacheBitsTmp > 0) {
                    bw.putBits(1, 1);
                    bw.putBits(cacheBitsTmp, 4);
                } else {
                    bw.putBits(0, 1);
                }

                // Huffman image + meta huffman.
                int histogramImageSize = 0;
                for (int i = 0; i < histogramImageXysize; ++i) {
                    if (Integer.compareUnsigned(histogramArgb[i], histogramImageSize) >= 0) {
                        histogramImageSize = histogramArgb[i] + 1;
                    }
                    histogramArgb[i] <<= 8;
                }

                final boolean writeHistogramImage = Integer.compareUnsigned(histogramImageSize, 1) > 0;
                bw.putBits(writeHistogramImage ? 1 : 0, 1);
                if (writeHistogramImage) {
                    histogramBits = PredictorTransform.optimizeSampling(histogramArgb, width, height, histogramBitsIn, MAX_HUFFMAN_BITS);
                    bw.putBits(histogramBits - MIN_HUFFMAN_BITS, 3);
                    iPercentRange = iRemainingPercent / 2;
                    iRemainingPercent -= iPercentRange;
                    encodeImageNoHuffman(bw, histogramArgb, hashChainHistogram, histogramRefs, subSampleSize(width, histogramBits),
                            subSampleSize(height, histogramBits), quality, lowEffort, progress, iPercentRange);
                }

                // Store Huffman codes.
                // Find maximum number of symbols for the huffman tree-set.
                int maxTokens = 0;
                for (int i = 0; i < 5 * histogramImageSize; ++i) {
                    maxTokens = Math.max(maxTokens, huffmanCodes[i].numSymbols());
                }
                final var tokens = new HuffmanTreeTokens(maxTokens);
                for (int i = 0; i < 5 * histogramImageSize; ++i) {
                    HuffmanCodeWriter.storeHuffmanCode(bw, huffTree, tokens, huffmanCodes[i]);
                    HuffmanCodeWriter.clearHuffmanTreeIfOnlyOneSymbol(huffmanCodes[i]);
                }
                // Store actual literals.
                final int hdrSizeTmp = bw.numBytes() - initBytePosition;
                storeImageToBitMask(bw, width, histogramBits, refsArray[iCache], histogramArgb, huffmanCodes);
                // Keep track of the smallest image so far.
                if (Long.compareUnsigned(bw.numBytes(), bwSizeBest) < 0) {
                    bwSizeBest = bw.numBytes();
                    result = new Result(cacheBitsTmp, hdrSizeTmp, bw.numBytes() - initBytePosition - hdrSizeTmp);
                    bw.swap(bwBest);
                }
            }
        }
        bw.swap(bwBest);

        progress.report(percentStart + remainingPercent);
        return result;
    }

    /**
     * Fast path for 1-color images (all pixels equal argb[0], no LZ77): emit color_cache=0, histogram_image=0, 4
     * single-symbol trees (G, R, B, A), and an empty distance tree, with 0 image data bits.
     *
     * @libwebp src/enc/vp8l_enc.c part of EncodeImageInternal
     */
    private static Result encodeOneColorImage(Vp8lBitWriter bw, int c, int initBytePosition, Progress progress, int remainingPercent)
            throws WebPEncodingException {
        bw.putBits(0, 1);  // No color cache.
        bw.putBits(0, 1);  // No histogram image.
        for (int ch = 0; ch < 4; ++ch) {
            final int sym = (c >> K_CHANNEL_SHIFTS[ch]) & 0xff;
            if (sym <= 1) {
                bw.putBits(0x01 | (sym << 3), 4);
            } else {
                bw.putBits(0x05 | (sym << 3), 11);
            }
        }
        bw.putBits(0x01, 4);  // Empty distance tree.
        if (bw.error()) {
            throw new WebPEncodingException(WebPEncodingError.OUT_OF_MEMORY);
        }
        final int hdrSize = bw.numBytes() - initBytePosition;
        progress.report(progress.percent() + remainingPercent);
        return new Result(0, hdrSize, 0);
    }
}
