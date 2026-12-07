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
import java.util.function.IntUnaryOperator;

import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.Vp8lBitWriter;
import com.soberlemur.webp.internal.encode.Progress;
import com.soberlemur.webp.internal.lossless.dsp.Predictors;
import com.soberlemur.webp.internal.lossless.dsp.VectorOps;
import com.soberlemur.webp.internal.picture.ArgbPicture;

import static com.soberlemur.webp.internal.FormatConstants.COLOR_INDEXING_TRANSFORM;
import static com.soberlemur.webp.internal.FormatConstants.MAX_PALETTE_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.TRANSFORM_PRESENT;
import static com.soberlemur.webp.internal.lossless.HistogramClustering.subSampleSize;

/**
 * Maps the image to palette indices and writes the color indexing transform.
 */
final class PaletteEncoder {

    private static final int APPLY_PALETTE_GREEDY_MAX = 4;
    private static final int PALETTE_INV_SIZE_BITS = 11;
    private static final int PALETTE_INV_SIZE = 1 << PALETTE_INV_SIZE_BITS;

    private PaletteEncoder() {
        // static algorithms only
    }

    /**
     * @libwebp src/enc/vp8l_enc.c SearchColorGreedy
     */
    static int searchColorGreedy(int[] palette, int color) {
        int index = 3;
        if (color == palette[0]) {
            index = 0;
        } else if (color == palette[1]) {
            index = 1;
        } else if (color == palette[2]) {
            index = 2;
        }
        return index;
    }

    /**
     * Focus on the green color.
     *
     * @libwebp src/enc/vp8l_enc.c ApplyPaletteHash0
     */
    static int applyPaletteHash0(int color) {
        return (color >>> 8) & 0xff;
    }

    /**
     * Forget about alpha.
     *
     * @libwebp src/enc/vp8l_enc.c ApplyPaletteHash1
     */
    static int applyPaletteHash1(int color) {
        return ((int) ((color & 0x00ffffffL) * 4222244071L)) >>> (32 - PALETTE_INV_SIZE_BITS);
    }

    /**
     * Forget about alpha.
     *
     * @libwebp src/enc/vp8l_enc.c ApplyPaletteHash2
     */
    static int applyPaletteHash2(int color) {
        return ((int) ((color & 0x00ffffffL) * ((1L << 31) - 1))) >>> (32 - PALETTE_INV_SIZE_BITS);
    }

    private static int applyPaletteHash(int i, int color) {
        int hash;
        if (i == 0) {
            hash = applyPaletteHash0(color);
        } else if (i == 1) {
            hash = applyPaletteHash1(color);
        } else {
            hash = applyPaletteHash2(color);
        }
        return hash;
    }

    /**
     * Use 1 pixel cache for ARGB pixels.
     *
     * @libwebp src/enc/vp8l_enc.c APPLY_PALETTE_FOR
     */
    private static void applyPaletteFor(IntUnaryOperator colorIndex, int[] src, int srcStride, int[] dst, int dstStride, int[] palette,
            int width, int height, int xbits, byte[] tmpRow) {
        int prevPix = palette[0];
        int prevIdx = 0;
        int srcRow = 0;
        int dstRow = 0;
        for (int y = 0; y < height; ++y) {
            for (int x = 0; x < width; ++x) {
                final int pix = src[srcRow + x];
                if (pix != prevPix) {
                    prevIdx = colorIndex.applyAsInt(pix);
                    prevPix = pix;
                }
                tmpRow[x] = (byte) prevIdx;
            }
            VectorOps.bundleColorMap(tmpRow, 0, width, xbits, dst, dstRow);
            srcRow += srcStride;
            dstRow += dstStride;
        }
    }

