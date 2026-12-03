// Record what upstream's softmenus.c draws on the three softkey rows, as it
// draws it, so the keypad can show the softkeys upstream shows.
//
// softkey_capture_redirect.h, force-included into softmenus.c alone, renames
// that file's draw calls to the r47_capture_* functions below, which record a
// draw and then make it. It also renames the file's definition of
// showSoftmenuCurrentPart, so every other file calls the one here, which
// resets the capture and runs upstream's draw: one softkey draw.
//
// Only softmenus.c's own calls during a softkey draw are recorded. The shift
// underlines, the equation, and whatever another file draws on the rows stay
// out, and so do softmenus.c's draws outside a softkey draw: the ASN browser's
// key grid, and the menu dump behind DUMPMNU, which calls upstream's draw
// directly. What gets recorded is what run_softkey_parity_contract.sh also
// observes on its own, through link-time wraps, and it fails when the two
// disagree, or when anything writes the softkey rows during a softkey draw
// outside the calls renamed here:
// - a string in the standard font on a row's text line, given to the key
//   under its middle; a conversion pair's four strings go two to each key in
//   draw order, since the right key's arrow can sit left of the divider;
// - the radio, check, and macro marks;
// - single pixels: strikes, the diagonal hatch of diagonalsOnTop (over the
//   stopwatch's g-row key hints), and the dotted top line of the first row
//   of a menu with more;
// - fills: a conversion pair's divider, one line or two, and ASSIGN's
//   rivets;
// - plotline1: the tick on a key whose double press is blocked, and on each
//   key of the stopwatch's top row.
//
// A key stays shown until fills outside a softkey draw, a browser's screen
// clear for one, cover its full height over all its columns: the LCD then no
// longer shows what was captured there. Any fill on the rows during a draw,
// the clear upstream makes before it draws a menu above all, sets filledRows,
// so keypad_scene.c can tell a draw that left the menu off from one whose
// strings the capture missed.
//
// It runs on the calculator thread, inside the core's draw, and allocates
// nothing.
#include "c47.h"

#include "softkey_capture.h"

#include <stdlib.h>
#include <string.h>

// The app and the keypad host build compile softmenus.c with the redirect and
// define R47_SOFTKEY_CAPTURE_REQUIRED, so a build that lost the redirect fails
// to link, two showSoftmenuCurrentPart defined. Every other host build links
// upstream's own showSoftmenuCurrentPart over this weak one, and the capture
// stays empty.
#if defined(R47_SOFTKEY_CAPTURE_REQUIRED)
#define R47_CAPTURE_WINDOW
#else
#define R47_CAPTURE_WINDOW __attribute__((weak))
#endif

void r47_upstream_showSoftmenuCurrentPart(void) R47_CAPTURE_WINDOW;

enum {
  ROWS = R47_SOFTKEY_CAPTURE_ROWS,
  SLOTS = R47_SOFTKEY_CAPTURE_SLOTS,
  ROW_HEIGHT = SOFTMENU_HEIGHT,
  DIVIDER_MIN_HEIGHT = 10,
  // showPanelledView fills each ASSIGN rivet 3 columns wide and 2 rows high.
  RIVET_WIDTH = 3,
  RIVET_HEIGHT = 2,
  // showKey draws a key's mark from x2 - 11 and y2 - 16, x2 the key's right
  // edge and y2 its bottom: 7 rows below the row's top edge, and 5 columns
  // right of its first still inside the key.
  MARK_ROW_OFFSET = 7,
  MARK_KEY_OFFSET = 5,
  // strokeStrike draws 46 pixels; the hatch draws one pixel at a time.
  STRIKE_MIN_RUN = 30,
};

static r47_softkey_capture_t capture = {.dottedRow = -1};
static int drawDepth;

// Pixels softmenus.c set in a row of single pixels, each one column right of
// the last and at most a row from it, in one ink: strokeStrike draws a strike
// that way, and the hatch steps six columns at a time.
static struct {
  int length, row, slot, lastX, lastY, minY, maxY;
  uint8_t ink;
} line;

