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
 * Ported from libwebp src/webp/encode.h, src/enc/config_enc.c. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp;

import static java.util.Objects.requireNonNull;

/**
 * Compression parameters, libwebp's {@code WebPConfig} without the fields that cannot change the bitstream
 * ({@code thread_level}, {@code show_compressed}, the reserved {@code use_delta_palette}). The constructor validates
 * the values as {@code WebPValidateConfig} does.
 *
 * @param lossless         lossless encoding (false = lossy)
 * @param quality          between 0 and 100. For lossy, 0 gives the smallest size and 100 the largest. For lossless,
 *                         this parameter is the amount of effort put into the compression: 0 is the fastest but gives
 *                         larger files compared to the slowest, but best, 100.
 * @param method           quality/speed trade-off (0=fast, 6=slower-better)
 * @param imageHint        hint for image type (lossless only for now)
 * @param targetSize       if non-zero, set the desired target size in bytes. Takes precedence over the 'compression'
 *                         parameter.
 * @param targetPsnr       if non-zero, specifies the minimal distortion to try to achieve. Takes precedence over
 *                         target_size.
 * @param segments         maximum number of segments to use, in [1..4]
 * @param snsStrength      Spatial Noise Shaping. 0=off, 100=maximum.
 * @param filterStrength   range: [0 = off .. 100 = strongest]
 * @param filterSharpness  range: [0 = off .. 7 = least sharp]
 * @param filterType       filtering type (only used if filter_strength &gt; 0 or autofilter &gt; 0)
 * @param autofilter       auto adjust filter's strength
 * @param alphaCompression whether the alpha plane is compressed with WebP lossless
 * @param alphaFiltering   predictive filtering method for alpha plane
 * @param alphaQuality     between 0 (smallest size) and 100 (lossless)
 * @param pass             number of entropy-analysis passes (in [1..10])
 * @param preprocessing    preprocessing filter bitmask: 1=segment-smooth, 2=pseudo-random dithering, 4=sharp YUV
 * @param partitions       log2(number of token partitions) in [0..3]
 * @param partitionLimit   quality degradation allowed to fit the 512k limit on prediction modes coding (0: no
 *                         degradation, 100: maximum possible degradation)
 * @param emulateJpegSize  if true, compression parameters will be remapped to better match the expected output size
 *                         from JPEG compression. Generally, the output size will be similar but the degradation will be
 *                         lower.
 * @param lowMemory        if set, reduce memory usage (but increase CPU use)
 * @param nearLossless     near lossless encoding [0 = max loss .. 100 = off]
 * @param exact            if true, preserve the exact RGB values under transparent area. Otherwise, discard this
 *                         invisible RGB information for better compression.
 * @param useSharpYuv      if needed, use sharp (and slow) RGB-&gt;YUV conversion
 * @param qmin             minimum permissible quality factor
 * @param qmax             maximum permissible quality factor
 * @libwebp src/webp/encode.h WebPConfig
 */
