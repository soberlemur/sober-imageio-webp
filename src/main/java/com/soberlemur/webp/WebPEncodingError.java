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
 * Encoding error conditions, mirroring libwebp's {@code WebPEncodingError} ({@code VP8_ENC_ERROR_*}). The messages are
 * cwebp's ({@code kErrorMessages}), with the Java names of the options they mention.
 * <p>
 * A {@link WebPEncodingException} from the writer carries {@link #OUT_OF_MEMORY}, {@link #BAD_DIMENSION},
 * {@link #PARTITION0_OVERFLOW}, {@link #PARTITION_OVERFLOW}, {@link #BAD_WRITE} or {@link #FILE_TOO_BIG}. The Java
 * encoder never reports {@link #BITSTREAM_OUT_OF_MEMORY} or {@link #INVALID_CONFIGURATION}, since a
 * {@link WebPConfig} is always valid, nor {@link #NULL_PARAMETER}; an abort ({@link #USER_ABORT}) ends the write
 * normally, as ImageIO expects.
 *
 * @libwebp src/webp/encode.h WebPEncodingError
 */
public enum WebPEncodingError {
    /** memory error allocating objects ({@code VP8_ENC_ERROR_OUT_OF_MEMORY}): here, a buffer would exceed its 2 GB limit */
    OUT_OF_MEMORY("Out of memory allocating objects: an encoder buffer would exceed its maximum size of 2 GB"),
    /** memory error while flushing bits ({@code VP8_ENC_ERROR_BITSTREAM_OUT_OF_MEMORY}) */
    BITSTREAM_OUT_OF_MEMORY("Out of memory re-allocating byte buffer"),
    /** a pointer parameter is NULL ({@code VP8_ENC_ERROR_NULL_PARAMETER}) */
    NULL_PARAMETER("NULL parameter passed to function"),
    /** configuration is invalid ({@code VP8_ENC_ERROR_INVALID_CONFIGURATION}) */
    INVALID_CONFIGURATION("configuration is invalid"),
    /** picture has invalid width/height ({@code VP8_ENC_ERROR_BAD_DIMENSION}) */
    BAD_DIMENSION("Bad picture dimension. Maximum width and height allowed is 16383 pixels."),
    /** partition is bigger than 512k ({@code VP8_ENC_ERROR_PARTITION0_OVERFLOW}) */
    PARTITION0_OVERFLOW("Partition #0 is too big to fit 512k. To reduce the size of this partition, try using less segments with the "
            + "WebPConfig segments option, and eventually reduce the number of header bits using partitionLimit."),
    /** partition is bigger than 16M ({@code VP8_ENC_ERROR_PARTITION_OVERFLOW}) */
    PARTITION_OVERFLOW("Partition is too big to fit 16M"),
    /** error while flushing bytes ({@code VP8_ENC_ERROR_BAD_WRITE}): here, the output would exceed its 2 GB limit */
    BAD_WRITE("Picture writer returned an error: the encoded image would exceed the maximum output buffer size of 2 GB"),
    /** file is bigger than 4G ({@code VP8_ENC_ERROR_FILE_TOO_BIG}) */
    FILE_TOO_BIG("File would be too big to fit in 4G"),
    /** abort request by user ({@code VP8_ENC_ERROR_USER_ABORT}) */
    USER_ABORT("encoding abort requested by user");

    private final String message;

    WebPEncodingError(String message) {
        this.message = message;
    }

    /**
     * @return what the error means, as cwebp prints it after the error name
     */
    public String message() {
        return message;
    }
}
