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

import com.soberlemur.webp.testing.Golden;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.SplitMix64;
import com.soberlemur.webp.testing.Wdmp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * Compares the bit writers with libwebp's on seeded random operation scripts: against committed golden CRCs in the
 * normal build, against the native harness in the {@code live} profile.
 */
class BitWriterReferenceTest {

    private static final int GOLDEN_CASES = 10_000;

    enum Writer {
        VP8L("vp8l-bits", 0x5e7da_0001L, BitScripts::vp8l, BitScripts::runVp8l),
        VP8("vp8-bits", 0x5e7da_0002L, BitScripts::vp8, BitScripts::runVp8);

        private final String command;
        private final long goldenSeed;
        private final Function<SplitMix64, BitScripts.Script> generator;
        private final Function<BitScripts.Script, BitScripts.Result> runner;

        Writer(String command, long goldenSeed, Function<SplitMix64, BitScripts.Script> generator,
                Function<BitScripts.Script, BitScripts.Result> runner) {
            this.command = command;
            this.goldenSeed = goldenSeed;
            this.generator = generator;
            this.runner = runner;
        }

        String goldenFile() {
            return "bits/" + command + ".wdmp.gz";
        }

        List<BitScripts.Script> scripts(long seed, int count) {
            return BitScripts.generate(seed, count, generator);
        }
    }

    @ParameterizedTest
    @EnumSource(Writer.class)
    @DisplayName("Java bit writers reproduce the golden libwebp outputs of 10,000 seeded scripts")
    void matchesGolden(Writer writer) {
        var golden = Golden.wdmp(writer.goldenFile());
        long seed = golden.longs("seed")[0];
        int count = golden.ints("count")[0];
        var lengths = golden.ints("out_len");
        var outCrcs = golden.longs("out_crc");
        var traceCrcs = golden.longs("trace_crc");
        var scripts = writer.scripts(seed, count);
        for (int i = 0; i < count; i++) {
            var result = writer.runner.apply(scripts.get(i));
            if (result.out().length != lengths[i] || result.outCrc() != outCrcs[i] || result.traceCrc() != traceCrcs[i]) {
                fail("%s case %d (seed %#x) differs from libwebp; rerun the live test to see the bytes", writer, i, seed);
            }
        }
    }

    @Tag("live")
    @ParameterizedTest
    @EnumSource(Writer.class)
    @DisplayName("Java bit writers produce the same bytes as libwebp on fresh random scripts")
    void matchesHarness(Writer writer, @TempDir Path tmp) throws IOException, InterruptedException {
        long seed = Long.getLong("webp.live.seed", System.nanoTime());
        int count = Integer.getInteger("webp.live.count", 2_000);
        var scripts = writer.scripts(seed, count);
        var expected = runHarness(writer, scripts, tmp);
        for (int i = 0; i < count; i++) {
            var actual = writer.runner.apply(scripts.get(i));
            var reference = expected.get(i);
            assertThat(actual.out()).as("%s case %d out (seed %#x)", writer, i, seed).isEqualTo(reference.out());
            assertThat(actual.trace()).as("%s case %d trace (seed %#x)", writer, i, seed).isEqualTo(reference.trace());
        }
    }

    @Tag("regenerate")
    @ParameterizedTest
    @EnumSource(Writer.class)
    void regenerateGolden(Writer writer, @TempDir Path tmp) throws IOException, InterruptedException {
        var scripts = writer.scripts(writer.goldenSeed, GOLDEN_CASES);
        var results = runHarness(writer, scripts, tmp);
        new Wdmp().putLongs("seed", Wdmp.Type.U64, new long[] { writer.goldenSeed })
                .putInts("count", Wdmp.Type.U32, new int[] { GOLDEN_CASES })
                .putInts("out_len", Wdmp.Type.U32, results.stream().mapToInt(r -> r.out().length).toArray())
                .putInts("out_crc", Wdmp.Type.U32, results.stream().mapToInt(r -> (int) r.outCrc()).toArray())
                .putInts("trace_crc", Wdmp.Type.U32, results.stream().mapToInt(r -> (int) r.traceCrc()).toArray())
                .write(Golden.source(writer.goldenFile()));
    }

    private static List<BitScripts.Result> runHarness(Writer writer, List<BitScripts.Script> scripts, Path tmp)
            throws IOException, InterruptedException {
        var in = tmp.resolve("scripts.wdmp");
        var out = tmp.resolve("results.wdmp");
        BitScripts.toWdmp(scripts).write(in);
        Harness.require().run("webp_harness", writer.command, in.toString(), out.toString());
        var results = BitScripts.fromWdmp(Wdmp.read(out));
        assertThat(results).hasSize(scripts.size());
        return results;
    }
}
