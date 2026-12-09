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
package com.soberlemur.webp;

import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.TestImages;
import com.soberlemur.webp.testing.TestImages.Kind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sanity checks of the reference build (docs/DESIGN.md §8.1): the harness encodes exactly like cwebp, the dump patch does
 * not change any output, and the output does not depend on the optimization level.
 */
@Tag("live")
class ReferenceBuildSanityTest {

    static Stream<Arguments> cases() {
        var options = List.of(List.of("-lossless"), List.of("-lossless", "-z", "9"), List.of("-lossless", "-near_lossless", "60"),
                List.of("-q", "75"), List.of("-q", "50", "-m", "6", "-sharp_yuv"), List.of("-q", "80", "-alpha_q", "40", "-af"),
                List.of("-preset", "photo", "-q", "30", "-size", "2000"));
        var images = List.of(Kind.NOISE_RGBA, Kind.GRADIENT_RGBA, Kind.GRADIENT_RGB);
        var arguments = new ArrayList<Arguments>();
        for (var kind : images) {
            for (var option : options) {
                arguments.add(Arguments.of(kind, option));
            }
        }
        return arguments.stream();
    }

    @ParameterizedTest
    @MethodSource("cases")
    @DisplayName("harness, patched harness, -O0 harness and cwebp produce the same bytes")
    void identicalOutputs(Kind kind, List<String> options, @TempDir Path tmp) throws IOException, InterruptedException {
        var harness = Harness.require();
        var pam = tmp.resolve("in.pam");
        TestImages.create(kind, 157, 93, kind.ordinal()).write(pam);
        var reference = encode(harness, "webp_harness", pam, tmp.resolve("pristine.webp"), options);
        assertThat(encode(harness, "webp_harness_patched", pam, tmp.resolve("patched.webp"), options)).isEqualTo(reference);
        assertThat(encode(harness, "webp_harness_O0", pam, tmp.resolve("o0.webp"), options)).isEqualTo(reference);
        var cwebp = tmp.resolve("cwebp.webp");
        var args = new ArrayList<>(options);
        args.addAll(List.of("-quiet", pam.toString(), "-o", cwebp.toString()));
        harness.run("cwebp", args.toArray(String[]::new));
        assertThat(Files.readAllBytes(cwebp)).isEqualTo(reference);
    }

    private static byte[] encode(Harness harness, String tool, Path pam, Path out, List<String> options)
            throws IOException, InterruptedException {
        var args = new ArrayList<String>();
        args.add("encode");
        args.add(pam.toString());
        args.add(out.toString());
        args.addAll(options);
        harness.run(tool, args.toArray(String[]::new));
        return Files.readAllBytes(out);
    }
}
