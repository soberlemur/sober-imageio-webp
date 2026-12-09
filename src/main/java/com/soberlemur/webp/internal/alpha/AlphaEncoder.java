/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011, 2012, 2013 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/alpha_enc.c, src/dsp/alpha_processing.c, src/utils/utils.c. In this repository libwebp's
 * COPYING, PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the
 * BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.alpha;

import java.util.Arrays;

import com.soberlemur.webp.WebPConfig;
import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.Vp8lBitWriter;
import com.soberlemur.webp.internal.encode.EncodeStats;
import com.soberlemur.webp.internal.lossless.CrunchLoop;
import com.soberlemur.webp.internal.picture.ArgbPicture;
import com.soberlemur.webp.internal.picture.YuvPicture;

import static com.soberlemur.webp.internal.FormatConstants.ALPHA_HEADER_LEN;
import static com.soberlemur.webp.internal.FormatConstants.ALPHA_LOSSLESS_COMPRESSION;
import static com.soberlemur.webp.internal.FormatConstants.ALPHA_NO_COMPRESSION;
import static com.soberlemur.webp.internal.FormatConstants.ALPHA_PREPROCESSED_LEVELS;
import static com.soberlemur.webp.internal.alpha.AlphaFilters.WEBP_FILTER_BEST;
import static com.soberlemur.webp.internal.alpha.AlphaFilters.WEBP_FILTER_FAST;
import static com.soberlemur.webp.internal.alpha.AlphaFilters.WEBP_FILTER_LAST;
import static com.soberlemur.webp.internal.alpha.AlphaFilters.WEBP_FILTER_NONE;

/**
 * Alpha-plane compression: the payload of the ALPH chunk of lossy pictures with transparency. libwebp may run it in a
 * worker thread; here it is a plain call.
 */
public final class AlphaEncoder {

    private static final int FILTER_TRY_NONE = 1 << WEBP_FILTER_NONE;
    private static final int FILTER_TRY_ALL = (1 << WEBP_FILTER_LAST) - 1;

    private AlphaEncoder() {
        // static algorithms only
    }

    /**
     * Copies the alpha values into the green channel of {@code dst}, leaving the other channels zero.
     *
     * @libwebp src/dsp/alpha_processing.c DispatchAlphaToGreen_C
     */
    private static void dispatchAlphaToGreen(byte[] alpha, int alphaStride, int width, int height, int[] dst, int dstStride) {
        int alphaPos = 0;
        int dstPos = 0;
        for (int j = 0; j < height; ++j) {
            for (int i = 0; i < width; ++i) {
                dst[dstPos + i] = (alpha[alphaPos + i] & 0xff) << 8;  // leave A/R/B channels zero'd.
            }
            alphaPos += alphaStride;
            dstPos += dstStride;
        }
    }

    /**
     * Copy width x height pixels from 'src' to 'dst' honoring the strides.
     *
     * @libwebp src/utils/utils.c WebPCopyPlane
     */
    private static void copyPlane(byte[] src, int srcStride, byte[] dst, int dstStride, int width, int height) {
        int srcPos = 0;
        int dstPos = 0;
        for (int row = height; row > 0; --row) {
            System.arraycopy(src, srcPos, dst, dstPos, width);
            srcPos += srcStride;
            dstPos += dstStride;
        }
    }

    // -----------------------------------------------------------------------------
    // Encodes the given alpha data via specified compression method 'method'.
    // The pre-processing (quantization) is performed if 'quality' is less than 100.
    // For such cases, the encoding is lossy. The valid range is [0, 100] for
    // 'quality' and [0, 1] for 'method':
    //   'method = 0' - No compression;
    //   'method = 1' - Use lossless coder on the alpha plane only
    // 'filter' values [0, 4] correspond to prediction modes none, horizontal,
    // vertical & gradient filters. The prediction mode 4 will try all the
    // prediction modes 0 to 3 and pick the best one.
    // 'effort_level': specifies how much effort must be spent to try and reduce
    //  the compressed output size. In range 0 (quick) to 6 (slow).
    //
    // 'output' corresponds to the buffer containing compressed alpha data.
    //          This buffer is allocated by this method and caller should call
    //          WebPSafeFree(*output) when done.
    // 'output_size' corresponds to size of this compressed alpha buffer.
    //
    // Returns 1 on successfully encoding the alpha and
    //         0 if either:
    //           invalid quality or method, or
    //           memory allocation for the compressed data fails.

