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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.CRC32;

import com.soberlemur.webp.internal.picture.YuvCase.Mode;
import com.soberlemur.webp.internal.picture.YuvCase.Planes;
import com.soberlemur.webp.internal.picture.YuvCase.Source;
import com.soberlemur.webp.testing.Golden;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.Pam;
import com.soberlemur.webp.testing.Wdmp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Golden files of the ARGB to YUV(A) conversion (docs/DESIGN.md §8.4): {@code golden/stages/yuv/cases.tsv} lists the
 * cases (id, generator spec, input CRC32, mode, cleanup) and {@code planes.wdmp.gz} holds libwebp's planes: the strides
 * and the CRC32 of each plane for every case, and the planes themselves for cases of at most 256 pixels. The inputs are
 * regenerated from the spec, so the test needs no reference build.
 * <p>
 * The regeneration also checks that cwebp's direct import ({@code use_argb = 0}) gives the same planes as the ARGB
 * route WebPEncode takes, for every plain case (docs/DESIGN.md §6).
 */
class YuvGoldenTest {

    private static final String DIR = "stages/yuv/";
    private static final String PLANES = DIR + "planes.wdmp.gz";
    private static final int FULL_PLANES_MAX_PIXELS = 256;
    private static final int[][] SIZES = { { 1, 1 }, { 1, 7 }, { 7, 1 }, { 2, 2 }, { 3, 5 }, { 5, 3 }, { 4, 4 }, { 3, 8 }, { 8, 3 }, { 17, 9 },
            { 16, 16 }, { 61, 37 }, { 128, 96 } };
    private static final List<Mode> CLEANUP_MODES = List.of(Mode.PLAIN, Mode.DITHER_Q75, Mode.SHARP);

    /**
     * One committed case: the spec and the CRC32 of the generated input.
     */
    record Entry(YuvCase spec, long inputCrc32) {

        String line() {
            return String.join("\t", spec.id(), spec.source().name(), Integer.toString(spec.width()), Integer.toString(spec.height()),
                    Long.toString(spec.seed()), Long.toHexString(inputCrc32), spec.mode().name(), Boolean.toString(spec.cleanup()));
        }

