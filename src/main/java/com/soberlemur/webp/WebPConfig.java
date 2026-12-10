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
 * ({@code thread_level}, {@code show_compressed}, the reserved {@code use_delta_palette}). A {@link Builder} creates it
 * and validates the values as {@code WebPValidateConfig} does.
 *
 * <p>Instances are immutable. Further libwebp fields may be added in later 1.x releases, each with a default that
 * keeps the current output.
 *
 * @libwebp src/webp/encode.h WebPConfig
 */
public final class WebPConfig {

    private static final int MAX_LEVEL = 9;

    // Mapping between -z level and -m / -q parameter settings.
    private static final int[] K_LOSSLESS_PRESET_METHOD = { 0, 1, 2, 3, 3, 4, 4, 4, 5, 6 };
    private static final int[] K_LOSSLESS_PRESET_QUALITY = { 0, 20, 25, 30, 50, 50, 75, 90, 90, 100 };

    private final Values values;

    private WebPConfig(Values values) {
        this.values = values;
    }

    /**
     * The values of a configuration. The constructor validates them, with negated conditions so that NaN is rejected
     * too, and turns -0.0 into 0.0, which encodes the same but would make equal configurations unequal.
     *
     * @throws IllegalArgumentException naming the first invalid field
     * @libwebp src/enc/config_enc.c WebPValidateConfig
     */
    private record Values(boolean lossless, float quality, int method, WebPImageHint imageHint, int targetSize, float targetPsnr, int segments,
                          int snsStrength, int filterStrength, int filterSharpness, FilterType filterType, boolean autofilter, boolean alphaCompression,
                          AlphaFiltering alphaFiltering, int alphaQuality, int pass, int preprocessing, int partitions, int partitionLimit,
                          boolean emulateJpegSize, boolean lowMemory, int nearLossless, boolean exact, boolean useSharpYuv, int qmin, int qmax) {
        Values {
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
            require(qmin <= qmax, "qmin", qmin + " (greater than qmax " + qmax + ")");
            require(preprocessing >= 0 && preprocessing <= 7, "preprocessing", preprocessing);
            require(partitions >= 0 && partitions <= 3, "partitions", partitions);
            require(partitionLimit >= 0 && partitionLimit <= 100, "partitionLimit", partitionLimit);
            require(alphaQuality >= 0 && alphaQuality <= 100, "alphaQuality", alphaQuality);
            require(nearLossless >= 0 && nearLossless <= 100, "nearLossless", nearLossless);
            quality += 0f;
            targetPsnr += 0f;
        }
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
        return new Builder(values);
    }

    /**
     * @return lossless encoding (false = lossy)
     */
    public boolean lossless() {
        return values.lossless();
    }

    /**
     * @return between 0 and 100. For lossy, 0 gives the smallest size and 100 the largest. For lossless, this parameter
     * is the amount of effort put into the compression: 0 is the fastest but gives larger files compared to the
     * slowest, but best, 100.
     */
    public float quality() {
        return values.quality();
    }

    /**
     * @return quality/speed trade-off (0=fast, 6=slower-better)
     */
    public int method() {
        return values.method();
    }

    /**
     * @return hint for image type (lossless only for now)
     */
    public WebPImageHint imageHint() {
        return values.imageHint();
    }

    /**
     * @return if non-zero, set the desired target size in bytes. Takes precedence over the 'compression' parameter.
     */
    public int targetSize() {
        return values.targetSize();
    }

    /**
     * @return if non-zero, specifies the minimal distortion to try to achieve. Takes precedence over target_size.
     */
    public float targetPsnr() {
        return values.targetPsnr();
    }

    /**
     * @return maximum number of segments to use, in [1..4]
     */
    public int segments() {
        return values.segments();
    }

    /**
     * @return Spatial Noise Shaping. 0=off, 100=maximum.
     */
    public int snsStrength() {
        return values.snsStrength();
    }

    /**
     * @return range: [0 = off .. 100 = strongest]
     */
    public int filterStrength() {
        return values.filterStrength();
    }

    /**
     * @return range: [0 = off .. 7 = least sharp]
     */
    public int filterSharpness() {
        return values.filterSharpness();
    }

    /**
     * @return filtering type (only used if filter_strength &gt; 0 or autofilter &gt; 0)
     */
    public FilterType filterType() {
        return values.filterType();
    }

    /**
     * @return auto adjust filter's strength
     */
    public boolean autofilter() {
        return values.autofilter();
    }

    /**
     * @return whether the alpha plane is compressed with WebP lossless
     */
    public boolean alphaCompression() {
        return values.alphaCompression();
    }

