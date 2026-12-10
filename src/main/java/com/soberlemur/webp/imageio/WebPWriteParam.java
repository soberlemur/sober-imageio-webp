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
 * Contains code adapted from libwebp examples/cwebp.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files
 * are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.imageio;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.function.Consumer;

import javax.imageio.ImageWriteParam;

import com.soberlemur.webp.WebPConfig;

import static java.util.Objects.requireNonNull;

/**
 * Write parameters for the WebP writer. Every encoder setting lives in a base {@link WebPConfig}, which defaults to
 * cwebp's defaults. The standard compression settings override two of its fields:
 * <ul>
 * <li>in {@link #MODE_EXPLICIT}, the compression type selects lossy or lossless encoding and the compression quality
 * sets {@link WebPConfig#quality()}, multiplied by 100 (in lossless mode the quality is the compression effort, and
 * {@link WebPConfig#method()} still comes from the base config, as with {@code cwebp -lossless -q X -m Y});</li>
 * <li>in {@link #MODE_DEFAULT} and {@link #MODE_COPY_FROM_METADATA}, the initial mode, the base config is used as it
 * is.</li>
 * </ul>
 * {@link #MODE_DISABLED} can be set, as {@link ImageWriteParam} requires of a param that can write compressed, but the
 * writer then fails with an {@link javax.imageio.IIOException}: WebP has no uncompressed form. Like cwebp, a target size
 * or PSNR with a single pass uses 6 passes.
 * <p>
 * The compression type and quality override a base configuration set with {@link #config(WebPConfig)} only in
 * {@link #MODE_EXPLICIT}. For example, after {@code config(WebPConfig.defaults().withLosslessPreset(9))}, a param left in
 * its initial mode encodes with that preset (lossless, method 6, quality 100), while one switched to
 * {@link #MODE_EXPLICIT} with the {@link #LOSSLESS} type and the default compression quality of 0.75 encodes with method
 * 6 and quality 75.
 */
public final class WebPWriteParam extends ImageWriteParam {

    /** The lossy (VP8) compression type, the default. */
    public static final String LOSSY = "Lossy";
    /** The lossless (VP8L) compression type. */
    public static final String LOSSLESS = "Lossless";

    // cwebp's default quality of 75
    private static final float DEFAULT_COMPRESSION_QUALITY = 0.75f;
    // cwebp's number of passes when a target size or PSNR is given without -pass
    private static final int TARGET_PASSES = 6;

    private WebPConfig config = WebPConfig.defaults();

    public WebPWriteParam() {
        this(null);
    }

    /**
     * @param locale the locale of the compression type names, or null
     */
    public WebPWriteParam(Locale locale) {
        super(locale);
        canWriteCompressed = true;
        compressionTypes = new String[] { LOSSY, LOSSLESS };
        compressionType = LOSSY;
        compressionQuality = DEFAULT_COMPRESSION_QUALITY;
    }

    /**
     * @param warnings receives a warning when a compression type other than {@link #LOSSY} and {@link #LOSSLESS} is
     *                 replaced by {@link #LOSSY}
     * @return the given param if it is a {@link WebPWriteParam}, otherwise a new one with its source region, subsampling,
     * source bands and compression settings
     */
    static WebPWriteParam from(ImageWriteParam param, Consumer<String> warnings) {
        return param instanceof WebPWriteParam webp ? webp : copyOf(param, warnings);
    }

    private static WebPWriteParam copyOf(ImageWriteParam param, Consumer<String> warnings) {
        var result = new WebPWriteParam(param.getLocale());
        result.setSourceRegion(param.getSourceRegion());
        result.setSourceSubsampling(param.getSourceXSubsampling(), param.getSourceYSubsampling(), param.getSubsamplingXOffset(),
                param.getSubsamplingYOffset());
        result.setSourceBands(param.getSourceBands());
        if (param.canWriteCompressed()) {
            result.copyCompression(param, warnings);
        }
        return result;
    }

    /**
     * A param without compression types keeps the default type; one with types but no type set has no readable quality,
     * so it keeps the default type and quality.
     */
    private void copyCompression(ImageWriteParam param, Consumer<String> warnings) {
        setCompressionMode(param.getCompressionMode());
        if (param.getCompressionMode() == MODE_EXPLICIT) {
            var type = param.getCompressionTypes() == null ? compressionType : param.getCompressionType();
            if (type != null) {
                setCompressionType(webpCompressionType(type, warnings));
                setCompressionQuality(param.getCompressionQuality());
            }
        }
    }

    /**
     * @return {@code type} if it is a WebP compression type, otherwise {@link #LOSSY}, whose quality is the closest to
     * the quality of other formats (a JPEG quality, for example)
     */
    private String webpCompressionType(String type, Consumer<String> warnings) {
        var result = type;
        if (!LOSSY.equals(type) && !LOSSLESS.equals(type)) {
            warnings.accept("Compression type '%s' ignored, WebP has '%s' and '%s': encoding '%s' with the compression quality".formatted(type,
                    LOSSY, LOSSLESS, LOSSY));
            result = LOSSY;
        }
        return result;
    }

    /**
     * @return the base configuration
     */
    public WebPConfig config() {
        return config;
    }

    /**
     * @param config the base configuration
     */
    public void config(WebPConfig config) {
        this.config = requireNonNull(config, "config");
    }

    /**
     * @return the configuration the writer encodes with: the base configuration with the overrides described in the class
     * documentation
     */
    public WebPConfig effectiveConfig() {
        var effective = config;
        if (compressionMode == MODE_EXPLICIT) {
            effective = config.toBuilder().lossless(LOSSLESS.equals(compressionType)).quality(toWebPQuality(compressionQuality)).build();
        }
        return withTargetPasses(effective);
    }

    /**
     * If a target size or PSNR was given, but somehow the -pass option was omitted, force a reasonable value.
     *
     * @libwebp examples/cwebp.c part of main
     */
    private static WebPConfig withTargetPasses(WebPConfig config) {
        var result = config;
        if ((config.targetSize() > 0 || config.targetPsnr() > 0) && config.pass() == 1) {
            result = config.toBuilder().pass(TARGET_PASSES).build();
        }
        return result;
    }

    /**
     * Multiplies by 100 through the decimal text of the float, which gives the float cwebp gets from {@code -q} with the
     * same digits ({@code strtod} and a cast). {@code compressionQuality * 100f} would give 52.999996 for 0.53, and
     * lossless encoding truncates the quality to an integer.
     */
    private static float toWebPQuality(float compressionQuality) {
        return (float) new BigDecimal(Float.toString(compressionQuality)).movePointRight(2).doubleValue();
    }

    /**
     * Restores the default compression type and quality.
     */
    @Override
    public void unsetCompression() {
        super.unsetCompression();
        compressionType = LOSSY;
        compressionQuality = DEFAULT_COMPRESSION_QUALITY;
    }

    /**
     * @return true if the compression type is {@link #LOSSLESS} and the base configuration doesn't ask for near-lossless
     * encoding, whose output isn't lossless
     */
    @Override
    public boolean isCompressionLossless() {
        return super.isCompressionLossless() && LOSSLESS.equals(compressionType) && config.nearLossless() == 100;
    }
}
