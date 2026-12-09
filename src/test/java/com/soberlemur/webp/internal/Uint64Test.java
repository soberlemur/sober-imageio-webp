/*
 * Created on 08/12/26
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
package com.soberlemur.webp.internal;

import java.math.BigDecimal;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import com.soberlemur.webp.testing.SplitMix64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Uint64Test {

    private static double exact(long v) {
        return new BigDecimal(Long.toUnsignedString(v)).doubleValue();
    }

    @Test
    @DisplayName("Converts like C, rounding to nearest even above 2^63 too")
    void convertsLikeC() {
        var random = new SplitMix64(7);
        // around 2^63 a double step is 2048: halfway cases at +1024 and +3072 round to even, +1025 rounds up
        var edges = LongStream.of(0, 1, Long.MAX_VALUE, Long.MIN_VALUE, -1, Long.MIN_VALUE + 1024, Long.MIN_VALUE + 1025,
                Long.MIN_VALUE + 3072, -1025, -1024);
        Stream.concat(edges.boxed(), Stream.generate(random::nextLong).limit(100_000))
                .forEach(v -> assertThat(Uint64.toDouble(v)).as(Long.toUnsignedString(v)).isEqualTo(exact(v)));
    }
}
