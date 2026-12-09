/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2012 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/vp8l_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import com.soberlemur.webp.WebPConfig;
import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.WebPImageHint;
import com.soberlemur.webp.internal.bits.Vp8lBitWriter;
import com.soberlemur.webp.internal.encode.EncodeStats;
import com.soberlemur.webp.internal.encode.Progress;
import com.soberlemur.webp.internal.picture.ArgbPicture;
import com.soberlemur.webp.internal.riff.RiffWriter;

import static com.soberlemur.webp.internal.FormatConstants.VP8L_IMAGE_SIZE_BITS;
import static com.soberlemur.webp.internal.FormatConstants.VP8L_VERSION;
import static com.soberlemur.webp.internal.FormatConstants.VP8L_VERSION_BITS;

/**
 * The lossless (VP8L) encoder entry point.
 */
public final class LosslessEncoder {

    private LosslessEncoder() {
        // static algorithms only
    }

    /**
     * @return false if the bit writer failed
     * @libwebp src/enc/vp8l_enc.c WriteImageSize
     */
    static boolean writeImageSize(ArgbPicture pic, Vp8lBitWriter bw) {
        final int width = pic.width() - 1;
        final int height = pic.height() - 1;
        bw.putBits(width, VP8L_IMAGE_SIZE_BITS);
        bw.putBits(height, VP8L_IMAGE_SIZE_BITS);
        return !bw.error();
    }

    /**
     * @return false if the bit writer failed
     * @libwebp src/enc/vp8l_enc.c WriteRealAlphaAndVersion
     */
    static boolean writeRealAlphaAndVersion(Vp8lBitWriter bw, boolean hasAlpha) {
        bw.putBits(hasAlpha ? 1 : 0, 1);
        bw.putBits(VP8L_VERSION, VP8L_VERSION_BITS);
        return !bw.error();
    }

    /**
     * Encodes the picture as a complete lossless WebP file: RIFF header and VP8L chunk.
     *
     * @param hook  the progress hook, or null
     * @param stats receives the statistics, or null
     * @libwebp src/enc/vp8l_enc.c VP8LEncodeImage
     */
    public static void encodeImage(WebPConfig config, ArgbPicture picture, RiffWriter writer, Progress.Hook hook, EncodeStats stats)
            throws WebPEncodingException {
        final int width = picture.width();
        final int height = picture.height();
        final var progress = new Progress(hook);
        // Initialize BitWriter with size corresponding to 16 bpp to photo images and 8 bpp for graphical images.
        final int initialSize = (config.imageHint() == WebPImageHint.GRAPH) ? width * height : width * height * 2;
        final var bw = new Vp8lBitWriter(writer.maxBufferSize());
        if (!bw.init(initialSize)) {
            throw new WebPEncodingException(WebPEncodingError.OUT_OF_MEMORY);
        }
        progress.report(1);
        // Reset stats (for pure lossless coding)
        if (stats != null) {
            stats.clear();
            for (int i = 0; i < 5; ++i) {
                stats.psnr()[i] = 99f;
            }
        }

        // Write image size. Neither this nor the alpha flag can fail: their 32 bits stay in the accumulator.
        if (!writeImageSize(picture, bw)) {
            throw new WebPEncodingException(WebPEncodingError.OUT_OF_MEMORY);
        }
        final boolean hasAlpha = picture.hasTransparency();
        // Write the non-trivial Alpha flag and lossless version.
        if (!writeRealAlphaAndVersion(bw, hasAlpha)) {
            throw new WebPEncodingException(WebPEncodingError.OUT_OF_MEMORY);
        }
        progress.report(2);

        // Encode main image stream.
        CrunchLoop.encodeStream(config, picture, bw, hook, stats);
        progress.report(99);

        // Finish the RIFF chunk.
        final long codedSize = writer.writeImage(bw);
        progress.report(100);

        // Save size.
        if (stats != null) {
            stats.codedSize(stats.codedSize() + (int) codedSize);
            stats.losslessSize((int) codedSize);
        }
    }
}
