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

import com.soberlemur.webp.testing.Golden;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.Wdmp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The gamma tables libwebp builds at runtime with libm {@code pow()}, which {@link StrictMath#pow} reproduces exactly
 * (docs/DESIGN.md §3.6).
 */
class YuvGammaTest {

    private static final String TABLES = "tables/libwebp-tables.wdmp.gz";

    @Test
    @DisplayName("WebPInitGammaTables builds libwebp's tables")
    void tablesMatchLibwebp() {
        var dump = Golden.wdmp(TABLES);
        assertThat(YuvGamma.K_GAMMA_TO_LINEAR_TAB).isEqualTo(dump.ints("yuv.kGammaToLinearTab"));
        assertThat(YuvGamma.K_LINEAR_TO_GAMMA_TAB).isEqualTo(dump.ints("yuv.kLinearToGammaTab"));
    }

    @Tag("regenerate")
    @Test
    void regenerateGolden(@TempDir Path tmp) throws IOException, InterruptedException {
        var out = tmp.resolve("tables.wdmp");
        Harness.require().run("webp_harness_patched", "tables", out.toString());
        Wdmp.read(out).write(Golden.source(TABLES));
    }
}
