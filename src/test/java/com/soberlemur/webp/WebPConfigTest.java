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
package com.soberlemur.webp;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link WebPConfig}: the defaults of WebPConfigInit, the presets, the lossless presets and WebPValidateConfig.
 */
class WebPConfigTest {

    @Test
    void defaultsAreThoseOfWebPConfigInit() {
        var config = WebPConfig.defaults();
        assertThat(config.lossless()).isFalse();
        assertThat(config.quality()).isEqualTo(75f);
        assertThat(config.method()).isEqualTo(4);
        assertThat(config.imageHint()).isEqualTo(WebPImageHint.DEFAULT);
        assertThat(config.targetSize()).isZero();
        assertThat(config.targetPsnr()).isZero();
        assertThat(config.segments()).isEqualTo(4);
        assertThat(config.snsStrength()).isEqualTo(50);
        assertThat(config.filterStrength()).isEqualTo(60);
        assertThat(config.filterSharpness()).isZero();
        assertThat(config.filterType()).isEqualTo(FilterType.STRONG);
        assertThat(config.autofilter()).isFalse();
        assertThat(config.alphaCompression()).isTrue();
        assertThat(config.alphaFiltering()).isEqualTo(AlphaFiltering.FAST);
        assertThat(config.alphaQuality()).isEqualTo(100);
        assertThat(config.pass()).isEqualTo(1);
        assertThat(config.preprocessing()).isZero();
        assertThat(config.partitions()).isZero();
        assertThat(config.partitionLimit()).isZero();
        assertThat(config.emulateJpegSize()).isFalse();
        assertThat(config.lowMemory()).isFalse();
        assertThat(config.nearLossless()).isEqualTo(100);
        assertThat(config.exact()).isFalse();
        assertThat(config.useSharpYuv()).isFalse();
        assertThat(config.qmin()).isZero();
        assertThat(config.qmax()).isEqualTo(100);
        assertThat(WebPConfig.builder().build()).isEqualTo(config);
    }

    @ParameterizedTest
    @CsvSource({ "PICTURE, 80, 4, 35, 4, 0", "PHOTO, 80, 3, 30, 4, 2", "DRAWING, 25, 6, 10, 4, 0", "ICON, 0, 0, 0, 4, 0", "TEXT, 0, 0, 0, 2, 0",
            "DEFAULT, 50, 0, 60, 4, 0" })
    void presets(WebPPreset preset, int sns, int sharpness, int filter, int segments, int preprocessing) {
        var config = WebPConfig.preset(preset, 42f);
        assertThat(config.quality()).isEqualTo(42f);
        assertThat(config.snsStrength()).isEqualTo(sns);
        assertThat(config.filterSharpness()).isEqualTo(sharpness);
        assertThat(config.filterStrength()).isEqualTo(filter);
        assertThat(config.segments()).isEqualTo(segments);
        assertThat(config.preprocessing()).isEqualTo(preprocessing);
    }

    @ParameterizedTest
    @CsvSource({ "0, 0, 0", "1, 1, 20", "2, 2, 25", "3, 3, 30", "4, 3, 50", "5, 4, 50", "6, 4, 75", "7, 4, 90", "8, 5, 90", "9, 6, 100" })
    void losslessPresets(int level, int method, float quality) {
        var config = WebPConfig.defaults().withLosslessPreset(level);
        assertThat(config.lossless()).isTrue();
        assertThat(config.method()).isEqualTo(method);
        assertThat(config.quality()).isEqualTo(quality);
    }