// The columns of each key that fills outside a softkey draw cleared over the
// key's full height, a bit per column from the key's first.
static uint64_t clearedColumns[ROWS][SLOTS][2];

// How many strings each row held when its last conversion pair was closed.
static int pairClosedAt[ROWS];

// A row's top edge, where the dotted line goes. Its keys' area is the 22 rows
// below it.
static int rowTop(int row) { return SCREEN_HEIGHT - ROW_HEIGHT * (row + 1); }

// The row whose text line y is: upstream draws a key's string at the row's
// top + 1, or + 2 for a raised one.
static int rowOfTextLine(uint32_t y) {
  for (int row = 0; row < ROWS; row++) {
    if ((int)y == rowTop(row) + 1 || (int)y == rowTop(row) + 2) {
      return row;
    }
  }
  return -1;
}

// The row whose keys' area holds y.
static int rowOfY(int y) {
  for (int row = 0; row < ROWS; row++) {
    if (y > rowTop(row) && y < rowTop(row) + ROW_HEIGHT) {
      return row;
    }
  }
  return -1;
}

static int slotOfX(int x) {
  for (int slot = 0; slot < SLOTS; slot++) {
    if (x > KEY_X[slot] && x <= KEY_X[slot + 1]) {
      return slot;
    }
  }
  return -1;
}

static int firstColumn(int slot) { return KEY_X[slot] + 1; }

// The column after the key's last, on the screen.
static int endColumn(int slot) {
  return KEY_X[slot + 1] + 1 < SCREEN_WIDTH ? KEY_X[slot + 1] + 1
                                            : SCREEN_WIDTH;
}

static bool drawing(void) { return drawDepth > 0; }

// A word with its n lowest bits set.
static uint64_t lowBits(int n) {
  if (n <= 0) {
    return 0;
  }
  return n >= 64 ? ~UINT64_C(0) : (UINT64_C(1) << n) - 1;
}

// Bits from to up to `to` set, in a mask of two words.
static void setBits(uint64_t bits[2], int from, int to) {
  for (int word = 0; word < 2; word++) {
    bits[word] |= lowBits(to - word * 64) & ~lowBits(from - word * 64);
  }
}

static void recordString(const char *string, uint32_t x, uint32_t end,
                         uint32_t y, videoMode_t video, bool compressed) {
  int row = rowOfTextLine(y);
  int slot = slotOfX(((int)x + (int)end) / 2);
  if (!drawing() || row < 0 || slot < 0) {
    return;
  }
  r47_softkey_row_t *r = &capture.rows[row];
  if (r->runCount >= R47_SOFTKEY_CAPTURE_ROW_RUNS) {
    capture.overflows++;
    return;
  }
  r47_softkey_run_t *run = &r->runs[r->runCount++];
  size_t length = strlen(string);
  if (length >= sizeof(run->text)) {
    capture.overflows++;
    length = sizeof(run->text) - 1;
  }
  memcpy(run->text, string, length);
  run->text[length] = 0;
  run->x = (int16_t)x;
  run->end = (int16_t)end;
  run->slot = (uint8_t)slot;
  run->video = (uint8_t)video;
  run->compressed = compressed;
}

// A divider closes a conversion pair after its four strings: the last two on
// the row are the right key's, the two before them the left key's. showKey2
// floats the divider between the two names, so it can sit far from the edge
// of the keys; showSoftkey2 draws a pair over an even key and the odd key
// right of it, so the even key at or left of the divider is the pair's left
// one. A second line with no string since the first makes the divider double.
static void recordDivider(int row, int x) {
  int slot = slotOfX(x);
  if (slot < 0) {
    return;
  }
  r47_softkey_row_t *r = &capture.rows[row];
  int leftSlot = slot & ~1;
  r47_softkey_key_t *left = &r->keys[leftSlot];
  r47_softkey_key_t *right = &r->keys[leftSlot + 1];
  if (left->pair == R47_SOFTKEY_CAPTURE_PAIR_LEFT &&
      pairClosedAt[row] == r->runCount) {
    left->doubleDivider = true;
    right->doubleDivider = true;
    return;
  }
  for (int i = r->runCount - 1, found = 0; i >= 0 && found < 4; i--, found++) {
    r->runs[i].slot = (uint8_t)(found < 2 ? leftSlot + 1 : leftSlot);
  }
  left->pair = R47_SOFTKEY_CAPTURE_PAIR_LEFT;
  right->pair = R47_SOFTKEY_CAPTURE_PAIR_RIGHT;
  pairClosedAt[row] = r->runCount;
}

