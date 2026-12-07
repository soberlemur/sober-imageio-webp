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
package com.soberlemur.webp.internal.lossless.dsp;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.Wdmp;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exhaustive check of {@link FastLog#fastSLog2Slow} and {@link FastLog#fastLog2Slow} over every uint32 input from 256,
 * against the harness {@code log-blocks} command (FNV-1a hashes of blocks of 2^20 results, tools/harness/harness_log.c).
 * <ul>
 * <li>With the harness in fdlibm mode every block must match: this proves the port of both functions and that
 * {@link StrictMath#log} is fdlibm's log on every input libwebp can pass.</li>
 * <li>With glibc's log, the differing blocks are counted and reported (docs/DESIGN.md §3.6), not failed.</li>
 * </ul>
 */
@Tag("live")
@Tag("exhaustive")
class FastLogExhaustiveTest {

    private static final int BLOCK_BITS = 20;
    private static final int NUM_BLOCKS = 1 << (32 - BLOCK_BITS);
    private static final long LOG_START = 256;
    private static final long FNV_OFFSET = 0xcbf29ce484222325L;
    private static final long FNV_PRIME = 0x100000001b3L;

    @Test
    void fdlibmModeMatchesEveryInput(@TempDir Path tmp) throws Exception {
        var mismatches = mismatchingBlocks(Harness.FDLIBM_LOG, tmp.resolve("fdlibm.wdmp"));
        assertThat(mismatches.slog()).as("FastSLog2Slow blocks differing from the fdlibm harness").isEmpty();
        assertThat(mismatches.log()).as("FastLog2Slow blocks differing from the fdlibm harness").isEmpty();
    }

    @Test
    void glibcModeDifferences(@TempDir Path tmp) throws Exception {
        var mismatches = mismatchingBlocks(Map.of(), tmp.resolve("glibc.wdmp"));
        System.out.printf("FastLog vs glibc log: FastSLog2Slow %d, FastLog2Slow %d of %d blocks of 2^%d inputs differ%n",
                mismatches.slog().size(), mismatches.log().size(), NUM_BLOCKS, BLOCK_BITS);
        // The phase 1 spike result (docs/DESIGN.md §3.6): rounding to 23 fractional bits hides the 1-ulp differences of
        // log() in FastLog2Slow, while v * log(v) in FastSLog2Slow exposes them in every block.
        assertThat(mismatches.log()).as("FastLog2Slow blocks differing from glibc").isEmpty();
        assertThat(mismatches.slog()).as("FastSLog2Slow blocks differing from glibc").isNotEmpty();
    }

    /**
     * The blocks whose hashes differ, per function.
     */
    private record Mismatches(List<Integer> slog, List<Integer> log) {
    }

    private static Mismatches mismatchingBlocks(Map<String, String> environment, Path out) throws Exception {
        var threads = Integer.toString(Runtime.getRuntime().availableProcessors());
        Harness.require().run(environment, "webp_harness", "log-blocks", threads, "0", Integer.toString(NUM_BLOCKS), out.toString());
        var dump = Wdmp.read(out);
        var slogHash = dump.longs("slog_hash");
        var logHash = dump.longs("log_hash");
        var javaSlog = new long[NUM_BLOCKS];
        var javaLog = new long[NUM_BLOCKS];
        IntStream.range(0, NUM_BLOCKS).parallel().forEach(block -> {
            long slog = FNV_OFFSET;
            long log = FNV_OFFSET;
            long end = (long) (block + 1) << BLOCK_BITS;
            for (long v = Math.max((long) block << BLOCK_BITS, LOG_START); v < end; v++) {
                slog = (slog ^ FastLog.fastSLog2Slow((int) v)) * FNV_PRIME;
                log = (log ^ Integer.toUnsignedLong(FastLog.fastLog2Slow((int) v))) * FNV_PRIME;
            }
            javaSlog[block] = slog;
            javaLog[block] = log;
        });
        var slogMismatches = new ArrayList<Integer>();
        var logMismatches = new ArrayList<Integer>();
        for (int block = 0; block < NUM_BLOCKS; block++) {
            if (javaSlog[block] != slogHash[block]) {
                slogMismatches.add(block);
            }
            if (javaLog[block] != logHash[block]) {
                logMismatches.add(block);
            }
        }
        return new Mismatches(slogMismatches, logMismatches);
    }
}
