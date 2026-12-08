/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/vp8i_enc.h, src/enc/iterator_enc.c. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import java.util.Arrays;

import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.Vp8BitWriter;
import com.soberlemur.webp.internal.picture.YuvPicture;

import static com.soberlemur.webp.internal.lossy.Vp8Constants.PRED_SIZE_ENC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.U_OFF_ENC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.V_OFF_ENC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.YUV_SIZE_ENC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.Y_OFF_ENC;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.BPS;

/**
 * Iterator structure to iterate through macroblocks, pointing to the right neighbouring data (samples, predictions,
 * contexts, ...). C pointers are held as (array, index) pairs:
 * <ul>
 * <li>{@code yuv_in}, {@code yuv_out}, {@code yuv_out2} and {@code yuv_p} are offsets in {@link #yuvMem()}; swapping
 * {@code yuv_out} and {@code yuv_out2} swaps the offsets;</li>
 * <li>{@code y_left}, {@code u_left} and {@code v_left} are offsets in {@link #yuvLeftMem()}, index -1 included;</li>
 * <li>{@code y_top} and {@code uv_top} are offsets in {@link #topMem()}: the encoder's top samples, or the 32-byte
 * scratch of {@link #importSamples(byte[])};</li>
 * <li>{@code mb}, {@code preds} and {@code nz} are indices in the encoder's arrays;</li>
 * <li>{@code bit_count[s][i]} is {@link #bitCount()}{@code [3 * s + i]}, {@code left_derr[ch][i]} is
 * {@link #leftDerr()}{@code [2 * ch + i]}.</li>
 * </ul>
 *
 * @libwebp src/enc/vp8i_enc.h VP8EncIterator
 */
final class Vp8EncIterator {

    private static final int Y_LEFT = 1;
    private static final int U_LEFT = Y_LEFT + 16 + 16;
    private static final int V_LEFT = U_LEFT + 16;

    // Array to record the position of the top sample to pass to the prediction functions in dsp.c.
    private static final int[] VP8_TOP_LEFT_I4 = { 17, 21, 25, 29, 13, 17, 21, 25, 9, 13, 17, 21, 5, 9, 13, 17 };

    private int x;  // current macroblock
    private int y;
    private final int yuvIn;  // input samples
    private int yuvOut;  // output samples
    private int yuvOut2;  // secondary buffer swapped with yuv_out.
    private final int yuvP;  // scratch buffer for prediction
    private final Vp8Encoder enc;  // back-pointer
    private int mb;  // current macroblock
    private Vp8BitWriter bw;  // current bit-writer
    private int preds;  // intra mode predictors (4x4 blocks)
    private int nz;  // non-zero pattern
    private final byte[] i4Boundary = new byte[37];  // 32+5 boundary samples needed by intra4x4
    private int i4Top;  // index of the current top boundary sample
    private int i4;  // current intra4x4 mode being tested
    private final int[] topNz = new int[9];  // top-non-zero context.
    private final int[] leftNz = new int[9];  // left-non-zero. left_nz[8] is independent.
    private final long[] bitCount = new long[4 * 3];  // bit counters for coded levels.
    private long lumaBits;  // macroblock bit-cost for luma
    private long uvBits;  // macroblock bit-cost for chroma
    private final double[] lfStats;  // filter stats (borrowed from enc)
    private boolean doTrellis;  // if true, perform extra level optimisation
    private int countDown;  // number of mb still to be processed
    private int countDown0;  // starting counter value (for progress)
    private final int percent0;  // saved initial progress percent
    private final byte[] leftDerr = new byte[2 * 2];  // left error diffusion (u/v)
    private final byte[] topDerr;  // top diffusion error - null if disabled
    // memory for storing y/u/v_left: y_left is addressable from index -1 to 15, u_left and v_left from -1 to 7
    private final byte[] yuvLeftMem = new byte[V_LEFT + 8];
    private byte[] topMem;
    private int yTop;  // top luma samples at position 'x'
    private int uvTop;  // top u/v samples at position 'x', packed as 16 bytes
    // memory for yuv*
    private final byte[] yuvMem = new byte[3 * YUV_SIZE_ENC + PRED_SIZE_ENC];

