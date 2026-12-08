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
package com.soberlemur.webp.internal.lossy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.soberlemur.webp.internal.bits.MemoryWriter;
import com.soberlemur.webp.internal.encode.EncodeStats;
import com.soberlemur.webp.internal.encode.WebPEncoder;
import com.soberlemur.webp.internal.picture.ArgbPicture;
import com.soberlemur.webp.testing.CwebpArgs;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.TestImages;
import com.soberlemur.webp.testing.TestImages.Kind;

import static org.assertj.core.api.Assertions.assertThat;
import static com.soberlemur.webp.testing.ReferenceEncodes.assertMatches;
import static com.soberlemur.webp.testing.ReferenceEncodes.encode;
import static com.soberlemur.webp.testing.ReferenceEncodes.randomCases;
import static com.soberlemur.webp.testing.ReferenceEncodes.references;

/**
 * Live comparison of the lossy encoder with the libwebp harness on synthetic images of random sizes
 * ({@code -Dwebp.live.seed} picks them, {@code -Dwebp.live.count} sets how many per kind). The Java output must equal
 * the harness in fdlibm mode (docs/DESIGN.md §3.6).
 */
@Tag("live")
class LossyReferenceTest {

    static final List<String> OPTIONS = List.of( //
            "-q 75 -m 4", "-q 0 -m 0", "-q 30 -m 1", "-q 50 -m 2", "-q 80 -m 3", "-q 90 -m 5", "-q 100 -m 6", "-q 75 -m 0 -segments 1",
            "-q 75 -m 6 -sns 100 -f 60 -sharpness 7", "-q 60 -m 4 -nostrong -sns 0", "-q 75 -m 4 -af", "-q 85 -m 6 -af",
            "-size 3000 -m 4", "-size 1500 -m 2 -pass 4", "-psnr 38 -m 3 -pass 6", "-q 75 -m 2 -sharp_yuv", "-q 70 -m 4 -pre 2",
            "-q 70 -m 3 -pre 4", "-q 75 -m 4 -low_memory", "-q 75 -m 5 -partition_limit 70", "-q 75 -m 4 -jpeg_like",
            "-q 75 -m 4 -qrange 20 60", "-q 75 -m 4 -alpha_q 50 -alpha_filter best", "-q 75 -m 4 -exact", "-q 75 -m 4 -noalpha",
            "-q 99 -m 4", "-q 75 -m 3 -segments 2", "-preset photo -q 70", "-preset text -m 5");

    static Stream<Arguments> cases() {
        return randomCases(OPTIONS);
    }

    @ParameterizedTest(name = "{0} {1}x{2} seed {3}: {4}")
    @MethodSource("cases")
    void matchesLibwebp(Kind kind, int width, int height, long seed, String options, @TempDir Path tmp) throws Exception {
        var pam = TestImages.create(kind, width, height, seed);
        var actual = encode(pam, CwebpArgs.parse(List.of(options.split(" "))));
        assertMatches(actual, references(pam, options, tmp), "%s %dx%d seed %d [%s]".formatted(kind, width, height, seed, options));
    }

