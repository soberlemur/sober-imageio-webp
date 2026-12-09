/*
 * Created on 08/12/26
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
package com.soberlemur.webp.internal.riff;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import com.soberlemur.webp.testing.EncodeGoldens;
import com.soberlemur.webp.testing.EncodeGoldens.Case;
import com.soberlemur.webp.testing.Golden;
import com.soberlemur.webp.testing.MetadataReferences;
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
 * Golden files of {@link MetadataWriter} in {@code golden/metadata/}: cwebp's output with {@code -metadata} for a carrier
 * holding the payloads of {@link MetadataReferences#payloads} (see {@link MetadataReferences}), against the encoder output
 * with the same payloads added by the port. The cases reach the four layouts: lossless with and without alpha, which get
 * a new VP8X chunk, lossy without alpha (new VP8X) and lossy with alpha (existing VP8X, flags updated).
 */
class MetadataGoldenTest {

    private static final String DIR = "metadata/";
    private static final List<String> OPTIONS = List.of("-lossless -q 75 -m 4", "-near_lossless 60 -q 50 -m 3", "-q 75 -m 4 -sharp_yuv",
            "-q 60 -m 2 -pre 2");
    private static final List<String> METADATA = List.of("all", "icc", "exif", "xmp", "icc,xmp", "none");

    static List<Case> specs() {
        var cases = new ArrayList<Case>();
        for (Kind kind : List.of(Kind.GRADIENT_RGB, Kind.GRADIENT_RGBA)) {
            for (String options : OPTIONS) {
                for (String metadata : METADATA) {
                    cases.add(spec(kind, 29, 17, 5, options + " -metadata " + metadata));
                }
            }
        }
        for (Kind kind : List.of(Kind.NOISE_RGBA, Kind.PALETTE_SMALL)) {
            for (String options : OPTIONS) {
                cases.add(spec(kind, 1, 1, 6, options + " -metadata all"));
                cases.add(spec(kind, 37, 23, 7, options + " -metadata exif,xmp"));
            }
        }
        return cases;
    }

    static Stream<Arguments> goldenCases() {
        return EncodeGoldens.committed(DIR);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("goldenCases")
    void matchesGolden(String id, Case testCase) throws Exception {
        var actual = MetadataReferences.encode(testCase.checkedInput(), testCase.args(), MetadataReferences.payloads(testCase.seed()));
        var expected = Golden.bytes(DIR + testCase.id() + ".webp");
        assertThat(Arrays.mismatch(actual, expected)).as("first differing byte (sizes %d vs %d)", actual.length, expected.length)
                .isEqualTo(-1);
    }

    @Test
    void everySpecHasAGolden() {
        assertThat(EncodeGoldens.committedCases(DIR)).containsExactlyElementsOf(specs());
    }

    @Test
    @Tag("regenerate")
    void regenerateGolden(@TempDir Path tmp) throws Exception {
        var specs = specs();
        var target = EncodeGoldens.emptySource(DIR);
        for (Case testCase : specs) {
            var pam = testCase.input();
            MetadataReferences.requireNoLibmDifference(pam, testCase.args(), tmp);
            Files.write(target.resolve(testCase.id() + ".webp"), MetadataReferences.cwebp(pam, testCase.args(),
                    MetadataReferences.payloads(testCase.seed()), tmp));
        }
        EncodeGoldens.writeCases(target, specs);
    }
}
