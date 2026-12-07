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
 * Ported from libwebp src/webp/format_constants.h, src/webp/mux_types.h, src/webp/encode.h. In this repository
 * libwebp's COPYING, PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed
 * under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal;

/**
 * Constants of the WebP container and bitstreams.
 *
 * @libwebp src/webp/format_constants.h
 */
public final class FormatConstants {

    // VP8 related constants.
    /** Signature in VP8 data. */
    public static final int VP8_SIGNATURE = 0x9d012a;
    /** max size of mode partition */
    public static final int VP8_MAX_PARTITION0_SIZE = 1 << 19;
    /** max size for token partition */
    public static final int VP8_MAX_PARTITION_SIZE = 1 << 24;
    /** Size of the frame header within VP8 data. */
    public static final int VP8_FRAME_HEADER_SIZE = 10;

    // VP8L related constants.
    /** VP8L signature size. */
    public static final int VP8L_SIGNATURE_SIZE = 1;
    /** VP8L signature byte. */
    public static final int VP8L_MAGIC_BYTE = 0x2f;
    /** Number of bits used to store width and height. */
    public static final int VP8L_IMAGE_SIZE_BITS = 14;
    /** 3 bits reserved for version. */
    public static final int VP8L_VERSION_BITS = 3;
    /** version 0 */
    public static final int VP8L_VERSION = 0;
    /** Size of the VP8L frame header. */
    public static final int VP8L_FRAME_HEADER_SIZE = 5;

    public static final int MAX_PALETTE_SIZE = 256;
    public static final int MAX_CACHE_BITS = 11;
    public static final int HUFFMAN_CODES_PER_META_CODE = 5;
    public static final int ARGB_BLACK = 0xff000000;

    public static final int DEFAULT_CODE_LENGTH = 8;
    public static final int MAX_ALLOWED_CODE_LENGTH = 15;

    public static final int NUM_LITERAL_CODES = 256;
    public static final int NUM_LENGTH_CODES = 24;
    public static final int NUM_DISTANCE_CODES = 40;
    public static final int CODE_LENGTH_CODES = 19;

    public static final int MAX_LENGTH_BITS = 12;
    public static final int LZ77_WINDOW_SIZE_BITS = 20;
    /** We want the max value to be attainable and stored in MAX_LENGTH_BITS bits. */
    public static final int MAX_LENGTH = (1 << MAX_LENGTH_BITS) - 1;
    /** 1M window (4M bytes) minus 120 special codes for short distances. */
    public static final int LZ77_WINDOW_SIZE = (1 << LZ77_WINDOW_SIZE_BITS) - 120;

    /** min number of Huffman bits */
    public static final int MIN_HUFFMAN_BITS = 2;
    public static final int NUM_HUFFMAN_BITS = 3;

    // the maximum number of bits defining a transform is MIN_TRANSFORM_BITS + (1 << NUM_TRANSFORM_BITS) - 1
    public static final int MIN_TRANSFORM_BITS = 2;
    public static final int NUM_TRANSFORM_BITS = 3;

    /** The bit to be written when next data to be read is a transform. */
    public static final int TRANSFORM_PRESENT = 1;
    /** Maximum number of allowed transform in a bitstream. */
    public static final int NUM_TRANSFORMS = 4;

    // VP8LImageTransformType
    public static final int PREDICTOR_TRANSFORM = 0;
    public static final int CROSS_COLOR_TRANSFORM = 1;
    public static final int SUBTRACT_GREEN_TRANSFORM = 2;
    public static final int COLOR_INDEXING_TRANSFORM = 3;

    // Alpha related constants.
    public static final int ALPHA_HEADER_LEN = 1;
    public static final int ALPHA_NO_COMPRESSION = 0;
    public static final int ALPHA_LOSSLESS_COMPRESSION = 1;
    public static final int ALPHA_PREPROCESSED_LEVELS = 1;

    // Mux related constants.
    /** Size of a chunk tag (e.g. "VP8L"). */
    public static final int TAG_SIZE = 4;
    /** Size needed to store chunk's size. */
    public static final int CHUNK_SIZE_BYTES = 4;
    /** Size of a chunk header. */
    public static final int CHUNK_HEADER_SIZE = 8;
    /** Size of the RIFF header ("RIFFnnnnWEBP"). */
    public static final int RIFF_HEADER_SIZE = 12;
    /** Size of an ANMF chunk. */
    public static final int ANMF_CHUNK_SIZE = 16;
    /** Size of an ANIM chunk. */
    public static final int ANIM_CHUNK_SIZE = 6;
    /** Size of a VP8X chunk. */
    public static final int VP8X_CHUNK_SIZE = 10;

    /** 24-bit max for VP8X width/height. */
    public static final int MAX_CANVAS_SIZE = 1 << 24;
    /** 32-bit max for width x height. */
    public static final long MAX_IMAGE_AREA = 1L << 32;
    /** maximum value for loop-count */
    public static final int MAX_LOOP_COUNT = 1 << 16;
    /** maximum duration */
    public static final int MAX_DURATION = 1 << 24;
    /** maximum frame x/y offset */
    public static final int MAX_POSITION_OFFSET = 1 << 24;

    /** Maximum chunk payload is such that adding the header and padding won't overflow a uint32_t. */
    public static final long MAX_CHUNK_PAYLOAD = 0xffffffffL - CHUNK_HEADER_SIZE - 1;

    // VP8X Feature Flags (src/webp/mux_types.h WebPFeatureFlags).
    public static final int ANIMATION_FLAG = 0x00000002;
    public static final int XMP_FLAG = 0x00000004;
    public static final int EXIF_FLAG = 0x00000008;
    public static final int ALPHA_FLAG = 0x00000010;
    public static final int ICCP_FLAG = 0x00000020;
    public static final int ALL_VALID_FLAGS = 0x0000003e;

    /** Maximum width and height of a picture (src/webp/encode.h WEBP_MAX_DIMENSION). */
    public static final int WEBP_MAX_DIMENSION = 16383;

    private FormatConstants() {
        // constants only
    }
}
