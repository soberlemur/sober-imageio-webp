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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import javax.imageio.ImageIO;

import com.soberlemur.webp.testing.CwebpArgs;
import com.soberlemur.webp.testing.Pam;
import com.soberlemur.webp.testing.ReferenceEncodes;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Encodes the images of a local corpus directory ({@code -Dwebp.corpus.dir}, PNG or JPEG decoded by ImageIO) with the
 * Java port and with the libwebp harness, and requires the output of the fdlibm reference; libm differences are reported
 * (see {@link LosslessReferenceTest}). Opt-in: the corpus is not part of the
 * repository. {@code -Dwebp.corpus.limit} limits the number of images, {@code -Dwebp.corpus.options} replaces the
 * option sets (separated by {@code ;}).
 */
@Tag("live")
@EnabledIfSystemProperty(named = "webp.corpus.dir", matches = ".+")
class LosslessCorpusTest {

    private static final String DEFAULT_OPTIONS = "-lossless -q 75 -m 4;-lossless -q 0 -m 0;-lossless -z 9;-near_lossless 60";

    static Stream<Arguments> cases() throws IOException {
        var limit = Integer.getInteger("webp.corpus.limit", Integer.MAX_VALUE);
        List<Path> images;
        try (var files = Files.list(Path.of(System.getProperty("webp.corpus.dir")))) {
            images = files.filter(p -> p.toString().matches("(?i).*\\.(png|jpe?g)")).sorted().limit(limit).toList();
        }
        var options = System.getProperty("webp.corpus.options", DEFAULT_OPTIONS).split(";");
        var cases = new ArrayList<Arguments>();
        for (Path image : images) {
            for (String option : options) {
                cases.add(Arguments.of(image.getFileName().toString(), image, option.trim()));
            }
        }
        return cases.stream();
    }

    @ParameterizedTest(name = "{0}: {2}")
    @MethodSource("cases")
    void matchesLibwebp(String name, Path image, String options, @TempDir Path tmp) throws Exception {
        var pam = toPam(image);
        var references = ReferenceEncodes.references(pam, options, tmp);
        var start = System.nanoTime();
        var actual = ReferenceEncodes.encode(pam, CwebpArgs.parse(List.of(options.split(" "))));
        var millis = (System.nanoTime() - start) / 1_000_000;
        System.out.printf("CORPUS %s %dx%d [%s] %d bytes, java %d ms, %s%n", name, pam.width(), pam.height(), options, actual.length, millis,
                Arrays.equals(actual, references.fdlibm()) ? (references.libmDifference() ? "libm difference" : "identical") : "DIFFERENT");
        ReferenceEncodes.assertMatches(actual, references, name + " [" + options + "]");
    }

    private static Pam toPam(Path image) throws IOException {
        var decoded = ImageIO.read(image.toFile());
        int width = decoded.getWidth();
        int height = decoded.getHeight();
        var argb = decoded.getRGB(0, 0, width, height, null, 0, width);
        int depth = decoded.getColorModel().hasAlpha() ? 4 : 3;
        var pixels = new byte[width * height * depth];
        for (int i = 0, d = 0; i < argb.length; i++, d += depth) {
            pixels[d] = (byte) (argb[i] >>> 16);
            pixels[d + 1] = (byte) (argb[i] >>> 8);
            pixels[d + 2] = (byte) argb[i];
            if (depth == 4) {
                pixels[d + 3] = (byte) (argb[i] >>> 24);
            }
        }
        return new Pam(width, height, depth, pixels);
    }
}
