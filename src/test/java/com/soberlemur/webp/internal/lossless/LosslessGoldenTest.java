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
package com.soberlemur.webp.internal.lossless;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.CRC32;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import com.soberlemur.webp.testing.CwebpArgs;
import com.soberlemur.webp.testing.Golden;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.Pam;
import com.soberlemur.webp.testing.TestImages;
import com.soberlemur.webp.testing.TestImages.Kind;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lossless golden files (docs/DESIGN.md §8.4): {@code golden/lossless/cases.tsv} lists each case (id, generator spec,
 * input CRC32, cwebp-style options) and {@code golden/lossless/<id>.webp} is libwebp's output. The inputs are
 * regenerated from the spec, so the test needs no reference build. The goldens come from the reference in fdlibm mode
 * (exact by construction for the port); cases where glibc's log gives another file are listed in
 * {@code known-differences.tsv}.
 */
class LosslessGoldenTest {

    private static final String DIR = "lossless/";
    private static final List<String> OPTIONS = List.of( //
            "-lossless -q 0 -m 0", "-lossless -q 25 -m 1", "-lossless -q 50 -m 2", "-lossless -q 75 -m 3", "-lossless -q 75 -m 4",
            "-lossless -q 90 -m 5", "-lossless -q 100 -m 6", "-lossless -q 75 -m 4 -exact", "-near_lossless 60 -q 75 -m 4",
            "-lossless -z 9", "-lossless -q 75 -hint graph");
    private static final List<String> EDGE_OPTIONS = List.of("-lossless -q 0 -m 0", "-lossless -q 75 -m 4", "-lossless -z 9");
    private static final List<String> LARGE_OPTIONS = List.of("-lossless -q 75 -m 4", "-lossless -z 9", "-near_lossless 40 -q 50 -m 3");

    /**
     * One golden case.
     */
    record Case(String id, Kind kind, int width, int height, long seed, long crc32, String options) {

        String line() {
            return String.join("\t", id, kind.name(), Integer.toString(width), Integer.toString(height), Long.toString(seed),
                    Long.toHexString(crc32), options);
        }

        static Case parse(String line) {
            var f = line.split("\t");
            return new Case(f[0], Kind.valueOf(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]), Long.parseLong(f[4]),
                    Long.parseUnsignedLong(f[5], 16), f[6]);
        }

        Pam input() {
            return TestImages.create(kind, width, height, seed);
        }

        List<String> args() {
            return List.of(options.split(" "));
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
     * @return the cases to generate, in a stable order
     */
    static List<Case> specs() {
        var cases = new ArrayList<Case>();
        for (Kind kind : Kind.values()) {
            for (String options : OPTIONS) {
                cases.add(spec(kind, 61, 37, 7, options));
            }
            for (int[] size : new int[][] { { 1, 1 }, { 1, 17 }, { 17, 1 }, { 3, 5 } }) {
                for (String options : EDGE_OPTIONS) {
                    cases.add(spec(kind, size[0], size[1], 11, options));
                }
            }
        }
        for (Kind kind : List.of(Kind.GRADIENT_RGBA, Kind.PALETTE_SMALL, Kind.PALETTE_LARGE)) {
            for (String options : LARGE_OPTIONS) {
                cases.add(spec(kind, 256, 192, 3, options));
            }
        }
        // VP8ApplyNearLossless runs for the direct and subtract-green transforms on images of 64 pixels or more: the
        // brute force of -q 100 -m 6 tries both.
        for (Kind kind : List.of(Kind.NOISE_RGB, Kind.GRADIENT_RGB)) {
            cases.add(spec(kind, 96, 80, 5, "-near_lossless 40 -q 100 -m 6"));
        }
        return cases;
    }

    private static Case spec(Kind kind, int width, int height, long seed, String options) {
        var id = "%s_%dx%d_%s".formatted(kind.name().toLowerCase(), width, height, slug(options));
        return new Case(id, kind, width, height, seed, crc32(TestImages.create(kind, width, height, seed)), options);
    }

    static Stream<Arguments> goldenCases() {
        var text = new String(Golden.bytes(DIR + "cases.tsv"), StandardCharsets.UTF_8);
        return text.lines().filter(l -> !l.isBlank() && !l.startsWith("#")).map(Case::parse).map(c -> Arguments.of(c.id(), c));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("goldenCases")
    void matchesGolden(String id, Case testCase) throws Exception {
        var pam = testCase.input();
        assertThat(crc32(pam)).as("input generator drift").isEqualTo(testCase.crc32());
        var actual = LosslessReferenceTest.encode(pam, CwebpArgs.parse(testCase.args()));
        var expected = Golden.bytes(DIR + id + ".webp");
        assertThat(Arrays.mismatch(actual, expected)).as("first differing byte (sizes %d vs %d)", actual.length, expected.length)
                .isEqualTo(-1);
    }

    @Test
    void everySpecHasAGolden() {
        var committed = goldenCases().map(a -> (Case) a.get()[1]).toList();
        assertThat(committed).containsExactlyElementsOf(specs());
    }

    @Test
    @Tag("regenerate")
    void regenerateGolden(@TempDir Path tmp) throws IOException, InterruptedException {
        var harness = Harness.require();
        var dir = Golden.source(DIR);
        Files.createDirectories(dir);
        try (var old = Files.list(dir)) {
            for (Path file : old.toList()) {
                Files.delete(file);
            }
        }
        var lines = new ArrayList<String>();
        lines.add("# id\tkind\twidth\theight\tseed\tinput crc32\toptions");
        var differences = new ArrayList<String>();
        differences.add("# id\tcause: the reference with glibc's log gives another file than with fdlibm's log");
        var in = tmp.resolve("in.pam");
        for (Case testCase : specs()) {
            testCase.input().write(in);
            var fdlibm = encode(harness, Harness.FDLIBM_LOG, in, tmp.resolve("fdlibm.webp"), testCase.args());
            var glibc = encode(harness, java.util.Map.of(), in, tmp.resolve("glibc.webp"), testCase.args());
            Files.write(dir.resolve(testCase.id() + ".webp"), fdlibm);
            if (!Arrays.equals(fdlibm, glibc)) {
                differences.add(testCase.id() + "\tlibm log");
            }
            lines.add(testCase.line());
        }
        Files.write(dir.resolve("cases.tsv"), lines, StandardCharsets.UTF_8);
        Files.write(dir.resolve("known-differences.tsv"), differences, StandardCharsets.UTF_8);
    }

    private static byte[] encode(Harness harness, java.util.Map<String, String> environment, Path in, Path out, List<String> options)
            throws IOException, InterruptedException {
        var args = new ArrayList<>(List.of("encode", in.toString(), out.toString()));
        args.addAll(options);
        harness.run(environment, "webp_harness", args.toArray(String[]::new));
        return Files.readAllBytes(out);
    }
}
