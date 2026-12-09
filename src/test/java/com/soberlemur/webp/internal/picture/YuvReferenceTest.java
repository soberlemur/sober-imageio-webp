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
package com.soberlemur.webp.internal.picture;

import java.io.IOException;
import java.nio.file.Path;

import com.soberlemur.webp.internal.picture.YuvCase.Mode;
import com.soberlemur.webp.internal.picture.YuvCase.Planes;
import com.soberlemur.webp.internal.picture.YuvCase.Source;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.SplitMix64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Compares the Java conversion with libwebp's on fresh random cases ({@code webp.live.seed}, {@code webp.live.count}).
 */
@Tag("live")
class YuvReferenceTest {

    @Test
    @DisplayName("Java YUV(A) planes equal libwebp's on random images, sizes and modes")
    void matchesHarness(@TempDir Path tmp) throws IOException, InterruptedException {
        var harness = Harness.require();
        long seed = Long.getLong("webp.live.seed", System.nanoTime());
        int count = Integer.getInteger("webp.live.count", 300);
        var random = new SplitMix64(seed);
        var in = tmp.resolve("in.pam");
        var out = tmp.resolve("out.wdmp");
        for (int i = 0; i < count; i++) {
            var source = Source.values()[random.nextInt(Source.values().length)];
            var mode = Mode.values()[random.nextInt(Mode.values().length)];
            var spec = new YuvCase(source, random.nextInt(1, 80), random.nextInt(1, 80), random.nextLong(), mode, source.hasAlpha() && random.nextBoolean());
            var pam = spec.input();
            pam.write(in);
            var expected = YuvGoldenTest.run(harness, spec, in, out, false);
            var actual = Planes.of(spec.convert(new ArgbPicture(pam.width(), pam.height(), pam.argb(true), pam.width())));
            assertPlanes(actual, expected, "%s (seed %#x, case %d)".formatted(spec.id(), seed, i));
            if (mode == Mode.PLAIN) {
                var direct = YuvGoldenTest.run(harness, spec, in, out, true);
                assertPlanes(Planes.of(spec.convertDirect(pam)), direct, "%s direct import (seed %#x, case %d)".formatted(spec.id(), seed, i));
            }
        }
    }

    private static void assertPlanes(Planes actual, Planes expected, String description) {
        assertThat(actual.strides()).as(description).isEqualTo(expected.strides());
        YuvGoldenTest.assertPlane(actual.y(), expected.y(), description + " y");
        YuvGoldenTest.assertPlane(actual.u(), expected.u(), description + " u");
        YuvGoldenTest.assertPlane(actual.v(), expected.v(), description + " v");
        assertThat(actual.a() != null).as(description + " has alpha").isEqualTo(expected.a() != null);
        if (actual.a() != null) {
            YuvGoldenTest.assertPlane(actual.a(), expected.a(), description + " a");
        }
    }
}
