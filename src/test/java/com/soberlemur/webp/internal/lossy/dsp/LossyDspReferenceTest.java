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
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import com.soberlemur.webp.testing.Golden;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.SplitMix64;
import com.soberlemur.webp.testing.Wdmp;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.fail;

/**
 * Compares the lossy DSP kernels with libwebp's, through the harness command {@code enc-dsp}: against the committed
 * golden outputs under {@code golden/stages/lossy-dsp/} in the normal build (the inputs are regenerated from the
 * committed seed and count), against the native harness on fresh seeds in the {@code live} profile.
 */
class LossyDspReferenceTest {

    private static final String DIR = "stages/lossy-dsp/";

    enum Group {
        TRANSFORMS(new TransformCases(), 0x1d5b_0001L, 256),
        PREDICTIONS(new PredictionCases(), 0x1d5b_0002L, 256),
        METRICS(new MetricCases(), 0x1d5b_0003L, 256),
        QUANTIZE(new QuantizeCases(), 0x1d5b_0004L, 512),
        HISTOGRAMS(new HistogramCases(), 0x1d5b_0005L, 512),
        FILTERS(new FilterCases(), 0x1d5b_0006L, 128),
        FILTER_SWEEPS(new FilterSweepCases(), 0x1d5b_0007L, 1),
        SSIM(new SsimCases(), 0x1d5b_0008L, 1024),
        CLIP_TABLES(new ClipTableCases(), 0x1d5b_0009L, 1);

        private final DspCases cases;
        private final long goldenSeed;
        private final int goldenCount;

        Group(DspCases cases, long goldenSeed, int goldenCount) {
            this.cases = cases;
            this.goldenSeed = goldenSeed;
            this.goldenCount = goldenCount;
        }

        String goldenFile() {
            return DIR + name().toLowerCase(Locale.ROOT).replace('_', '-') + ".wdmp.gz";
        }

        Wdmp inputs(long seed, int count) {
            return roundTrip(cases.inputs(new SplitMix64(seed), count).putLongs("seed", Wdmp.Type.U64, new long[] { seed })
                    .putInts("count", Wdmp.Type.U32, new int[] { count }));
        }

        Wdmp run(Wdmp inputs) {
            return roundTrip(cases.run(inputs));
        }
    }

    @ParameterizedTest
    @EnumSource(Group.class)
    @DisplayName("The Java kernels reproduce the golden libwebp outputs")
    void matchesGolden(Group group) {
        var golden = Golden.wdmp(group.goldenFile());
        long seed = golden.longs("seed")[0];
        int count = golden.ints("count")[0];
        assertSameOutputs(group, golden, group.run(group.inputs(seed, count)), seed);
    }

    @Tag("live")
    @ParameterizedTest
    @EnumSource(Group.class)
    @DisplayName("The Java kernels give the same outputs as libwebp on fresh random inputs")
    void matchesHarness(Group group, @TempDir Path tmp) throws IOException, InterruptedException {
        long seed = Long.getLong("webp.live.seed", System.nanoTime());
        int count = Integer.getInteger("webp.live.count", 4 * group.goldenCount);
        var inputs = group.inputs(seed, count);
        assertSameOutputs(group, Wdmp.read(runHarness(inputs, tmp)), group.run(inputs), seed);
    }

    @Tag("regenerate")
    @ParameterizedTest
    @EnumSource(Group.class)
    void regenerateGolden(Group group, @TempDir Path tmp) throws IOException, InterruptedException {
        var out = runHarness(group.inputs(group.goldenSeed, group.goldenCount), tmp);
        var golden = Golden.source(group.goldenFile());
        Files.createDirectories(golden.getParent());
        try (var gzip = new BestGzipOutputStream(Files.newOutputStream(golden))) {
            gzip.write(Files.readAllBytes(out));
        }
    }

    /**
     * Records put into a {@link Wdmp} can only be read back after a serialization round trip.
     */
    private static Wdmp roundTrip(Wdmp dump) {
        try {
            var bytes = new ByteArrayOutputStream();
            dump.write(bytes);
            return Wdmp.read(new ByteArrayInputStream(bytes.toByteArray()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path runHarness(Wdmp inputs, Path tmp) throws IOException, InterruptedException {
        var in = tmp.resolve("in.wdmp");
        var out = tmp.resolve("out.wdmp");
        inputs.write(in);
        Harness.require().run("webp_harness", "enc-dsp", in.toString(), out.toString());
        return out;
    }

    private static void assertSameOutputs(Group group, Wdmp expected, Wdmp actual, long seed) {
        for (var name : group.cases.outputs()) {
            var reference = expected.longs(name);
            var java = actual.longs(name);
            int index = Arrays.mismatch(reference, java);
            if (index >= 0) {
                fail("%s %s (seed %#x): first difference at index %d of %d: libwebp %s, Java %s", group, name, seed, index, reference.length,
                        index < reference.length ? reference[index] : "-", index < java.length ? java[index] : "-");
            }
        }
    }

    /**
     * gzip -n -9: the header has no timestamp, so the golden files are reproducible.
     */
    private static final class BestGzipOutputStream extends GZIPOutputStream {

        BestGzipOutputStream(OutputStream out) throws IOException {
            super(out);
            def.setLevel(Deflater.BEST_COMPRESSION);
        }
    }
}