    /**
     * @libwebp src/enc/iterator_enc.c VP8IteratorInit
     */
    Vp8EncIterator(Vp8Encoder enc) {
        this.enc = enc;
        this.yuvIn = 0;
        this.yuvOut = yuvIn + YUV_SIZE_ENC;
        this.yuvOut2 = yuvOut + YUV_SIZE_ENC;
        this.yuvP = yuvOut2 + YUV_SIZE_ENC;
        this.lfStats = enc.lfStats();
        this.percent0 = enc.progress().percent();
        this.topDerr = enc.topDerr();
        reset();
    }

    /**
     * @libwebp src/enc/iterator_enc.c InitLeft
     */
    private void initLeft() {
        final byte corner = (byte) ((y > 0) ? 129 : 127);
        yuvLeftMem[Y_LEFT - 1] = corner;
        yuvLeftMem[U_LEFT - 1] = corner;
        yuvLeftMem[V_LEFT - 1] = corner;
        Arrays.fill(yuvLeftMem, Y_LEFT, Y_LEFT + 16, (byte) 129);
        Arrays.fill(yuvLeftMem, U_LEFT, U_LEFT + 8, (byte) 129);
        Arrays.fill(yuvLeftMem, V_LEFT, V_LEFT + 8, (byte) 129);
        leftNz[8] = 0;
        if (topDerr != null) {
            Arrays.fill(leftDerr, (byte) 0);
        }
    }

    /**
     * @libwebp src/enc/iterator_enc.c InitTop
     */
    private void initTop() {
        final int topSize = enc.mbW() * 16;
        Arrays.fill(enc.top(), 0, 2 * topSize, (byte) 127);
        Arrays.fill(enc.nz(), 1, 1 + enc.mbW(), 0);
        if (enc.topDerr() != null) {
            Arrays.fill(enc.topDerr(), 0, enc.mbW() * 4, (byte) 0);
        }
    }

    /**
     * @libwebp src/enc/iterator_enc.c VP8IteratorSetRow
     */
    void setRow(int row) {
        x = 0;
        y = row;
        bw = enc.part(row & (enc.numParts() - 1));
        preds = enc.predsBase() + row * 4 * enc.predsW();
        nz = 1;
        mb = row * enc.mbW();
        topMem = enc.top();
        yTop = 0;
        uvTop = enc.topStride();
        initLeft();
    }

    /**
     * Restart a scan.
     *
     * @libwebp src/enc/iterator_enc.c VP8IteratorReset
     */
    private void reset() {
        setRow(0);
        setCountDown(enc.mbW() * enc.mbH());  // default
        initTop();
        Arrays.fill(bitCount, 0);
        doTrellis = false;
    }

    /**
     * @libwebp src/enc/iterator_enc.c VP8IteratorSetCountDown
     */
    void setCountDown(int countDown) {
        this.countDown = countDown;
        this.countDown0 = countDown;
    }

    /**
     * @libwebp src/enc/iterator_enc.c VP8IteratorIsDone
     */
    boolean isDone() {
        return countDown <= 0;
    }

    /**
     * Report progression based on macroblock rows.
     *
     * @throws WebPEncodingException with USER_ABORT if the user asked to abort
     * @libwebp src/enc/iterator_enc.c VP8IteratorProgress
     */
    void progress(int delta) throws WebPEncodingException {
        if (delta != 0 && enc.progress().hook() != null) {
            final int done = countDown0 - countDown;
            final int percent = (countDown0 <= 0) ? percent0 : percent0 + delta * done / countDown0;
            enc.progress().report(percent);
        }
    }

    /**
     * @libwebp src/enc/iterator_enc.c MinSize
     */
    private static int minSize(int a, int b) {
        return (a < b) ? a : b;
    }

