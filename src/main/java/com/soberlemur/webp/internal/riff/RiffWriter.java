/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011, 2012 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/syntax_enc.c, src/enc/vp8l_enc.c. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.riff;

import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.MemoryWriter;
import com.soberlemur.webp.internal.bits.Vp8lBitWriter;

import static java.util.Objects.requireNonNull;
import static com.soberlemur.webp.internal.FormatConstants.ALPHA_FLAG;
import static com.soberlemur.webp.internal.FormatConstants.CHUNK_HEADER_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.RIFF_HEADER_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.TAG_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.VP8L_MAGIC_BYTE;
import static com.soberlemur.webp.internal.FormatConstants.VP8L_SIGNATURE_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.VP8X_CHUNK_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.VP8_FRAME_HEADER_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.VP8_MAX_PARTITION0_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.VP8_SIGNATURE;
import static com.soberlemur.webp.internal.riff.LittleEndian.putLE24;
import static com.soberlemur.webp.internal.riff.LittleEndian.putLE32;

/**
 * Writes the RIFF container: the headers and padding written by the lossy ({@code syntax_enc.c}) and lossless
 * ({@code vp8l_enc.c}) encoders. Where C returns {@code VP8_ENC_ERROR_*}, this class throws a
 * {@link WebPEncodingException}.
 */
public final class RiffWriter {

    private final MemoryWriter writer;

    /**
     * @return the size the buffer of the underlying writer can't exceed
     */
    public int maxBufferSize() {
        return writer.maxBufferSize();
    }

    public RiffWriter(MemoryWriter writer) {
        this.writer = requireNonNull(writer);
    }

    /**
     * Writes {@code size} bytes of {@code data}, as {@code pic->writer} does.
     *
     * @throws WebPEncodingException with {@link WebPEncodingError#BAD_WRITE} if the writer fails
     */
    public void write(byte[] data, int size) throws WebPEncodingException {
        write(data, 0, size);
    }

    /**
     * Writes {@code size} bytes of {@code data} starting at {@code offset}.
     *
     * @throws WebPEncodingException with {@link WebPEncodingError#BAD_WRITE} if the writer fails
     */
    public void write(byte[] data, int offset, int size) throws WebPEncodingException {
        if (!writer.write(data, offset, size)) {
            throw new WebPEncodingException(WebPEncodingError.BAD_WRITE);
        }
    }

    /**
     * @libwebp src/enc/syntax_enc.c IsVP8XNeeded
     */
    public static boolean isVp8xNeeded(boolean hasAlpha) {
        return hasAlpha;  // Currently the only case when VP8X is needed. This could change in the future.
    }

    /**
     * @libwebp src/enc/syntax_enc.c PutPaddingByte
     */
    public void putPaddingByte() throws WebPEncodingException {
        write(new byte[1], 1);
    }

    /**
     * @libwebp src/enc/syntax_enc.c PutRIFFHeader
     */
    void putRiffHeader(long riffSize) throws WebPEncodingException {
        final byte[] riff = { 'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P' };
        putLE32(riff, TAG_SIZE, riffSize);
        write(riff, riff.length);
    }

    /**
     * @libwebp src/enc/syntax_enc.c PutVP8XHeader
     */
    void putVp8xHeader(boolean hasAlpha, int width, int height) throws WebPEncodingException {
        final byte[] vp8x = new byte[CHUNK_HEADER_SIZE + VP8X_CHUNK_SIZE];
        vp8x[0] = 'V';
        vp8x[1] = 'P';
        vp8x[2] = '8';
        vp8x[3] = 'X';
        int flags = 0;
        if (hasAlpha) {
            flags |= ALPHA_FLAG;
        }
        putLE32(vp8x, TAG_SIZE, VP8X_CHUNK_SIZE);
        putLE32(vp8x, CHUNK_HEADER_SIZE, flags);
        putLE24(vp8x, CHUNK_HEADER_SIZE + 4, width - 1);
        putLE24(vp8x, CHUNK_HEADER_SIZE + 7, height - 1);
        write(vp8x, vp8x.length);
    }

    /**
     * @libwebp src/enc/syntax_enc.c PutAlphaChunk
     */
    void putAlphaChunk(byte[] alphaData, int alphaDataSize) throws WebPEncodingException {
        final byte[] alphaChunkHdr = { 'A', 'L', 'P', 'H', 0, 0, 0, 0 };
        // Alpha chunk header.
        putLE32(alphaChunkHdr, TAG_SIZE, alphaDataSize);
        write(alphaChunkHdr, alphaChunkHdr.length);
        // Alpha chunk data.
        write(alphaData, alphaDataSize);
        // Padding.
        if ((alphaDataSize & 1) != 0) {
            putPaddingByte();
        }
    }

