/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2010, 2014 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/yuv.h, src/enc/picture_csp_enc.c. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.picture;

import com.soberlemur.webp.internal.sharpyuv.SharpYuv;
import com.soberlemur.webp.internal.sharpyuv.SharpYuvConversionMatrix;

import static com.soberlemur.webp.internal.picture.YuvDsp.YUV_FIX;
import static com.soberlemur.webp.internal.sharpyuv.ArgbBytes.byteAt;
import static java.util.Objects.requireNonNull;

/**
 * ARGB to YUV(A) 4:2:0 conversion of the lossy encoder, for the {@code WEBP_YUV420} colorspace {@code WebPEncode} asks
 * for. The ARGB pixels are read through the {@code uint8_t} view C takes of them
 * ({@link com.soberlemur.webp.internal.sharpyuv.ArgbBytes}); the source picture is never modified. The result has an alpha
 * plane ({@code WEBP_YUV420A}) only if some alpha value is not 0xff.
 * <p>
 * cwebp imports plain lossy inputs straight to YUV(A) ({@code use_argb = 0}); that route calls
 * {@code ImportYUVAFromRGBA} on the RGB(A) bytes with no dithering, which gives the same planes as the ARGB route with a
 * dithering of 0.
 */
public final class YuvConversion {

    private static final int K_MIN_DIMENSION_ITERATIVE_CONVERSION = 4;

    private YuvConversion() {
        // static conversions only
    }

    /**
     * Converts with an optional dithering of the Y/U/V values ({@code dithering} &gt; 0, amplitude in [0, 1]).
     *
     * @return the YUV(A) picture
     * @libwebp src/enc/picture_csp_enc.c WebPPictureARGBToYUVADithered
     */
    public static YuvPicture argbToYuva(ArgbPicture picture, float dithering) {
        return pictureArgbToYuva(picture, dithering, false);
    }

    /**
     * Converts with the iterative sharp YUV conversion, for pictures of at least 4x4 pixels (smaller pictures fall back
     * to the plain conversion).
     *
     * @return the YUV(A) picture
     * @libwebp src/enc/picture_csp_enc.c WebPPictureSharpARGBToYUVA
     */
    public static YuvPicture sharpArgbToYuva(ArgbPicture picture) {
        return pictureArgbToYuva(picture, 0f, true);
    }

    /**
     * Macro to give the offset of each channel in a uint32_t containing ARGB: uint32_t 0xff000000 is 0x00,00,00,ff in
     * memory (little-endian).
     *
     * @libwebp src/dsp/yuv.h CHANNEL_OFFSET
     */
    private static int channelOffset(int i) {
        return 3 - i;
    }

    /**
     * Validates that the source buffer of 'picture' is allocated and within bounds. An {@link ArgbPicture} is checked
     * by {@code WebPValidatePicture} on construction; what is left is the check that its byte offsets fit in an
     * {@code int} (the {@code uint8_t} view of at most {@code Integer.MAX_VALUE / 4} pixels), which holds for every
     * picture within WebP's dimension limits.
     *
     * @libwebp src/enc/picture_csp_enc.c ValidateAllocatedPicture
     */
    private static void validateAllocatedPicture(ArgbPicture picture) {
        requireNonNull(picture, "picture");
        if (4L * ((long) picture.argbStride() * (picture.height() - 1) + picture.width()) > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Picture too large: " + picture.width() + "x" + picture.height() + ", stride " + picture.argbStride());
        }
    }

    /**
     * The {@code (colorspace & WEBP_CSP_UV_MASK) != WEBP_YUV420} check can't fail, the colorspace is always
     * {@code WEBP_YUV420}.
     *
     * @libwebp src/enc/picture_csp_enc.c PictureARGBToYUVA
     */
    private static YuvPicture pictureArgbToYuva(ArgbPicture picture, float dithering, boolean useIterativeConversion) {
        validateAllocatedPicture(picture);
        final int[] argb = picture.argb();
        final int a = channelOffset(0);
        final int r = channelOffset(1);
        final int g = channelOffset(2);
        final int b = channelOffset(3);

        return importYuvaFromRgba(argb, r, g, b, a, 4, 4 * picture.argbStride(), dithering, useIterativeConversion, picture);
    }