static void recordFill(uint32_t x, uint32_t y, uint32_t dx, uint32_t dy) {
  int row = rowOfY((int)y);
  if (!drawing() || row < 0) {
    return;
  }
  if (dx == 1 && dy >= DIVIDER_MIN_HEIGHT) {
    recordDivider(row, (int)x);
  } else if (dx == RIVET_WIDTH && dy == RIVET_HEIGHT) {
    int slot = slotOfX((int)x);
    if (slot >= 0) {
      capture.rows[row].keys[slot].rivets++;
    }
  }
}

static void endLine(void) {
  if (line.length == 0) {
    return;
  }
  r47_softkey_key_t *key = &capture.rows[line.row].keys[line.slot];
  if (line.length < STRIKE_MIN_RUN) {
    key->hatch |= line.ink;
  } else if (line.minY == line.maxY) {
    key->strikeThrough |= line.ink;
  } else {
    key->strikeOut |= line.ink;
  }
  line.length = 0;
}

static void recordPixel(uint32_t x, uint32_t y, uint8_t ink) {
  if (!drawing()) {
    return;
  }
  // Most single pixels of a draw are the dotted line, on a row's top edge,
  // outside every key's area.
  int row = rowOfY((int)y);
  if (row < 0) {
    endLine();
    for (int edge = 0; edge < ROWS && x == 0; edge++) {
      if ((int)y == rowTop(edge)) {
        capture.dottedRow = (int8_t)edge;
      }
    }
    return;
  }
  int slot = slotOfX((int)x);
  if (line.length > 0 && row == line.row && slot == line.slot &&
      (int)x == line.lastX + 1 && abs((int)y - line.lastY) <= 1 &&
      ink == line.ink) {
    line.length++;
    line.minY = (int)y < line.minY ? (int)y : line.minY;
    line.maxY = (int)y > line.maxY ? (int)y : line.maxY;
  } else {
    endLine();
    if (slot < 0) {
      return;
    }
    line.length = 1;
    line.row = row;
    line.slot = slot;
    line.minY = line.maxY = (int)y;
    line.ink = ink;
  }
  line.lastX = (int)x;
  line.lastY = (int)y;
}

static void recordMark(uint32_t xx, uint32_t yy, int8_t mark) {
  int slot = slotOfX((int)xx + MARK_KEY_OFFSET);
  if (!drawing() || slot < 0) {
    return;
  }
  for (int row = 0; row < ROWS; row++) {
    if ((int)yy == rowTop(row) + MARK_ROW_OFFSET) {
      capture.rows[row].keys[slot].mark = mark;
    }
  }
}

static void startCapture(void) {
  uint32_t generation = capture.generation;
  uint32_t overflows = capture.overflows;
  memset(&capture, 0, sizeof(capture));
  memset(&line, 0, sizeof(line));
  memset(clearedColumns, 0, sizeof(clearedColumns));
  memset(pairClosedAt, 0, sizeof(pairClosedAt));
  capture.generation = generation + 1;
  capture.overflows = overflows;
  capture.dottedRow = -1;
  for (int row = 0; row < ROWS; row++) {
    for (int slot = 0; slot < SLOTS; slot++) {
      capture.rows[row].keys[slot].shown = true;
      capture.rows[row].keys[slot].mark = R47_SOFTKEY_CAPTURE_NO_MARK;
    }
  }
}

