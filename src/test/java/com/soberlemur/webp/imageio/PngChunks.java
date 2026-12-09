/*
 * Created on 09/12/26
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

import java.util.HexFormat;

import javax.imageio.metadata.IIOMetadataNode;

/**
 * Nodes of the native PNG metadata tree, with what the JDK writer needs to write them.
 */
final class PngChunks {

    private PngChunks() {
        // static helpers only
    }

    private static IIOMetadataNode node(String name, Object userObject) {
        var node = new IIOMetadataNode(name);
        node.setUserObject(userObject);
        return node;
    }

    /**
     * @return an {@code UnknownChunks} node with one {@code eXIf} chunk
     */
    static IIOMetadataNode exif(byte[] exif) {
        var chunks = new IIOMetadataNode("UnknownChunks");
        var chunk = node("UnknownChunk", exif);
        chunk.setAttribute("type", "eXIf");
        chunks.appendChild(chunk);
        return chunks;
    }

    static IIOMetadataNode iccp(byte[] compressed) {
        return iccp("profile", compressed);
    }

    static IIOMetadataNode iccp(String profileName, byte[] compressed) {
        var iccp = node("iCCP", compressed);
        iccp.setAttribute("profileName", profileName);
        iccp.setAttribute("compressionMethod", "deflate");
        return iccp;
    }

    static IIOMetadataNode ihdr(String colorType) {
        var ihdr = new IIOMetadataNode("IHDR");
        ihdr.setAttribute("colorType", colorType);
        return ihdr;
    }

    /**
     * @return a tEXt, zTXt or iTXt chunk with one text
     */
    static IIOMetadataNode text(String chunk, String keyword, String text) {
        var container = new IIOMetadataNode(chunk);
        var entry = new IIOMetadataNode(chunk + "Entry");
        entry.setAttribute("keyword", keyword);
        entry.setAttribute(chunk.equals("tEXt") ? "value" : "text", text);
        entry.setAttribute("compressionMethod", chunk.equals("iTXt") ? "0" : "deflate");
        entry.setAttribute("compressionFlag", "FALSE");
        entry.setAttribute("languageTag", "");
        entry.setAttribute("translatedKeyword", "");
        container.appendChild(entry);
        return container;
    }

    /**
     * @return the payload as ImageMagick writes a raw profile: '\n<name>\n<length>(%8lu)\n<hex payload>\n'
     */
    static String rawProfile(String name, byte[] payload) {
        var hex = new StringBuilder(HexFormat.of().formatHex(payload));
        for (int i = 72; i < hex.length(); i += 73) {
            hex.insert(i, '\n');
        }
        return "\n%s\n%8d\n%s\n".formatted(name, payload.length, hex);
    }
}