    /**
     * @return predictive filtering method for alpha plane
     */
    public AlphaFiltering alphaFiltering() {
        return values.alphaFiltering();
    }

    /**
     * @return between 0 (smallest size) and 100 (lossless)
     */
    public int alphaQuality() {
        return values.alphaQuality();
    }

    /**
     * @return number of entropy-analysis passes (in [1..10])
     */
    public int pass() {
        return values.pass();
    }

    /**
     * @return preprocessing filter bitmask: 1=segment-smooth, 2=pseudo-random dithering, 4=sharp YUV
     */
    public int preprocessing() {
        return values.preprocessing();
    }

    /**
     * @return log2(number of token partitions) in [0..3]
     */
    public int partitions() {
        return values.partitions();
    }

    /**
     * @return quality degradation allowed to fit the 512k limit on prediction modes coding (0: no degradation, 100:
     * maximum possible degradation)
     */
    public int partitionLimit() {
        return values.partitionLimit();
    }

    /**
     * @return if true, compression parameters will be remapped to better match the expected output size from JPEG
     * compression. Generally, the output size will be similar but the degradation will be lower.
     */
    public boolean emulateJpegSize() {
        return values.emulateJpegSize();
    }

    /**
     * @return if set, reduce memory usage (but increase CPU use)
     */
    public boolean lowMemory() {
        return values.lowMemory();
    }

    /**
     * @return near lossless encoding [0 = max loss .. 100 = off]
     */
    public int nearLossless() {
        return values.nearLossless();
    }

    /**
     * @return if true, preserve the exact RGB values under transparent area. Otherwise, discard this invisible RGB
     * information for better compression.
     */
    public boolean exact() {
        return values.exact();
    }

    /**
     * @return if needed, use sharp (and slow) RGB-&gt;YUV conversion
     */
    public boolean useSharpYuv() {
        return values.useSharpYuv();
    }

    /**
     * @return minimum permissible quality factor
     */
    public int qmin() {
        return values.qmin();
    }

    /**
     * @return maximum permissible quality factor
     */
    public int qmax() {
        return values.qmax();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof WebPConfig config && values.equals(config.values);
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }

    /**
     * @return the values, as a record would print them
     */
    @Override
    public String toString() {
        return getClass().getSimpleName() + values.toString().substring(Values.class.getSimpleName().length());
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

        private Builder(Values v) {
            lossless = v.lossless();
            quality = v.quality();
            method = v.method();
            imageHint = v.imageHint();
            targetSize = v.targetSize();
            targetPsnr = v.targetPsnr();
            segments = v.segments();
            snsStrength = v.snsStrength();
            filterStrength = v.filterStrength();
            filterSharpness = v.filterSharpness();
            filterType = v.filterType();
            autofilter = v.autofilter();
            alphaCompression = v.alphaCompression();
            alphaFiltering = v.alphaFiltering();
            alphaQuality = v.alphaQuality();
            pass = v.pass();
            preprocessing = v.preprocessing();
            partitions = v.partitions();
            partitionLimit = v.partitionLimit();
            emulateJpegSize = v.emulateJpegSize();
            lowMemory = v.lowMemory();
            nearLossless = v.nearLossless();
            exact = v.exact();
            useSharpYuv = v.useSharpYuv();
            qmin = v.qmin();
            qmax = v.qmax();
        }

        /**
         * @return the validated configuration
         * @throws IllegalArgumentException naming the first invalid field
         */
        public WebPConfig build() {
            return new WebPConfig(new Values(lossless, quality, method, imageHint, targetSize, targetPsnr, segments, snsStrength, filterStrength,
                    filterSharpness, filterType, autofilter, alphaCompression, alphaFiltering, alphaQuality, pass, preprocessing, partitions,
                    partitionLimit, emulateJpegSize, lowMemory, nearLossless, exact, useSharpYuv, qmin, qmax));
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

        /**
         * @return this builder, see {@link WebPConfig#imageHint()}
         * @throws NullPointerException if {@code imageHint} is null
         */
        public Builder imageHint(WebPImageHint imageHint) {
            this.imageHint = requireNonNull(imageHint, "imageHint");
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

        /**
         * @return this builder, see {@link WebPConfig#filterType()}
         * @throws NullPointerException if {@code filterType} is null
         */
        public Builder filterType(FilterType filterType) {
            this.filterType = requireNonNull(filterType, "filterType");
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

        /**
         * @return this builder, see {@link WebPConfig#alphaFiltering()}
         * @throws NullPointerException if {@code alphaFiltering} is null
         */
        public Builder alphaFiltering(AlphaFiltering alphaFiltering) {
            this.alphaFiltering = requireNonNull(alphaFiltering, "alphaFiltering");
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
