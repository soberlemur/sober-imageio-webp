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

import com.soberlemur.webp.testing.SplitMix64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static com.soberlemur.webp.internal.alpha.AlphaFilters.WEBP_FILTER_GRADIENT;
import static com.soberlemur.webp.internal.alpha.AlphaFilters.WEBP_FILTER_HORIZONTAL;
import static com.soberlemur.webp.internal.alpha.AlphaFilters.WEBP_FILTER_NONE;
import static com.soberlemur.webp.internal.alpha.AlphaFilters.WEBP_FILTER_VERTICAL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AlphaFiltersTest {

    /**
     * Reverses a filter as the WebP container specification describes it (RFC 9649, alpha filtering): the top-left
     * value is stored as is, the rest of the top row is predicted from the left, the rest of the left column from above,
     * and the other values from the left (horizontal), from above (vertical) or by the clipped gradient.
     */
    private static byte[] unfilter(int filter, byte[] filtered, int width, int height, int stride) {
        var out = new byte[filtered.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = y * stride + x;
                int left = x > 0 ? out[i - 1] & 0xff : 0;
                int top = y > 0 ? out[i - stride] & 0xff : 0;
                int predictor;
                if (y == 0) {
                    predictor = left;
                } else if (x == 0) {
                    predictor = top;
                } else {
                    predictor = switch (filter) {
                        case WEBP_FILTER_HORIZONTAL -> left;
                        case WEBP_FILTER_VERTICAL -> top;
                        default -> Math.clamp(left + top - (out[i - stride - 1] & 0xff), 0, 255);
                    };
                }
                out[i] = (byte) (filtered[i] + predictor);
            }
        }
        return out;
    }

    private static byte[] random(int length, long seed) {
        var data = new byte[length];
        new SplitMix64(seed).nextBytes(data);
        return data;
    }

    @ParameterizedTest(name = "filter {0}, {1}x{2} stride {3}")
    @CsvSource({ "1, 1, 1, 1", "1, 1, 9, 1", "1, 9, 1, 9", "1, 13, 7, 13", "1, 13, 7, 16", "2, 1, 1, 1", "2, 1, 9, 1", "2, 9, 1, 9",
            "2, 13, 7, 13", "2, 13, 7, 16", "3, 1, 1, 1", "3, 1, 9, 1", "3, 9, 1, 9", "3, 13, 7, 13", "3, 13, 7, 16" })
    void filtersAreReversedByTheSpecificationUnfilters(int filter, int width, int height, int stride) {
        var data = random(stride * (height - 1) + width, 31L * width + height);
        var filtered = new byte[data.length];
        AlphaFilters.webPFilters(filter, data, width, height, stride, filtered);
        var restored = unfilter(filter, filtered, width, height, stride);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                assertThat(restored[y * stride + x]).as("(%d, %d)", x, y).isEqualTo(data[y * stride + x]);
            }
        }
    }

    @Test
    void filterNoneHasNoFunction() {
        assertThatThrownBy(() -> AlphaFilters.webPFilters(WEBP_FILTER_NONE, new byte[1], 1, 1, 1, new byte[1]))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest(name = "{0} + {1} - {2} = {3}")
    @CsvSource({ "10, 20, 5, 25", "200, 100, 10, 255", "0, 5, 10, 0", "255, 255, 255, 255", "0, 0, 255, 0", "128, 127, 0, 255" })
    void gradientPredictorClipsTo8Bits(int a, int b, int c, int expected) {
        assertThat(AlphaFilters.gradientPredictor(a, b, c)).isEqualTo(expected);
    }

    @Test
    void estimateOfATinyOrFlatPlaneIsNone() {
        assertThat(AlphaFilters.estimateBestFilter(random(9, 1), 3, 3)).isEqualTo(WEBP_FILTER_NONE);
        assertThat(AlphaFilters.estimateBestFilter(new byte[64], 8, 8)).isEqualTo(WEBP_FILTER_NONE);
    }

    @Test
    void estimateOfConstantColumnsIsVertical() {
        int width = 16;
        int height = 12;
        var columns = random(width, 2);
        var data = new byte[width * height];
        for (int i = 0; i < data.length; i++) {
            data[i] = columns[i % width];
        }
        assertThat(AlphaFilters.estimateBestFilter(data, width, height)).isEqualTo(WEBP_FILTER_VERTICAL);
    }

    @Test
    void estimateOfShallowRowsWithRandomOffsetsIsHorizontal() {
        int width = 16;
        int height = 12;
        var offsets = random(height, 3);
        var data = new byte[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                data[y * width + x] = (byte) ((offsets[y] & 0x7f) + 8 * x);
            }
        }
        assertThat(AlphaFilters.estimateBestFilter(data, width, height)).isEqualTo(WEBP_FILTER_HORIZONTAL);
    }

    @Test
    void estimateOfAPlaneIsGradient() {
        int width = 6;
        int height = 6;
        var data = new byte[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                data[y * width + x] = (byte) (20 * x + 20 * y);
            }
        }
        assertThat(AlphaFilters.estimateBestFilter(data, width, height)).isEqualTo(WEBP_FILTER_GRADIENT);
    }
}