    @ParameterizedTest
    @ValueSource(strings = { "-q 75 -m 0", "-q 75 -m 2 -partitions 2", "-q 75 -m 4", "-q 75 -m 4 -low_memory", "-q 90 -m 6 -af",
            "-size 3000 -m 4", "-psnr 40 -m 2 -pass 5", "-q 75 -m 3 -pass 3", "-q 75 -m 1 -segments 1" })
    void progressMatchesLibwebp(String options, @TempDir Path tmp) throws Exception {
        var pam = TestImages.create(Kind.GRADIENT_RGBA, 223, 131, 5);
        var in = tmp.resolve("in.pam");
        pam.write(in);
        var progressFile = tmp.resolve("progress.txt");
        var args = new ArrayList<>(List.of("encode", in.toString(), tmp.resolve("out.webp").toString(), "--progress", progressFile.toString()));
        args.addAll(List.of(options.split(" ")));
        Harness.require().run(Harness.FDLIBM_LOG, "webp_harness", args.toArray(String[]::new));
        var expected = Files.readAllLines(progressFile).stream().map(Integer::valueOf).toList();

        var cwebp = CwebpArgs.parse(List.of(options.split(" ")));
        var picture = new ArgbPicture(pam.width(), pam.height(), pam.argb(cwebp.keepAlpha()), pam.width());
        var actual = new ArrayList<Integer>();
        WebPEncoder.encode(cwebp.config(), picture, new MemoryWriter(), percent -> actual.add(percent), null);
        assertThat(actual).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = { "-q 75 -m 0", "-q 75 -m 2 -partitions 2", "-q 75 -m 4", "-q 50 -m 4 -low_memory", "-q 90 -m 6 -af",
            "-size 3000 -m 4", "-psnr 40 -m 2 -pass 5", "-q 75 -m 3 -alpha_q 40", "-q 75 -m 1 -segments 1", "-q 75 -m 2 -noalpha" })
    void statsMatchLibwebp(String options, @TempDir Path tmp) throws Exception {
        var pam = TestImages.create(Kind.GRADIENT_RGBA, 223, 131, 5);
        var in = tmp.resolve("in.pam");
        pam.write(in);
        var statsFile = tmp.resolve("stats.txt");
        var args = new ArrayList<>(List.of("encode", in.toString(), tmp.resolve("out.webp").toString(), "--stats", statsFile.toString()));
        args.addAll(List.of(options.split(" ")));
        Harness.require().run(Harness.FDLIBM_LOG, "webp_harness", args.toArray(String[]::new));
        var expected = new LinkedHashMap<String, String>();
        for (String line : Files.readAllLines(statsFile)) {
            var space = line.indexOf(' ');
            expected.put(line.substring(0, space), line.substring(space + 1));
        }

        var cwebp = CwebpArgs.parse(List.of(options.split(" ")));
        var picture = new ArgbPicture(pam.width(), pam.height(), pam.argb(cwebp.keepAlpha()), pam.width());
        var stats = new EncodeStats();
        WebPEncoder.encode(cwebp.config(), picture, new MemoryWriter(), null, stats);
        assertThat(asLines(stats)).isEqualTo(expected);
    }

    /**
     * @return the statistics in the format of the harness {@code --stats} file
     */
    private static Map<String, String> asLines(EncodeStats stats) {
        var lines = new LinkedHashMap<String, String>();
        lines.put("coded_size", Integer.toString(stats.codedSize()));
        float[] psnr = stats.psnr();
        lines.put("PSNR", String.join(" ", IntStream.range(0, psnr.length).mapToObj(i -> "%08x".formatted(Float.floatToRawIntBits(psnr[i])))
                .toList()));
        lines.put("block_count", join(stats.blockCount()));
        lines.put("header_bytes", join(stats.headerBytes()));
        lines.put("residual_bytes", join(stats.residualBytes()));
        lines.put("segment_size", join(stats.segmentSize()));
        lines.put("segment_quant", join(stats.segmentQuant()));
        lines.put("segment_level", join(stats.segmentLevel()));
        lines.put("alpha_data_size", Integer.toString(stats.alphaDataSize()));
        lines.put("lossless_features", Integer.toString(stats.losslessFeatures()));
        lines.put("histogram_bits", Integer.toString(stats.histogramBits()));
        lines.put("transform_bits", Integer.toString(stats.transformBits()));
        lines.put("cache_bits", Integer.toString(stats.cacheBits()));
        lines.put("palette_size", Integer.toString(stats.paletteSize()));
        lines.put("lossless_size", Integer.toString(stats.losslessSize()));
        lines.put("lossless_hdr_size", Integer.toString(stats.losslessHdrSize()));
        lines.put("lossless_data_size", Integer.toString(stats.losslessDataSize()));
        lines.put("cross_color_transform_bits", Integer.toString(stats.crossColorTransformBits()));
        return lines;
    }

    private static String join(int[] values) {
        return String.join(" ", Arrays.stream(values).mapToObj(Integer::toString).toList());
    }
}