    /**
     * @libwebp src/enc/iterator_enc.c ImportBlock
     */
    private static void importBlock(byte[] src, int srcOffset, int srcStride, byte[] dst, int dstOffset, int w, int h, int size) {
        int s = srcOffset;
        int d = dstOffset;
        for (int i = 0; i < h; ++i) {
            System.arraycopy(src, s, dst, d, w);
            if (w < size) {
                Arrays.fill(dst, d + w, d + size, dst[d + w - 1]);
            }
            d += BPS;
            s += srcStride;
        }
        for (int i = h; i < size; ++i) {
            System.arraycopy(dst, d - BPS, dst, d, size);
            d += BPS;
        }
    }

    /**
     * @libwebp src/enc/iterator_enc.c ImportLine
     */
    private static void importLine(byte[] src, int srcOffset, int srcStride, byte[] dst, int dstOffset, int len, int totalLen) {
        int i = 0;
        for (int s = srcOffset; i < len; ++i, s += srcStride) {
            dst[dstOffset + i] = src[s];
        }
        for (; i < totalLen; ++i) {
            dst[dstOffset + i] = dst[dstOffset + len - 1];
        }
    }

    /**
     * Import uncompressed samples from source. If {@code tmp32} is not null, import boundary samples too: it must
     * have room for 32 samples.
     *
     * @libwebp src/enc/iterator_enc.c VP8IteratorImport
     */
    void importSamples(byte[] tmp32) {
        final YuvPicture pic = enc.pic();
        final int ysrc = (y * pic.yStride() + x) * 16;
        final int usrc = (y * pic.uvStride() + x) * 8;
        final int vsrc = usrc;
        final int w = minSize(pic.width() - x * 16, 16);
        final int h = minSize(pic.height() - y * 16, 16);
        final int uvW = (w + 1) >> 1;
        final int uvH = (h + 1) >> 1;
        importBlock(pic.y(), ysrc, pic.yStride(), yuvMem, yuvIn + Y_OFF_ENC, w, h, 16);
        importBlock(pic.u(), usrc, pic.uvStride(), yuvMem, yuvIn + U_OFF_ENC, uvW, uvH, 8);
        importBlock(pic.v(), vsrc, pic.uvStride(), yuvMem, yuvIn + V_OFF_ENC, uvW, uvH, 8);
        if (tmp32 != null) {
            importBoundary(pic, ysrc, usrc, vsrc, w, h, tmp32);
        }
    }

    /**
     * Import source (uncompressed) samples into boundary.
     *
     * @libwebp src/enc/iterator_enc.c part of VP8IteratorImport
     */
    private void importBoundary(YuvPicture pic, int ysrc, int usrc, int vsrc, int w, int h, byte[] tmp32) {
        final int uvW = (w + 1) >> 1;
        final int uvH = (h + 1) >> 1;
        if (x == 0) {
            initLeft();
        } else {
            if (y == 0) {
                yuvLeftMem[Y_LEFT - 1] = (byte) 127;
                yuvLeftMem[U_LEFT - 1] = (byte) 127;
                yuvLeftMem[V_LEFT - 1] = (byte) 127;
            } else {
                yuvLeftMem[Y_LEFT - 1] = pic.y()[ysrc - 1 - pic.yStride()];
                yuvLeftMem[U_LEFT - 1] = pic.u()[usrc - 1 - pic.uvStride()];
                yuvLeftMem[V_LEFT - 1] = pic.v()[vsrc - 1 - pic.uvStride()];
            }
            importLine(pic.y(), ysrc - 1, pic.yStride(), yuvLeftMem, Y_LEFT, h, 16);
            importLine(pic.u(), usrc - 1, pic.uvStride(), yuvLeftMem, U_LEFT, uvH, 8);
            importLine(pic.v(), vsrc - 1, pic.uvStride(), yuvLeftMem, V_LEFT, uvH, 8);
        }
        topMem = tmp32;
        yTop = 0;
        uvTop = 16;
        if (y == 0) {
            Arrays.fill(tmp32, 0, 32, (byte) 127);
        } else {
            importLine(pic.y(), ysrc - pic.yStride(), 1, tmp32, 0, w, 16);
            importLine(pic.u(), usrc - pic.uvStride(), 1, tmp32, 16, uvW, 8);
            importLine(pic.v(), vsrc - pic.uvStride(), 1, tmp32, 16 + 8, uvW, 8);
        }
    }