    /**
     * Encodes the {@code width x height} plane {@code data} with the lossless encoder, the values in the green channel.
     *
     * @param effortLevel in [0..6] range
     * @param stats       receives the lossless statistics
     * @return false if the bit writer failed
     * @throws WebPEncodingException OUT_OF_MEMORY if VP8LEncodeStream fails. In libwebp that error lands on the local
     *                               picture and EncodeAlpha reports OUT_OF_MEMORY; without a progress hook it is the
     *                               only error VP8LEncodeStream reports, so the exception propagates as is.
     * @libwebp src/enc/alpha_enc.c EncodeLossless
     */
    private static boolean encodeLossless(byte[] data, int width, int height, int effortLevel, boolean useQuality100, Vp8lBitWriter bw,
            EncodeStats stats) throws WebPEncodingException {
        final var config = WebPConfig.defaults().toBuilder();  // WebPConfigInit
        // WebPPictureAlloc with use_argb = 1: argb_stride = width. picture.stats = stats goes to VP8LEncodeStream below.
        final var picture = new ArgbPicture(width, height, new int[width * height], width);

        // Transfer the alpha values to the green channel.
        dispatchAlphaToGreen(data, width, picture.width(), picture.height(), picture.argb(), picture.argbStride());

        config.lossless(true);
        // Enable exact, or it would alter RGB values of transparent alpha, which is
        // normally OK but not here since we are not encoding the input image but  an
        // internal encoding-related image containing necessary exact information in
        // RGB channels.
        config.exact(true);
        config.method(effortLevel);  // impact is very small
        // Set a low default quality for encoding alpha. Ensure that Alpha quality at
        // lower methods (3 and below) is less than the threshold for triggering
        // costly 'BackwardReferencesTraceBackwards'.
        // If the alpha quality is set to 100 and the method to 6, allow for a high
        // lossless quality to trigger the cruncher.
        config.quality((useQuality100 && effortLevel == 6) ? 100 : 8f * effortLevel);

        CrunchLoop.encodeStream(config.build(), picture, bw, null, stats);
        final boolean ok = !bw.error();  // always true: encodeStream throws when bw fails
        if (!ok) {
            bw.wipeOut();
        }
        return ok;
    }

    // -----------------------------------------------------------------------------

    /**
     * This function always returns an initialized 'bw' object, even upon error.
     *
     * @param effortLevel in [0..6] range
     * @param tmpAlpha    receives the filtered plane; unused, and may be null, for WEBP_FILTER_NONE
     * @return false if a bit writer failed
     * @throws WebPEncodingException see {@link #encodeLossless}
     * @libwebp src/enc/alpha_enc.c EncodeAlphaInternal
     */
    static boolean encodeAlphaInternal(byte[] data, int width, int height, int method, int filter, boolean reduceLevels, int effortLevel,
            byte[] tmpAlpha, FilterTrial result) throws WebPEncodingException {
        boolean ok = false;
        final byte[] alphaSrc;
        final int dataSize = width * height;
        byte[] output = null;
        int outputSize = 0;
        final var tmpBw = new Vp8lBitWriter(result.bw().maxBufferSize());

        assert filter >= 0 && filter < WEBP_FILTER_LAST;

        result.stats().clear();

        // filter_func = WebPFilters[filter], which is NULL for WEBP_FILTER_NONE
        if (filter != WEBP_FILTER_NONE) {
            AlphaFilters.webPFilters(filter, data, width, height, width, tmpAlpha);
            alphaSrc = tmpAlpha;
        } else {
            alphaSrc = data;
        }

        if (method != ALPHA_NO_COMPRESSION) {
            ok = tmpBw.init(dataSize >> 3);
            ok = ok && encodeLossless(alphaSrc, width, height, effortLevel, !reduceLevels, tmpBw, result.stats());
            if (ok) {
                output = tmpBw.finish();
                ok = !tmpBw.error();
            }
            if (!ok) {
                tmpBw.wipeOut();
                result.bw().wipeOut();  // memset(&result->bw, 0, sizeof(result->bw))
                return false;
            }
            outputSize = tmpBw.numBytes();
            if (outputSize > dataSize) {
                // compressed size is larger than source! Revert to uncompressed mode.
                method = ALPHA_NO_COMPRESSION;
                tmpBw.wipeOut();
                result.stats().clear();
            }
        }

        if (method == ALPHA_NO_COMPRESSION) {
            output = alphaSrc;
            outputSize = dataSize;
            ok = true;
        }

        // Emit final result.
        int header = method | (filter << 2);
        if (reduceLevels) {
            header |= ALPHA_PREPROCESSED_LEVELS << 4;
        }

        ok &= result.bw().init(ALPHA_HEADER_LEN + (long) outputSize);
        ok = ok && result.bw().append(new byte[] { (byte) header }, 0, ALPHA_HEADER_LEN);
        ok = ok && result.bw().append(output, 0, outputSize);

        if (method != ALPHA_NO_COMPRESSION) {
            tmpBw.wipeOut();
        }
        ok = ok && !result.bw().error();
        result.score(result.bw().size());
        return ok;
    }

