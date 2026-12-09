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
package com.soberlemur.webp.internal.lossy;

import java.util.ArrayList;

import com.soberlemur.webp.WebPConfig;
import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.MemoryWriter;
import com.soberlemur.webp.internal.encode.WebPEncoder;
import com.soberlemur.webp.internal.picture.ArgbPicture;
import com.soberlemur.webp.testing.TestImages;
import com.soberlemur.webp.testing.TestImages.Kind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LossyEncoderTest {

    private static ArgbPicture picture(Kind kind) {
        var pam = TestImages.create(kind, 50, 40, 3);
        return new ArgbPicture(pam.width(), pam.height(), pam.argb(true), pam.width());
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 20, 40, 60, 80, 99, 100 })
    void progressHookCanAbortAtAnyStage(int abortAt) {
        var config = WebPConfig.defaults().toBuilder().method(4).build();
        assertThatThrownBy(() -> WebPEncoder.encode(config, picture(Kind.GRADIENT_RGBA), new MemoryWriter(), percent -> percent < abortAt, null))
                .isInstanceOfSatisfying(WebPEncodingException.class, e -> assertThat(e.error()).isEqualTo(WebPEncodingError.USER_ABORT));
    }

    @Test
    void progressIsReportedUpTo100() throws Exception {
        var reported = new ArrayList<Integer>();
        WebPEncoder.encode(WebPConfig.defaults(), picture(Kind.NOISE_RGBA), new MemoryWriter(), percent -> reported.add(percent), null);
        assertThat(reported).isNotEmpty().isSorted().endsWith(100);
    }

    @Test
    @DisplayName("Lossy encoding converts to YUVA and leaves the ARGB pixels untouched, transparent ones included")
    void argbPicturesAreNotModified() throws Exception {
        var picture = picture(Kind.NOISE_RGBA);
        var before = picture.argb().clone();
        WebPEncoder.encode(WebPConfig.defaults(), picture, new MemoryWriter(), null, null);
        assertThat(picture.argb()).isEqualTo(before);
    }
}
