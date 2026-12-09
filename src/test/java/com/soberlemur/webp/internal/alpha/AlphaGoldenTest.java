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
package com.soberlemur.webp.internal.alpha;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.CRC32;

import com.soberlemur.webp.internal.alpha.AlphaTestImages.Kind;
import com.soberlemur.webp.testing.Golden;
import com.soberlemur.webp.testing.Pam;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Alpha golden files (docs/DESIGN.md §8.4): {@code golden/alpha/cases.tsv} lists each case (id, generator spec, input
 * CRC32, cwebp-style options) and {@code golden/alpha/<id>.alph} is the payload of the ALPH chunk of libwebp's lossy
 * output for that input. The alpha encoder receives the input alpha plane unchanged, so the payload is the expected
 * output of {@link AlphaEncoder#compressAlpha}. The goldens come from the reference in fdlibm mode; cases where glibc's
 * log gives another payload are listed in {@code known-differences.tsv}.
 */
class AlphaGoldenTest {

    private static final String DIR = "alpha/";
    private static final List<String> OPTIONS = List.of( //
            "-m 4", "-alpha_q 90 -m 4", "-alpha_q 50 -m 4", "-alpha_q 10 -m 4", "-alpha_q 0 -m 4", "-alpha_method 0 -m 4",
            "-alpha_method 0 -alpha_q 50 -alpha_filter best -m 4", "-alpha_filter none -m 4", "-alpha_filter best -m 4",
            "-alpha_filter best -alpha_q 70 -m 5", "-alpha_filter fast -m 3", "-m 0", "-m 1", "-m 2", "-m 5", "-m 6",
            "-alpha_filter best -m 6", "-alpha_q 75 -alpha_filter best -m 6", "-q 10 -alpha_q 80 -m 4", "-q 95 -alpha_filter none -m 2");
    private static final List<String> EDGE_OPTIONS = List.of("-m 4", "-alpha_q 50 -alpha_filter best -m 6", "-alpha_method 0 -m 0",
            "-alpha_q 30 -m 6");
    private static final List<String> LARGE_OPTIONS = List.of("-m 4", "-alpha_filter best -m 5", "-alpha_q 50 -m 4");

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
            return AlphaTestImages.create(kind, width, height, seed);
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
            if (token.startsWith("-")) {
                parts.add(token.substring(1));
            } else {
                parts.set(parts.size() - 1, parts.getLast() + token);
            }
        }
        return String.join("_", parts);
    }

    /**
     * @return the cases to generate, in a stable order; inputs without transparency are left out, libwebp writes no
     *         ALPH chunk for them
     */
    static List<Case> specs() {
        var cases = new ArrayList<Case>();
        for (Kind kind : Kind.values()) {
            for (String options : OPTIONS) {
                addSpec(cases, kind, 53, 31, 7, options);
            }
            for (int[] size : new int[][] { { 1, 1 }, { 1, 17 }, { 17, 1 }, { 3, 5 }, { 6, 4 } }) {
                for (String options : EDGE_OPTIONS) {
                    addSpec(cases, kind, size[0], size[1], 11, options);
                }
            }
        }
        for (Kind kind : List.of(Kind.GRADIENT_RGBA, Kind.PALETTE_SMALL, Kind.BINARY, Kind.LEVELS_4, Kind.RAMP)) {
            for (String options : LARGE_OPTIONS) {
                addSpec(cases, kind, 256, 192, 3, options);
            }
        }
        // alpha_q 100 with -m 6 runs every crunch configuration of the lossless encoder for each filter: one large case
        addSpec(cases, Kind.PALETTE_SMALL, 256, 192, 3, "-alpha_filter best -m 6");
        for (Kind kind : List.of(Kind.GRADIENT_RGBA, Kind.RAMP)) {
            addSpec(cases, kind, 251, 190, 5, "-alpha_q 85 -m 5");
        }
        return cases;
    }

    private static void addSpec(List<Case> cases, Kind kind, int width, int height, long seed, String options) {
        var pam = AlphaTestImages.create(kind, width, height, seed);
        if (AlphaTestImages.alphaPlane(pam) != null) {
            var id = "%s_%dx%d_%s".formatted(kind.name().toLowerCase(), width, height, slug(options));
            cases.add(new Case(id, kind, width, height, seed, crc32(pam), options));
        }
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
        var actual = AlphaReferenceTest.compress(pam, testCase.args());
        var expected = Golden.bytes(DIR + id + ".alph");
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
    void regenerateGolden(@TempDir Path tmp) throws Exception {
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
        differences.add("# id\tcause: the reference with glibc's log gives another ALPH payload than with fdlibm's log");
        for (Case testCase : specs()) {
            var references = AlphaReferenceTest.references(testCase.input(), testCase.args(), tmp);
            assertThat(references.fdlibm()).as("ALPH chunk of %s", testCase.id()).isNotNull();
            Files.write(dir.resolve(testCase.id() + ".alph"), references.fdlibm());
            if (references.libmDifference()) {
                differences.add(testCase.id() + "\tlibm log");
            }
            lines.add(testCase.line());
        }
        write(dir.resolve("cases.tsv"), lines);
        write(dir.resolve("known-differences.tsv"), differences);
    }

    private static void write(Path file, List<String> lines) throws IOException {
        Files.write(file, lines, StandardCharsets.UTF_8);
    }
}
