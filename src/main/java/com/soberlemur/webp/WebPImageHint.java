/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/webp/encode.h. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp;

/**
 * Image characteristics hint for the underlying encoder (lossless only for now).
 *
 * @libwebp src/webp/encode.h WebPImageHint
 */
public enum WebPImageHint {
    /** default preset ({@code WEBP_HINT_DEFAULT}) */
    DEFAULT,
    /** digital picture, like portrait, inner shot ({@code WEBP_HINT_PICTURE}) */
    PICTURE,
    /** outdoor photograph, with natural lighting ({@code WEBP_HINT_PHOTO}) */
    PHOTO,
    /** discrete tone image (graph, map-tile etc) ({@code WEBP_HINT_GRAPH}) */
    GRAPH
}
