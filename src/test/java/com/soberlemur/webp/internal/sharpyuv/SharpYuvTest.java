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
package com.soberlemur.webp.internal.sharpyuv;

import java.util.Arrays;

import com.soberlemur.webp.testing.Golden;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SharpYuvTest {

    @Test
    @DisplayName("SharpYuvInitGammaTables builds libwebp's BT.709 tables")
    void gammaTablesMatchLibwebp() {
        var dump = Golden.wdmp("tables/libwebp-tables.wdmp.gz");
        assertThat(SharpYuvGamma.K_GAMMA_TO_LINEAR_TAB_S).isEqualTo(dump.ints("sharpyuv.kGammaToLinearTabS"));
        assertThat(SharpYuvGamma.K_LINEAR_TO_GAMMA_TAB_S).isEqualTo(dump.ints("sharpyuv.kLinearToGammaTabS"));
    }

    @Test
    @DisplayName("A scratch buffer larger than a Java array fails the conversion, as a failed WebPSafeMalloc does")
    void tooLarge() {
        var tiny = new byte[1];
        assertThat(SharpYuv.convert(new int[1], 2, 1, 0, 4, 4 * 30000, tiny, 30000, tiny, 15000, tiny, 15000, 30000, 30000,
                SharpYuvConversionMatrix.webp())).isFalse();
    }

    @Test
    void matrixIsNotShared() {
        var matrix = SharpYuvConversionMatrix.webp();
        matrix.rgbToY()[3] = 0;
        var y = new byte[16];
        var u = new byte[4];
        var v = new byte[4];
        var gray = new int[16];
        Arrays.fill(gray, 0xff808080);
        var webp = SharpYuvConversionMatrix.webp();
        assertThat(webp.rgbToY()[3]).isEqualTo(16 << 16);
        assertThat(SharpYuv.convert(gray, 2, 1, 0, 4, 16, y, 4, u, 2, v, 2, 4, 4, webp)).isTrue();
        assertThat(webp.rgbToY()[3]).as("the matrix argument is not modified").isEqualTo(16 << 16);
        assertThat(y).containsOnly(126);
        assertThat(u).containsOnly(128);
        assertThat(v).containsOnly(128);
    }
}