    /**
     * @libwebp src/enc/picture_csp_enc.c PreprocessARGB
     */
    private static void preprocessArgb(int[] rgb, int rPtr, int gPtr, int bPtr, int step, int rgbStride, YuvPicture picture) {
        final boolean ok = SharpYuv.convert(rgb, rPtr, gPtr, bPtr, step, rgbStride, picture.y(), picture.yStride(), picture.u(), picture.uvStride(),
                picture.v(), picture.uvStride(), picture.width(), picture.height(), SharpYuvConversionMatrix.webp());
        if (!ok) {
            throw new OutOfMemoryError("Cannot allocate the sharp YUV buffers for a " + picture.width() + "x" + picture.height() + " picture");
        }
    }

    /**
     * @libwebp src/enc/picture_csp_enc.c ConvertRowToY
     */
    private static void convertRowToY(int[] rgb, int rPtr, int gPtr, int bPtr, int step, byte[] dstY, int dstYPtr, int width, Vp8Random rg) {
        for (int i = 0, j = 0; i < width; i += 1, j += step) {
            dstY[dstYPtr + i] = (byte) YuvDsp.rgbToY(byteAt(rgb, rPtr + j), byteAt(rgb, gPtr + j), byteAt(rgb, bPtr + j), rg.randomBits(YUV_FIX));
        }
    }

    /**
     * @libwebp src/enc/picture_csp_enc.c ConvertRowsToUV
     */
    private static void convertRowsToUv(int[] rgb, byte[] dstU, int dstUPtr, byte[] dstV, int dstVPtr, int width, Vp8Random rg) {
        for (int i = 0, p = 0; i < width; i += 1, p += 4) {
            final int r = rgb[p];
            final int g = rgb[p + 1];
            final int b = rgb[p + 2];
            dstU[dstUPtr + i] = (byte) YuvDsp.rgbToU(r, g, b, rg.randomBits(YUV_FIX + 2));
            dstV[dstVPtr + i] = (byte) YuvDsp.rgbToV(r, g, b, rg.randomBits(YUV_FIX + 2));
        }
    }

    /**
     * {@code CheckNonOpaque(a_ptr, width, height, step, rgb_stride)} is {@link ArgbPicture#hasTransparency()}: here
     * {@code a_ptr}, {@code step} and {@code rgb_stride} always describe the alpha channel of {@code picture->argb}.
     *
     * @param rgb the buffer the byte offsets {@code rPtr}, {@code gPtr}, {@code bPtr}, {@code aPtr} point into
     * @libwebp src/enc/picture_csp_enc.c ImportYUVAFromRGBA
     */
    private static YuvPicture importYuvaFromRgba(int[] rgb, int rPtr, int gPtr, int bPtr, int aPtr, int step, int rgbStride, float dithering,
            boolean useIterativeConversion, ArgbPicture picture) {
        final int width = picture.width();
        final int height = picture.height();
        final boolean hasAlpha = picture.hasTransparency();
        boolean iterative = useIterativeConversion;

        // disable smart conversion if source is too small (overkill).
        if (width < K_MIN_DIMENSION_ITERATIVE_CONVERSION || height < K_MIN_DIMENSION_ITERATIVE_CONVERSION) {
            iterative = false;
        }

        final var yuv = YuvPicture.allocate(width, height, hasAlpha);
        if (iterative) {
            preprocessArgb(rgb, rPtr, gPtr, bPtr, step, rgbStride, yuv);
            if (hasAlpha) {
                AlphaProcessing.extractAlpha(rgb, aPtr, rgbStride, width, height, yuv.a(), 0, yuv.aStride());
            }
        } else {
            final int uvWidth = (width + 1) >> 1;
            // temporary storage for accumulated R/G/B values during conversion to U/V
            final int[] tmpRgb = new int[4 * uvWidth];
            if (dithering > 0.) {
                importDithered(rgb, rPtr, gPtr, bPtr, aPtr, step, rgbStride, hasAlpha, yuv, tmpRgb, new Vp8Random(dithering));
            } else {
                importPlain(rgb, rPtr, gPtr, bPtr, aPtr, step, rgbStride, hasAlpha, yuv, tmpRgb);
            }
        }
        return yuv;
    }

