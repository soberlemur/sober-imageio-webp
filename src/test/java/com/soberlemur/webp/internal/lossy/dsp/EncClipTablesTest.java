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
package com.soberlemur.webp.internal.lossy.dsp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * enc.c's clipping table is static in libwebp, so the harness can't dump it; it is checked here against its definition,
 * and through the TrueMotion predictions against libwebp.
 */
class EncClipTablesTest {

    @Test
    @DisplayName("clip_8b clamps any int to [0, 255]")
    void clip8b() {
        var values = IntStream.rangeClosed(-70_000, 70_000);
        assertThat(values.filter(v -> EncClipTables.clip8b(v) != Math.clamp(v, 0, 255))).isEmpty();
        assertThat(EncClipTables.clip8b(Integer.MIN_VALUE)).isZero();
        assertThat(EncClipTables.clip8b(Integer.MAX_VALUE)).isEqualTo(255);
    }

    @Test
    @DisplayName("InitTables' clip1 clips [-255, 510] to [0, 255]")
    void clip1() {
        assertThat(IntStream.rangeClosed(-255, 510).filter(v -> EncClipTables.clip1(255 + v) != Math.clamp(v, 0, 255))).isEmpty();
    }
}