public record WebPConfig(boolean lossless, float quality, int method, WebPImageHint imageHint, int targetSize, float targetPsnr,
                         int segments, int snsStrength, int filterStrength, int filterSharpness, FilterType filterType,
                         boolean autofilter, boolean alphaCompression, AlphaFiltering alphaFiltering, int alphaQuality, int pass,
                         int preprocessing, int partitions, int partitionLimit, boolean emulateJpegSize, boolean lowMemory,
                         int nearLossless, boolean exact, boolean useSharpYuv, int qmin, int qmax) {

    private static final int MAX_LEVEL = 9;

    // Mapping between -z level and -m / -q parameter settings.
    private static final int[] K_LOSSLESS_PRESET_METHOD = { 0, 1, 2, 3, 3, 4, 4, 4, 5, 6 };
    private static final int[] K_LOSSLESS_PRESET_QUALITY = { 0, 20, 25, 30, 50, 50, 75, 90, 90, 100 };

    /**
     * Validates the parameters. Written as negated conditions so that NaN is rejected too.
     *
     * @throws IllegalArgumentException naming the first invalid field
     * @libwebp src/enc/config_enc.c WebPValidateConfig
     */
    public WebPConfig {
        requireNonNull(imageHint, "imageHint");
        requireNonNull(filterType, "filterType");
        requireNonNull(alphaFiltering, "alphaFiltering");
        require(quality >= 0 && quality <= 100, "quality", quality);
        require(targetSize >= 0, "targetSize", targetSize);
        require(targetPsnr >= 0, "targetPsnr", targetPsnr);
        require(method >= 0 && method <= 6, "method", method);
        require(segments >= 1 && segments <= 4, "segments", segments);
        require(snsStrength >= 0 && snsStrength <= 100, "snsStrength", snsStrength);
        require(filterStrength >= 0 && filterStrength <= 100, "filterStrength", filterStrength);
        require(filterSharpness >= 0 && filterSharpness <= 7, "filterSharpness", filterSharpness);
        require(pass >= 1 && pass <= 10, "pass", pass);
        require(qmin >= 0, "qmin", qmin);
        require(qmax <= 100, "qmax", qmax);
        require(qmin <= qmax, "qmin", qmin);
        require(preprocessing >= 0 && preprocessing <= 7, "preprocessing", preprocessing);
        require(partitions >= 0 && partitions <= 3, "partitions", partitions);
        require(partitionLimit >= 0 && partitionLimit <= 100, "partitionLimit", partitionLimit);
        require(alphaQuality >= 0 && alphaQuality <= 100, "alphaQuality", alphaQuality);
        require(nearLossless >= 0 && nearLossless <= 100, "nearLossless", nearLossless);
    }

    private static void require(boolean valid, String field, Object value) {
        if (!valid) {
            throw new IllegalArgumentException("Invalid " + field + ": " + value);
        }
    }

    /**
     * @return the default configuration, the one of {@code cwebp} without options (lossy, quality 75, method 4)
     * @libwebp src/webp/encode.h WebPConfigInit
     */
    public static WebPConfig defaults() {
        return preset(WebPPreset.DEFAULT, 75f);
    }

    /**
     * Initializes the configuration according to a predefined set of parameters (referred to by 'preset') and a given
     * quality factor.
     *
     * @throws IllegalArgumentException if the quality is not in [0, 100]
     * @libwebp src/enc/config_enc.c WebPConfigInitInternal
     */
    public static WebPConfig preset(WebPPreset preset, float quality) {
        requireNonNull(preset, "preset");
        final var builder = new Builder().quality(quality).targetSize(0).targetPsnr(0f).method(4).snsStrength(50).filterStrength(60)
                .filterSharpness(0).filterType(FilterType.STRONG).partitions(0).segments(4).pass(1).qmin(0).qmax(100).preprocessing(0)
                .autofilter(false).partitionLimit(0).alphaCompression(true).alphaFiltering(AlphaFiltering.FAST).alphaQuality(100)
                .lossless(false).exact(false).imageHint(WebPImageHint.DEFAULT).emulateJpegSize(false).lowMemory(false).nearLossless(100)
                .useSharpYuv(false);
        // TODO(skal): tune.
        switch (preset) {
            case PICTURE -> builder.snsStrength(80).filterSharpness(4).filterStrength(35).preprocessing(builder.preprocessing & ~2);
            case PHOTO -> builder.snsStrength(80).filterSharpness(3).filterStrength(30).preprocessing(builder.preprocessing | 2);
            case DRAWING -> builder.snsStrength(25).filterSharpness(6).filterStrength(10);
            case ICON -> builder.snsStrength(0).filterStrength(0).preprocessing(builder.preprocessing & ~2);
            case TEXT -> builder.snsStrength(0).filterStrength(0).preprocessing(builder.preprocessing & ~2).segments(2);
            case DEFAULT -> {
                // the base values
            }
        }
        return builder.build();
    }

    /**
     * Activate the lossless compression mode with the desired efficiency level between 0 (fastest, lowest compression)
     * and 9 (slower, best compression). A good default level is '6', providing a fair tradeoff between compression
     * speed and final compressed size.
     *
     * @return a copy of this configuration with lossless, method and quality set for the level
     * @throws IllegalArgumentException if the level is not in [0, 9]
     * @libwebp src/enc/config_enc.c WebPConfigLosslessPreset
     */
    public WebPConfig withLosslessPreset(int level) {
        require(level >= 0 && level <= MAX_LEVEL, "lossless preset level", level);
        return toBuilder().lossless(true).method(K_LOSSLESS_PRESET_METHOD[level]).quality(K_LOSSLESS_PRESET_QUALITY[level]).build();
    }

    /**
     * @return a builder initialized with {@link #defaults()}
     */
    public static Builder builder() {
        return defaults().toBuilder();
    }

    /**
     * @return a builder initialized with the values of this configuration
     */
    public Builder toBuilder() {
        return new Builder().lossless(lossless).quality(quality).method(method).imageHint(imageHint).targetSize(targetSize)
                .targetPsnr(targetPsnr).segments(segments).snsStrength(snsStrength).filterStrength(filterStrength)
                .filterSharpness(filterSharpness).filterType(filterType).autofilter(autofilter).alphaCompression(alphaCompression)
                .alphaFiltering(alphaFiltering).alphaQuality(alphaQuality).pass(pass).preprocessing(preprocessing).partitions(partitions)
                .partitionLimit(partitionLimit).emulateJpegSize(emulateJpegSize).lowMemory(lowMemory).nearLossless(nearLossless)
                .exact(exact).useSharpYuv(useSharpYuv).qmin(qmin).qmax(qmax);
    }

    /**
     * A mutable builder of {@link WebPConfig}, with one setter per component.
     */
    public static final class Builder {
        private boolean lossless;
        private float quality;
        private int method;
        private WebPImageHint imageHint;
        private int targetSize;
        private float targetPsnr;
        private int segments;
        private int snsStrength;
        private int filterStrength;
        private int filterSharpness;
        private FilterType filterType;
        private boolean autofilter;
        private boolean alphaCompression;
        private AlphaFiltering alphaFiltering;
        private int alphaQuality;
        private int pass;
        private int preprocessing;
        private int partitions;
        private int partitionLimit;
        private boolean emulateJpegSize;
        private boolean lowMemory;
        private int nearLossless;
        private boolean exact;
        private boolean useSharpYuv;
        private int qmin;
        private int qmax;

        private Builder() {
            // created by WebPConfig
        }

        /**
         * @return the validated configuration
         * @throws IllegalArgumentException naming the first invalid field
         */
        public WebPConfig build() {
            return new WebPConfig(lossless, quality, method, imageHint, targetSize, targetPsnr, segments, snsStrength, filterStrength,
                    filterSharpness, filterType, autofilter, alphaCompression, alphaFiltering, alphaQuality, pass, preprocessing, partitions,
                    partitionLimit, emulateJpegSize, lowMemory, nearLossless, exact, useSharpYuv, qmin, qmax);
        }

        /** @return this builder, see {@link WebPConfig#lossless()} */
        public Builder lossless(boolean lossless) {
            this.lossless = lossless;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#quality()} */
        public Builder quality(float quality) {
            this.quality = quality;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#method()} */
        public Builder method(int method) {
            this.method = method;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#imageHint()} */
        public Builder imageHint(WebPImageHint imageHint) {
            this.imageHint = imageHint;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#targetSize()} */
        public Builder targetSize(int targetSize) {
            this.targetSize = targetSize;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#targetPsnr()} */
        public Builder targetPsnr(float targetPsnr) {
            this.targetPsnr = targetPsnr;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#segments()} */
        public Builder segments(int segments) {
            this.segments = segments;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#snsStrength()} */
        public Builder snsStrength(int snsStrength) {
            this.snsStrength = snsStrength;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#filterStrength()} */
        public Builder filterStrength(int filterStrength) {
            this.filterStrength = filterStrength;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#filterSharpness()} */
        public Builder filterSharpness(int filterSharpness) {
            this.filterSharpness = filterSharpness;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#filterType()} */
        public Builder filterType(FilterType filterType) {
            this.filterType = filterType;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#autofilter()} */
        public Builder autofilter(boolean autofilter) {
            this.autofilter = autofilter;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#alphaCompression()} */
        public Builder alphaCompression(boolean alphaCompression) {
            this.alphaCompression = alphaCompression;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#alphaFiltering()} */
        public Builder alphaFiltering(AlphaFiltering alphaFiltering) {
            this.alphaFiltering = alphaFiltering;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#alphaQuality()} */
        public Builder alphaQuality(int alphaQuality) {
            this.alphaQuality = alphaQuality;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#pass()} */
        public Builder pass(int pass) {
            this.pass = pass;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#preprocessing()} */
        public Builder preprocessing(int preprocessing) {
            this.preprocessing = preprocessing;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#partitions()} */
        public Builder partitions(int partitions) {
            this.partitions = partitions;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#partitionLimit()} */
        public Builder partitionLimit(int partitionLimit) {
            this.partitionLimit = partitionLimit;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#emulateJpegSize()} */
        public Builder emulateJpegSize(boolean emulateJpegSize) {
            this.emulateJpegSize = emulateJpegSize;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#lowMemory()} */
        public Builder lowMemory(boolean lowMemory) {
            this.lowMemory = lowMemory;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#nearLossless()} */
        public Builder nearLossless(int nearLossless) {
            this.nearLossless = nearLossless;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#exact()} */
        public Builder exact(boolean exact) {
            this.exact = exact;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#useSharpYuv()} */
        public Builder useSharpYuv(boolean useSharpYuv) {
            this.useSharpYuv = useSharpYuv;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#qmin()} */
        public Builder qmin(int qmin) {
            this.qmin = qmin;
            return this;
        }

        /** @return this builder, see {@link WebPConfig#qmax()} */
        public Builder qmax(int qmax) {
            this.qmax = qmax;
            return this;
        }
    }
}