        static Entry parse(String line) {
            var f = line.split("\t");
            var spec = new YuvCase(Source.valueOf(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]), Long.parseLong(f[4]), Mode.valueOf(f[6]),
                    Boolean.parseBoolean(f[7]));
            if (!spec.id().equals(f[0])) {
                throw new IllegalArgumentException("Bad id " + f[0]);
            }
            return new Entry(spec, Long.parseUnsignedLong(f[5], 16));
        }
    }

    /**
     * @return the cases to generate, in a stable order
     */
    static List<YuvCase> specs() {
        var cases = new ArrayList<YuvCase>();
        for (Source source : Source.values()) {
            for (int[] size : SIZES) {
                long seed = 31L * size[0] + size[1];
                for (Mode mode : Mode.values()) {
                    cases.add(new YuvCase(source, size[0], size[1], seed, mode, false));
                }
                if (source.hasAlpha()) {
                    for (Mode mode : CLEANUP_MODES) {
                        cases.add(new YuvCase(source, size[0], size[1], seed, mode, true));
                    }
                }
            }
        }
        return cases;
    }

    private static long crc32(Pam pam) {
        var crc = new CRC32();
        crc.update(pam.pixels());
        return crc.getValue();
    }

    static Stream<Arguments> goldenCases() {
        var text = new String(Golden.bytes(DIR + "cases.tsv"), StandardCharsets.UTF_8);
        return text.lines().filter(l -> !l.isBlank() && !l.startsWith("#")).map(Entry::parse).map(e -> Arguments.of(e.spec().id(), e));
    }

    private static final class Expected {
        private static final Wdmp DUMP = Golden.wdmp(PLANES);
    }

    private static void assertMatches(Planes actual, String id) {
        var dump = Expected.DUMP;
        assertThat(actual.strides()).as("y, uv and a strides").isEqualTo(dump.ints(id + ".strides"));
        if (dump.contains(id + ".y")) {
            assertPlane(actual.y(), dump.bytes(id + ".y"), "y");
            assertPlane(actual.u(), dump.bytes(id + ".u"), "u");
            assertPlane(actual.v(), dump.bytes(id + ".v"), "v");
            assertThat(actual.a() != null).as("has an alpha plane").isEqualTo(dump.contains(id + ".a"));
            if (actual.a() != null) {
                assertPlane(actual.a(), dump.bytes(id + ".a"), "a");
            }
        }
        assertThat(actual.crc32s()).as("CRC32 of y, u, v and a (-1 without alpha)").isEqualTo(dump.longs(id + ".crc32"));
    }

    static void assertPlane(byte[] actual, byte[] expected, String name) {
        assertThat(Arrays.mismatch(actual, expected)).as("first differing index of %s (sizes %d vs %d)", name, actual.length, expected.length)
                .isEqualTo(-1);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("goldenCases")
    void matchesGolden(String id, Entry entry) {
        var pam = entry.spec().input();
        assertThat(crc32(pam)).as("input generator drift").isEqualTo(entry.inputCrc32());
        var argb = pam.argb(true);
        var picture = new ArgbPicture(pam.width(), pam.height(), argb, pam.width());
        var yuv = entry.spec().convert(picture);
        assertThat(argb).as("the ARGB picture is not modified").isEqualTo(pam.argb(true));
        assertMatches(Planes.of(yuv), id);
    }

    static Stream<Arguments> plainCases() {
        return goldenCases().filter(a -> ((Entry) a.get()[1]).spec().mode() == Mode.PLAIN);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("plainCases")
    @DisplayName("cwebp's direct import of the RGB(A) bytes gives the ARGB route's planes")
    void directImportMatchesGolden(String id, Entry entry) {
        assertMatches(Planes.of(entry.spec().convertDirect(entry.spec().input())), id);
    }

    @Test
    void everySpecHasAGolden() {
        var committed = goldenCases().map(a -> ((Entry) a.get()[1]).spec()).toList();
        assertThat(committed).containsExactlyElementsOf(specs());
    }

    static Planes run(Harness harness, YuvCase spec, Path in, Path out, boolean direct) throws IOException, InterruptedException {
        harness.run("webp_harness", spec.harnessArgs(in, out, direct).toArray(String[]::new));
        var dump = Wdmp.read(out);
        int aStride = dump.ints("a_stride")[0];
        return new Planes(dump.ints("y_stride")[0], dump.ints("uv_stride")[0], aStride, dump.bytes("y"), dump.bytes("u"), dump.bytes("v"),
                dump.contains("a") ? dump.bytes("a") : null);
    }

    @Test
    @Tag("regenerate")
    void regenerateGolden(@TempDir Path tmp) throws IOException, InterruptedException {
        var harness = Harness.require();
        var lines = new ArrayList<String>();
        lines.add("# id\tsource\twidth\theight\tseed\tinput crc32\tmode\tcleanup");
        var dump = new Wdmp();
        var in = tmp.resolve("in.pam");
        for (YuvCase spec : specs()) {
            var pam = spec.input();
            pam.write(in);
            var planes = run(harness, spec, in, tmp.resolve("argb.wdmp"), false);
            if (spec.mode() == Mode.PLAIN) {
                var direct = run(harness, spec, in, tmp.resolve("import.wdmp"), true);
                assertThat(Files.readAllBytes(tmp.resolve("import.wdmp"))).as("%s: direct import equals the ARGB route", spec.id())
                        .isEqualTo(Files.readAllBytes(tmp.resolve("argb.wdmp")));
                assertThat(direct.crc32s()).isEqualTo(planes.crc32s());
            }
            dump.putInts(spec.id() + ".strides", Wdmp.Type.I32, planes.strides());
            dump.putLongs(spec.id() + ".crc32", Wdmp.Type.I64, planes.crc32s());
            if (spec.width() * spec.height() <= FULL_PLANES_MAX_PIXELS) {
                dump.putBytes(spec.id() + ".y", planes.y()).putBytes(spec.id() + ".u", planes.u()).putBytes(spec.id() + ".v", planes.v());
                if (planes.a() != null) {
                    dump.putBytes(spec.id() + ".a", planes.a());
                }
            }
            lines.add(new Entry(spec, crc32(pam)).line());
        }
        var dir = Golden.source(DIR);
        Files.createDirectories(dir);
        Files.write(dir.resolve("cases.tsv"), lines, StandardCharsets.UTF_8);
        dump.write(Golden.source(PLANES));
    }
}
