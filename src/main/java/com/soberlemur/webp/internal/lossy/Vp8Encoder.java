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
 * Ported from libwebp src/enc/vp8i_enc.h, src/enc/webp_enc.c, src/enc/alpha_enc.c. In this repository libwebp's
 * COPYING, PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the
 * BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import com.soberlemur.webp.FilterType;
import com.soberlemur.webp.WebPConfig;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.alpha.AlphaEncoder;
import com.soberlemur.webp.internal.bits.Vp8BitWriter;
import com.soberlemur.webp.internal.encode.EncodeStats;
import com.soberlemur.webp.internal.encode.Progress;
import com.soberlemur.webp.internal.picture.YuvPicture;

import static com.soberlemur.webp.internal.lossy.Vp8Constants.B_DC_PRED;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.ERROR_DIFFUSION_QUALITY;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.MAX_LF_LEVELS;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.MAX_NUM_PARTITIONS;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_MB_SEGMENTS;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.RD_OPT_BASIC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.RD_OPT_NONE;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.RD_OPT_TRELLIS;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.RD_OPT_TRELLIS_ALL;

/**
 * The VP8 encoder state. C's single allocation is split into one array per area, none of which is read across its
 * boundaries:
 * <ul>
 * <li>the {@code VP8MBInfo} bitfields are parallel arrays indexed by macroblock: {@link #mbType}, {@link #mbUvMode},
 * {@link #mbSkip}, {@link #mbSegment} and {@link #mbAlpha};</li>
 * <li>{@code preds} points at {@link #PREDS_BASE}{@code (predsW)} in {@link #preds()}, so that the top row and left
 * column of boundary predictions are at negative offsets;</li>
 * <li>{@code nz} points at index 1 of {@link #nz()}: {@code nz[-1]} is index 0;</li>
 * <li>{@code y_top} and {@code uv_top} are the two halves of {@link #top()}, at 0 and {@link #topStride()};</li>
 * <li>{@code lf_stats[s][i]} is {@link #lfStats()}{@code [s * MAX_LF_LEVELS + i]}, null if autofilter is off;</li>
 * <li>{@code top_derr[x][ch][i]} is {@link #topDerr()}{@code [4 * x + 2 * ch + i]}, null if error diffusion is off.</li>
 * </ul>
 * The progress percent ({@code enc->percent}) and the picture's progress hook are held by {@link #progress()}.
 *
 * @libwebp src/enc/vp8i_enc.h VP8Encoder
 */
final class Vp8Encoder {

    private final WebPConfig config;  // user configuration and parameters
    private final YuvPicture pic;  // input / output picture
    private final EncodeStats stats;  // the picture's stats, or null
    private final Progress progress;

    // headers
    // filtering information (VP8EncFilterHeader)
    private boolean filterSimple;  // filtering type: false=complex, true=simple
    private int filterLevel;  // base filter level [0..63]
    private int filterSharpness;  // [0..7]
    private int i4x4LfDelta;  // delta filter level for i4x4 relative to i16x16
    // segment information (VP8EncSegmentHeader)
    private int numSegments;  // Actual number of segments. 1 segment only = unused.
    private boolean updateMap;  // whether to update the segment map or not. must be false if there's only 1 segment.
    private int segmentHdrSize;  // bit-cost for transmitting the segment map
    private final int profile;  // VP8's profile, deduced from Config.

    // dimension, in macroblock units.
    private final int mbW;
    private final int mbH;
    private final int predsW;  // stride of the *preds prediction plane (=4*mb_w + 1)

    // number of partitions (1, 2, 4 or 8 = MAX_NUM_PARTITIONS)
    private int numParts;

    // per-partition boolean decoders.
    private final Vp8BitWriter bw;  // part0
    private final Vp8BitWriter[] parts = new Vp8BitWriter[MAX_NUM_PARTITIONS];  // token partitions
    private final TokenBuffer tokens;  // token buffer

    // transparency blob
    private boolean hasAlpha;
    private byte[] alphaData;  // non-null if transparency is present
    private int alphaDataSize;

    // quantization info (one set of DC/AC dequant factor per segment)
    private final Vp8SegmentInfo[] dqm = new Vp8SegmentInfo[NUM_MB_SEGMENTS];
    private int baseQuant;  // nominal quantizer value. Only used for relative coding of segments' quant.
    private int alpha;  // global susceptibility (<=> complexity)
    private int uvAlpha;  // U/V quantization susceptibility

    // global offset of quantizers, shared by all segments
    private int dqY1Dc;
    private int dqY2Dc;
    private int dqY2Ac;
    private int dqUvDc;
    private int dqUvAc;

