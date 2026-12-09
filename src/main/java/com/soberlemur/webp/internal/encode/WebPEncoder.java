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
 * Ported from libwebp src/enc/webp_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.encode;

import com.soberlemur.webp.WebPConfig;
import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.EncodeStats;
import com.soberlemur.webp.internal.Progress;
import com.soberlemur.webp.internal.bits.MemoryWriter;
import com.soberlemur.webp.internal.lossless.LosslessEncoder;
import com.soberlemur.webp.internal.lossy.LossyEncoder;
import com.soberlemur.webp.internal.picture.ArgbPicture;
import com.soberlemur.webp.internal.riff.RiffWriter;

import static java.util.Objects.requireNonNull;

/**
 * The encoder entry point.
 */
public final class WebPEncoder {

    // Maximum width/height allowed (inclusive), in pixels
    public static final int WEBP_MAX_DIMENSION = 16383;

    private WebPEncoder() {
        // static entry point only
    }

    /**
     * Main encoding call, after config and picture have been initialized. In lossless mode the picture pixels may be
     * modified (the RGB of fully transparent pixels is replaced unless {@code config.exact()}); lossy mode encodes a YUVA
     * conversion and leaves them untouched.
     *
     * @param hook  the progress hook, or null
     * @param stats receives the statistics, or null
     * @throws WebPEncodingException naming the {@link WebPEncodingError}
     * @libwebp src/enc/webp_enc.c WebPEncode
     */
    public static void encode(WebPConfig config, ArgbPicture pic, MemoryWriter writer, Progress.Hook hook, EncodeStats stats)
            throws WebPEncodingException {
        if (config == null) {  // bad params
            throw new WebPEncodingException(WebPEncodingError.NULL_PARAMETER);
        }
        requireNonNull(pic, "pic");
        requireNonNull(writer, "writer");
        if (pic.width() > WEBP_MAX_DIMENSION || pic.height() > WEBP_MAX_DIMENSION) {
            throw new WebPEncodingException(WebPEncodingError.BAD_DIMENSION);
        }
        if (stats != null) {
            stats.clear();
        }
        if (config.lossless()) {
            if (!config.exact()) {
                pic.replaceTransparentPixels(0x000000);
            }
            LosslessEncoder.encodeImage(config, pic, new RiffWriter(writer), hook, stats);
        } else {
            LossyEncoder.encode(config, pic, new RiffWriter(writer), hook, stats);
        }
    }
}
