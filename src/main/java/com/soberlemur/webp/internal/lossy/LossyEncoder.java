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
 * Contains code adapted from libwebp src/enc/webp_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS
 * files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import com.soberlemur.webp.WebPConfig;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.encode.EncodeStats;
import com.soberlemur.webp.internal.encode.Progress;
import com.soberlemur.webp.internal.picture.ArgbPicture;
import com.soberlemur.webp.internal.picture.YuvConversion;
import com.soberlemur.webp.internal.picture.YuvPicture;
import com.soberlemur.webp.internal.riff.RiffWriter;

/**
 * Entry point of the lossy (VP8) encoder.
 */
public final class LossyEncoder {

    private LossyEncoder() {
        // static entry point only
    }

    /**
     * Encodes {@code argb} as a lossy file. The ARGB picture is not modified: the encoder works on its YUVA
     * conversion.
     *
     * @param hook  the progress hook, or null
     * @param stats receives the statistics, or null; already cleared by the caller
     * @throws WebPEncodingException naming the error
     * @libwebp src/enc/webp_enc.c part of WebPEncode
     */
    public static void encode(WebPConfig config, ArgbPicture argb, RiffWriter writer, Progress.Hook hook, EncodeStats stats)
            throws WebPEncodingException {
        final YuvPicture pic = toYuva(config, argb);
        if (!config.exact()) {
            pic.cleanupTransparentArea();
        }

        final Vp8Encoder enc = new Vp8Encoder(config, pic, new Progress(hook), stats, writer.maxBufferSize());
        // Note: each of the tasks below account for 20% in the progress report.
        Analysis.encAnalyze(enc);

        // Analysis is done, proceed to actual coding.
        enc.startAlpha();
        if (enc.useTokens()) {
            FrameLoop.encTokenLoop(enc);
        } else {
            FrameLoop.encLoop(enc);
        }
        enc.finishAlpha();

        Syntax.encWrite(enc, writer);
        enc.storeStats();
    }

    /**
     * Make sure we have YUVA samples.
     *
     * @libwebp src/enc/webp_enc.c part of WebPEncode
     */
    private static YuvPicture toYuva(WebPConfig config, ArgbPicture argb) {
        final YuvPicture pic;
        if (config.useSharpYuv() || (config.preprocessing() & 4) != 0) {
            pic = YuvConversion.sharpArgbToYuva(argb);
        } else {
            float dithering = 0.f;
            if ((config.preprocessing() & 2) != 0) {
                final float x = config.quality() / 100.f;
                final float x2 = x * x;
                // slowly decreasing from max dithering at low quality (q->0)
                // to 0.5 dithering amplitude at high quality (q->100)
                dithering = 1.0f + (0.5f - 1.0f) * x2 * x2;
            }
            pic = YuvConversion.argbToYuva(argb, dithering);
        }
        return pic;
    }
}
