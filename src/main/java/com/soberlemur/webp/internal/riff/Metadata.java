/*
 * Created on 08/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2012 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp imageio/metadata.h. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.riff;

/**
 * The metadata payloads of an image. A {@code MetadataPayload} is a byte array, null when the payload is absent.
 *
 * @param exif the EXIF payload, or null
 * @param iccp the ICC profile, or null
 * @param xmp  the XMP payload, or null
 * @libwebp imageio/metadata.h Metadata
 */
public record Metadata(byte[] exif, byte[] iccp, byte[] xmp) {
}
