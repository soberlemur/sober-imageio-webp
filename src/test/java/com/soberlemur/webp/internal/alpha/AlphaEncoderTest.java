/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 *
 *Redistribution and use in source and binary forms, with or without modification, are permitted provided that the following conditions are met:
 *
 *1. Redistributions of source code must retain the above copyright notice, this list of conditions and the following disclaimer.
 *
 *2. Redistributions in binary form must reproduce the above copyright notice, this list of conditions and the following disclaimer in the documentation and/or other materials provided with the distribution.
 *
 *3. Neither the name of the copyright holder nor the names of its contributors may be used to endorse or promote products derived from this software without specific prior written permission.
 *
 *THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS “AS IS” AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES 
 *OF MERCHANTABILITY AND FITNESS FOR A  *PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, 
 *INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED  TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS;  
 *OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING   
 *NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package com.soberlemur.webp.internal.alpha;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import com.soberlemur.webp.AlphaFiltering;
import com.soberlemur.webp.WebPConfig;
import com.soberlemur.webp.internal.encode.EncodeStats;
import com.soberlemur.webp.testing.SplitMix64;

import static org.assertj.core.api.Assertions.assertThat;
import static com.soberlemur.webp.internal.alpha.AlphaFilters.WEBP_FILTER_BEST;
import static com.soberlemur.webp.internal.alpha.AlphaFilters.WEBP_FILTER_FAST;
import static com.soberlemur.webp.internal.alpha.AlphaFilters.WEBP_FILTER_HORIZONTAL;
import static com.soberlemur.webp.internal.alpha.AlphaFilters.WEBP_FILTER_NONE;
import static com.soberlemur.webp.internal.bits.BufferLimits.MAX_BUFFER_SIZE;

class AlphaEncoderTest {

    private static final int WIDTH = 24;
    private static final int HEIGHT = 10;

    /**
     * @return a plane with {@code levels} values in runs, so that the lossless encoder compresses it well
     */
    private static byte[] runs(int levels) {
        var alpha = new byte[WIDTH * HEIGHT];
        for (int i = 0; i < alpha.length; i++) {
            alpha[i] = (byte) (i / 7 % levels * (255 / Math.max(1, levels - 1)));
        }
        return alpha;
    }

    private static byte[] noise(long seed) {
        var alpha = new byte[WIDTH * HEIGHT];
        new SplitMix64(seed).nextBytes(alpha);
        return alpha;
    }

    private static byte[] compress(WebPConfig config, byte[] alpha, EncodeStats stats) throws Exception {
        return AlphaEncoder.compressAlpha(config, AlphaTestImages.picture(WIDTH, HEIGHT, alpha), stats, new long[1], MAX_BUFFER_SIZE);
    }

    private static WebPConfig.Builder config() {
        return WebPConfig.builder();
    }

    @Test
    void numColorsCountsDistinctValuesWithinTheWidth() {
        var data = new byte[] { 1, 2, 9, 9, 2, 1, 9, 9, 3, 3, 9, 9 };
        assertThat(AlphaEncoder.getNumColors(data, 2, 3, 4)).isEqualTo(3);
        assertThat(AlphaEncoder.getNumColors(data, 4, 3, 4)).isEqualTo(4);
    }

    @Test
    void filterMapOfNoneAndBest() {
        var alpha = noise(1);
        assertThat(AlphaEncoder.getFilterMap(alpha, WIDTH, HEIGHT, WEBP_FILTER_NONE, 4)).isEqualTo(0b0001);
        assertThat(AlphaEncoder.getFilterMap(alpha, WIDTH, HEIGHT, WEBP_FILTER_BEST, 0)).isEqualTo(0b1111);
    }

    @Test
    void fastFilterMapTriesOnlyNoneForFewColors() {
        assertThat(AlphaEncoder.getFilterMap(runs(16), WIDTH, HEIGHT, WEBP_FILTER_FAST, 6)).isEqualTo(0b0001);
        assertThat(AlphaEncoder.getFilterMap(runs(16), WIDTH, HEIGHT, WEBP_FILTER_FAST, 0)).isEqualTo(0b0001);
    }