    /**
     * Convert packed context to byte array.
     *
     * @libwebp src/enc/iterator_enc.c VP8IteratorNzToBytes
     */
    void nzToBytes() {
        final int tnz = enc.nz()[nz];
        final int lnz = enc.nz()[nz - 1];
        // Top-Y
        topNz[0] = bit(tnz, 12);
        topNz[1] = bit(tnz, 13);
        topNz[2] = bit(tnz, 14);
        topNz[3] = bit(tnz, 15);
        // Top-U
        topNz[4] = bit(tnz, 18);
        topNz[5] = bit(tnz, 19);
        // Top-V
        topNz[6] = bit(tnz, 22);
        topNz[7] = bit(tnz, 23);
        // DC
        topNz[8] = bit(tnz, 24);
        // left-Y
        leftNz[0] = bit(lnz, 3);
        leftNz[1] = bit(lnz, 7);
        leftNz[2] = bit(lnz, 11);
        leftNz[3] = bit(lnz, 15);
        // left-U
        leftNz[4] = bit(lnz, 17);
        leftNz[5] = bit(lnz, 19);
        // left-V
        leftNz[6] = bit(lnz, 21);
        leftNz[7] = bit(lnz, 23);
        // left-DC is special, iterated separately
    }

    /**
     * @libwebp src/enc/iterator_enc.c BIT
     */
    private static int bit(int nz, int n) {
        return (nz >>> n) & 1;
    }

    /**
     * @libwebp src/enc/iterator_enc.c VP8IteratorBytesToNz
     */
    void bytesToNz() {
        int value = 0;
        // top
        value |= (topNz[0] << 12) | (topNz[1] << 13);
        value |= (topNz[2] << 14) | (topNz[3] << 15);
        value |= (topNz[4] << 18) | (topNz[5] << 19);
        value |= (topNz[6] << 22) | (topNz[7] << 23);
        value |= (topNz[8] << 24);  // we propagate the _top_ bit, esp. for intra4
        // left. left_nz[3], [5] and [7] are already set, as top_nz[3], [5], [7].
        value |= (leftNz[0] << 3) | (leftNz[1] << 7);
        value |= (leftNz[2] << 11);
        value |= (leftNz[4] << 17) | (leftNz[6] << 21);
        enc.nz()[nz] = value;
    }

    /**
     * Save the yuv_out boundary values to top_/left_ arrays for next iterations.
     *
     * @libwebp src/enc/iterator_enc.c VP8IteratorSaveBoundary
     */
    void saveBoundary() {
        final int ysrc = yuvOut + Y_OFF_ENC;
        final int uvsrc = yuvOut + U_OFF_ENC;
        if (x < enc.mbW() - 1) {  // left
            for (int i = 0; i < 16; ++i) {
                yuvLeftMem[Y_LEFT + i] = yuvMem[ysrc + 15 + i * BPS];
            }
            for (int i = 0; i < 8; ++i) {
                yuvLeftMem[U_LEFT + i] = yuvMem[uvsrc + 7 + i * BPS];
                yuvLeftMem[V_LEFT + i] = yuvMem[uvsrc + 15 + i * BPS];
            }
            // top-left (before 'top'!)
            yuvLeftMem[Y_LEFT - 1] = topMem[yTop + 15];
            yuvLeftMem[U_LEFT - 1] = topMem[uvTop + 7];
            yuvLeftMem[V_LEFT - 1] = topMem[uvTop + 8 + 7];
        }
        if (y < enc.mbH() - 1) {  // top
            System.arraycopy(yuvMem, ysrc + 15 * BPS, topMem, yTop, 16);
            System.arraycopy(yuvMem, uvsrc + 7 * BPS, topMem, uvTop, 8 + 8);
        }
    }

