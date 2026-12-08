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

import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class YuvDspTest {

    @Test
    @DisplayName("Without alpha values to extract, an alpha plane is filled with 0xff")
    void opaqueAlphaPlane() {
        // 3x3 BGRA pixels, the uint8_t view of 0xff102030 ARGB values
        var argb = new int[9];
        Arrays.fill(argb, 0xff102030);
        var y = new byte[9];
        var u = new byte[4];
        var v = new byte[4];
        var a = new byte[9];
        var tmpRgb = new int[8];
        YuvDsp.importYuvaFromRgba(argb, 2, 1, 0, 3, 4, 12, false, 3, 3, tmpRgb, 3, 2, 2, 3, y, u, v, a);
        YuvDsp.importYuvaFromRgbaLastLine(argb, 2 + 24, 1 + 24, 24, 3 + 24, 4, false, 3, tmpRgb, y, 6, u, 2, v, 2, a, 6);
        assertThat(a).containsOnly(0xff);
        assertThat(y).containsOnly(YuvDsp.rgbToY(0x10, 0x20, 0x30, YuvDsp.YUV_HALF));
    }
}