    // -----------------------------------------------------------------------------

    /**
     * @return the number of distinct values in the plane
     * @libwebp src/enc/alpha_enc.c GetNumColors
     */
    static int getNumColors(byte[] data, int width, int height, int stride) {
        int colors = 0;
        final int[] color = new int[256];

        for (int j = 0; j < height; ++j) {
            final int p = j * stride;
            for (int i = 0; i < width; ++i) {
                color[data[p + i] & 0xff] = 1;
            }
        }
        for (int j = 0; j < 256; ++j) {
            if (color[j] > 0) {
                ++colors;
            }
        }
        return colors;
    }

    /**
     * Given the input 'filter' option, return an OR'd bit-set of filters to try.
     *
     * @param filter WEBP_FILTER_NONE, WEBP_FILTER_FAST or WEBP_FILTER_BEST
     * @libwebp src/enc/alpha_enc.c GetFilterMap
     */
    static int getFilterMap(byte[] alpha, int width, int height, int filter, int effortLevel) {
        int bitMap = 0;
        if (filter == WEBP_FILTER_FAST) {
            // Quick estimate of the best candidate.
            final boolean tryFilterNone = (effortLevel > 3);
            final int kMinColorsForFilterNone = 16;
            final int kMaxColorsForFilterNone = 192;
            final int numColors = getNumColors(alpha, width, height, width);
            // For low number of colors, NONE yields better compression.
            filter = (numColors <= kMinColorsForFilterNone) ? WEBP_FILTER_NONE : AlphaFilters.estimateBestFilter(alpha, width, height);
            bitMap |= 1 << filter;
            // For large number of colors, try FILTER_NONE in addition to the best
            // filter as well.
            if (tryFilterNone || numColors > kMaxColorsForFilterNone) {
                bitMap |= FILTER_TRY_NONE;
            }
        } else if (filter == WEBP_FILTER_NONE) {
            bitMap = FILTER_TRY_NONE;
        } else {  // WEBP_FILTER_BEST -> try all
            bitMap = FILTER_TRY_ALL;
        }
        return bitMap;
    }

    /**
     * Encodes the plane with each filter of the map of {@link #getFilterMap} and keeps the smallest result.
     *
     * @param best  receives the smallest trial; its bit writer holds the output ({@code VP8BitWriterBuf},
     *              {@code VP8BitWriterSize})
     * @param stats pic->stats, receives the lossless statistics of the best trial; may be null
     * @return false if a bit writer failed
     * @throws WebPEncodingException see {@link #encodeLossless}
     * @libwebp src/enc/alpha_enc.c ApplyFiltersAndEncode
     */
    private static boolean applyFiltersAndEncode(byte[] alpha, int width, int height, int dataSize, int method, int filter,
            boolean reduceLevels, int effortLevel, FilterTrial best, EncodeStats stats) throws WebPEncodingException {
        boolean ok = true;
        int tryMap = getFilterMap(alpha, width, height, filter, effortLevel);
        best.init();

        if (tryMap != FILTER_TRY_NONE) {
            final byte[] filteredAlpha = new byte[dataSize];

            for (filter = WEBP_FILTER_NONE; ok && tryMap != 0; ++filter, tryMap >>>= 1) {
                if ((tryMap & 1) != 0) {
                    final var trial = new FilterTrial(best.bw().maxBufferSize());
                    ok = encodeAlphaInternal(alpha, width, height, method, filter, reduceLevels, effortLevel, filteredAlpha, trial);
                    if (ok && trial.score() < best.score()) {
                        best.bw().wipeOut();
                        best.copyFrom(trial);
                    } else {
                        trial.bw().wipeOut();
                    }
                }
            }
        } else {
            ok = encodeAlphaInternal(alpha, width, height, method, WEBP_FILTER_NONE, reduceLevels, effortLevel, null, best);
        }
        if (ok) {
            if (stats != null) {
                stats.losslessFeatures(best.stats().losslessFeatures());
                stats.histogramBits(best.stats().histogramBits());
                stats.transformBits(best.stats().transformBits());
                stats.crossColorTransformBits(best.stats().crossColorTransformBits());
                stats.cacheBits(best.stats().cacheBits());
                stats.paletteSize(best.stats().paletteSize());
                stats.losslessSize(best.stats().losslessSize());
                stats.losslessHdrSize(best.stats().losslessHdrSize());
                stats.losslessDataSize(best.stats().losslessDataSize());
            }
        } else {
            best.bw().wipeOut();
        }
        return ok;
    }

