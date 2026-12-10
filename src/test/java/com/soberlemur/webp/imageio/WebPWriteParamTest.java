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
package com.soberlemur.webp.imageio;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import javax.imageio.ImageWriteParam;

import com.soberlemur.webp.WebPConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static com.soberlemur.webp.imageio.WebPWriteParam.LOSSLESS;
import static com.soberlemur.webp.imageio.WebPWriteParam.LOSSY;
import static javax.imageio.ImageWriteParam.MODE_COPY_FROM_METADATA;
import static javax.imageio.ImageWriteParam.MODE_DEFAULT;
import static javax.imageio.ImageWriteParam.MODE_DISABLED;
import static javax.imageio.ImageWriteParam.MODE_EXPLICIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebPWriteParamTest {

    private static final Consumer<String> NO_WARNING = warning -> {
        throw new AssertionError("Unexpected warning: " + warning);
    };

    private static WebPWriteParam explicit(String type, float quality) {
        var param = new WebPWriteParam();
        param.setCompressionMode(MODE_EXPLICIT);
        param.setCompressionType(type);
        param.setCompressionQuality(quality);
        return param;
    }

    @Test
    void defaultsAreCwebpDefaults() {
        var param = new WebPWriteParam();
        assertThat(param.canWriteCompressed()).isTrue();
        assertThat(param.getCompressionTypes()).containsExactly(LOSSY, LOSSLESS);
        assertThat(param.getCompressionMode()).isEqualTo(MODE_COPY_FROM_METADATA);
        assertThat(param.config()).isEqualTo(WebPConfig.defaults());
        assertThat(param.effectiveConfig()).isEqualTo(WebPConfig.defaults());
        param.setCompressionMode(MODE_EXPLICIT);
        assertThat(param.getCompressionType()).isEqualTo(LOSSY);
        assertThat(param.getCompressionQuality()).isEqualTo(0.75f);
        assertThat(param.isCompressionLossless()).isFalse();
        assertThat(param.effectiveConfig()).isEqualTo(WebPConfig.defaults());
    }

    @Test
    @DisplayName("Explicit mode overrides lossless and quality, and keeps the other fields of the base config")
    void explicitModeOverridesTypeAndQuality() {
        var param = explicit(LOSSLESS, 0.3f);
        param.config(WebPConfig.defaults().toBuilder().method(6).exact(true).build());
        assertThat(param.isCompressionLossless()).isTrue();
        assertThat(param.effectiveConfig()).isEqualTo(WebPConfig.defaults().toBuilder().lossless(true).quality(30).method(6).exact(true).build());
    }

    @Test
    void nearLosslessIsNotLossless() {
        var param = explicit(LOSSLESS, 0.3f);
        param.config(WebPConfig.defaults().toBuilder().nearLossless(60).build());
        assertThat(param.isCompressionLossless()).isFalse();
    }

    @Test
    void defaultModeUsesTheBaseConfig() {
        var param = explicit(LOSSLESS, 0.3f);
        var base = WebPConfig.defaults().withLosslessPreset(9);
        param.config(base);
        param.setCompressionMode(MODE_DEFAULT);
        assertThat(param.effectiveConfig()).isEqualTo(base);
    }

    static IntStream integerQualities() {
        return IntStream.rangeClosed(0, 100);
    }

    @ParameterizedTest
    @MethodSource("integerQualities")
    @DisplayName("Quality q / 100f gives the quality cwebp gets from -q q")
    void integerQualitiesMatchCwebp(int quality) {
        var expected = (float) Double.parseDouble(Integer.toString(quality));
        assertThat(explicit(LOSSLESS, quality / 100f).effectiveConfig().quality()).isEqualTo(expected);
    }

    @Test
    void naiveMultiplicationWouldMissIntegerQualities() {
        assertThat(0.53f * 100f).isEqualTo(52.999996f);
        assertThat(explicit(LOSSY, 0.53f).effectiveConfig().quality()).isEqualTo(53f);
    }

    @Test
    void fractionalQualitiesKeepTheirDigits() {
        assertThat(explicit(LOSSY, 0.755f).effectiveConfig().quality()).isEqualTo(75.5f);
        assertThat(explicit(LOSSY, 0.001f).effectiveConfig().quality()).isEqualTo(0.1f);
    }

    @Test
    @DisplayName("MODE_DISABLED can be set, as ImageWriteParam requires; the writer rejects it")
    void disabledModeCanBeSet() {
        var param = new WebPWriteParam();
        param.setCompressionMode(MODE_DISABLED);
        assertThat(param.getCompressionMode()).isEqualTo(MODE_DISABLED);
    }

    @Test
    void unsetCompressionRestoresTheDefaults() {
        var param = explicit(LOSSLESS, 0.2f);
        param.unsetCompression();
        assertThat(param.getCompressionType()).isEqualTo(LOSSY);
        assertThat(param.getCompressionQuality()).isEqualTo(0.75f);
    }

    @Test
    @DisplayName("Like cwebp, a target size or PSNR with one pass uses 6 passes")
    void targetsUseSixPasses() {
        var param = new WebPWriteParam();
        param.config(WebPConfig.defaults().toBuilder().targetSize(1000).build());
        assertThat(param.effectiveConfig().pass()).isEqualTo(6);
        assertThat(param.config().pass()).isEqualTo(1);
        param.config(WebPConfig.defaults().toBuilder().targetPsnr(40).build());
        assertThat(param.effectiveConfig().pass()).isEqualTo(6);
        param.config(WebPConfig.defaults().toBuilder().targetSize(1000).pass(3).build());
        assertThat(param.effectiveConfig().pass()).isEqualTo(3);
    }

    @Test
    void configIsRequired() {
        assertThatThrownBy(() -> new WebPWriteParam().config(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void fromKeepsAWebPWriteParam() {
        var param = new WebPWriteParam();
        assertThat(WebPWriteParam.from(param, NO_WARNING)).isSameAs(param);
    }

    @Test
    void fromCopiesRegionSubsamplingAndBands() {
        var param = new ImageWriteParam(Locale.ITALY);
        param.setSourceRegion(new Rectangle(1, 2, 30, 40));
        param.setSourceSubsampling(3, 2, 1, 1);
        param.setSourceBands(new int[] { 2, 1, 0 });
        var copy = WebPWriteParam.from(param, NO_WARNING);
        assertThat(copy.getLocale()).isEqualTo(Locale.ITALY);
        assertThat(copy.getSourceRegion()).isEqualTo(new Rectangle(1, 2, 30, 40));
        assertThat(copy.getSourceXSubsampling()).isEqualTo(3);
        assertThat(copy.getSourceYSubsampling()).isEqualTo(2);
        assertThat(copy.getSubsamplingXOffset()).isEqualTo(1);
        assertThat(copy.getSubsamplingYOffset()).isEqualTo(1);
        assertThat(copy.getSourceBands()).containsExactly(2, 1, 0);
        assertThat(copy.getCompressionMode()).isEqualTo(MODE_COPY_FROM_METADATA);
    }

    @Test
    void fromCopiesTheCompressionSettings() {
        var param = compressingParam(LOSSLESS, "Other");
        param.setCompressionMode(MODE_EXPLICIT);
        param.setCompressionType(LOSSLESS);
        param.setCompressionQuality(0.4f);
        assertThat(WebPWriteParam.from(param, NO_WARNING).effectiveConfig())
                .isEqualTo(WebPConfig.defaults().toBuilder().lossless(true).quality(40).build());
    }

    @Test
    void fromCopiesTheQualityOfAParamWithoutTypes() {
        var param = compressingParam((String[]) null);
        param.setCompressionMode(MODE_EXPLICIT);
        param.setCompressionQuality(0.6f);
        assertThat(WebPWriteParam.from(param, NO_WARNING).effectiveConfig()).isEqualTo(WebPConfig.defaults().toBuilder().quality(60).build());
    }

    @Test
    void fromKeepsTheModeOfAParamLeftToItsDefaults() {
        var param = compressingParam(LOSSLESS);
        param.setCompressionMode(MODE_DEFAULT);
        var copy = WebPWriteParam.from(param, NO_WARNING);
        assertThat(copy.getCompressionMode()).isEqualTo(MODE_DEFAULT);
        assertThat(copy.effectiveConfig()).isEqualTo(WebPConfig.defaults());
    }

    @Test
    void fromKeepsTheDefaultsWhenNoTypeIsSet() {
        var param = compressingParam(LOSSLESS);
        param.setCompressionMode(MODE_EXPLICIT);
        var copy = WebPWriteParam.from(param, NO_WARNING);
        assertThat(copy.getCompressionMode()).isEqualTo(MODE_EXPLICIT);
        assertThat(copy.effectiveConfig()).isEqualTo(WebPConfig.defaults());
    }

    @Test
    void fromEncodesOtherCompressionTypesAsLossyWithTheirQuality() {
        var param = compressingParam("JPEG");
        param.setCompressionMode(MODE_EXPLICIT);
        param.setCompressionType("JPEG");
        param.setCompressionQuality(0.9f);
        List<String> warnings = new ArrayList<>();
        var copy = WebPWriteParam.from(param, warnings::add);
        assertThat(copy.getCompressionType()).isEqualTo(LOSSY);
        assertThat(copy.effectiveConfig()).isEqualTo(WebPConfig.defaults().toBuilder().quality(90).build());
        assertThat(warnings).containsExactly("Compression type 'JPEG' ignored, WebP has 'Lossy' and 'Lossless': encoding 'Lossy' with the compression quality");
    }

    /**
     * @return the param of another writer that supports compression
     */
    private static ImageWriteParam compressingParam(String... types) {
        return new ImageWriteParam(null) {
            {
                canWriteCompressed = true;
                compressionTypes = types;
            }
        };
    }
}
