// The core's run state and register X, as hal/io.c reads them to give a running
// program's READP and IMPORTr the file X names, for the host contract tests that
// link hal/io.c alone. Include it in one unit of a test.
//
// stringToUtf8 here copies the bytes it is given, so these tests name files in
// ASCII, which the core's copies as they are. clipboard_overflow_harness.c holds a
// name of two-byte glyphs on the live core, under AddressSanitizer.

#ifndef HAL_IO_CORE_STAND_IN_H
#define HAL_IO_CORE_STAND_IN_H

#include "c47.h"

#include <stdio.h>
#include <string.h>

uint8_t programRunStop = PGM_STOPPED;

// The data REGISTER_STRING_DATA reads past the header, and whether X holds a string.
static struct {
  strLgIntHeader_t header;
  char glyphs[1024];
} standInX;
static bool standInXIsString = false;

uint32_t getRegisterDataType(calcRegister_t regist) {
  return regist == REGISTER_X && standInXIsString ? dtString : dtReal34;
}

void *getRegisterDataPointer(calcRegister_t regist) {
  (void)regist;
  return &standInX;
}

void stringToUtf8(const char *str, uint8_t *utf8) { strcpy((char *)utf8, str); }

// Put a string of the core's glyphs in X, or, given NULL, a real number.
static void setX(const char *glyphs) {
  standInXIsString = glyphs != NULL;
  snprintf(standInX.glyphs, sizeof(standInX.glyphs), "%s",
           glyphs != NULL ? glyphs : "");
}

#endif // HAL_IO_CORE_STAND_IN_H
