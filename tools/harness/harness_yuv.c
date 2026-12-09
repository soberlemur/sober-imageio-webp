/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 *
 * Redistribution and use in source and binary forms, with or without modification, are permitted provided that the
 * following conditions are met: see the LICENSE file in the root of this repository (BSD-3-Clause).
 */
// 'yuv': the RGB(A) to YUV(A) 4:2:0 conversion of the lossy encoder on a PAM input, with the planes dumped to a WDMP.
//
//   yuv <in.pam> <out.wdmp> <argb|sharp|import> [--dithering <float>] [--cleanup]
//
//   argb    imports the PAM into an ARGB picture (use_argb = 1), then WebPPictureARGBToYUVADithered(WEBP_YUV420) with
//           the given dithering (default 0): what WebPEncode does with an ARGB picture.
//   sharp   imports into an ARGB picture, then WebPPictureSharpARGBToYUVA.
//   import  imports straight to YUVA (use_argb = 0), cwebp's route for plain lossy encodes; no dithering.
//   --cleanup runs WebPCleanupTransparentArea on the YUVA picture afterwards, as WebPEncode does unless 'exact'.
//
// The dithering is parsed with strtof, so a C99 hexadecimal float (Java's Float.toHexString) is passed exactly.
// Output records: width, height, y_stride, uv_stride, a_stride (I32) and the planes y, u, v and, when the picture has
// alpha, a (U8, stride * rows bytes each).

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "harness.h"
#include "src/webp/encode.h"
#include "wdmp.h"

typedef struct {
  int width;
  int height;
  int depth;  // 3 (RGB) or 4 (RGB_ALPHA)
  unsigned char* pixels;
} YuvPam;

// Same PAM reader as harness_encode.c: 8-bit P7 with DEPTH 3 or 4, the only inputs the tests generate.
static int ReadToken(FILE* file, char* token, size_t size) {
  int c;
  size_t n = 0;
  do {
    c = fgetc(file);
  } while (c == ' ' || c == '\n' || c == '\r' || c == '\t');
  while (c != EOF && c != ' ' && c != '\n' && c != '\r' && c != '\t' && n + 1 < size) {
    token[n++] = (char)c;
    c = fgetc(file);
  }
  token[n] = '\0';
  return n > 0;
}

static int ReadPam(const char* path, YuvPam* pam) {
  FILE* const file = fopen(path, "rb");
  char token[64];
  int maxval = 0;
  int ok = 0;
  size_t size;
  memset(pam, 0, sizeof(*pam));
  if (file == NULL) return 0;
  if (!ReadToken(file, token, sizeof(token)) || strcmp(token, "P7")) goto End;
  while (ReadToken(file, token, sizeof(token)) && strcmp(token, "ENDHDR")) {
    char value[64];
    if (!ReadToken(file, value, sizeof(value))) goto End;
    if (!strcmp(token, "WIDTH")) pam->width = atoi(value);
    if (!strcmp(token, "HEIGHT")) pam->height = atoi(value);
    if (!strcmp(token, "DEPTH")) pam->depth = atoi(value);
    if (!strcmp(token, "MAXVAL")) maxval = atoi(value);
  }
  if (pam->width <= 0 || pam->height <= 0 || maxval != 255 || (pam->depth != 3 && pam->depth != 4)) goto End;
  size = (size_t)pam->width * pam->height * pam->depth;
  pam->pixels = (unsigned char*)malloc(size);
  ok = pam->pixels != NULL && fread(pam->pixels, 1, size, file) == size;
End:
  fclose(file);
  return ok;
}

static int Convert(const char* route, float dithering, WebPPicture* const picture) {
  int ok = 1;
  if (!strcmp(route, "argb")) {
    ok = WebPPictureARGBToYUVADithered(picture, WEBP_YUV420, dithering);
  } else if (!strcmp(route, "sharp")) {
    ok = WebPPictureSharpARGBToYUVA(picture);
  }
  return ok;
}

static void AddInt(Wdmp* dump, const char* name, int value) { WdmpAdd(dump, name, WDMP_I32, 1, &value); }

static int WritePlanes(const char* path, const WebPPicture* const picture) {
  const int uv_height = (picture->height + 1) >> 1;
  Wdmp dump;
  int ok;
  WdmpInit(&dump);
  AddInt(&dump, "width", picture->width);
  AddInt(&dump, "height", picture->height);
  AddInt(&dump, "y_stride", picture->y_stride);
  AddInt(&dump, "uv_stride", picture->uv_stride);
  AddInt(&dump, "a_stride", picture->a == NULL ? 0 : picture->a_stride);
  WdmpAdd(&dump, "y", WDMP_U8, (uint32_t)picture->y_stride * picture->height, picture->y);
  WdmpAdd(&dump, "u", WDMP_U8, (uint32_t)picture->uv_stride * uv_height, picture->u);
  WdmpAdd(&dump, "v", WDMP_U8, (uint32_t)picture->uv_stride * uv_height, picture->v);
  if (picture->a != NULL) {
    WdmpAdd(&dump, "a", WDMP_U8, (uint32_t)picture->a_stride * picture->height, picture->a);
  }
  ok = WdmpWrite(path, &dump);
  WdmpFree(&dump);
  return ok;
}

int HarnessYuv(int argc, const char* argv[]) {
  YuvPam pam;
  WebPPicture picture;
  const char* route;
  float dithering = 0.f;
  int cleanup = 0;
  int ok;
  int c;
  if (argc < 3 || (strcmp(argv[2], "argb") && strcmp(argv[2], "sharp") && strcmp(argv[2], "import"))) {
    fprintf(stderr, "usage: yuv <in.pam> <out.wdmp> <argb|sharp|import> [--dithering <float>] [--cleanup]\n");
    return 1;
  }
  route = argv[2];
  for (c = 3; c < argc; ++c) {
    if (!strcmp(argv[c], "--dithering") && c + 1 < argc) {
      dithering = strtof(argv[++c], NULL);
    } else if (!strcmp(argv[c], "--cleanup")) {
      cleanup = 1;
    } else {
      fprintf(stderr, "yuv: bad option '%s'\n", argv[c]);
      return 1;
    }
  }
  if (!ReadPam(argv[0], &pam)) {
    fprintf(stderr, "yuv: cannot read %s\n", argv[0]);
    return 1;
  }
  if (!WebPPictureInit(&picture)) return 1;
  picture.width = pam.width;
  picture.height = pam.height;
  picture.use_argb = strcmp(route, "import") != 0;
  if (pam.depth == 4) {
    ok = WebPPictureImportRGBA(&picture, pam.pixels, pam.width * 4);
  } else {
    ok = WebPPictureImportRGB(&picture, pam.pixels, pam.width * 3);
  }
  free(pam.pixels);
  ok = ok && Convert(route, dithering, &picture);
  if (ok && cleanup) WebPCleanupTransparentArea(&picture);
  if (!ok) {
    fprintf(stderr, "yuv: error %d\n", picture.error_code);
  }
  ok = ok && WritePlanes(argv[1], &picture);
  WebPPictureFree(&picture);
  return ok ? 0 : 1;
}
