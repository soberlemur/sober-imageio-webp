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
 * The lossy loop filter type, {@code WebPConfig.filter_type} (only used if filter_strength &gt; 0 or autofilter &gt; 0).
 */
public enum FilterType {
    /** simple filter, {@code filter_type = 0} */
    SIMPLE,
    /** strong filter, {@code filter_type = 1}: U/V is filtered too */
    STRONG
}
