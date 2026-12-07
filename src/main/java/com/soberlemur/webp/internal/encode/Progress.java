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
 * Ported from libwebp src/enc/webp_enc.c, src/webp/encode.h. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.encode;

import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;

/**
 * Progress reporting of one encode: the picture's progress hook together with the {@code percent_store} that libwebp
 * threads through the encoder as an {@code int*}.
 */
public final class Progress {

    /**
     * Progress hook, called from time to time to report progress.
     *
     * @libwebp src/webp/encode.h WebPProgressHook
     */
    @FunctionalInterface
    public interface Hook {
        /**
         * @return false to request an abort of the encoding process
         */
        boolean progress(int percent);
    }

    private final Hook hook;
    private int percent;

    /**
     * @param hook the hook to call, or null for none
     */
    public Progress(Hook hook) {
        this.hook = hook;
    }

    /**
     * @return a progress without hook, as for a picture whose progress_hook is NULL
     */
    public static Progress none() {
        return new Progress(null);
    }

    /**
     * @return the hook ({@code pic->progress_hook}), or null for none
     */
    public Hook hook() {
        return hook;
    }

    /**
     * @return the last reported percent ({@code *percent_store})
     */
    public int percent() {
        return percent;
    }

    public void percent(int percent) {
        this.percent = percent;
    }

    /**
     * Reports {@code percent} if it differs from the last reported value.
     *
     * @throws WebPEncodingException with {@link WebPEncodingError#USER_ABORT} when the hook requests an abort
     * @libwebp src/enc/webp_enc.c WebPReportProgress
     */
    public void report(int newPercent) throws WebPEncodingException {
        if (newPercent != percent) {
            percent = newPercent;
            if (hook != null && !hook.progress(newPercent)) {
                // user abort requested
                throw new WebPEncodingException(WebPEncodingError.USER_ABORT);
            }
        }
    }
}
