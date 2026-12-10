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
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;

import com.soberlemur.webp.internal.riff.Metadata;
import org.w3c.dom.Node;

/**
 * The image metadata {@link WebPImageWriter} writes: an ICC profile, an EXIF payload and an XMP payload, each optional,
 * stored in the ICCP, EXIF and XMP chunks. The payloads are written as given, without validation, as cwebp writes the
 * payloads it reads from its input file: the EXIF payload is TIFF data (starting with {@code II} or {@code MM}), the XMP
 * payload is the UTF-8 XMP packet. An empty payload is not written, as cwebp skips one.
 * <p>
 * In the native format, {@value #NATIVE_FORMAT_NAME}, the root element has the optional children {@value #ICCP},
 * {@value #EXIF} and {@value #XMP}, each an {@link IIOMetadataNode} with the payload as a {@code byte[]} user object. The
 * standard format is not supported.
 */
public final class WebPMetadata extends IIOMetadata {

    /**
     * The name of the native metadata format.
     */
    public static final String NATIVE_FORMAT_NAME = "com_soberlemur_webp_image_1.0";

    /** The name of the native element holding the ICC profile. */
    public static final String ICCP = "ICCP";
    /** The name of the native element holding the EXIF payload. */
    public static final String EXIF = "EXIF";
    /** The name of the native element holding the XMP payload. */
    public static final String XMP = "XMP";

    private byte[] icc;
    private byte[] exif;
    private byte[] xmp;

    /**
     * Creates metadata without payloads.
     */
    public WebPMetadata() {
        super(false, NATIVE_FORMAT_NAME, WebPMetadataFormat.class.getName(), null, null);
    }

    /**
     * @return a copy of the ICC profile, or null
     */
    public byte[] icc() {
        return copy(icc);
    }

    /**
     * Sets the ICC profile, null to remove it. The array is copied.
     */
    public void icc(byte[] icc) {
        this.icc = copy(icc);
    }

    /**
     * @return a copy of the EXIF payload, or null
     */
    public byte[] exif() {
        return copy(exif);
    }

    /**
     * Sets the EXIF payload, null to remove it. The array is copied.
     */
    public void exif(byte[] exif) {
        this.exif = copy(exif);
    }

    /**
     * @return a copy of the XMP payload, or null
     */
    public byte[] xmp() {
        return copy(xmp);
    }

    /**
     * Sets the XMP payload, null to remove it. The array is copied.
     */
    public void xmp(byte[] xmp) {
        this.xmp = copy(xmp);
    }

    @Override
    public boolean isReadOnly() {
        return false;
    }

    @Override
    public Node getAsTree(String formatName) {
        requireNativeFormat(formatName);
        var root = new IIOMetadataNode(NATIVE_FORMAT_NAME);
        appendPayload(root, ICCP, icc);
        appendPayload(root, EXIF, exif);
        appendPayload(root, XMP, xmp);
        return root;
    }

    private static void appendPayload(IIOMetadataNode root, String name, byte[] payload) {
        if (payload != null) {
            var node = new IIOMetadataNode(name);
            node.setUserObject(payload.clone());
            root.appendChild(node);
        }
    }

    /**
     * Sets the payloads of the children of {@code root}, keeping the others. An invalid tree changes nothing.
     */
    @Override
    public void mergeTree(String formatName, Node root) throws IIOInvalidTreeException {
        requireNativeFormat(formatName);
        if (root == null) {
            throw new IllegalArgumentException("root == null");
        }
        if (!NATIVE_FORMAT_NAME.equals(root.getNodeName())) {
            throw new IIOInvalidTreeException("Root must be " + NATIVE_FORMAT_NAME, root);
        }
        var merged = copy();
        for (var child = root.getFirstChild(); child != null; child = child.getNextSibling()) {
            var payload = payload(child);
            switch (child.getNodeName()) {
                case ICCP -> merged.icc = payload;
                case EXIF -> merged.exif = payload;
                case XMP -> merged.xmp = payload;
                default -> throw new IIOInvalidTreeException("Unknown element " + child.getNodeName(), child);
            }
        }
        setPayloads(merged);
    }

    /**
     * Replaces the payloads with those of the children of {@code root}. An invalid tree changes nothing, where the
     * default implementation would remove every payload first.
     */
    @Override
    public void setFromTree(String formatName, Node root) throws IIOInvalidTreeException {
        var replacement = new WebPMetadata();
        replacement.mergeTree(formatName, root);
        setPayloads(replacement);
    }

    private void setPayloads(WebPMetadata other) {
        icc = other.icc;
        exif = other.exif;
        xmp = other.xmp;
    }

    private static byte[] payload(Node node) throws IIOInvalidTreeException {
        if (node instanceof IIOMetadataNode metadataNode && metadataNode.getUserObject() instanceof byte[] payload) {
            return payload.clone();
        }
        throw new IIOInvalidTreeException(node.getNodeName() + " needs a byte[] user object", node);
    }

    private void requireNativeFormat(String formatName) {
        if (!NATIVE_FORMAT_NAME.equals(formatName)) {
            throw new IllegalArgumentException("Unsupported metadata format " + formatName);
        }
    }

    @Override
    public void reset() {
        icc = null;
        exif = null;
        xmp = null;
    }

    WebPMetadata copy() {
        var copy = new WebPMetadata();
        copy.icc = icc;
        copy.exif = exif;
        copy.xmp = xmp;
        return copy;
    }

    /**
     * @return the payloads, as the metadata writer takes them
     */
    Metadata payloads() {
        return new Metadata(exif, icc, xmp);
    }

    private static byte[] copy(byte[] payload) {
        return payload == null ? null : payload.clone();
    }
}