    // probabilities and statistics
    private final Vp8EncProba proba = new Vp8EncProba();
    private final Trellis trellis = new Trellis();
    private final long[] sse = new long[4];  // sum of Y/U/V/A squared errors for all macroblocks
    private long sseCount;  // pixel count for the sse[] stats
    private int codedSize;
    private final int[] residualBytes = new int[3 * NUM_MB_SEGMENTS];  // [3][4]
    private final int[] blockCount = new int[3];

    // quality/speed settings
    private int method;  // 0=fastest, 6=best/slowest.
    private int rdOptLevel;  // Deduced from method.
    private int maxI4HeaderBits;  // partition #0 safeness factor
    private int mbHeaderLimit;  // rough limit for header bits per MB
    private boolean doSearch;  // derived from config->target_XXX
    private boolean useTokens;  // if true, use token buffer

    // Memory
    private final byte[] mbType;  // contextual macroblock infos: 0=i4x4, 1=i16x16
    private final byte[] mbUvMode;
    private final byte[] mbSkip;
    private final byte[] mbSegment;
    private final byte[] mbAlpha;  // quantization-susceptibility, uint8_t
    private final byte[] preds;  // predictions modes: (4*mb_w+1) * (4*mb_h+1)
    private final int[] nz;  // non-zero bit context: mb_w+1
    private final byte[] top;  // top luma samples, then top u/v samples. U and V are packed into 16 bytes (8 U + 8 V)
    private final int topStride;
    private final double[] lfStats;  // autofilter stats (if null, autofilter is off)
    private final byte[] topDerr;  // diffusion error (null if disabled)

    /**
     * @param stats         receives the statistics, or null
     * @param maxBufferSize the size the buffers of the bit writers can't exceed
     * @libwebp src/enc/webp_enc.c InitVP8Encoder
     */
    Vp8Encoder(WebPConfig config, YuvPicture picture, Progress progress, EncodeStats stats, int maxBufferSize) {
        final boolean useFilter = (config.filterStrength() > 0) || config.autofilter();
        this.mbW = (picture.width() + 15) >> 4;
        this.mbH = (picture.height() + 15) >> 4;
        this.predsW = 4 * mbW + 1;
        final int predsH = 4 * mbH + 1;
        this.topStride = mbW * 16;
        final int infoSize = mbW * mbH;
        this.mbType = new byte[infoSize];
        this.mbUvMode = new byte[infoSize];
        this.mbSkip = new byte[infoSize];
        this.mbSegment = new byte[infoSize];
        this.mbAlpha = new byte[infoSize];
        this.preds = new byte[predsW * predsH];
        this.nz = new int[mbW + 1];
        this.top = new byte[2 * topStride];
        this.lfStats = config.autofilter() ? new double[NUM_MB_SEGMENTS * MAX_LF_LEVELS] : null;
        this.topDerr = (config.quality() <= ERROR_DIFFUSION_QUALITY || config.pass() > 1) ? new byte[mbW * 4] : null;
        for (int s = 0; s < NUM_MB_SEGMENTS; ++s) {
            dqm[s] = new Vp8SegmentInfo();
        }
        this.bw = new Vp8BitWriter(maxBufferSize);
        for (int p = 0; p < MAX_NUM_PARTITIONS; ++p) {
            parts[p] = new Vp8BitWriter(maxBufferSize);
        }
        this.numParts = 1 << config.partitions();
        this.config = config;
        this.profile = useFilter ? ((config.filterType() == FilterType.STRONG) ? 0 : 1) : 2;
        this.pic = picture;
        this.stats = stats;
        this.progress = progress;
        mapConfigToTools();
        Tree.defaultProbas(this);
        resetSegmentHeader();
        resetFilterHeader();
        resetBoundaryPredictions();
        initAlpha();
        final float scale = 1.f + config.quality() * 5.f / 100.f;  // in [1,6]
        this.tokens = new TokenBuffer((int) (mbW * mbH * 4 * scale));
    }

    /**
     * @libwebp src/enc/webp_enc.c ResetSegmentHeader
     */
    private void resetSegmentHeader() {
        numSegments = config.segments();
        updateMap = (numSegments > 1);
        segmentHdrSize = 0;
    }

    /**
     * @libwebp src/enc/webp_enc.c ResetFilterHeader
     */
    private void resetFilterHeader() {
        filterSimple = true;
        filterLevel = 0;
        filterSharpness = 0;
        i4x4LfDelta = 0;
    }

    /**
     * @libwebp src/enc/webp_enc.c ResetBoundaryPredictions
     */
    private void resetBoundaryPredictions() {
        final int top = predsBase() - predsW;
        final int left = predsBase() - 1;
        for (int i = -1; i < 4 * mbW; ++i) {
            preds[top + i] = B_DC_PRED;
        }
        for (int i = 0; i < 4 * mbH; ++i) {
            preds[left + i * predsW] = B_DC_PRED;
        }
        nz[0] = 0;  // constant
    }