R47_CAPTURE_WINDOW void showSoftmenuCurrentPart(void) {
#if !defined(R47_SOFTKEY_CAPTURE_REQUIRED)
  // Only a host build that links no softmenus.c at all gets here without it.
  if (r47_upstream_showSoftmenuCurrentPart == NULL) {
    return;
  }
#endif
  // A draw that starts another (none does today) adds to the first.
  if (drawDepth++ == 0) {
    startCapture();
  }
  r47_upstream_showSoftmenuCurrentPart();
  if (--drawDepth == 0) {
    endLine();
  }
}

const r47_softkey_capture_t *r47_softkey_capture(void) { return &capture; }

bool r47_softkey_capture_linked(void) {
#if defined(R47_SOFTKEY_CAPTURE_REQUIRED)
  return true;
#else
  return r47_upstream_showSoftmenuCurrentPart != NULL;
#endif
}

void r47_softkey_capture_note_fill(uint32_t x, uint32_t y, uint32_t dx,
                                   uint32_t dy) {
  if (drawing()) {
    // A fill of the draw's own clears nothing, but it marks a draw that put
    // a menu on the rows.
    if (dx > 0 && (int)(y + dy) > rowTop(ROWS - 1) && (int)y < SCREEN_HEIGHT) {
      capture.filledRows = true;
    }
    return;
  }
  for (int row = 0; row < ROWS; row++) {
    if ((int)y > rowTop(row) + 1 || (int)(y + dy) < rowTop(row) + ROW_HEIGHT) {
      continue;
    }
    for (int slot = 0; slot < SLOTS; slot++) {
      int first = firstColumn(slot), width = endColumn(slot) - first;
      int from = (int)x > first ? (int)x - first : 0;
      int to = (int)(x + dx) - first < width ? (int)(x + dx) - first : width;
      if (from >= to) {
        continue;
      }
      uint64_t *cleared = clearedColumns[row][slot];
      setBits(cleared, from, to);
      // Counted, not compared with a mask setBits built, so a fault in
      // setBits cannot agree with itself.
      if (__builtin_popcountll(cleared[0]) + __builtin_popcountll(cleared[1]) ==
          width) {
        capture.rows[row].keys[slot].shown = false;
      }
    }
  }
}

// ---- the renamed calls of softmenus.c ---------------------------------------
//
// Each records, then makes the call softmenus.c made. The asserts hold each to
// the signature of the function it stands for, which softmenus.c declares
// under this name.

uint32_t r47_capture_showString(const char *string, const font_t *font,
                                uint32_t x, uint32_t y, videoMode_t videoMode,
                                bool_t showLeadingCols, bool_t showEndingCols);
_Static_assert(
    __builtin_types_compatible_p(__typeof__(&showString),
                                 __typeof__(&r47_capture_showString)),
    "showString changed its signature");
uint32_t r47_capture_showString(const char *string, const font_t *font,
                                uint32_t x, uint32_t y, videoMode_t videoMode,
                                bool_t showLeadingCols, bool_t showEndingCols) {
  uint32_t end = showString(string, font, x, y, videoMode, showLeadingCols,
                            showEndingCols);
  if (font == &standardFont) {
    recordString(string, x, end, y, videoMode, false);
  }
  return end;
}

uint32_t
r47_capture_showStringEnhanced(const char *string, const font_t *font,
                               uint32_t x, uint32_t y, videoMode_t videoMode,
                               bool_t showLeadingCols, bool_t showEndingCols,
                               uint8_t compress1, uint8_t raise1,
                               uint8_t noShow1, uint8_t boldString1, bool_t lf);
_Static_assert(
    __builtin_types_compatible_p(__typeof__(&showStringEnhanced),
                                 __typeof__(&r47_capture_showStringEnhanced)),
    "showStringEnhanced changed its signature");
