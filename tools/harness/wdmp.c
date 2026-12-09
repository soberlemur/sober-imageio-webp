/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 *
 * Redistribution and use in source and binary forms, with or without modification, are permitted provided that the
 * following conditions are met: see the LICENSE file in the root of this repository (BSD-3-Clause).
 */
#include "wdmp.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static void* CheckedMalloc(size_t size) {
  void* const ptr = malloc(size == 0 ? 1 : size);
  if (ptr == NULL) {
    fprintf(stderr, "wdmp: out of memory\n");
    exit(2);
  }
  return ptr;
}

size_t WdmpTypeSize(WdmpType type) {
  switch (type) {
    case WDMP_U8:
      return 1;
    case WDMP_I16:
    case WDMP_U16:
      return 2;
    case WDMP_I32:
    case WDMP_U32:
      return 4;
    case WDMP_I64:
    case WDMP_U64:
    case WDMP_F64:
      return 8;
  }
  return 0;
}

void WdmpInit(Wdmp* dump) { memset(dump, 0, sizeof(*dump)); }

void WdmpFree(Wdmp* dump) {
  int i;
  for (i = 0; i < dump->num; ++i) {
    free(dump->records[i].name);
    free(dump->records[i].data);
  }
  free(dump->records);
  WdmpInit(dump);
}

void WdmpAdd(Wdmp* dump, const char* name, WdmpType type, uint32_t count, const void* data) {
  WdmpRecord* record;
  const size_t bytes = (size_t)count * WdmpTypeSize(type);
  if (dump->num == dump->capacity) {
    const int capacity = dump->capacity == 0 ? 16 : 2 * dump->capacity;
    WdmpRecord* const records = (WdmpRecord*)CheckedMalloc(capacity * sizeof(*records));
    if (dump->num > 0) memcpy(records, dump->records, dump->num * sizeof(*records));
    free(dump->records);
    dump->records = records;
    dump->capacity = capacity;
  }
  record = &dump->records[dump->num++];
  record->name = (char*)CheckedMalloc(strlen(name) + 1);
  strcpy(record->name, name);
  record->type = type;
  record->count = count;
  record->data = CheckedMalloc(bytes);
  if (bytes > 0) memcpy(record->data, data, bytes);
}

const WdmpRecord* WdmpFind(const Wdmp* dump, const char* name, WdmpType type) {
  int i;
  for (i = 0; i < dump->num; ++i) {
    if (!strcmp(dump->records[i].name, name)) {
      if (dump->records[i].type != type) {
        fprintf(stderr, "wdmp: record '%s' has type %d, expected %d\n", name, dump->records[i].type, type);
        exit(2);
      }
      return &dump->records[i];
    }
  }
  return NULL;
}

static int ReadExact(FILE* file, void* dst, size_t size) { return fread(dst, 1, size, file) == size; }

int WdmpRead(const char* path, Wdmp* dump) {
  FILE* const file = fopen(path, "rb");
  char magic[4];
  uint32_t version;
  int ok = 0;
  WdmpInit(dump);
  if (file == NULL) return 0;
  if (!ReadExact(file, magic, 4) || memcmp(magic, "WDMP", 4) || !ReadExact(file, &version, 4) ||
      version != WDMP_VERSION) {
    goto End;
  }
  for (;;) {
    uint16_t name_len;
    uint8_t type;
    uint32_t count;
    char* name;
    void* data;
    size_t bytes;
    if (!ReadExact(file, &name_len, 2)) {
      ok = feof(file);
      break;
    }
    name = (char*)CheckedMalloc(name_len + 1u);
    if (!ReadExact(file, name, name_len) || !ReadExact(file, &type, 1) || !ReadExact(file, &count, 4) ||
        WdmpTypeSize((WdmpType)type) == 0) {
      free(name);
      break;
    }
    name[name_len] = '\0';
    bytes = (size_t)count * WdmpTypeSize((WdmpType)type);
    data = CheckedMalloc(bytes);
    if (!ReadExact(file, data, bytes)) {
      free(name);
      free(data);
      break;
    }
    WdmpAdd(dump, name, (WdmpType)type, count, data);
    free(name);
    free(data);
  }
End:
  fclose(file);
  return ok;
}

int WdmpWrite(const char* path, const Wdmp* dump) {
  FILE* const file = fopen(path, "wb");
  const uint32_t version = WDMP_VERSION;
  int ok = 1;
  int i;
  if (file == NULL) return 0;
  ok &= fwrite("WDMP", 1, 4, file) == 4;
  ok &= fwrite(&version, 4, 1, file) == 1;
  for (i = 0; ok && i < dump->num; ++i) {
    const WdmpRecord* const record = &dump->records[i];
    const uint16_t name_len = (uint16_t)strlen(record->name);
    const uint8_t type = (uint8_t)record->type;
    const size_t bytes = (size_t)record->count * WdmpTypeSize(record->type);
    ok &= fwrite(&name_len, 2, 1, file) == 1;
    ok &= fwrite(record->name, 1, name_len, file) == name_len;
    ok &= fwrite(&type, 1, 1, file) == 1;
    ok &= fwrite(&record->count, 4, 1, file) == 1;
    ok &= fwrite(record->data, 1, bytes, file) == bytes;
  }
  ok &= fclose(file) == 0;
  return ok;
}
