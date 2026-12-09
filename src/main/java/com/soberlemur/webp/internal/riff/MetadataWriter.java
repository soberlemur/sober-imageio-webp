/*
 * Created on 08/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp examples/cwebp.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.riff;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.MemoryWriter;

import static com.soberlemur.webp.internal.FormatConstants.ALPHA_FLAG;
import static com.soberlemur.webp.internal.FormatConstants.CHUNK_HEADER_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.EXIF_FLAG;
import static com.soberlemur.webp.internal.FormatConstants.ICCP_FLAG;
import static com.soberlemur.webp.internal.FormatConstants.MAX_CHUNK_PAYLOAD;
import static com.soberlemur.webp.internal.FormatConstants.RIFF_HEADER_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.TAG_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.VP8X_CHUNK_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.XMP_FLAG;

/**
 * Writes a WebP file with metadata chunks, as cwebp does after encoding: the image produced by the encoder, with a
 * VP8X chunk and the ICCP, EXIF and XMP chunks added (container specification, "Extended File Format"). Where C
 * returns false, this class throws a {@link WebPEncodingException}.
 */
public final class MetadataWriter {

    public static final int METADATA_EXIF = 1 << 0;
    public static final int METADATA_ICC = 1 << 1;
    public static final int METADATA_XMP = 1 << 2;
    public static final int METADATA_ALL = METADATA_EXIF | METADATA_ICC | METADATA_XMP;

    private static final byte[] VP8X_HEADER = { 'V', 'P', '8', 'X', 0x0a, 0, 0, 0 };
    private static final int MIN_SIZE = RIFF_HEADER_SIZE + CHUNK_HEADER_SIZE;
    private static final int VP8X_CHUNK_TOTAL_SIZE = CHUNK_HEADER_SIZE + VP8X_CHUNK_SIZE;

    private final RiffWriter out;
    private final long maxChunkPayload;

    public MetadataWriter(MemoryWriter out) {
        this(out, MAX_CHUNK_PAYLOAD);
    }

    /**
     * @param maxChunkPayload the largest RIFF payload the file can have
     */
    MetadataWriter(MemoryWriter out, long maxChunkPayload) {
        this.out = new RiffWriter(out);
        this.maxChunkPayload = maxChunkPayload;
    }

    /**
     * The VP8X flags and the size of the metadata chunks, which C accumulates through pointers.
     */
    private static final class Totals {
        private int vp8xFlags;
        private long metadataSize;
    }

    /**
     * Outputs, in little endian, {@code num} bytes from {@code val}.
     *
     * @libwebp examples/cwebp.c WriteLE
     */
    private void writeLE(long val, int num) throws WebPEncodingException {
        final byte[] buf = new byte[4];
        for (int i = 0; i < num; ++i) {
            buf[i] = (byte) ((val >>> (8 * i)) & 0xff);
        }
        out.write(buf, num);
    }

    /**
     * @libwebp examples/cwebp.c WriteLE24
     */
    private void writeLE24(int val) throws WebPEncodingException {
        writeLE(val, 3);
    }

    /**
     * @libwebp examples/cwebp.c WriteLE32
     */
    private void writeLE32(long val) throws WebPEncodingException {
        writeLE(val, 4);
    }

    /**
     * @libwebp examples/cwebp.c WriteMetadataChunk
     */
    private void writeMetadataChunk(String fourcc, byte[] payload) throws WebPEncodingException {
        final boolean needPadding = (payload.length & 1) != 0;
        out.write(fourcc.getBytes(StandardCharsets.US_ASCII), TAG_SIZE);
        writeLE32(payload.length);
        out.write(payload, payload.length);
        if (needPadding) {
            out.putPaddingByte();
        }
    }

    /**
     * Sets {@code flag} in the VP8X flags and adds the size of the chunk to the metadata size if there is metadata and
     * {@code keep} is true.
     *
     * @return true if the chunk is to be written
     * @libwebp examples/cwebp.c UpdateFlagsAndSize
     */
    private static boolean updateFlagsAndSize(byte[] payload, boolean keep, int flag, Totals totals) {
        final boolean write = keep && payload != null && payload.length > 0;
        if (write) {
            totals.vp8xFlags |= flag;
            totals.metadataSize += CHUNK_HEADER_SIZE + payload.length + (payload.length & 1);
        }
        return write;
    }

