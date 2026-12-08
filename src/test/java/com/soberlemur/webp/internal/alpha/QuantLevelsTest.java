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

import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import com.soberlemur.webp.testing.SplitMix64;

import static org.assertj.core.api.Assertions.assertThat;

class QuantLevelsTest {

    private static byte[] bytes(int... values) {
        var data = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            data[i] = (byte) values[i];
        }
        return data;
    }

    private static long distinct(byte[] data) {
        return IntStream.range(0, data.length).map(i -> data[i] & 0xff).distinct().count();
    }

    @Test
    void invalidParametersAreRejected() {
        assertThat(QuantLevels.quantizeLevels(null, 1, 1, 2, null)).isFalse();
        assertThat(QuantLevels.quantizeLevels(new byte[1], 0, 1, 2, null)).isFalse();
        assertThat(QuantLevels.quantizeLevels(new byte[1], 1, 0, 2, null)).isFalse();
        assertThat(QuantLevels.quantizeLevels(new byte[1], 1, 1, 1, null)).isFalse();
        assertThat(QuantLevels.quantizeLevels(new byte[1], 1, 1, 257, null)).isFalse();
    }

    @Test
    void fewerLevelsThanRequestedAreLeftAlone() {
        var data = bytes(0, 7, 7, 200, 0, 200);
        var sse = new long[] { -1 };
        assertThat(QuantLevels.quantizeLevels(data, 3, 2, 3, sse)).isTrue();
        assertThat(data).isEqualTo(bytes(0, 7, 7, 200, 0, 200));
        assertThat(sse[0]).isZero();
    }

    @Test
    void twoLevelsKeepMinAndMax() {
        var data = bytes(0, 10, 20, 255);
        var sse = new long[1];
        assertThat(QuantLevels.quantizeLevels(data, 2, 2, 2, sse)).isTrue();
        assertThat(data).isEqualTo(bytes(0, 0, 0, 255));
        assertThat(sse[0]).isEqualTo(10 * 10 + 20 * 20);
    }

    @Test
    void middleLevelMovesToTheMeanOfItsClass() {
        // centroids start at 0, 127.5 and 255; 100 and 110 join the middle one, which moves to 105 and converges
        var data = bytes(0, 100, 110, 255);
        var sse = new long[1];
        assertThat(QuantLevels.quantizeLevels(data, 4, 1, 3, sse)).isTrue();
        assertThat(data).isEqualTo(bytes(0, 105, 105, 255));
        assertThat(sse[0]).isEqualTo(5 * 5 + 5 * 5);
    }

    @Test
    void randomPlaneGetsAtMostTheRequestedLevelsAndKeepsItsRange() {
        var data = new byte[64 * 48];
        new SplitMix64(5).nextBytes(data);
        data[0] = 3;
        data[1] = (byte) 250;
        for (int i = 2; i < data.length; i++) {
            data[i] = (byte) Math.clamp(data[i] & 0xff, 3, 250);
        }
        for (int levels : new int[] { 2, 5, 16, 64 }) {
            var quantized = data.clone();
            assertThat(QuantLevels.quantizeLevels(quantized, 64, 48, levels, null)).isTrue();
            assertThat(distinct(quantized)).isLessThanOrEqualTo(levels);
            assertThat(quantized[0] & 0xff).isEqualTo(3);
            assertThat(quantized[1] & 0xff).isEqualTo(250);
        }
    }
}
