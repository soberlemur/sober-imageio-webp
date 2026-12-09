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

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import com.soberlemur.webp.testing.CwebpArgs;
import com.soberlemur.webp.testing.TestImages;
import com.soberlemur.webp.testing.TestImages.Kind;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static com.soberlemur.webp.testing.ReferenceEncodes.assertMatches;
import static com.soberlemur.webp.testing.ReferenceEncodes.encode;
import static com.soberlemur.webp.testing.ReferenceEncodes.randomCases;
import static com.soberlemur.webp.testing.ReferenceEncodes.references;

/**
 * Live comparison with the libwebp harness on synthetic images of random sizes ({@code -Dwebp.live.seed} picks them,
 * {@code -Dwebp.live.count} sets how many per kind). The Java output must equal the harness in fdlibm mode; if it also
 * differs from the harness with glibc's log, the difference is reported as a libm difference only when the two
 * references differ from each other (docs/DESIGN.md §3.6).
 */
@Tag("live")
class LosslessReferenceTest {

    private static final List<String> OPTIONS = List.of( //
            "-lossless -q 0 -m 0", "-lossless -q 30 -m 1", "-lossless -q 60 -m 2", "-lossless -q 80 -m 3", "-lossless -q 75 -m 4",
            "-lossless -q 95 -m 5", "-lossless -q 100 -m 6", "-lossless -q 50 -m 4 -exact", "-near_lossless 20 -q 60 -m 5",
            "-near_lossless 80 -q 90 -m 6", "-lossless -z 8", "-lossless -q 75 -m 4 -hint graph", "-lossless -q 75 -m 4 -noalpha");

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
}
