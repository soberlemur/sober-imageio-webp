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
package com.soberlemur.webp.spike;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.soberlemur.webp.testing.Golden;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.Wdmp;

import java.io.IOException;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 1 risk spike (docs/DESIGN.md §3.6): the lookup tables libwebp builds at runtime with libm {@code pow()} are
 * reproduced exactly by {@link StrictMath#pow}. The formulas below are transcribed from libwebp for the spike only;
 * phase 4 ports them as production code and moves this check onto it.
 */
class LibmTablesSpikeTest {

    private static final String TABLES = "tables/libwebp-tables.wdmp.gz";

    @Test
    @DisplayName("src/dsp/yuv.c WebPInitGammaTables")
    void yuvGammaTables() {
        final double kGamma = 0.80;
        final int kGammaScale = (1 << 12) - 1;
        final double scale = (double) (1 << 7) / kGammaScale;
        final double norm = 1. / 255.;
        var gammaToLinear = new int[256];
        for (int v = 0; v <= 255; ++v) {
            gammaToLinear[v] = ((int) (StrictMath.pow(norm * v, kGamma) * kGammaScale + .5)) & 0xffff;
        }
        var linearToGamma = new int[33];
        for (int v = 0; v <= 32; ++v) {
            linearToGamma[v] = (int) (255. * StrictMath.pow(scale * v, 1. / kGamma) + .5);
        }
        var dump = Golden.wdmp(TABLES);
        assertThat(gammaToLinear).isEqualTo(dump.ints("yuv.kGammaToLinearTab"));
        assertThat(linearToGamma).isEqualTo(dump.ints("yuv.kLinearToGammaTab"));
    }

    @Test
    @DisplayName("sharpyuv/sharpyuv_gamma.c SharpYuvInitGammaTables, sRGB tables")
    void sharpYuvSrgbTables() {
        final double finalScale = 1 << 16;
        var gammaToLinear = new int[1026];
        for (int v = 0; v <= 1024; ++v) {
            final double g = (1. / 1024) * v;
            final double value = g <= 0.04045 ? g / 12.92 : StrictMath.pow((g + 0.055) / 1.055, 2.4);
            gammaToLinear[v] = (int) (long) (value * finalScale + .5);
        }
        gammaToLinear[1025] = gammaToLinear[1024];
        var linearToGamma = new int[514];
        for (int v = 0; v <= 512; ++v) {
            final double g = (1. / 512) * v;
            final double value = g <= 0.0031308 ? 12.92 * g : 1.055 * StrictMath.pow(g, 1. / 2.4) - 0.055;
            linearToGamma[v] = (int) (long) (finalScale * value + 0.5);
        }
        linearToGamma[513] = linearToGamma[512];
        var dump = Golden.wdmp(TABLES);
        assertThat(gammaToLinear).isEqualTo(dump.ints("sharpyuv.kGammaToLinearTabSrgb"));
        assertThat(linearToGamma).isEqualTo(dump.ints("sharpyuv.kLinearToGammaTabSrgb"));
    }

    @Tag("regenerate")
    @Test
    void regenerateGolden(@TempDir Path tmp) throws IOException, InterruptedException {
        var out = tmp.resolve("tables.wdmp");
        Harness.require().run("webp_harness_patched", "tables", out.toString());
        Wdmp.read(out).write(Golden.source(TABLES));
    }
}