    @Test
    void fastFilterMapAddsNoneForManyColorsOrHighEffort() {
        var columns = new byte[64 * 16];
        for (int i = 0; i < columns.length; i++) {
            columns[i] = (byte) (i % 64 * 37 % 64 * 4);  // 64 colors, constant columns: the estimate is vertical
        }
        assertThat(AlphaEncoder.getFilterMap(columns, 64, 16, WEBP_FILTER_FAST, 3)).isEqualTo(0b0100);
        assertThat(AlphaEncoder.getFilterMap(columns, 64, 16, WEBP_FILTER_FAST, 4)).isEqualTo(0b0101);
        var many = new byte[256 * 4];
        for (int i = 0; i < many.length; i++) {
            many[i] = (byte) (i % 256 * 37);  // 256 colors, constant columns: the estimate is vertical
        }
        assertThat(AlphaEncoder.getFilterMap(many, 256, 4, WEBP_FILTER_FAST, 0)).isEqualTo(0b0101);
    }

    @Test
    void uncompressedPayloadIsTheHeaderAndThePlane() throws Exception {
        var alpha = noise(2);
        var payload = compress(config().alphaCompression(false).alphaFiltering(AlphaFiltering.BEST).build(), alpha, null);
        assertThat(payload).hasSize(1 + alpha.length);
        assertThat(payload[0]).as("method 0, no filter, no pre-processing").isZero();
        assertThat(Arrays.copyOfRange(payload, 1, payload.length)).isEqualTo(alpha);
    }

    @Test
    void quantizedPayloadIsFlaggedAsPreprocessed() throws Exception {
        var alpha = noise(3);
        alpha[0] = 0;
        alpha[1] = (byte) 255;
        var payload = compress(config().alphaCompression(false).alphaQuality(0).build(), alpha, null);
        assertThat(payload[0]).isEqualTo((byte) 0x10);
        assertThat(Arrays.copyOfRange(payload, 1, payload.length)).containsOnly((byte) 0, (byte) 255);
    }

    @Test
    void incompressiblePlaneFallsBackToNoCompressionAndClearsTheStats() throws Exception {
        var alpha = noise(4);
        var stats = new EncodeStats();
        stats.losslessSize(1234);
        stats.paletteSize(7);
        stats.codedSize(77);
        var payload = compress(config().alphaFiltering(AlphaFiltering.NONE).build(), alpha, stats);
        assertThat(payload).hasSize(1 + alpha.length);
        assertThat(payload[0]).isZero();
        assertThat(stats.losslessSize()).isZero();
        assertThat(stats.paletteSize()).isZero();
        assertThat(stats.codedSize()).as("not an alpha statistic").isEqualTo(77);
    }

    @Test
    void losslessPayloadReportsItsStatistics() throws Exception {
        var stats = new EncodeStats();
        var payload = compress(config().alphaFiltering(AlphaFiltering.BEST).method(6).build(), runs(4), stats);
        assertThat(payload[0] & 3).as("lossless method").isEqualTo(1);
        assertThat(stats.losslessSize()).isEqualTo(payload.length - 1);
        assertThat(stats.losslessHdrSize() + stats.losslessDataSize()).isPositive();
    }

    @Test
    void uncompressedTrialStoresTheFilteredPlane() throws Exception {
        var alpha = noise(6);
        var filtered = new byte[alpha.length];
        var trial = new FilterTrial(MAX_BUFFER_SIZE);
        assertThat(AlphaEncoder.encodeAlphaInternal(alpha, WIDTH, HEIGHT, 0, WEBP_FILTER_HORIZONTAL, false, 4, new byte[alpha.length], trial))
                .isTrue();
        AlphaFilters.webPFilters(WEBP_FILTER_HORIZONTAL, alpha, WIDTH, HEIGHT, WIDTH, filtered);
        var payload = Arrays.copyOf(trial.bw().buf(), trial.bw().size());
        assertThat(payload[0]).isEqualTo((byte) (WEBP_FILTER_HORIZONTAL << 2));
        assertThat(Arrays.copyOfRange(payload, 1, payload.length)).isEqualTo(filtered);
        assertThat(trial.score()).isEqualTo(payload.length);
    }
}