    /**
     * Go to next macroblock.
     *
     * @return false if not finished
     * @libwebp src/enc/iterator_enc.c VP8IteratorNext
     */
    boolean next() {
        if (++x == enc.mbW()) {
            setRow(++y);
        } else {
            preds += 4;
            mb += 1;
            nz += 1;
            yTop += 16;
            uvTop += 16;
        }
        return 0 < --countDown;
    }

    /**
     * @libwebp src/enc/iterator_enc.c VP8SetIntra16Mode
     */
    void setIntra16Mode(int mode) {
        final byte[] p = enc.preds();
        int row = preds;
        for (int j = 0; j < 4; ++j) {
            Arrays.fill(p, row, row + 4, (byte) mode);
            row += enc.predsW();
        }
        enc.mbType()[mb] = 1;
    }

    /**
     * @param modes the 16 intra4 modes, in raster order
     * @libwebp src/enc/iterator_enc.c VP8SetIntra4Mode
     */
    void setIntra4Mode(int[] modes) {
        final byte[] p = enc.preds();
        int row = preds;
        int m = 0;
        for (int j = 4; j > 0; --j) {
            for (int i = 0; i < 4; ++i) {
                p[row + i] = (byte) modes[m + i];
            }
            row += enc.predsW();
            m += 4;
        }
        enc.mbType()[mb] = 0;
    }

    /**
     * @libwebp src/enc/iterator_enc.c VP8SetIntraUVMode
     */
    void setIntraUvMode(int mode) {
        enc.mbUvMode()[mb] = (byte) mode;
    }

    /**
     * @libwebp src/enc/iterator_enc.c VP8SetSkip
     */
    void setSkip(boolean skip) {
        enc.mbSkip()[mb] = (byte) (skip ? 1 : 0);
    }

    /**
     * @libwebp src/enc/iterator_enc.c VP8SetSegment
     */
    void setSegment(int segment) {
        enc.mbSegment()[mb] = (byte) segment;
    }

    /**
     * Intra4x4 iterations: start.
     *
     * @libwebp src/enc/iterator_enc.c VP8IteratorStartI4
     */
    void startI4() {
        i4 = 0;  // first 4x4 sub-block
        i4Top = VP8_TOP_LEFT_I4[0];
        // Import the boundary samples
        for (int i = 0; i < 17; ++i) {  // left
            i4Boundary[i] = yuvLeftMem[Y_LEFT + 15 - i];
        }
        for (int i = 0; i < 16; ++i) {  // top
            i4Boundary[17 + i] = topMem[yTop + i];
        }
        // top-right samples have a special case on the far right of the picture
        if (x < enc.mbW() - 1) {
            for (int i = 16; i < 16 + 4; ++i) {
                i4Boundary[17 + i] = topMem[yTop + i];
            }
        } else {  // else, replicate the last valid pixel four times
            for (int i = 16; i < 16 + 4; ++i) {
                i4Boundary[17 + i] = i4Boundary[17 + 15];
            }
        }
        nzToBytes();  // import the non-zero context
    }

    /**
     * Intra4x4 iterations: update the boundary samples with the reconstructed block at {@code yuvOut} (an offset in
     * {@link #yuvMem()}) and move to the next sub-block.
     *
     * @return false when all the 4x4 sub-blocks are done
     * @libwebp src/enc/iterator_enc.c VP8IteratorRotateI4
     */
    boolean rotateI4(int yuvOutOffset) {
        final int blk = yuvOutOffset + Reconstruction.scan(i4);
        final int topIndex = i4Top;
        // Update the cache with 7 fresh samples
        for (int i = 0; i <= 3; ++i) {
            i4Boundary[topIndex - 4 + i] = yuvMem[blk + i + 3 * BPS];  // store future top samples
        }
        if ((i4 & 3) != 3) {  // if not on the right sub-blocks #3, #7, #11, #15
            for (int i = 0; i <= 2; ++i) {  // store future left samples
                i4Boundary[topIndex + i] = yuvMem[blk + 3 + (2 - i) * BPS];
            }
        } else {  // else replicate top-right samples, as says the specs.
            for (int i = 0; i <= 3; ++i) {
                i4Boundary[topIndex + i] = i4Boundary[topIndex + i + 4];
            }
        }
        // move pointers to next sub-block
        ++i4;
        final boolean more = i4 != 16;
        if (more) {
            i4Top = VP8_TOP_LEFT_I4[i4];
        }
        return more;
    }