    /**
     * @libwebp src/enc/syntax_enc.c PutVP8Header
     */
    void putVp8Header(long vp8Size) throws WebPEncodingException {
        final byte[] vp8ChunkHdr = { 'V', 'P', '8', ' ', 0, 0, 0, 0 };
        putLE32(vp8ChunkHdr, TAG_SIZE, vp8Size);
        write(vp8ChunkHdr, vp8ChunkHdr.length);
    }

    /**
     * @throws WebPEncodingException with {@link WebPEncodingError#PARTITION0_OVERFLOW} if partition #0 is too big
     * @libwebp src/enc/syntax_enc.c PutVP8FrameHeader
     */
    void putVp8FrameHeader(int width, int height, int profile, long size0) throws WebPEncodingException {
        if (size0 >= VP8_MAX_PARTITION0_SIZE) {  // partition #0 is too big to fit
            throw new WebPEncodingException(WebPEncodingError.PARTITION0_OVERFLOW);
        }
        // Paragraph 9.1.
        final int bits = 0  // keyframe (1b)
                | (profile << 1)  // profile (3b)
                | (1 << 4)  // visible (1b)
                | ((int) size0 << 5);  // partition length (19b)
        final byte[] vp8FrmHdr = new byte[VP8_FRAME_HEADER_SIZE];
        vp8FrmHdr[0] = (byte) (bits & 0xff);
        vp8FrmHdr[1] = (byte) ((bits >> 8) & 0xff);
        vp8FrmHdr[2] = (byte) ((bits >> 16) & 0xff);
        // signature
        vp8FrmHdr[3] = (byte) ((VP8_SIGNATURE >> 16) & 0xff);
        vp8FrmHdr[4] = (byte) ((VP8_SIGNATURE >> 8) & 0xff);
        vp8FrmHdr[5] = (byte) (VP8_SIGNATURE & 0xff);
        // dimensions
        vp8FrmHdr[6] = (byte) (width & 0xff);
        vp8FrmHdr[7] = (byte) (width >> 8);
        vp8FrmHdr[8] = (byte) (height & 0xff);
        vp8FrmHdr[9] = (byte) (height >> 8);
        write(vp8FrmHdr, vp8FrmHdr.length);
    }

    /**
     * WebP Headers: everything that precedes partition #0 in a lossy file.
     *
     * @libwebp src/enc/syntax_enc.c PutWebPHeaders
     */
    public void putWebPHeaders(LossyHeaders headers) throws WebPEncodingException {
        // RIFF header.
        putRiffHeader(headers.riffSize());
        // VP8X.
        if (isVp8xNeeded(headers.hasAlpha())) {
            putVp8xHeader(headers.hasAlpha(), headers.width(), headers.height());
        }
        // Alpha.
        if (headers.hasAlpha()) {
            putAlphaChunk(headers.alphaData(), headers.alphaDataSize());
        }
        // VP8 header.
        putVp8Header(headers.vp8Size());
        // VP8 frame header.
        putVp8FrameHeader(headers.width(), headers.height(), headers.profile(), headers.size0());
    }

    /**
     * @libwebp src/enc/vp8l_enc.c WriteRiffHeader
     */
    void writeRiffHeader(long riffSize, long vp8lSize) throws WebPEncodingException {
        final byte[] riff = { //
                'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', //
                'V', 'P', '8', 'L', 0, 0, 0, 0, VP8L_MAGIC_BYTE };
        putLE32(riff, TAG_SIZE, riffSize);
        putLE32(riff, RIFF_HEADER_SIZE + TAG_SIZE, vp8lSize);
        write(riff, riff.length);
    }

    /**
     * Finishes {@code bw} and writes the complete lossless file: RIFF header, VP8L chunk and padding.
     *
     * @return the coded size
     * @throws WebPEncodingException with {@link WebPEncodingError#OUT_OF_MEMORY} if {@code bw} failed to allocate, or
     *                               {@link WebPEncodingError#BAD_WRITE}
     * @libwebp src/enc/vp8l_enc.c WriteImage
     */
    public long writeImage(Vp8lBitWriter bw) throws WebPEncodingException {
        final byte[] webpllData = bw.finish();
        final int webpllSize = bw.numBytes();
        final long vp8lSize = VP8L_SIGNATURE_SIZE + (long) webpllSize;
        final long pad = vp8lSize & 1;
        final long riffSize = TAG_SIZE + CHUNK_HEADER_SIZE + vp8lSize + pad;
        if (bw.error()) {
            throw new WebPEncodingException(WebPEncodingError.OUT_OF_MEMORY);
        }
        writeRiffHeader(riffSize, vp8lSize);
        write(webpllData, webpllSize);
        if (pad != 0) {
            putPaddingByte();
        }
        return CHUNK_HEADER_SIZE + riffSize;
    }
}
