/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 *
 * Redistribution and use in source and binary forms, with or without modification, are permitted provided that the
 * following conditions are met: see the LICENSE file in the root of this repository (BSD-3-Clause).
 */
// WDMP: the little-endian dump format shared by the C harness and the Java tests (docs/DESIGN.md §8.3).
//
//   "WDMP" u32 version
//   repeated: u16 name_len, name (UTF-8), u8 type, u32 count, payload (count elements)

#ifndef IMAGEIO_WEBP_HARNESS_WDMP_H_
#define IMAGEIO_WEBP_HARNESS_WDMP_H_

#include <stddef.h>
#include <stdint.h>

#define WDMP_VERSION 1

typedef enum {
  WDMP_U8 = 1,
  WDMP_I16 = 2,
  WDMP_U16 = 3,
  WDMP_I32 = 4,
  WDMP_U32 = 5,
  WDMP_I64 = 6,
  WDMP_U64 = 7,
  WDMP_F64 = 8
} WdmpType;

typedef struct {
  char* name;
  WdmpType type;
  uint32_t count;
  void* data;
} WdmpRecord;

typedef struct {
  WdmpRecord* records;
  int num;
  int capacity;
} Wdmp;

void WdmpInit(Wdmp* dump);
void WdmpFree(Wdmp* dump);
// Copies 'count' elements of 'type' from 'data'. Exits the process on allocation failure.
void WdmpAdd(Wdmp* dump, const char* name, WdmpType type, uint32_t count, const void* data);
// Returns NULL when absent. Exits the process when present with a different type.
const WdmpRecord* WdmpFind(const Wdmp* dump, const char* name, WdmpType type);
// Returns 0 on failure.
int WdmpRead(const char* path, Wdmp* dump);
int WdmpWrite(const char* path, const Wdmp* dump);
size_t WdmpTypeSize(WdmpType type);

#endif  // IMAGEIO_WEBP_HARNESS_WDMP_H_