    /**
     * @libwebp src/enc/webp_enc.c MapConfigToTools
     */
    private void mapConfigToTools() {
        final int limit = 100 - config.partitionLimit();
        method = config.method();
        rdOptLevel = methodToRdOptLevel(method);
        maxI4HeaderBits = 256 * 16 * 16  // upper bound: up to 16bit per 4x4 block
                * (limit * limit) / (100 * 100);  // ... modulated with a quadratic curve.
        mbHeaderLimit = (int) (256L * 510 * 8 * 1024 / (mbW * mbH));
        doSearch = (config.targetSize() > 0 || config.targetPsnr() > 0);
        if (!config.lowMemory()) {
            useTokens = (rdOptLevel >= RD_OPT_BASIC);  // need rd stats
            if (useTokens) {
                numParts = 1;  // doesn't work with multi-partition
            }
        }
    }

    private static int methodToRdOptLevel(int method) {
        final int level;
        if (method >= 6) {
            level = RD_OPT_TRELLIS_ALL;
        } else if (method >= 5) {
            level = RD_OPT_TRELLIS;
        } else {
            level = (method >= 3) ? RD_OPT_BASIC : RD_OPT_NONE;
        }
        return level;
    }

    /**
     * @libwebp src/enc/alpha_enc.c VP8EncInitAlpha
     */
    private void initAlpha() {
        hasAlpha = pic.hasTransparency();
        alphaData = null;
        alphaDataSize = 0;
    }

    /**
     * Compresses the alpha plane right away: the alpha worker thread is not ported.
     *
     * @throws WebPEncodingException with OUT_OF_MEMORY if the alpha encoding fails
     * @libwebp src/enc/alpha_enc.c VP8EncStartAlpha
     */
    void startAlpha() throws WebPEncodingException {
        if (hasAlpha) {
            final long[] alphaSse = new long[1];
            alphaData = AlphaEncoder.compressAlpha(config, pic, stats, alphaSse, bw.maxBufferSize());
            alphaDataSize = alphaData.length;
            if (stats != null) {
                sse[3] = alphaSse[0];
            }
        }
    }

    /**
     * @throws WebPEncodingException with USER_ABORT if the user aborted
     * @libwebp src/enc/alpha_enc.c VP8EncFinishAlpha
     */
    void finishAlpha() throws WebPEncodingException {
        progress.report(progress.percent() + 20);
    }

    /**
     * Index of {@code enc->preds[0]} in {@link #preds()}.
     */
    int predsBase() {
        return 1 + predsW;
    }

    /**
     * The arguments are {@code uint64_t} counts, far below 2^63.
     *
     * @libwebp src/enc/webp_enc.c GetPSNR
     */
    private static double getPsnr(long err, long size) {
        // size, a pixel count, is never 0
        return (err > 0 && size > 0) ? 10. * StrictMath.log10(255. * 255. * size / err) : 99.;
    }

    /**
     * @libwebp src/enc/webp_enc.c FinalizePSNR
     */
    private void finalizePsnr() {
        final long size = sseCount;
        final float[] psnr = stats.psnr();
        psnr[0] = (float) getPsnr(sse[0], size);
        psnr[1] = (float) getPsnr(sse[1], size / 4);
        psnr[2] = (float) getPsnr(sse[2], size / 4);
        psnr[3] = (float) getPsnr(sse[0] + sse[1] + sse[2], size * 3 / 2);
        psnr[4] = (float) getPsnr(sse[3], size);
    }

    /**
     * @libwebp src/enc/webp_enc.c StoreStats
     */
    void storeStats() throws WebPEncodingException {
        if (stats != null) {
            for (int i = 0; i < NUM_MB_SEGMENTS; ++i) {
                stats.segmentLevel()[i] = dqm[i].fstrength();
                stats.segmentQuant()[i] = dqm[i].quant();
                for (int s = 0; s <= 2; ++s) {
                    stats.residualBytes()[s * NUM_MB_SEGMENTS + i] = residualBytes[s * NUM_MB_SEGMENTS + i];
                }
            }
            finalizePsnr();
            stats.codedSize(codedSize);
            System.arraycopy(blockCount, 0, stats.blockCount(), 0, 3);
        }
        progress.report(100);  // done!
    }

    WebPConfig config() {
        return config;
    }

    YuvPicture pic() {
        return pic;
    }

    /**
     * @return the picture's stats, or null
     */
    EncodeStats stats() {
        return stats;
    }

    Progress progress() {
        return progress;
    }

    boolean filterSimple() {
        return filterSimple;
    }

