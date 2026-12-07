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
 * Contains code adapted from libwebp examples/cwebp.c. In this repository libwebp's COPYING, PATENTS and AUTHORS
 * files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.testing;

import java.util.List;

import com.soberlemur.webp.AlphaFiltering;
import com.soberlemur.webp.FilterType;
import com.soberlemur.webp.WebPConfig;
import com.soberlemur.webp.WebPImageHint;
import com.soberlemur.webp.WebPPreset;

/**
 * Parses the cwebp option subset of the harness {@code encode} command (tools/harness/harness_encode.c ParseOptions)
 * into a {@link WebPConfig}, with the same rules: {@code -preset} resets the configuration keeping the quality,
 * {@code -q}/{@code -m} disable {@code -z}, and a target size or PSNR forces {@code pass = 6} when pass is 1.
 *
 * @param config    the configuration
 * @param keepAlpha false when {@code -noalpha} was given
 */
public record CwebpArgs(WebPConfig config, boolean keepAlpha) {

    public static CwebpArgs parse(List<String> args) {
        var builder = WebPConfig.defaults().toBuilder();
        var keepAlpha = true;
        var losslessPreset = 6;
        var useLosslessPreset = -1;  // -1 unset, 0 don't use, 1 use
        for (int c = 0; c < args.size(); ++c) {
            var name = args.get(c);
            switch (name) {
                case "-q" -> {
                    builder.quality(toFloat(args.get(++c)));
                    useLosslessPreset = 0;
                }
                case "-m" -> {
                    builder.method(toInt(args.get(++c)));
                    useLosslessPreset = 0;
                }
                case "-z" -> {
                    losslessPreset = toInt(args.get(++c));
                    useLosslessPreset = useLosslessPreset != 0 ? 1 : 0;
                }
                case "-alpha_q" -> builder.alphaQuality(toInt(args.get(++c)));
                case "-alpha_method" -> builder.alphaCompression(toInt(args.get(++c)) != 0);
                case "-alpha_cleanup" -> builder.exact(false);
                case "-exact" -> builder.exact(true);
                case "-alpha_filter" -> builder.alphaFiltering(AlphaFiltering.valueOf(args.get(++c).toUpperCase()));
                case "-noalpha" -> keepAlpha = false;
                case "-lossless" -> builder.lossless(true);
                case "-near_lossless" -> builder.nearLossless(toInt(args.get(++c))).lossless(true);
                case "-hint" -> builder.imageHint(WebPImageHint.valueOf(args.get(++c).toUpperCase()));
                case "-size" -> builder.targetSize(toInt(args.get(++c)));
                case "-psnr" -> builder.targetPsnr(toFloat(args.get(++c)));
                case "-sns" -> builder.snsStrength(toInt(args.get(++c)));
                case "-f" -> builder.filterStrength(toInt(args.get(++c)));
                case "-af" -> builder.autofilter(true);
                case "-jpeg_like" -> builder.emulateJpegSize(true);
                case "-mt" -> {
                    // thread_level does not change the bitstream
                }
                case "-low_memory" -> builder.lowMemory(true);
                case "-strong" -> builder.filterType(FilterType.STRONG);
                case "-nostrong" -> builder.filterType(FilterType.SIMPLE);
                case "-sharpness" -> builder.filterSharpness(toInt(args.get(++c)));
                case "-sharp_yuv" -> builder.useSharpYuv(true);
                case "-pass" -> builder.pass(toInt(args.get(++c)));
                case "-qrange" -> {
                    builder.qmin(Math.max(0, toInt(args.get(++c))));
                    builder.qmax(Math.min(100, toInt(args.get(++c))));
                }
                case "-pre" -> builder.preprocessing(toInt(args.get(++c)));
                case "-segments" -> builder.segments(toInt(args.get(++c)));
                case "-partition_limit" -> builder.partitionLimit(toInt(args.get(++c)));
                case "-preset" -> {
                    var quality = builder.build().quality();
                    builder = WebPConfig.preset(WebPPreset.valueOf(args.get(++c).toUpperCase()), quality).toBuilder();
                }
                default -> throw new IllegalArgumentException("Unsupported option " + name);
            }
        }
        var config = builder.build();
        if (useLosslessPreset == 1) {
            config = config.withLosslessPreset(losslessPreset);
        }
        // If a target size or PSNR was given, but somehow the -pass option was omitted, force a reasonable value.
        if ((config.targetSize() > 0 || config.targetPsnr() > 0) && config.pass() == 1) {
            config = config.toBuilder().pass(6).build();
        }
        return new CwebpArgs(config, keepAlpha);
    }

    private static float toFloat(String value) {
        return (float) Double.parseDouble(value);
    }

    private static int toInt(String value) {
        return Integer.decode(value);
    }
}
