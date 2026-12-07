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
 * Enumerate some predefined settings for {@link WebPConfig}, depending on the type of source picture. These presets are
 * used when calling {@link WebPConfig#preset(WebPPreset, float)}.
 *
 * @libwebp src/webp/encode.h WebPPreset
 */
public enum WebPPreset {
    /** default preset ({@code WEBP_PRESET_DEFAULT}) */
    DEFAULT,
    /** digital picture, like portrait, inner shot ({@code WEBP_PRESET_PICTURE}) */
    PICTURE,
    /** outdoor photograph, with natural lighting ({@code WEBP_PRESET_PHOTO}) */
    PHOTO,
    /** hand or line drawing, with high-contrast details ({@code WEBP_PRESET_DRAWING}) */
    DRAWING,
    /** small-sized colorful images ({@code WEBP_PRESET_ICON}) */
    ICON,
    /** text-like ({@code WEBP_PRESET_TEXT}) */
    TEXT
}
