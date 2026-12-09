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
 * Ported from libwebp src/enc/syntax_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.Vp8BitWriter;
import com.soberlemur.webp.internal.riff.LossyHeaders;
import com.soberlemur.webp.internal.riff.RiffWriter;

import static com.soberlemur.webp.internal.FormatConstants.CHUNK_HEADER_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.TAG_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.VP8X_CHUNK_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.VP8_FRAME_HEADER_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.VP8_MAX_PARTITION_SIZE;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.MAX_NUM_PARTITIONS;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_MB_SEGMENTS;

/**
 * Partition #0 (the frame header, the probabilities and the intra modes) and the assembly of the lossy file. The
 * container headers are written by {@link RiffWriter#putWebPHeaders}.
 */
final class Syntax {

    private Syntax() {
        // static functions only
    }

    private static int bit(boolean value) {
        return value ? 1 : 0;
    }

    /**
     * Segmentation header.
     *
     * @libwebp src/enc/syntax_enc.c PutSegmentHeader
     */
    private static void putSegmentHeader(Vp8BitWriter bw, Vp8Encoder enc) {
        final Vp8EncProba proba = enc.proba();
        if (bw.putBitUniform(bit(enc.numSegments() > 1)) != 0) {
            // We always 'update' the quant and filter strength values
            final int updateData = 1;
            bw.putBitUniform(bit(enc.updateMap()));
            if (bw.putBitUniform(updateData) != 0) {
                // we always use absolute values, not relative ones
                bw.putBitUniform(1);  // (segment_feature_mode = 1. Paragraph 9.3.)
                for (int s = 0; s < NUM_MB_SEGMENTS; ++s) {
                    bw.putSignedBits(enc.dqm(s).quant(), 7);
                }
                for (int s = 0; s < NUM_MB_SEGMENTS; ++s) {
                    bw.putSignedBits(enc.dqm(s).fstrength(), 6);
                }
            }
            if (enc.updateMap()) {
                for (int s = 0; s < 3; ++s) {
                    if (bw.putBitUniform(bit(proba.segments()[s] != 255)) != 0) {
                        bw.putBits(proba.segments()[s], 8);
                    }
                }
            }
        }
    }

    /**
     * Filtering parameters header.
     *
     * @libwebp src/enc/syntax_enc.c PutFilterHeader
     */
    private static void putFilterHeader(Vp8BitWriter bw, Vp8Encoder enc) {
        // libwebp always leaves i4x4_lf_delta at 0, so no delta is written
        final boolean useLfDelta = (enc.i4x4LfDelta() != 0);
        bw.putBitUniform(bit(enc.filterSimple()));
        bw.putBits(enc.filterLevel(), 6);
        bw.putBits(enc.filterSharpness(), 3);
        if (bw.putBitUniform(bit(useLfDelta)) != 0) {
            // '0' is the default value for i4x4_lf_delta at frame #0.
            final boolean needUpdate = (enc.i4x4LfDelta() != 0);
            if (bw.putBitUniform(bit(needUpdate)) != 0) {
                // we don't use ref_lf_delta => emit four 0 bits
                bw.putBits(0, 4);
                // we use mode_lf_delta for i4x4
                bw.putSignedBits(enc.i4x4LfDelta(), 6);
                bw.putBits(0, 3);  // all others unused
            }
        }
    }

    /**
     * Nominal quantization parameters.
     *
     * @libwebp src/enc/syntax_enc.c PutQuant
     */
    private static void putQuant(Vp8BitWriter bw, Vp8Encoder enc) {
        bw.putBits(enc.baseQuant(), 7);
        bw.putSignedBits(enc.dqY1Dc(), 4);
        bw.putSignedBits(enc.dqY2Dc(), 4);
        bw.putSignedBits(enc.dqY2Ac(), 4);
        bw.putSignedBits(enc.dqUvDc(), 4);
        bw.putSignedBits(enc.dqUvAc(), 4);
    }

    /**
     * Partition sizes.
     *
     * @throws WebPEncodingException with PARTITION_OVERFLOW if a partition is too big, or BAD_WRITE
     * @libwebp src/enc/syntax_enc.c EmitPartitionsSize
     */
    private static void emitPartitionsSize(Vp8Encoder enc, RiffWriter writer) throws WebPEncodingException {
        final byte[] buf = new byte[3 * (MAX_NUM_PARTITIONS - 1)];
        int p = 0;
        for (; p < enc.numParts() - 1; ++p) {
            final int partSize = enc.part(p).size();
            // not tested: a 16 MB partition, other than the last, needs a picture of tens of millions of pixels
            if (partSize >= VP8_MAX_PARTITION_SIZE) {
                throw new WebPEncodingException(WebPEncodingError.PARTITION_OVERFLOW);
            }
            buf[3 * p] = (byte) (partSize & 0xff);
            buf[3 * p + 1] = (byte) ((partSize >> 8) & 0xff);
            buf[3 * p + 2] = (byte) ((partSize >> 16) & 0xff);
        }
        if (p != 0) {
            writer.write(buf, 3 * p);
        }
    }