    /**
     * Swaps {@code yuv_out} and {@code yuv_out2}.
     *
     * @libwebp src/enc/quant_enc.c SwapOut
     */
    void swapOut() {
        final int tmp = yuvOut;
        yuvOut = yuvOut2;
        yuvOut2 = tmp;
    }

    int x() {
        return x;
    }

    int y() {
        return y;
    }

    Vp8Encoder enc() {
        return enc;
    }

    byte[] yuvMem() {
        return yuvMem;
    }

    int yuvIn() {
        return yuvIn;
    }

    int yuvOut() {
        return yuvOut;
    }

    int yuvOut2() {
        return yuvOut2;
    }

    int yuvP() {
        return yuvP;
    }

    /**
     * @return the index of the current macroblock in the encoder's mb info arrays
     */
    int mb() {
        return mb;
    }

    int mbType() {
        return enc.mbType()[mb];
    }

    int mbUvMode() {
        return enc.mbUvMode()[mb];
    }

    boolean mbSkip() {
        return enc.mbSkip()[mb] != 0;
    }

    int mbSegment() {
        return enc.mbSegment()[mb];
    }

    int mbAlpha() {
        return enc.mbAlpha()[mb] & 0xff;
    }

    void mbAlpha(int alpha) {
        enc.mbAlpha()[mb] = (byte) alpha;
    }

    Vp8BitWriter bw() {
        return bw;
    }

    /**
     * @return the index of {@code it->preds[0]} in the encoder's prediction modes
     */
    int preds() {
        return preds;
    }

    /**
     * @return the prediction mode at {@code it->preds[offset]}
     */
    int pred(int offset) {
        return enc.preds()[preds + offset];
    }

    /**
     * @return the index of {@code *it->nz} in the encoder's non-zero contexts
     */
    int nz() {
        return nz;
    }

    byte[] i4Boundary() {
        return i4Boundary;
    }

    int i4Top() {
        return i4Top;
    }

    int i4() {
        return i4;
    }

    int[] topNz() {
        return topNz;
    }

    int[] leftNz() {
        return leftNz;
    }

    /**
     * @return {@code bit_count[4][3]} flattened, written through
     */
    long[] bitCount() {
        return bitCount;
    }

    long lumaBits() {
        return lumaBits;
    }

    void lumaBits(long lumaBits) {
        this.lumaBits = lumaBits;
    }

    long uvBits() {
        return uvBits;
    }

    void uvBits(long uvBits) {
        this.uvBits = uvBits;
    }

    /**
     * @return the filter stats, or null if autofilter is off
     */
    double[] lfStats() {
        return lfStats;
    }

    boolean doTrellis() {
        return doTrellis;
    }

    void doTrellis(boolean doTrellis) {
        this.doTrellis = doTrellis;
    }

    byte[] leftDerr() {
        return leftDerr;
    }

    /**
     * @return the top diffusion errors, or null if disabled
     */
    byte[] topDerr() {
        return topDerr;
    }

    byte[] yuvLeftMem() {
        return yuvLeftMem;
    }

    int yLeft() {
        return Y_LEFT;
    }

    int uLeft() {
        return U_LEFT;
    }

    byte[] topMem() {
        return topMem;
    }

    int yTop() {
        return yTop;
    }

    int uvTop() {
        return uvTop;
    }
}
