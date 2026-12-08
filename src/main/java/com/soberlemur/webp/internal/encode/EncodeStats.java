/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/webp/encode.h. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.encode;

import java.util.Arrays;

/**
 * Encoding statistics. The two-dimensional {@code residual_bytes[3][4]} is flattened as {@code [s * 4 + i]}.
 *
 * @libwebp src/webp/encode.h WebPAuxStats
 */
public final class EncodeStats {

    private int codedSize;  // final size
    private final float[] psnr = new float[5];  // peak-signal-to-noise ratio for Y/U/V/All/Alpha
    private final int[] blockCount = new int[3];  // number of intra4/intra16/skipped macroblocks
    private final int[] headerBytes = new int[2];  // approximate number of bytes spent for header and mode-partition #0
    private final int[] residualBytes = new int[3 * 4];  // approximate number of bytes spent for DC/AC/uv coefficients
                                                         // for each (0..3) segments.
    private final int[] segmentSize = new int[4];  // number of macroblocks in each segments
    private final int[] segmentQuant = new int[4];  // quantizer values for each segments
    private final int[] segmentLevel = new int[4];  // filtering strength for each segments [0..63]

    private int alphaDataSize;  // size of the transparency data

    // lossless encoder statistics
    private int losslessFeatures;  // bit0:predictor bit1:cross-color transform bit2:subtract-green bit3:color indexing
    private int histogramBits;  // number of precision bits of histogram
    private int transformBits;  // precision bits for predictor transform
    private int cacheBits;  // number of bits for color cache lookup
    private int paletteSize;  // number of color in palette, if used
    private int losslessSize;  // final lossless size
    private int losslessHdrSize;  // lossless header (transform, huffman etc) size
    private int losslessDataSize;  // lossless image data size
    private int crossColorTransformBits;  // precision bits for cross-color transform

    /**
     * Sets every field to zero, as {@code memset(stats, 0, sizeof(*stats))}.
     */
    public void clear() {
        codedSize = 0;
        Arrays.fill(psnr, 0f);
        Arrays.fill(blockCount, 0);
        Arrays.fill(headerBytes, 0);
        Arrays.fill(residualBytes, 0);
        Arrays.fill(segmentSize, 0);
        Arrays.fill(segmentQuant, 0);
        Arrays.fill(segmentLevel, 0);
        alphaDataSize = 0;
        losslessFeatures = 0;
        histogramBits = 0;
        transformBits = 0;
        cacheBits = 0;
        paletteSize = 0;
        losslessSize = 0;
        losslessHdrSize = 0;
        losslessDataSize = 0;
        crossColorTransformBits = 0;
    }

    /**
     * Copies every field of {@code other}, as the struct copy {@code *this = *other}.
     */
    public void copyFrom(EncodeStats other) {
        codedSize = other.codedSize;
        System.arraycopy(other.psnr, 0, psnr, 0, psnr.length);
        System.arraycopy(other.blockCount, 0, blockCount, 0, blockCount.length);
        System.arraycopy(other.headerBytes, 0, headerBytes, 0, headerBytes.length);
        System.arraycopy(other.residualBytes, 0, residualBytes, 0, residualBytes.length);
        System.arraycopy(other.segmentSize, 0, segmentSize, 0, segmentSize.length);
        System.arraycopy(other.segmentQuant, 0, segmentQuant, 0, segmentQuant.length);
        System.arraycopy(other.segmentLevel, 0, segmentLevel, 0, segmentLevel.length);
        alphaDataSize = other.alphaDataSize;
        losslessFeatures = other.losslessFeatures;
        histogramBits = other.histogramBits;
        transformBits = other.transformBits;
        cacheBits = other.cacheBits;
        paletteSize = other.paletteSize;
        losslessSize = other.losslessSize;
        losslessHdrSize = other.losslessHdrSize;
        losslessDataSize = other.losslessDataSize;
        crossColorTransformBits = other.crossColorTransformBits;
    }

    public int codedSize() {
        return codedSize;
    }

    public void codedSize(int codedSize) {
        this.codedSize = codedSize;
    }

    /**
     * @return the PSNR array (Y/U/V/All/Alpha), written through
     */
    public float[] psnr() {
        return psnr;
    }

    /**
     * @return the intra4/intra16/skipped macroblock counts, written through
     */
    public int[] blockCount() {
        return blockCount;
    }

    /**
     * @return the bytes of the header and of the modes in partition #0, written through
     */
    public int[] headerBytes() {
        return headerBytes;
    }

    /**
     * @return the DC/AC/uv coefficient bytes of each segment at {@code [s * 4 + segment]}, written through
     */
    public int[] residualBytes() {
        return residualBytes;
    }

    /**
     * @return the number of macroblocks of each segment, written through
     */
    public int[] segmentSize() {
        return segmentSize;
    }

    /**
     * @return the quantizer of each segment, written through
     */
    public int[] segmentQuant() {
        return segmentQuant;
    }

    /**
     * @return the filtering strength of each segment, written through
     */
    public int[] segmentLevel() {
        return segmentLevel;
    }

    public int alphaDataSize() {
        return alphaDataSize;
    }

    public void alphaDataSize(int alphaDataSize) {
        this.alphaDataSize = alphaDataSize;
    }

    public int losslessFeatures() {
        return losslessFeatures;
    }

    public void losslessFeatures(int losslessFeatures) {
        this.losslessFeatures = losslessFeatures;
    }

    public int histogramBits() {
        return histogramBits;
    }

    public void histogramBits(int histogramBits) {
        this.histogramBits = histogramBits;
    }

    public int transformBits() {
        return transformBits;
    }

    public void transformBits(int transformBits) {
        this.transformBits = transformBits;
    }

    public int cacheBits() {
        return cacheBits;
    }

    public void cacheBits(int cacheBits) {
        this.cacheBits = cacheBits;
    }

    public int paletteSize() {
        return paletteSize;
    }

    public void paletteSize(int paletteSize) {
        this.paletteSize = paletteSize;
    }

    public int losslessSize() {
        return losslessSize;
    }

    public void losslessSize(int losslessSize) {
        this.losslessSize = losslessSize;
    }

    public int losslessHdrSize() {
        return losslessHdrSize;
    }

    public void losslessHdrSize(int losslessHdrSize) {
        this.losslessHdrSize = losslessHdrSize;
    }

    public int losslessDataSize() {
        return losslessDataSize;
    }

    public void losslessDataSize(int losslessDataSize) {
        this.losslessDataSize = losslessDataSize;
    }

    public int crossColorTransformBits() {
        return crossColorTransformBits;
    }

    public void crossColorTransformBits(int crossColorTransformBits) {
        this.crossColorTransformBits = crossColorTransformBits;
    }
}