    /**
     * @return the code of the number of partitions written in the frame header
     */
    private static int partitionsCode(int numParts) {
        final int code;
        if (numParts == 8) {
            code = 3;
        } else if (numParts == 4) {
            code = 2;
        } else {
            code = (numParts == 2) ? 1 : 0;
        }
        return code;
    }

    /**
     * @throws WebPEncodingException with OUT_OF_MEMORY if the bit-writer cannot allocate its buffer
     * @libwebp src/enc/syntax_enc.c GeneratePartition0
     */
    private static void generatePartition0(Vp8Encoder enc) throws WebPEncodingException {
        final Vp8BitWriter bw = enc.bw();
        final int mbSize = enc.mbW() * enc.mbH();

        final long pos1 = bw.bitPosition();
        if (!bw.init(mbSize * 7 / 8)) {  // ~7 bits per macroblock
            throw new WebPEncodingException(WebPEncodingError.OUT_OF_MEMORY);
        }
        bw.putBitUniform(0);  // colorspace
        bw.putBitUniform(0);  // clamp type

        putSegmentHeader(bw, enc);
        putFilterHeader(bw, enc);
        bw.putBits(partitionsCode(enc.numParts()), 2);
        putQuant(bw, enc);
        bw.putBitUniform(0);  // no proba update
        Tree.writeProbas(bw, enc.proba());
        final long pos2 = bw.bitPosition();
        Tree.codeIntraModes(enc);
        bw.finish();

        final long pos3 = bw.bitPosition();

        if (enc.stats() != null) {
            enc.stats().headerBytes()[0] = (int) ((pos2 - pos1 + 7) >> 3);
            enc.stats().headerBytes()[1] = (int) ((pos3 - pos2 + 7) >> 3);
            enc.stats().alphaDataSize(enc.alphaDataSize());
        }
        if (bw.error()) {
            throw new WebPEncodingException(WebPEncodingError.OUT_OF_MEMORY);
        }
    }

    /**
     * Writes the lossy file.
     *
     * @throws WebPEncodingException with OUT_OF_MEMORY, FILE_TOO_BIG, PARTITION0_OVERFLOW, PARTITION_OVERFLOW,
     *                               BAD_WRITE or USER_ABORT
     * @libwebp src/enc/syntax_enc.c VP8EncWrite
     */
    static void encWrite(Vp8Encoder enc, RiffWriter writer) throws WebPEncodingException {
        final Vp8BitWriter bw = enc.bw();
        final int taskPercent = 19;
        final int percentPerPart = taskPercent / enc.numParts();
        final int finalPercent = enc.progress().percent() + taskPercent;

        // Partition #0 with header and partition sizes
        generatePartition0(enc);

        // Compute VP8 size
        long vp8Size = VP8_FRAME_HEADER_SIZE + bw.size() + 3L * (enc.numParts() - 1);
        for (int p = 0; p < enc.numParts(); ++p) {
            vp8Size += enc.part(p).size();
        }
        final long pad = vp8Size & 1;
        vp8Size += pad;

        // Compute RIFF size
        // At the minimum it is: "WEBPVP8 nnnn" + VP8 data size.
        long riffSize = TAG_SIZE + CHUNK_HEADER_SIZE + vp8Size;
        if (RiffWriter.isVp8xNeeded(enc.hasAlpha())) {  // Add size for: VP8X header + data.
            riffSize += CHUNK_HEADER_SIZE + VP8X_CHUNK_SIZE;
        }
        if (enc.hasAlpha()) {  // Add size for: ALPH header + data.
            final long paddedAlphaSize = enc.alphaDataSize() + (enc.alphaDataSize() & 1);
            riffSize += CHUNK_HEADER_SIZE + paddedAlphaSize;
        }
        // RIFF size should fit in 32-bits.
        // never true: the frame and alpha data of the largest picture stay well below 4 GB
        if (riffSize > 0xfffffffeL) {
            throw new WebPEncodingException(WebPEncodingError.FILE_TOO_BIG);
        }

        // Emit headers and partition #0
        {
            final byte[] part0 = bw.buf();
            final int size0 = bw.size();
            writer.putWebPHeaders(new LossyHeaders(enc.pic().width(), enc.pic().height(), enc.hasAlpha(), enc.alphaData(), enc.alphaDataSize(),
                    enc.profile(), size0, vp8Size, riffSize));
            writer.write(part0, size0);
            emitPartitionsSize(enc, writer);
            bw.wipeOut();  // will free the internal buffer.
        }

        // Token partitions
        for (int p = 0; p < enc.numParts(); ++p) {
            final byte[] buf = enc.part(p).buf();
            final int size = enc.part(p).size();
            if (size != 0) {  // always true: a finished partition holds at least one byte
                writer.write(buf, size);
            }
            enc.part(p).wipeOut();  // will free the internal buffer.
            enc.progress().report(enc.progress().percent() + percentPerPart);
        }

        // Padding byte
        if (pad != 0) {
            writer.putPaddingByte();
        }

        enc.codedSize((int) (CHUNK_HEADER_SIZE + riffSize));
        enc.progress().report(finalPercent);
    }
}
