/*
 * Created on 08/12/26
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

import javax.imageio.metadata.IIOInvalidTreeException;
import javax.imageio.metadata.IIOMetadataFormat;
import javax.imageio.metadata.IIOMetadataFormatImpl;
import javax.imageio.metadata.IIOMetadataNode;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebPMetadataTest {

    private static final byte[] ICC = { 1, 2, 3 };
    private static final byte[] EXIF = { 'M', 'M', 0, 42 };
    private static final byte[] XMP = { '<', 'x', '/', '>' };

    private static WebPMetadata metadata() {
        var metadata = new WebPMetadata();
        metadata.icc(ICC);
        metadata.exif(EXIF);
        metadata.xmp(XMP);
        return metadata;
    }

    private static IIOMetadataNode node(String name, Object userObject) {
        var node = new IIOMetadataNode(name);
        node.setUserObject(userObject);
        return node;
    }

    private static IIOMetadataNode root(IIOMetadataNode... children) {
        var root = new IIOMetadataNode(WebPMetadata.NATIVE_FORMAT_NAME);
        for (var child : children) {
            root.appendChild(child);
        }
        return root;
    }

    @Test
    void payloadsAreCopied() {
        var icc = ICC.clone();
        var metadata = new WebPMetadata();
        metadata.icc(icc);
        icc[0] = 9;
        metadata.icc()[1] = 9;
        assertThat(metadata.icc()).isEqualTo(ICC);
        metadata.icc(null);
        assertThat(metadata.icc()).isNull();
    }

    @Test
    void theNativeTreeHoldsThePayloads() {
        var root = (IIOMetadataNode) metadata().getAsTree(WebPMetadata.NATIVE_FORMAT_NAME);
        assertThat(root.getNodeName()).isEqualTo(WebPMetadata.NATIVE_FORMAT_NAME);
        assertThat(root.getLength()).isEqualTo(3);
        assertThat(((IIOMetadataNode) root.item(0)).getNodeName()).isEqualTo("ICCP");
        assertThat(((IIOMetadataNode) root.item(0)).getUserObject()).isEqualTo(ICC);
        assertThat(((IIOMetadataNode) root.item(1)).getUserObject()).isEqualTo(EXIF);
        assertThat(((IIOMetadataNode) root.item(2)).getNodeName()).isEqualTo("XMP");
        assertThat(((IIOMetadataNode) new WebPMetadata().getAsTree(WebPMetadata.NATIVE_FORMAT_NAME)).getLength()).isZero();
    }

    @Test
    void mergeReplacesTheGivenPayloads() throws IIOInvalidTreeException {
        var metadata = metadata();
        metadata.mergeTree(WebPMetadata.NATIVE_FORMAT_NAME, root(node("EXIF", new byte[] { 'I', 'I' })));
        assertThat(metadata.exif()).containsExactly('I', 'I');
        assertThat(metadata.icc()).isEqualTo(ICC);
        metadata.setFromTree(WebPMetadata.NATIVE_FORMAT_NAME, root(node("XMP", XMP)));
        assertThat(metadata.icc()).isNull();
        assertThat(metadata.exif()).isNull();
        assertThat(metadata.xmp()).isEqualTo(XMP);
    }

    @Test
    void theTreeOfOneMetadataMergesIntoAnother() throws IIOInvalidTreeException {
        var copy = new WebPMetadata();
        copy.mergeTree(WebPMetadata.NATIVE_FORMAT_NAME, metadata().getAsTree(WebPMetadata.NATIVE_FORMAT_NAME));
        assertThat(copy.icc()).isEqualTo(ICC);
        assertThat(copy.exif()).isEqualTo(EXIF);
        assertThat(copy.xmp()).isEqualTo(XMP);
    }

    @Test
    void invalidTreesChangeNothing() {
        var metadata = metadata();
        assertThatThrownBy(() -> metadata.mergeTree(WebPMetadata.NATIVE_FORMAT_NAME, new IIOMetadataNode("other")))
                .isInstanceOf(IIOInvalidTreeException.class);
        assertThatThrownBy(() -> metadata.mergeTree(WebPMetadata.NATIVE_FORMAT_NAME, root(node("ICCP", ICC), node("APP1", EXIF))))
                .isInstanceOf(IIOInvalidTreeException.class).hasMessageContaining("APP1");
        assertThatThrownBy(() -> metadata.mergeTree(WebPMetadata.NATIVE_FORMAT_NAME, root(node("ICCP", new byte[] { 7 }), node("XMP", "text"))))
                .isInstanceOf(IIOInvalidTreeException.class).hasMessageContaining("byte[]");
        assertThat(metadata.icc()).isEqualTo(ICC);
        assertThat(metadata.xmp()).isEqualTo(XMP);
        assertThatThrownBy(() -> metadata.setFromTree(WebPMetadata.NATIVE_FORMAT_NAME, root(node("XMP", XMP), node("APP1", EXIF))))
                .isInstanceOf(IIOInvalidTreeException.class).hasMessageContaining("APP1");
        assertThat(metadata.icc()).isEqualTo(ICC);
        assertThat(metadata.exif()).isEqualTo(EXIF);
        assertThat(metadata.xmp()).isEqualTo(XMP);
    }

    @Test
    void onlyTheNativeFormatIsSupported() {
        var metadata = metadata();
        assertThat(metadata.isStandardMetadataFormatSupported()).isFalse();
        assertThat(metadata.isReadOnly()).isFalse();
        assertThat(metadata.getMetadataFormatNames()).containsExactly(WebPMetadata.NATIVE_FORMAT_NAME);
        assertThatThrownBy(() -> metadata.getAsTree(IIOMetadataFormatImpl.standardMetadataFormatName)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> metadata.mergeTree(IIOMetadataFormatImpl.standardMetadataFormatName, new IIOMetadataNode("x")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> metadata.mergeTree(WebPMetadata.NATIVE_FORMAT_NAME, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resetRemovesThePayloads() {
        var metadata = metadata();
        metadata.reset();
        assertThat(metadata.icc()).isNull();
        assertThat(metadata.exif()).isNull();
        assertThat(metadata.xmp()).isNull();
    }

    @Test
    void theFormatDescribesTheTree() {
        var format = metadata().getMetadataFormat(WebPMetadata.NATIVE_FORMAT_NAME);
        assertThat(format).isSameAs(WebPMetadataFormat.getInstance());
        assertThat(format.getRootName()).isEqualTo(WebPMetadata.NATIVE_FORMAT_NAME);
        assertThat(format.getChildPolicy(WebPMetadata.NATIVE_FORMAT_NAME)).isEqualTo(IIOMetadataFormat.CHILD_POLICY_SOME);
        assertThat(format.getChildNames(WebPMetadata.NATIVE_FORMAT_NAME)).containsExactly("ICCP", "EXIF", "XMP");
        assertThat(format.getObjectValueType("XMP")).isEqualTo(IIOMetadataFormat.VALUE_LIST);
        assertThat(format.getObjectClass("ICCP")).isEqualTo(byte.class);
        assertThat(format.getObjectArrayMinLength("EXIF")).isEqualTo(1);
        assertThat(format.canNodeAppear("ICCP", null)).isTrue();
    }
}
