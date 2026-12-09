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
package com.soberlemur.webp.testing;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.CRC32;

import org.junit.jupiter.params.provider.Arguments;
import com.soberlemur.webp.internal.encode.EncodeStats;
import com.soberlemur.webp.testing.TestImages.Kind;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Encode golden files (docs/DESIGN.md §8.4): {@code golden/<dir>/cases.tsv} lists each case (id, generator spec, input
 * CRC32, cwebp-style options), {@code golden/<dir>/<id>.webp} is libwebp's output and {@code golden/<dir>/<id>.stats}
 * holds the statistics the harness writes with {@code --stats}, followed by a {@code progress} line with the values the
 * progress hook received. The inputs are regenerated from the spec, so the tests need no reference build. The goldens
 * come from the reference in fdlibm mode (exact by construction for the port); cases where glibc's log gives another file
 * are listed in {@code known-differences.tsv}.
 */
public final class EncodeGoldens {

    private EncodeGoldens() {
        // static helpers only
    }

    /**
     * One golden case.
     */
    public record Case(String id, Kind kind, int width, int height, long seed, long crc32, String options) {

        String line() {
            return String.join("\t", id, kind.name(), Integer.toString(width), Integer.toString(height), Long.toString(seed),
                    Long.toHexString(crc32), options);
        }

        static Case parse(String line) {
            var f = line.split("\t");
            return new Case(f[0], Kind.valueOf(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]), Long.parseLong(f[4]),
                    Long.parseUnsignedLong(f[5], 16), f[6]);
        }

        public Pam input() {
            return TestImages.create(kind, width, height, seed);
        }

        public List<String> args() {
            return List.of(options.split(" "));
        }

        /**
         * @return the input, after checking that the generator still produces the committed one
         */
        public Pam checkedInput() {
            var pam = input();
            assertThat(EncodeGoldens.crc32(pam)).as("input generator drift").isEqualTo(crc32);
            return pam;
        }
    }

    private static long crc32(Pam pam) {
        var crc = new CRC32();
        crc.update(pam.pixels());
        return crc.getValue();
    }

    private static String slug(String options) {
        var parts = new ArrayList<String>();
        for (String token : options.split(" ")) {
            if (token.startsWith("-") && !token.equals("-lossless")) {
                parts.add(token.substring(1));
            } else if (!token.startsWith("-")) {
                parts.set(parts.size() - 1, parts.getLast() + token);
            }
        }
        return String.join("_", parts);
    }

    /**
     * @return the case of {@code options} on the generated image, with an id built from the spec
     */
    public static Case spec(Kind kind, int width, int height, long seed, String options) {
        var id = "%s_%dx%d_%s".formatted(kind.name().toLowerCase(), width, height, slug(options));
        return new Case(id, kind, width, height, seed, crc32(TestImages.create(kind, width, height, seed)), options);
    }

    /**
     * @return arguments (id, case) for each case committed in {@code golden/<dir>/cases.tsv}
     */
    public static Stream<Arguments> committed(String dir) {
        var text = new String(Golden.bytes(dir + "cases.tsv"), StandardCharsets.UTF_8);
        return text.lines().filter(l -> !l.isBlank() && !l.startsWith("#")).map(Case::parse).map(c -> Arguments.of(c.id(), c));
    }

    /**
     * @return the cases committed in {@code golden/<dir>/cases.tsv}
     */
    public static List<Case> committedCases(String dir) {
        return committed(dir).map(a -> (Case) a.get()[1]).toList();
    }

    /**
     * Requires the Java encoder to reproduce the golden of {@code testCase} byte for byte, with the same statistics and
     * progress values.
     */
    public static void assertMatchesGolden(String dir, Case testCase) throws Exception {
        var progress = new ArrayList<Integer>();
        var stats = new EncodeStats();
        var actual = ReferenceEncodes.encode(testCase.checkedInput(), CwebpArgs.parse(testCase.args()), progress::add, stats);
        var expected = Golden.bytes(dir + testCase.id() + ".webp");
        assertThat(Arrays.mismatch(actual, expected)).as("first differing byte (sizes %d vs %d)", actual.length, expected.length)
                .isEqualTo(-1);
        var expectedReport = new String(Golden.bytes(dir + testCase.id() + ".stats"), StandardCharsets.UTF_8).lines().toList();
        assertThat(report(ReferenceEncodes.statsLines(stats), progress)).containsExactlyElementsOf(expectedReport);
    }

    private static List<String> report(List<String> statsLines, List<Integer> progress) {
        var lines = new ArrayList<>(statsLines);
        lines.add(ReferenceEncodes.line("progress", progress.stream().mapToInt(Integer::intValue).toArray()));
        return lines;
    }

    /**
     * Replaces the content of {@code golden/<dir>} with the reference outputs of {@code specs}.
     */
    public static void regenerate(String dir, List<Case> specs, Path tmp) throws IOException, InterruptedException {
        var harness = Harness.require();
        var target = emptySource(dir);
        var differences = new ArrayList<String>();
        differences.add("# id\tcause: the reference with glibc's log gives another file than with fdlibm's log");
        var in = tmp.resolve("in.pam");
        var stats = tmp.resolve("stats.txt");
        var progress = tmp.resolve("progress.txt");
        for (Case testCase : specs) {
            testCase.input().write(in);
            var reportArgs = new ArrayList<>(testCase.args());
            reportArgs.addAll(List.of("--stats", stats.toString(), "--progress", progress.toString()));
            var fdlibm = encode(harness, Harness.FDLIBM_LOG, in, tmp.resolve("fdlibm.webp"), reportArgs);
            var glibc = encode(harness, Map.of(), in, tmp.resolve("glibc.webp"), testCase.args());
            Files.write(target.resolve(testCase.id() + ".webp"), fdlibm);
            var progressValues = Files.readAllLines(progress).stream().map(Integer::valueOf).toList();
            Files.write(target.resolve(testCase.id() + ".stats"), report(Files.readAllLines(stats), progressValues), StandardCharsets.UTF_8);
            if (!Arrays.equals(fdlibm, glibc)) {
                differences.add(testCase.id() + "\tlibm log");
            }
        }
        writeCases(target, specs);
        Files.write(target.resolve("known-differences.tsv"), differences, StandardCharsets.UTF_8);
    }

    /**
     * @return the source directory of {@code golden/<dir>}, created or emptied
     */
    public static Path emptySource(String dir) throws IOException {
        var target = Golden.source(dir);
        Files.createDirectories(target);
        try (var old = Files.list(target)) {
            for (Path file : old.toList()) {
                Files.delete(file);
            }
        }
        return target;
    }

    /**
     * Writes {@code cases.tsv} in {@code target}.
     */
    public static void writeCases(Path target, List<Case> cases) throws IOException {
        var lines = new ArrayList<String>();
        lines.add("# id\tkind\twidth\theight\tseed\tinput crc32\toptions");
        cases.forEach(c -> lines.add(c.line()));
        Files.write(target.resolve("cases.tsv"), lines, StandardCharsets.UTF_8);
    }

    private static byte[] encode(Harness harness, Map<String, String> environment, Path in, Path out, List<String> options)
            throws IOException, InterruptedException {
        var args = new ArrayList<>(List.of("encode", in.toString(), out.toString()));
        args.addAll(options);
        harness.run(environment, "webp_harness", args.toArray(String[]::new));
        return Files.readAllBytes(out);
    }
}
