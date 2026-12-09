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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import com.soberlemur.webp.testing.EncodeGoldens;
import com.soberlemur.webp.testing.EncodeGoldens.Case;
import com.soberlemur.webp.testing.TestImages.Kind;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static com.soberlemur.webp.testing.EncodeGoldens.spec;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lossless golden files in {@code golden/lossless/}, see {@link EncodeGoldens}.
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

    static Stream<Arguments> goldenCases() {
        return EncodeGoldens.committed(DIR);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("goldenCases")
    void matchesGolden(String id, Case testCase) throws Exception {
        EncodeGoldens.assertMatchesGolden(DIR, testCase);
    }

    @Test
    void everySpecHasAGolden() {
        assertThat(EncodeGoldens.committedCases(DIR)).containsExactlyElementsOf(specs());
    }

    @Test
    @Tag("regenerate")
    void regenerateGolden(@TempDir Path tmp) throws IOException, InterruptedException {
        EncodeGoldens.regenerate(DIR, specs(), tmp);
    }
}
