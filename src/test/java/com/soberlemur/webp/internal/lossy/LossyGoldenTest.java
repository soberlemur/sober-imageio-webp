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
        cases.addAll(branchCases());
        return cases;
    }

    /**
     * @return cases for branches the cases above miss
     */
    private static List<Case> branchCases() {
        return List.of( //
                // AssignSegments with a single segment
                spec(Kind.GRADIENT_RGB, 61, 37, 7, "-q 75 -m 1 -segments 1"),
                // GetILevel with a sharpness from 1 to 4
                spec(Kind.NOISE_RGB, 61, 37, 7, "-q 75 -m 4 -af -sharpness 2"),
                // VP8StoreFilterStats with levels past the last one
                spec(Kind.NOISE_RGB, 61, 37, 7, "-q 10 -m 4 -af"),
                // the filter enabled by autofilter alone
                spec(Kind.NOISE_RGB, 61, 37, 7, "-q 75 -m 4 -f 0 -af"),
                // QualityToJPEGCompression with an alpha above 0.85
                spec(Kind.GRADIENT_RGB, 61, 37, 7, "-q 75 -m 0 -jpeg_like"),
                // SimplifySegments moving a segment after merging two
                spec(Kind.GRADIENT_RGB, 61, 37, 7, "-q 98 -m 4 -sns 100"),
                // a target with methods 0 and 1: no fast probe, RD_OPT_BASIC without intra 4x4
                spec(Kind.GRADIENT_RGB, 61, 37, 7, "-size 1000 -m 0"),
                // StatLoop and VP8EncTokenLoop with passes but no target
                spec(Kind.GRADIENT_RGB, 61, 37, 7, "-q 75 -m 2 -pass 2"),
                spec(Kind.GRADIENT_RGB, 61, 37, 7, "-q 75 -m 4 -pass 2"),
                // a target with max_i4_header_bits 0
                spec(Kind.GRADIENT_RGB, 61, 37, 7, "-size 2000 -m 2 -partition_limit 100 -pass 3"),
                spec(Kind.GRADIENT_RGB, 61, 37, 7, "-size 2000 -m 4 -partition_limit 100 -pass 3"),
                // intra 4x4 refused for its header bits
                spec(Kind.NOISE_RGB, 61, 37, 7, "-q 90 -m 4 -partition_limit 95"),
                // error diffusion turned on by the passes above quality 98
                spec(Kind.GRADIENT_RGB, 61, 37, 7, "-q 100 -m 4 -pass 2"),
                // VP8EncTokenLoop refreshing the probabilities after more than MIN_COUNT macroblocks
                spec(Kind.GRADIENT_RGB, 512, 384, 9, "-q 75 -m 4"),
                // ResetAfterSkip with intra 4x4 macroblocks
                spec(Kind.SOLID, 61, 37, 7, "-q 95 -m 0"),
                // a skippable macroblock in VP8EncLoop when the skip probability is not used
                spec(Kind.GRADIENT_RGB, 256, 192, 7, "-q 20 -m 2"),
                // PickBestIntra16 on a flat source with non-flat coefficients (a padded macroblock next to a gradient)
                spec(Kind.GRADIENT_RGBA, 17, 2, 7, "-q 95 -m 4"),
                // a PSNR search on a picture that the stat loop reconstructs exactly
                spec(Kind.GRADIENT_RGB, 1, 1, 11, "-psnr 40 -m 2"));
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