    @Test
    void invalidLosslessPreset() {
        assertThatThrownBy(() -> WebPConfig.defaults().withLosslessPreset(10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WebPConfig.defaults().withLosslessPreset(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validationNamesTheField() {
        var builder = WebPConfig.builder();
        assertThatThrownBy(() -> builder.quality(Float.NaN).build()).hasMessageContaining("quality");
        assertThatThrownBy(() -> WebPConfig.builder().quality(100.5f).build()).hasMessageContaining("quality");
        assertThatThrownBy(() -> WebPConfig.builder().targetPsnr(Float.NaN).build()).hasMessageContaining("targetPsnr");
        assertThatThrownBy(() -> WebPConfig.builder().targetSize(-1).build()).hasMessageContaining("targetSize");
        assertThatThrownBy(() -> WebPConfig.builder().method(7).build()).hasMessageContaining("method");
        assertThatThrownBy(() -> WebPConfig.builder().segments(0).build()).hasMessageContaining("segments");
        assertThatThrownBy(() -> WebPConfig.builder().snsStrength(101).build()).hasMessageContaining("snsStrength");
        assertThatThrownBy(() -> WebPConfig.builder().filterStrength(-1).build()).hasMessageContaining("filterStrength");
        assertThatThrownBy(() -> WebPConfig.builder().filterSharpness(8).build()).hasMessageContaining("filterSharpness");
        assertThatThrownBy(() -> WebPConfig.builder().pass(11).build()).hasMessageContaining("pass");
        assertThatThrownBy(() -> WebPConfig.builder().qmin(-1).build()).hasMessageContaining("qmin");
        assertThatThrownBy(() -> WebPConfig.builder().qmax(101).build()).hasMessageContaining("qmax");
        assertThatThrownBy(() -> WebPConfig.builder().qmin(60).qmax(50).build()).hasMessage("Invalid qmin: 60 (greater than qmax 50)");
        assertThatThrownBy(() -> WebPConfig.builder().preprocessing(8).build()).hasMessageContaining("preprocessing");
        assertThatThrownBy(() -> WebPConfig.builder().partitions(4).build()).hasMessageContaining("partitions");
        assertThatThrownBy(() -> WebPConfig.builder().partitionLimit(101).build()).hasMessageContaining("partitionLimit");
        assertThatThrownBy(() -> WebPConfig.builder().alphaQuality(101).build()).hasMessageContaining("alphaQuality");
        assertThatThrownBy(() -> WebPConfig.builder().nearLossless(-1).build()).hasMessageContaining("nearLossless");
    }

    @Test
    void nullEnumsAreRejectedBySetters() {
        var builder = WebPConfig.builder();
        assertThatThrownBy(() -> builder.imageHint(null)).isInstanceOf(NullPointerException.class).hasMessage("imageHint");
        assertThatThrownBy(() -> builder.filterType(null)).isInstanceOf(NullPointerException.class).hasMessage("filterType");
        assertThatThrownBy(() -> builder.alphaFiltering(null)).isInstanceOf(NullPointerException.class).hasMessage("alphaFiltering");
    }

    @Test
    void validationChecksBothEndsOfEachRange() {
        assertThatThrownBy(() -> WebPConfig.builder().quality(-0.1f).build()).hasMessageContaining("quality");
        assertThatThrownBy(() -> WebPConfig.builder().method(-1).build()).hasMessageContaining("method");
        assertThatThrownBy(() -> WebPConfig.builder().segments(5).build()).hasMessageContaining("segments");
        assertThatThrownBy(() -> WebPConfig.builder().snsStrength(-1).build()).hasMessageContaining("snsStrength");
        assertThatThrownBy(() -> WebPConfig.builder().filterStrength(101).build()).hasMessageContaining("filterStrength");
        assertThatThrownBy(() -> WebPConfig.builder().filterSharpness(-1).build()).hasMessageContaining("filterSharpness");
        assertThatThrownBy(() -> WebPConfig.builder().pass(0).build()).hasMessageContaining("pass");
        assertThatThrownBy(() -> WebPConfig.builder().preprocessing(-1).build()).hasMessageContaining("preprocessing");
        assertThatThrownBy(() -> WebPConfig.builder().partitions(-1).build()).hasMessageContaining("partitions");
        assertThatThrownBy(() -> WebPConfig.builder().partitionLimit(-1).build()).hasMessageContaining("partitionLimit");
        assertThatThrownBy(() -> WebPConfig.builder().alphaQuality(-1).build()).hasMessageContaining("alphaQuality");
        assertThatThrownBy(() -> WebPConfig.builder().nearLossless(101).build()).hasMessageContaining("nearLossless");
    }

    @Test
    void equalityAndTextFollowTheValues() {
        var config = WebPConfig.defaults().toBuilder().quality(60).build();
        assertThat(config).isEqualTo(WebPConfig.defaults().toBuilder().quality(60).build()).hasSameHashCodeAs(WebPConfig.builder().quality(60).build())
                .isNotEqualTo(WebPConfig.defaults()).isNotEqualTo("WebPConfig");
        assertThat(config.toString()).startsWith("WebPConfig[lossless=false, quality=60.0, ").endsWith("]");
    }

    @Test
    void negativeZeroEqualsZero() {
        var negative = WebPConfig.builder().quality(-0f).targetPsnr(-0f).build();
        var positive = WebPConfig.builder().quality(0f).targetPsnr(0f).build();
        assertThat(negative).isEqualTo(positive).hasSameHashCodeAs(positive);
        assertThat(Float.floatToRawIntBits(negative.quality())).isZero();
        assertThat(Float.floatToRawIntBits(negative.targetPsnr())).isZero();
    }

    /**
     * Every field differs from the defaults, so one that toBuilder drops comes back with its default. The check of the
     * accessors fails when a field is added without a value here.
     */
    @Test
    void toBuilderKeepsEveryField() throws ReflectiveOperationException {
        var config = WebPConfig.builder().lossless(true).quality(90).method(6).imageHint(WebPImageHint.PHOTO).targetSize(1000).targetPsnr(42)
                .segments(2).snsStrength(80).filterStrength(30).filterSharpness(3).filterType(FilterType.SIMPLE).autofilter(true)
                .alphaCompression(false).alphaFiltering(AlphaFiltering.NONE).alphaQuality(50).pass(6).preprocessing(4).partitions(3)
                .partitionLimit(70).emulateJpegSize(true).lowMemory(true).nearLossless(60).exact(true).useSharpYuv(true).qmin(10).qmax(90)
                .build();
        var defaults = WebPConfig.defaults();
        for (var accessor : accessors()) {
            assertThat(accessor.invoke(config)).as(accessor.getName()).isNotEqualTo(accessor.invoke(defaults));
        }
        assertThat(config.toBuilder().build()).isEqualTo(config);
    }

    /**
     * @return the public instance methods without parameters that return a field
     */
    private static List<Method> accessors() {
        return Arrays.stream(WebPConfig.class.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers()))
                .filter(method -> method.getParameterCount() == 0 && !List.of("toBuilder", "hashCode", "toString").contains(method.getName()))
                .toList();
    }
}
