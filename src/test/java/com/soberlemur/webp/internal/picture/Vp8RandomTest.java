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
package com.soberlemur.webp.internal.picture;

import java.util.stream.IntStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Vp8RandomTest {

    private static int[] bits(Vp8Random random, int numBits, int count) {
        return IntStream.range(0, count).map(i -> random.randomBits(numBits)).toArray();
    }

    @Test
    @DisplayName("No amplitude gives the 0.5 center, the rounding of the plain conversion")
    void noAmplitude() {
        assertThat(bits(new Vp8Random(0f), 16, 200)).containsOnly(1 << 15);
        assertThat(bits(new Vp8Random(-1f), 18, 200)).containsOnly(1 << 17);
    }

    @Test
    void amplitudeIsClampedToOne() {
        assertThat(bits(new Vp8Random(5f), 16, 200)).isEqualTo(bits(new Vp8Random(1f), 16, 200));
    }

    @Test
    @DisplayName("Values stay within the amplitude around the center")
    void range() {
        var values = bits(new Vp8Random(0.5f), 16, 1000);
        assertThat(IntStream.of(values)).allMatch(v -> v >= (1 << 15) - (1 << 14) && v <= (1 << 15) + (1 << 14));
        assertThat(IntStream.of(values).distinct().count()).isGreaterThan(900);
    }

    @Test
    @DisplayName("Each generator has its own state")
    void independentState() {
        var first = new Vp8Random(1f);
        bits(first, 16, 100);
        assertThat(bits(new Vp8Random(1f), 16, 100)).isNotEqualTo(bits(first, 16, 100));
    }
}