    /**
     * Remap argb values in src[] to packed palettes entries in dst[] using 'row' as a temporary buffer of size 'width'.
     * We assume that all src[] values have a corresponding entry in the palette. Note: src[] can be the same as dst[]
     *
     * @libwebp src/enc/vp8l_enc.c ApplyPalette
     */
    static void applyPalette(int[] src, int srcStride, int[] dst, int dstStride, int[] palette, int paletteSize, int width,
            int height, int xbits) {
        // TODO(skal): this tmp buffer is not needed if VP8LBundleColorMap() can be made to work in-place.
        final var tmpRow = new byte[width];
        if (paletteSize < APPLY_PALETTE_GREEDY_MAX) {
            applyPaletteFor(pix -> searchColorGreedy(palette, pix), src, srcStride, dst, dstStride, palette, width, height, xbits, tmpRow);
        } else {
            final var buffer = new int[PALETTE_INV_SIZE];
            // Try to find a perfect hash function able to go from a color to an index within 1 << PALETTE_INV_SIZE_BITS
            // in order to build a hash map to go from color to index in palette.
            int i = 0;
            boolean useLut = false;
            while (!useLut && i < 3) {
                useLut = true;
                // Set each element in buffer to max uint16_t.
                Arrays.fill(buffer, 0xffff);
                for (int j = 0; j < paletteSize && useLut; ++j) {
                    final int ind = applyPaletteHash(i, palette[j]);
                    if (buffer[ind] != 0xffff) {
                        useLut = false;
                    } else {
                        buffer[ind] = j;
                    }
                }
                if (!useLut) {
                    ++i;
                }
            }
            if (useLut) {
                final int hashFunction = i;
                applyPaletteFor(pix -> buffer[applyPaletteHash(hashFunction, pix)], src, srcStride, dst, dstStride, palette, width,
                        height, xbits, tmpRow);
            } else {
                final var idxMap = new int[MAX_PALETTE_SIZE];
                final var paletteSorted = new int[MAX_PALETTE_SIZE];
                Palette.prepareMapToPalette(palette, paletteSize, paletteSorted, idxMap);
                applyPaletteFor(pix -> idxMap[Palette.searchColorNoIdx(paletteSorted, pix, paletteSize)], src, srcStride, dst, dstStride,
                        palette, width, height, xbits, tmpRow);
            }
        }
    }

    /**
     * Replace each input pixel by corresponding palette index. Note: Expects "enc->palette" to be set properly.
     *
     * @libwebp src/enc/vp8l_enc.c MapImageFromPalette
     */
    static void mapImageFromPalette(Vp8lEncoder enc) {
        final ArgbPicture pic = enc.pic();
        final int width = pic.width();
        final int height = pic.height();
        final int paletteSize = enc.paletteSize();
        final int xbits;
        // Replace each input pixel by corresponding palette index. This is done line by line.
        if (paletteSize <= 4) {
            xbits = (paletteSize <= 2) ? 3 : 2;
        } else {
            xbits = (paletteSize <= 16) ? 1 : 0;
        }
        enc.allocateTransformBuffer(subSampleSize(width, xbits), height);
        applyPalette(pic.argb(), pic.argbStride(), enc.argb(), enc.currentWidth(), enc.palette(), paletteSize, width, height, xbits);
        enc.argbContent(Vp8lEncoder.K_ENCODER_PALETTE);
    }

    /**
     * Save palette[] to bitstream.
     *
     * @libwebp src/enc/vp8l_enc.c EncodePalette
     */
    static void encodePalette(Vp8lBitWriter bw, boolean lowEffort, Vp8lEncoder enc, int percentRange, Progress progress)
            throws WebPEncodingException {
        final var tmpPalette = new int[MAX_PALETTE_SIZE];
        final int paletteSize = enc.paletteSize();
        final int[] palette = enc.palette();
        // If the last element is 0, do not store it and count on automatic palette 0-filling. This can only happen if
        // there is no pixel packing, hence if there are strictly more than 16 colors (after 0 is removed).
        final int encodedPaletteSize = (palette[paletteSize - 1] == 0 && paletteSize > 17) ? paletteSize - 1 : paletteSize;
        bw.putBits(TRANSFORM_PRESENT, 1);
        bw.putBits(COLOR_INDEXING_TRANSFORM, 2);
        bw.putBits(encodedPaletteSize - 1, 8);
        for (int i = encodedPaletteSize - 1; i >= 1; --i) {
            tmpPalette[i] = Predictors.subPixels(palette[i], palette[i - 1]);
        }
        tmpPalette[0] = palette[0];
        ImageEncoder.encodeImageNoHuffman(bw, tmpPalette, enc.hashChain(), enc.refs(), encodedPaletteSize, 1, 20, lowEffort, progress,
                percentRange);
    }
}