    /**
     * The conversion without dithering, into the planes of {@code picture}. cwebp's direct import runs this on the
     * RGB(A) bytes with {@code step} 3 or 4.
     *
     * @libwebp src/enc/picture_csp_enc.c part of ImportYUVAFromRGBA
     */
    static void importPlain(int[] rgb, int rPtr, int gPtr, int bPtr, int aPtr, int step, int rgbStride, boolean hasAlpha, YuvPicture picture,
            int[] tmpRgb) {
        final int width = picture.width();
        final int height = picture.height();
        // Downsample Y/U/V planes, two rows at a time
        YuvDsp.importYuvaFromRgba(rgb, rPtr, gPtr, bPtr, aPtr, step, rgbStride, hasAlpha, width, height, tmpRgb, picture.yStride(),
                picture.uvStride(), picture.uvStride(), picture.aStride(), picture.y(), picture.u(), picture.v(), picture.a());
        if ((height & 1) != 0) {
            final int dstY = (height - 1) * picture.yStride();
            final int dstU = (height >> 1) * picture.uvStride();
            final int dstV = (height >> 1) * picture.uvStride();
            int dstA = 0;
            rPtr += (height - 1) * rgbStride;
            bPtr += (height - 1) * rgbStride;
            gPtr += (height - 1) * rgbStride;
            if (hasAlpha) {
                dstA += (height - 1) * picture.aStride();
                aPtr += (height - 1) * rgbStride;
            }
            YuvDsp.importYuvaFromRgbaLastLine(rgb, rPtr, gPtr, bPtr, aPtr, step, hasAlpha, width, tmpRgb, picture.y(), dstY, picture.u(), dstU,
                    picture.v(), dstV, picture.a(), dstA);
        }
    }

    /**
     * Copy of WebPImportYUVAFromRGBA/WebPImportYUVAFromRGBALastLine, but with dithering.
     *
     * @libwebp src/enc/picture_csp_enc.c part of ImportYUVAFromRGBA
     */
    private static void importDithered(int[] rgb, int rPtr, int gPtr, int bPtr, int aPtr, int step, int rgbStride, boolean hasAlpha,
            YuvPicture picture, int[] tmpRgb, Vp8Random rg) {
        final int width = picture.width();
        final int height = picture.height();
        final int uvWidth = (width + 1) >> 1;
        int dstY = 0;
        int dstU = 0;
        int dstV = 0;
        int dstA = 0;
        for (int y = 0; y < (height >> 1); ++y) {
            boolean rowsHaveAlpha = hasAlpha;
            convertRowToY(rgb, rPtr, gPtr, bPtr, step, picture.y(), dstY, width, rg);
            convertRowToY(rgb, rPtr + rgbStride, gPtr + rgbStride, bPtr + rgbStride, step, picture.y(), dstY + picture.yStride(), width, rg);
            dstY += 2 * picture.yStride();
            if (hasAlpha) {
                rowsHaveAlpha &= !AlphaProcessing.extractAlpha(rgb, aPtr, rgbStride, width, 2, picture.a(), dstA, picture.aStride());
                dstA += 2 * picture.aStride();
            }
            // Collect averaged R/G/B(/A)
            if (rowsHaveAlpha) {
                RgbAccumulation.accumulateRgba(rgb, rPtr, gPtr, bPtr, aPtr, rgbStride, tmpRgb, width);
            } else {
                RgbAccumulation.accumulateRgb(rgb, rPtr, gPtr, bPtr, step, rgbStride, tmpRgb, width);
            }
            // Convert to U/V
            convertRowsToUv(tmpRgb, picture.u(), dstU, picture.v(), dstV, uvWidth, rg);
            dstU += picture.uvStride();
            dstV += picture.uvStride();
            rPtr += 2 * rgbStride;
            bPtr += 2 * rgbStride;
            gPtr += 2 * rgbStride;
            if (hasAlpha) {
                aPtr += 2 * rgbStride;
            }
        }
        if ((height & 1) != 0) {  // extra last row
            boolean rowHasAlpha = hasAlpha;
            convertRowToY(rgb, rPtr, gPtr, bPtr, step, picture.y(), dstY, width, rg);
            if (rowHasAlpha) {
                rowHasAlpha &= !AlphaProcessing.extractAlpha(rgb, aPtr, 0, width, 1, picture.a(), dstA, 0);
            }
            // Collect averaged R/G/B(/A)
            if (rowHasAlpha) {
                RgbAccumulation.accumulateRgba(rgb, rPtr, gPtr, bPtr, aPtr, 0, tmpRgb, width);
            } else {
                // Collect averaged R/G/B
                RgbAccumulation.accumulateRgb(rgb, rPtr, gPtr, bPtr, step, 0, tmpRgb, width);
            }
            convertRowsToUv(tmpRgb, picture.u(), dstU, picture.v(), dstV, uvWidth, rg);
        }
    }
}
