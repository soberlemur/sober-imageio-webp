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
package com.soberlemur.webp;

/**
 * Encoding error conditions, mirroring libwebp's {@code WebPEncodingError} ({@code VP8_ENC_ERROR_*}).
 *
 * @libwebp src/webp/encode.h WebPEncodingError
 */
public enum WebPEncodingError {
    /** memory error allocating objects ({@code VP8_ENC_ERROR_OUT_OF_MEMORY}) */
    OUT_OF_MEMORY,
    /** memory error while flushing bits ({@code VP8_ENC_ERROR_BITSTREAM_OUT_OF_MEMORY}) */
    BITSTREAM_OUT_OF_MEMORY,
    /** a pointer parameter is NULL ({@code VP8_ENC_ERROR_NULL_PARAMETER}) */
    NULL_PARAMETER,
    /** configuration is invalid ({@code VP8_ENC_ERROR_INVALID_CONFIGURATION}) */
    INVALID_CONFIGURATION,
    /** picture has invalid width/height ({@code VP8_ENC_ERROR_BAD_DIMENSION}) */
    BAD_DIMENSION,
    /** partition is bigger than 512k ({@code VP8_ENC_ERROR_PARTITION0_OVERFLOW}) */
    PARTITION0_OVERFLOW,
    /** partition is bigger than 16M ({@code VP8_ENC_ERROR_PARTITION_OVERFLOW}) */
    PARTITION_OVERFLOW,
    /** error while flushing bytes ({@code VP8_ENC_ERROR_BAD_WRITE}) */
    BAD_WRITE,
    /** file is bigger than 4G ({@code VP8_ENC_ERROR_FILE_TOO_BIG}) */
    FILE_TOO_BIG,
    /** abort request by user ({@code VP8_ENC_ERROR_USER_ABORT}) */
    USER_ABORT
}
