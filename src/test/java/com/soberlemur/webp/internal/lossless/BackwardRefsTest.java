/*
 * Created on 10/12/26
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
package com.soberlemur.webp.internal.lossless;

import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The blocks grow by doubling up to the block size, 512 here, so these sizes end in a partial first, second and third
 * block.
 */
class BackwardRefsTest {

    private static final int BLOCK_SIZE = 300;

    private static BackwardRefs filled(int size, long first) {
        var refs = new BackwardRefs(BLOCK_SIZE);
        LongStream.range(first, first + size).forEach(refs::add);
        return refs;
    }

    private static long[] content(BackwardRefs refs) {
        var content = new long[refs.size()];
        for (int i = 0; i < content.length; i++) {
            content[i] = refs.get(i);
        }
        return content;
    }

    private static long[] sequence(int size, long first) {
        return LongStream.range(first, first + size).toArray();
    }

    @Test
    void addKeepsTheOrderAcrossBlocks() {
        for (int size : new int[] { 1, 256, 257, 512, 513, 1300 }) {
            assertThat(content(filled(size, 7))).as("size %d", size).isEqualTo(sequence(size, 7));
        }
    }

    @Test
    void clearKeepsTheBlocksForReuse() {
        var refs = filled(1300, 0);
        refs.clear();
        assertThat(refs.size()).isZero();
        LongStream.range(5000, 6100).forEach(refs::add);
        assertThat(content(refs)).isEqualTo(sequence(1100, 5000));
    }

    @Test
    void freeEmptiesTheSequence() {
        var refs = filled(1300, 0);
        refs.free();
        assertThat(refs.size()).isZero();
        LongStream.range(5000, 5600).forEach(refs::add);
        assertThat(content(refs)).isEqualTo(sequence(600, 5000));
    }

    @Test
    void cloneCopiesIntoSmallerAndLargerSequences() {
        var source = filled(1300, 100);
        for (int size : new int[] { 0, 300, 600, 2000 }) {
            var target = filled(size, 9000);
            target.cloneFrom(source);
            assertThat(content(target)).as("into %d references", size).isEqualTo(sequence(1300, 100));
            target.add(-1);
            assertThat(target.get(1300)).isEqualTo(-1);
        }
    }

    @Test
    void swapExchangesTheSequencesAndTheirRoom() {
        var small = filled(300, 0);
        var large = filled(1300, 10_000);
        small.swap(large);
        assertThat(content(small)).isEqualTo(sequence(1300, 10_000));
        assertThat(content(large)).isEqualTo(sequence(300, 0));
        LongStream.range(300, 1500).forEach(large::add);
        LongStream.range(11_300, 12_000).forEach(small::add);
        assertThat(content(large)).isEqualTo(sequence(1500, 0));
        assertThat(content(small)).isEqualTo(sequence(2000, 10_000));
    }
}