uint32_t r47_capture_showStringEnhanced(
    const char *string, const font_t *font, uint32_t x, uint32_t y,
    videoMode_t videoMode, bool_t showLeadingCols, bool_t showEndingCols,
    uint8_t compress1, uint8_t raise1, uint8_t noShow1, uint8_t boldString1,
    bool_t lf) {
  uint32_t end = showStringEnhanced(string, font, x, y, videoMode,
                                    showLeadingCols, showEndingCols, compress1,
                                    raise1, noShow1, boldString1, lf);
  // A NO_Show call only measures the string.
  if (font == &standardFont && noShow1 == DO_Show) {
    recordString(string, x, end, y, videoMode, compress1 != 0);
  }
  return end;
}

#define R47_CAPTURE_MARK(name, state)                                          \
  void r47_capture_##name(uint32_t xx, uint32_t yy);                           \
  _Static_assert(__builtin_types_compatible_p(                                 \
                     __typeof__(&(name)), __typeof__(&r47_capture_##name)),    \
                 #name " changed its signature");                              \
  void r47_capture_##name(uint32_t xx, uint32_t yy) {                          \
    recordMark(xx, yy, state);                                                 \
    name(xx, yy);                                                              \
  }
R47_CAPTURE_MARK(RB_UNCHECKED, RB_FALSE)
R47_CAPTURE_MARK(RB_CHECKED, RB_TRUE)
R47_CAPTURE_MARK(CB_UNCHECKED, CB_FALSE)
R47_CAPTURE_MARK(CB_CHECKED, CB_TRUE)
R47_CAPTURE_MARK(MB_MACRO, MB_FALSE)
R47_CAPTURE_MARK(MB_MACRO_CHECKED, MB_TRUE)
#undef R47_CAPTURE_MARK

void r47_capture_plotline1(int16_t xo, int16_t yo, int16_t xn, int16_t yn);
_Static_assert(__builtin_types_compatible_p(__typeof__(&plotline1),
                                            __typeof__(&r47_capture_plotline1)),
               "plotline1 changed its signature");
void r47_capture_plotline1(int16_t xo, int16_t yo, int16_t xn, int16_t yn) {
  int row = rowOfY(yo);
  int slot = slotOfX(xo);
  if (drawing() && row >= 0 && slot >= 0) {
    capture.rows[row].keys[slot].tick = true;
  }
  plotline1(xo, yo, xn, yn);
}

void r47_capture_bitblt24(uint32_t x, uint32_t dx, uint32_t y, uint32_t val,
                          int blt_op, int fill);
_Static_assert(__builtin_types_compatible_p(__typeof__(&bitblt24),
                                            __typeof__(&r47_capture_bitblt24)),
               "bitblt24 changed its signature");
void r47_capture_bitblt24(uint32_t x, uint32_t dx, uint32_t y, uint32_t val,
                          int blt_op, int fill) {
  // setBlackPixel and setWhitePixel, inline in hal/lcd.h, set one pixel with
  // no fill; drawKeyFrame's blits set a fill. On this HAL BLT_OR darkens a
  // pixel and BLT_ANDN lightens it.
  if (dx == 1 && val == 1 && fill == BLT_NONE &&
      (blt_op == BLT_OR || blt_op == BLT_ANDN)) {
    recordPixel(x, y,
                blt_op == BLT_OR ? R47_SOFTKEY_CAPTURE_INK_BLACK
                                 : R47_SOFTKEY_CAPTURE_INK_WHITE);
  }
  bitblt24(x, dx, y, val, blt_op, fill);
}

void r47_capture_lcd_fill_rect(uint32_t x, uint32_t y, uint32_t dx, uint32_t dy,
                               int val);
_Static_assert(
    __builtin_types_compatible_p(__typeof__(&lcd_fill_rect),
                                 __typeof__(&r47_capture_lcd_fill_rect)),
    "lcd_fill_rect changed its signature");
void r47_capture_lcd_fill_rect(uint32_t x, uint32_t y, uint32_t dx, uint32_t dy,
                               int val) {
  recordFill(x, y, dx, dy);
  lcd_fill_rect(x, y, dx, dy, val);
}
