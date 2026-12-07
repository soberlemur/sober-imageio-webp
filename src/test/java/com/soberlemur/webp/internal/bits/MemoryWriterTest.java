/*
 * Created on 25/11/26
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
package com.soberlemur.webp.internal.bits;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class MemoryWriterTest {

    @Test
    void appendsAndGrowsLikeWebPMemoryWrite() {
        var writer = new MemoryWriter();
        assertThat(writer.size()).isZero();
        assertThat(writer.write(new byte[] { 9, 1, 2, 3 }, 1, 3)).isTrue();
        assertThat(writer.mem()).hasSize(8192);
        assertThat(writer.write(new byte[10_000], 0, 10_000)).isTrue();
        assertThat(writer.mem()).hasSize(16384);
        assertThat(writer.size()).isEqualTo(10_003);
        assertThat(Arrays.copyOf(writer.mem(), 3)).containsExactly(1, 2, 3);
    }

    @Test
    void emptyWriteDoesNotAllocate() {
        var writer = new MemoryWriter();
        assertThat(writer.write(new byte[0], 0, 0)).isTrue();
        assertThat(writer.mem()).isEmpty();
    }

    @Test
    void failsWhenBufferCannotGrow() {
        var writer = TestWriters.memoryWriter(10);
        assertThat(writer.write(new byte[8], 0, 8)).isTrue();
        assertThat(writer.mem()).hasSize(10);
        assertThat(writer.write(new byte[3], 0, 3)).isFalse();
        assertThat(writer.size()).isEqualTo(8);
    }
}