    /**
     * Writes the WebP file in {@code memoryWriter} and the metadata from {@code metadata}. Metadata is controlled by
     * {@code keepMetadata} and the availability in {@code metadata}. The VP8X flags of {@code memoryWriter}'s buffer
     * are updated in place, as in C.
     *
     * @param width        the picture width
     * @param height       the picture height
     * @param keepMetadata the {@code METADATA_*} bits of the payloads to write
     * @throws IllegalArgumentException if {@code memoryWriter} holds less than a RIFF header and a chunk header
     * @throws WebPEncodingException    with {@link WebPEncodingError#FILE_TOO_BIG} if the metadata would exceed the
     *                                  container size limit, or {@link WebPEncodingError#BAD_WRITE}
     * @libwebp examples/cwebp.c WriteWebPWithMetadata
     */
    public void writeWebPWithMetadata(int width, int height, MemoryWriter memoryWriter, Metadata metadata, int keepMetadata)
            throws WebPEncodingException {
        final Totals totals = new Totals();
        final boolean writeExif = updateFlagsAndSize(metadata.exif(), (keepMetadata & METADATA_EXIF) != 0, EXIF_FLAG, totals);
        final boolean writeIccp = updateFlagsAndSize(metadata.iccp(), (keepMetadata & METADATA_ICC) != 0, ICCP_FLAG, totals);
        final boolean writeXmp = updateFlagsAndSize(metadata.xmp(), (keepMetadata & METADATA_XMP) != 0, XMP_FLAG, totals);
        final byte[] webp = memoryWriter.mem();
        final int webpSize = memoryWriter.size();

        if (webpSize < MIN_SIZE) {
            throw new IllegalArgumentException("Not a WebP file: %d bytes".formatted(webpSize));
        }
        // C's limit is ~0 - kChunkHeaderSize - 1 with an int ~0: on 64-bit builds it becomes SIZE_MAX - 9, so the
        // check never fails and the RIFF size is truncated. This port uses the 32-bit value, MAX_CHUNK_PAYLOAD.
        if (webpSize - CHUNK_HEADER_SIZE + totals.metadataSize > maxChunkPayload) {
            throw new WebPEncodingException(WebPEncodingError.FILE_TOO_BIG);
        }

        if (totals.metadataSize > 0) {
            final boolean hasVp8x = startsWith(webp, RIFF_HEADER_SIZE, "VP8X");
            final long riffSize = webpSize - CHUNK_HEADER_SIZE + (hasVp8x ? 0 : VP8X_CHUNK_TOTAL_SIZE) + totals.metadataSize;
            int pos = 0;
            // RIFF
            out.write(webp, pos, TAG_SIZE);
            // RIFF size (file header size is not recorded)
            writeLE32(riffSize);
            pos += CHUNK_HEADER_SIZE;
            // WEBP
            out.write(webp, pos, TAG_SIZE);
            pos += TAG_SIZE;
            if (hasVp8x) {  // update the existing VP8X flags
                webp[pos + CHUNK_HEADER_SIZE] |= (byte) (totals.vp8xFlags & 0xff);
                out.write(webp, pos, VP8X_CHUNK_TOTAL_SIZE);
                pos += VP8X_CHUNK_TOTAL_SIZE;
            } else {
                final boolean isLossless = startsWith(webp, pos, "VP8L");
                // Presence of alpha is stored in the 37th bit (29th after the signature) of VP8L data.
                if (isLossless && (webp[pos + CHUNK_HEADER_SIZE + 4] & (1 << 4)) != 0) {
                    totals.vp8xFlags |= ALPHA_FLAG;
                }
                out.write(VP8X_HEADER, CHUNK_HEADER_SIZE);
                writeLE32(totals.vp8xFlags);
                writeLE24(width - 1);
                writeLE24(height - 1);
            }
            if (writeIccp) {
                writeMetadataChunk("ICCP", metadata.iccp());
            }
            // Image
            out.write(webp, pos, webpSize - pos);
            if (writeExif) {
                writeMetadataChunk("EXIF", metadata.exif());
            }
            if (writeXmp) {
                writeMetadataChunk("XMP ", metadata.xmp());
            }
        } else {
            // No metadata, just write the original image file.
            out.write(webp, 0, webpSize);
        }
    }

    private static boolean startsWith(byte[] data, int offset, String tag) {
        return Arrays.equals(data, offset, offset + TAG_SIZE, tag.getBytes(StandardCharsets.US_ASCII), 0, TAG_SIZE);
    }
}
