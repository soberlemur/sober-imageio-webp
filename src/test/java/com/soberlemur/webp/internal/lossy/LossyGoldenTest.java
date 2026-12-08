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

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import com.soberlemur.webp.testing.EncodeGoldens;
import com.soberlemur.webp.testing.EncodeGoldens.Case;
import com.soberlemur.webp.testing.TestImages.Kind;

import static org.assertj.core.api.Assertions.assertThat;
import static com.soberlemur.webp.testing.EncodeGoldens.spec;

/**
 * Lossy golden files in {@code golden/lossy/}, see {@link EncodeGoldens}. The cases reach each method (0-2 through
 * VP8EncLoop, 3-6 through the token loop, 5-6 with trellis), the target size and PSNR searches, the preprocessing
 * (segment smoothing, dithering, sharp YUV), autofilter, several token partitions, and the alpha options.
 */
class LossyGoldenTest {

    private static final String DIR = "lossy/";
    private static final List<String> OPTIONS = List.of( //
            "-q 0 -m 0", "-q 30 -m 1", "-q 50 -m 2", "-q 80 -m 3", "-q 75 -m 4", "-q 90 -m 5", "-q 100 -m 6", "-q 75 -m 4 -low_memory",
            "-q 75 -m 6 -af", "-q 75 -m 2 -sharp_yuv", "-q 70 -m 4 -pre 2", "-q 75 -m 4 -exact");
    private static final List<String> EDGE_OPTIONS = List.of("-q 0 -m 0", "-q 75 -m 4", "-q 100 -m 6");
    private static final List<String> LARGE_OPTIONS = List.of( //
            "-q 75 -m 4", "-size 4000 -m 4", "-psnr 40 -m 2 -pass 6", "-q 75 -m 3 -pass 2",
            "-q 50 -m 6 -sns 100 -f 60 -sharpness 7 -segments 2", "-q 90 -m 3 -partition_limit 100 -jpeg_like",
            "-size 6000 -m 5 -pass 3 -qrange 10 90", "-q 75 -m 1 -partitions 3", "-q 75 -m 4 -low_memory -partitions 2");
    private static final List<String> MISC_OPTIONS = List.of( //
            "-q 60 -m 4 -nostrong -sns 0", "-q 75 -m 3 -segments 1", "-q 75 -m 4 -noalpha", "-preset photo -q 70", "-preset text -m 5",
            "-q 75 -m 1 -segments 3 -pre 1", "-q 75 -m 0 -alpha_method 0", "-q 75 -m 4 -alpha_q 50 -alpha_filter best",
            "-q 70 -m 3 -pre 4", "-q 75 -m 2 -partitions 1", "-q 75 -m 6 -af -nostrong -sharpness 6", "-size 1000 -m 2",
            "-q 75 -m 3 -low_memory");
    // the fast probe of StatLoop on more than 200 macroblocks
    private static final List<String> FAST_PROBE_OPTIONS = List.of("-q 75 -m 0", "-q 75 -m 3 -low_memory");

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
        for (Kind kind : List.of(Kind.GRADIENT_RGBA, Kind.NOISE_RGB, Kind.PALETTE_LARGE)) {
            for (String options : LARGE_OPTIONS) {
                cases.add(spec(kind, 256, 192, 3, options));
            }
        }
        for (Kind kind : List.of(Kind.GRADIENT_RGBA, Kind.PALETTE_SMALL)) {
            for (String options : MISC_OPTIONS) {
                cases.add(spec(kind, 61, 37, 7, options));
            }
        }
        for (String options : FAST_PROBE_OPTIONS) {
            cases.add(spec(Kind.GRADIENT_RGB, 240, 224, 9, options));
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