    void filterSimple(boolean filterSimple) {
        this.filterSimple = filterSimple;
    }

    int filterLevel() {
        return filterLevel;
    }

    void filterLevel(int filterLevel) {
        this.filterLevel = filterLevel;
    }

    int filterSharpness() {
        return filterSharpness;
    }

    void filterSharpness(int filterSharpness) {
        this.filterSharpness = filterSharpness;
    }

    int i4x4LfDelta() {
        return i4x4LfDelta;
    }

    int numSegments() {
        return numSegments;
    }

    void numSegments(int numSegments) {
        this.numSegments = numSegments;
    }

    boolean updateMap() {
        return updateMap;
    }

    void updateMap(boolean updateMap) {
        this.updateMap = updateMap;
    }

    int segmentHdrSize() {
        return segmentHdrSize;
    }

    void segmentHdrSize(int segmentHdrSize) {
        this.segmentHdrSize = segmentHdrSize;
    }

    int profile() {
        return profile;
    }

    int mbW() {
        return mbW;
    }

    int mbH() {
        return mbH;
    }

    int predsW() {
        return predsW;
    }

    int numParts() {
        return numParts;
    }

    Vp8BitWriter bw() {
        return bw;
    }

    Vp8BitWriter part(int p) {
        return parts[p];
    }

    TokenBuffer tokens() {
        return tokens;
    }

    boolean hasAlpha() {
        return hasAlpha;
    }

    byte[] alphaData() {
        return alphaData;
    }

    int alphaDataSize() {
        return alphaDataSize;
    }

    Vp8SegmentInfo dqm(int segment) {
        return dqm[segment];
    }

    int baseQuant() {
        return baseQuant;
    }

    void baseQuant(int baseQuant) {
        this.baseQuant = baseQuant;
    }

    int alpha() {
        return alpha;
    }

    void alpha(int alpha) {
        this.alpha = alpha;
    }

    int uvAlpha() {
        return uvAlpha;
    }

    void uvAlpha(int uvAlpha) {
        this.uvAlpha = uvAlpha;
    }

    int dqY1Dc() {
        return dqY1Dc;
    }

    int dqY2Dc() {
        return dqY2Dc;
    }

    int dqY2Ac() {
        return dqY2Ac;
    }

    int dqUvDc() {
        return dqUvDc;
    }

    int dqUvAc() {
        return dqUvAc;
    }

    /**
     * Sets the global offsets of the quantizers.
     */
    void dq(int dqY1Dc, int dqY2Dc, int dqY2Ac, int dqUvDc, int dqUvAc) {
        this.dqY1Dc = dqY1Dc;
        this.dqY2Dc = dqY2Dc;
        this.dqY2Ac = dqY2Ac;
        this.dqUvDc = dqUvDc;
        this.dqUvAc = dqUvAc;
    }

    Vp8EncProba proba() {
        return proba;
    }

    Trellis trellis() {
        return trellis;
    }

    /**
     * @return the Y/U/V/A squared errors, written through
     */
    long[] sse() {
        return sse;
    }

    long sseCount() {
        return sseCount;
    }

    void sseCount(long sseCount) {
        this.sseCount = sseCount;
    }

    void codedSize(int codedSize) {
        this.codedSize = codedSize;
    }

    /**
     * @return {@code residual_bytes[3][4]} flattened, written through
     */
    int[] residualBytes() {
        return residualBytes;
    }

    /**
     * @return the block counts, written through
     */
    int[] blockCount() {
        return blockCount;
    }

    int method() {
        return method;
    }

    int rdOptLevel() {
        return rdOptLevel;
    }

    int maxI4HeaderBits() {
        return maxI4HeaderBits;
    }

    void maxI4HeaderBits(int maxI4HeaderBits) {
        this.maxI4HeaderBits = maxI4HeaderBits;
    }

    int mbHeaderLimit() {
        return mbHeaderLimit;
    }

    boolean doSearch() {
        return doSearch;
    }

    boolean useTokens() {
        return useTokens;
    }

    byte[] mbType() {
        return mbType;
    }

    byte[] mbUvMode() {
        return mbUvMode;
    }

    byte[] mbSkip() {
        return mbSkip;
    }

    byte[] mbSegment() {
        return mbSegment;
    }

    byte[] mbAlpha() {
        return mbAlpha;
    }

    byte[] preds() {
        return preds;
    }

    int[] nz() {
        return nz;
    }

    byte[] top() {
        return top;
    }

    int topStride() {
        return topStride;
    }

    /**
     * @return the autofilter stats, or null if autofilter is off
     */
    double[] lfStats() {
        return lfStats;
    }

    /**
     * @return the top diffusion errors, or null if disabled
     */
    byte[] topDerr() {
        return topDerr;
    }
}