    /**
     * @param stats         pic->stats, may be null
     * @param sse           receives the squared error of the level quantization in {@code sse[0]} when {@code stats} is
     *                      not null ({@code enc->sse[3]})
     * @param maxBufferSize the size the buffers of the bit writers can't exceed
     * @return the compressed alpha data, exactly sized
     * @throws WebPEncodingException OUT_OF_MEMORY when the encoding fails (an imprecise error, as in libwebp)
     * @libwebp src/enc/alpha_enc.c EncodeAlpha
     */
    private static byte[] encodeAlpha(YuvPicture pic, EncodeStats stats, long[] sse, int quality, int method, int filter, int effortLevel,
            int maxBufferSize) throws WebPEncodingException {
        final int width = pic.width();
        final int height = pic.height();

        final int dataSize = width * height;
        boolean ok = true;
        final boolean reduceLevels = (quality < 100);

        // quick correctness checks
        assert pic.a() != null && pic.aStride() >= width;
        // The quality and method checks (VP8_ENC_ERROR_INVALID_CONFIGURATION) cannot fail: WebPConfig validates
        // alpha_quality, and alpha_compression is a boolean.

        if (method == ALPHA_NO_COMPRESSION) {
            // Don't filter, as filtering will make no impact on compressed size.
            filter = WEBP_FILTER_NONE;
        }

        final byte[] quantAlpha = new byte[dataSize];
        final long[] quantSse = new long[1];

        // Extract alpha data (width x height) from raw_data (stride x height).
        copyPlane(pic.a(), pic.aStride(), quantAlpha, width, width, height);

        if (reduceLevels) {  // No Quantization required for 'quality = 100'.
            // 16 alpha levels gives quite a low MSE w.r.t original alpha plane hence
            // mapped to moderate quality 70. Hence Quality:[0, 70] -> Levels:[2, 16]
            // and Quality:]70, 100] -> Levels:]16, 256].
            final int alphaLevels = (quality <= 70) ? (2 + quality / 5) : (16 + (quality - 70) * 8);
            ok = QuantLevels.quantizeLevels(quantAlpha, width, height, alphaLevels, quantSse);
        }

        final var best = new FilterTrial(maxBufferSize);
        if (ok) {
            ok = applyFiltersAndEncode(quantAlpha, width, height, dataSize, method, filter, reduceLevels, effortLevel, best, stats);
            if (stats != null) {  // need stats?
                sse[0] = quantSse[0];
            }
        }
        if (!ok) {
            throw new WebPEncodingException(WebPEncodingError.OUT_OF_MEMORY);  // imprecise
        }
        return Arrays.copyOf(best.bw().buf(), best.bw().size());
    }

    //------------------------------------------------------------------------------
    // Main calls

    /**
     * Compresses the alpha plane of {@code picture}: the payload of the ALPH chunk.
     *
     * @param config        the configuration: method, alpha_quality, alpha_compression and alpha_filtering are used
     * @param picture       the picture; its alpha plane must exist
     * @param stats         pic->stats, receives the lossless statistics of the alpha plane; may be null
     * @param sse           receives the squared error of the alpha level quantization in {@code sse[0]} when
     *                      {@code stats} is not null ({@code enc->sse[3]})
     * @param maxBufferSize the size the buffers of the bit writers can't exceed
     * @return the ALPH chunk payload, exactly sized (enc->alpha_data and enc->alpha_data_size)
     * @throws WebPEncodingException OUT_OF_MEMORY when the encoding fails
     * @libwebp src/enc/alpha_enc.c CompressAlphaJob
     */
    public static byte[] compressAlpha(WebPConfig config, YuvPicture picture, EncodeStats stats, long[] sse, int maxBufferSize)
            throws WebPEncodingException {
        final int effortLevel = config.method();  // maps to [0..6]
        final int filter = switch (config.alphaFiltering()) {
            case NONE -> WEBP_FILTER_NONE;
            case FAST -> WEBP_FILTER_FAST;
            case BEST -> WEBP_FILTER_BEST;
        };
        final int alphaCompression = config.alphaCompression() ? ALPHA_LOSSLESS_COMPRESSION : ALPHA_NO_COMPRESSION;
        // The soundness check alpha_size != (uint32_t)alpha_size (VP8_ENC_ERROR_FILE_TOO_BIG) cannot fail: a Java array
        // holds fewer than 2^31 bytes.
        return encodeAlpha(picture, stats, sse, config.alphaQuality(), alphaCompression, filter, effortLevel, maxBufferSize);
    }
}
