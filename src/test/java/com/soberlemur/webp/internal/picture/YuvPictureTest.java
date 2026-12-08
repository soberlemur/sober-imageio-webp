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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class YuvPictureTest {

    @Test
    void allocatesThePlanesWithLibwebpStrides() {
        var picture = YuvPicture.allocate(5, 3, true);
        assertThat(picture.yStride()).isEqualTo(5);
        assertThat(picture.uvStride()).isEqualTo(3);
        assertThat(picture.aStride()).isEqualTo(5);
        assertThat(picture.y()).hasSize(15);
        assertThat(picture.u()).hasSize(6);
        assertThat(picture.v()).hasSize(6);
        assertThat(picture.a()).hasSize(15);
        var noAlpha = YuvPicture.allocate(5, 3, false);
        assertThat(noAlpha.a()).isNull();
        assertThat(noAlpha.aStride()).isZero();
    }

    @Test
    @DisplayName("A plane larger than a Java array is VP8_ENC_ERROR_OUT_OF_MEMORY")
    void tooLargePlane() {
        assertThatThrownBy(() -> YuvPicture.allocate(1 << 16, 1 << 16, false)).isInstanceOf(OutOfMemoryError.class);
    }

    @Test
    void transparency() {
        var picture = YuvPicture.allocate(3, 2, true);
        Arrays.fill(picture.a(), (byte) 0xff);
        assertThat(picture.hasTransparency()).isFalse();
        picture.a()[5] = (byte) 0xfe;
        assertThat(picture.hasTransparency()).isTrue();
        assertThat(YuvPicture.allocate(3, 2, false).hasTransparency()).isFalse();
    }

    @Test
    void cleanupWithoutAlphaDoesNothing() {
        var picture = YuvPicture.allocate(16, 16, false);
        Arrays.fill(picture.y(), (byte) 7);
        picture.cleanupTransparentArea();
        assertThat(picture.y()).containsOnly(7);
    }

    @Test
    @DisplayName("Fully transparent 8x8 blocks of a run take the Y/U/V values of the first block of the run")
    void flattensTransparentRuns() {
        var picture = YuvPicture.allocate(24, 8, true);
        for (int i = 0; i < picture.y().length; i++) {
            picture.y()[i] = (byte) i;
        }
        for (int i = 0; i < picture.u().length; i++) {
            picture.u()[i] = (byte) (100 + i);
            picture.v()[i] = (byte) (200 - i);
        }
        // blocks 0 and 1 fully transparent, block 2 opaque
        for (int y = 0; y < 8; y++) {
            Arrays.fill(picture.a(), y * 24 + 16, y * 24 + 24, (byte) 0xff);
        }
        var opaqueY = picture.y().clone();
        picture.cleanupTransparentArea();
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 16; x++) {
                assertThat(picture.y()[y * 24 + x]).isEqualTo((byte) 0);
            }
            for (int x = 16; x < 24; x++) {
                assertThat(picture.y()[y * 24 + x]).isEqualTo(opaqueY[y * 24 + x]);
            }
        }
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 8; x++) {
                assertThat(picture.u()[y * 12 + x]).isEqualTo((byte) 100);
                assertThat(picture.v()[y * 12 + x]).isEqualTo((byte) 200);
            }
        }
    }

    @Test
    @DisplayName("Transparent pixels of a mixed block take the average luma of its visible pixels")
    void smoothensMixedBlocks() {
        var picture = YuvPicture.allocate(3, 2, true);
        picture.a()[0] = 1;
        picture.a()[4] = (byte) 0xff;
        picture.y()[0] = 10;
        picture.y()[4] = 21;
        picture.cleanupTransparentArea();
        assertThat(picture.y()).containsExactly(10, 15, 15, 15, 21, 15);
        assertThat(picture.u()).containsOnly(0);
    }
}
