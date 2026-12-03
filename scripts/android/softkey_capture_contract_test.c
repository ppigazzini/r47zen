// Host unit test of r47zen/softkey_capture.c, driven with synthetic draw calls.
// A fake upstream draw calls the capture's r47_capture_* functions as
// softmenus.c does through softkey_capture_redirect.h, and stand-ins for the
// draw functions count what reaches them. The stand-in lcd_fill_rect reports
// each fill to the capture, as hal/lcd.c does
// (run_keypad_generation_contract.sh holds hal/lcd.c to that).
//
// It covers what upstream's softkeys never make, overflow above all, under
// AddressSanitizer and UndefinedBehaviorSanitizer; run_softkey_parity_contract.sh
// holds the capture to what upstream's real draw records. Built and run by
// run_softkey_capture_contract.sh.
#include "c47.h"

#include "softkey_capture.h"

#include <stdio.h>
#include <string.h>

// upstream's softkey edges (c47.c) and fonts: only their addresses matter.
const int KEY_X[7] = {-1, 66, 133, 200, 267, 333, 400};
const font_t standardFont = {0};
const font_t tinyFont = {0};

// The capture's renamed calls, which only softmenus.c sees declared.
uint32_t r47_capture_showString(const char *string, const font_t *font,
                                uint32_t x, uint32_t y, videoMode_t videoMode,
                                bool_t showLeadingCols, bool_t showEndingCols);
uint32_t
r47_capture_showStringEnhanced(const char *string, const font_t *font,
                               uint32_t x, uint32_t y, videoMode_t videoMode,
                               bool_t showLeadingCols, bool_t showEndingCols,
                               uint8_t compress1, uint8_t raise1,
                               uint8_t noShow1, uint8_t boldString1, bool_t lf);
void r47_capture_RB_UNCHECKED(uint32_t xx, uint32_t yy);
void r47_capture_RB_CHECKED(uint32_t xx, uint32_t yy);
void r47_capture_CB_UNCHECKED(uint32_t xx, uint32_t yy);
void r47_capture_CB_CHECKED(uint32_t xx, uint32_t yy);
void r47_capture_MB_MACRO(uint32_t xx, uint32_t yy);
void r47_capture_MB_MACRO_CHECKED(uint32_t xx, uint32_t yy);
void r47_capture_plotline1(int16_t xo, int16_t yo, int16_t xn, int16_t yn);
void r47_capture_bitblt24(uint32_t x, uint32_t dx, uint32_t y, uint32_t val,
                          int blt_op, int fill);
void r47_capture_lcd_fill_rect(uint32_t x, uint32_t y, uint32_t dx, uint32_t dy,
                               int val);

// ---- stand-ins for the draw functions ---------------------------------------

static int forwarded;
static uint32_t lastBlit[6];
static const char *lastString;

uint32_t showString(const char *str, const font_t *font, uint32_t x, uint32_t y,
                    videoMode_t videoMode, bool_t showLeadingCols,
                    bool_t showEndingCols) {
  (void)font, (void)y, (void)videoMode, (void)showLeadingCols,
      (void)showEndingCols;
  forwarded++;
  lastString = str;
  return x + 6 * (uint32_t)strlen(str);
}

uint32_t showStringEnhanced(const char *string, const font_t *font, uint32_t x,
                            uint32_t y, videoMode_t videoMode,
                            bool_t showLeadingCols, bool_t showEndingCols,
                            uint8_t compress1, uint8_t raise1, uint8_t noShow1,
                            uint8_t boldString1, bool_t lf) {
  (void)font, (void)y, (void)videoMode, (void)showLeadingCols,
      (void)showEndingCols, (void)compress1, (void)raise1, (void)noShow1,
      (void)boldString1, (void)lf;
  forwarded++;
  lastString = string;
  return x + 5 * (uint32_t)strlen(string);
}

#define STAND_IN_MARK(name)                                                    \
  void name(uint32_t xx, uint32_t yy) {                                        \
    (void)xx, (void)yy;                                                        \
    forwarded++;                                                               \
  }
STAND_IN_MARK(RB_UNCHECKED)
STAND_IN_MARK(RB_CHECKED)
STAND_IN_MARK(CB_UNCHECKED)
STAND_IN_MARK(CB_CHECKED)
STAND_IN_MARK(MB_MACRO)
STAND_IN_MARK(MB_MACRO_CHECKED)

void plotline1(int16_t xo, int16_t yo, int16_t xn, int16_t yn) {
  (void)xo, (void)yo, (void)xn, (void)yn;
  forwarded++;
}

void bitblt24(uint32_t x, uint32_t dx, uint32_t y, uint32_t val, int blt_op,
              int fill) {
  forwarded++;
  uint32_t args[6] = {x, dx, y, val, (uint32_t)blt_op, (uint32_t)fill};
  memcpy(lastBlit, args, sizeof(lastBlit));
}

void lcd_fill_rect(uint32_t x, uint32_t y, uint32_t dx, uint32_t dy, int val) {
  (void)val;
  forwarded++;
  r47_softkey_capture_note_fill(x, y, dx, dy);
}

// ---- the fake upstream draw -------------------------------------------------

static void (*scenario)(void);

void r47_upstream_showSoftmenuCurrentPart(void) {
  if (scenario != NULL) {
    scenario();
  }
}

static void draw(void (*what)(void)) {
  scenario = what;
  showSoftmenuCurrentPart();
  scenario = NULL;
}

static int failures;

#define CHECK(condition)                                                       \
  do {                                                                         \
    if (!(condition)) {                                                        \
      fprintf(stderr, "FAIL: %s:%d: %s\n", __FILE__, __LINE__, #condition);    \
      failures++;                                                              \
    }                                                                          \
  } while (0)

static const r47_softkey_capture_t *capture(void) {
  return r47_softkey_capture();
}

static const r47_softkey_key_t *key(int row, int slot) {
  return &capture()->rows[row].keys[slot];
}

// A row's top edge, as softmenus.c draws it.
static int top(int row) { return 240 - 23 * (row + 1); }

static void pixel(int x, int y, bool black) {
  r47_capture_bitblt24((uint32_t)x, 1, (uint32_t)y, 1,
                       black ? BLT_OR : BLT_ANDN, BLT_NONE);
}

static void text(const char *s, int x, int y, videoMode_t video) {
  r47_capture_showString(s, &standardFont, (uint32_t)x, (uint32_t)y, video,
                         false, false);
}

static void textEnhanced(const char *s, int x, int y, uint8_t compress,
                         uint8_t show) {
  r47_capture_showStringEnhanced(s, &standardFont, (uint32_t)x, (uint32_t)y,
                                 vmNormal, false, false, compress, 0, show, 0,
                                 false);
}

static bool allShown(bool shown) {
  for (int row = 0; row < R47_SOFTKEY_CAPTURE_ROWS; row++) {
    for (int slot = 0; slot < R47_SOFTKEY_CAPTURE_SLOTS; slot++) {
      if (key(row, slot)->shown != shown) {
        return false;
      }
    }
  }
  return true;
}

// ---- strings ----------------------------------------------------------------

static void drawStrings(void) {
  text("SIN", 10, top(0) + 1, vmNormal);
  text("COS", 80, top(1) + 2, vmReverse);
  r47_capture_showString("X", &tinyFont, 150, (uint32_t)top(0) + 1, vmNormal,
                         false, false);
  text("Y", 150, top(0) + 12, vmNormal);
  textEnhanced("m", 140, top(2) + 1, 1, NO_Show);
  textEnhanced("kg", 140, top(2) + 1, 1, DO_Show);
}

static void checkStrings(void) {
  uint32_t generation = capture()->generation;
  forwarded = 0;
  draw(drawStrings);
  CHECK(capture()->generation == generation + 1);
  CHECK(forwarded == 6);
  CHECK(allShown(true));
  CHECK(capture()->dottedRow == -1);
  const r47_softkey_row_t *row0 = &capture()->rows[0];
  CHECK(row0->runCount == 1);
  CHECK(strcmp(row0->runs[0].text, "SIN") == 0);
  CHECK(row0->runs[0].x == 10 && row0->runs[0].end == 28);
  CHECK(row0->runs[0].slot == 0 && row0->runs[0].video == vmNormal);
  CHECK(!row0->runs[0].compressed);
  const r47_softkey_row_t *row1 = &capture()->rows[1];
  CHECK(row1->runCount == 1 && strcmp(row1->runs[0].text, "COS") == 0);
  CHECK(row1->runs[0].slot == 1 && row1->runs[0].video == vmReverse);
  const r47_softkey_row_t *row2 = &capture()->rows[2];
  CHECK(row2->runCount == 1 && strcmp(row2->runs[0].text, "kg") == 0);
  CHECK(row2->runs[0].slot == 2 && row2->runs[0].compressed);
  for (int slot = 0; slot < R47_SOFTKEY_CAPTURE_SLOTS; slot++) {
    CHECK(key(0, slot)->mark == R47_SOFTKEY_CAPTURE_NO_MARK);
  }

  // Outside a softkey draw a call is made, and nothing is recorded.
  forwarded = 0;
  text("TAN", 10, top(0) + 1, vmNormal);
  CHECK(forwarded == 1 && strcmp(lastString, "TAN") == 0);
  CHECK(capture()->generation == generation + 1);
  CHECK(capture()->rows[0].runCount == 1);
}

// ---- conversion pairs -------------------------------------------------------

static void drawPairs(void) {
  // Row 0, keys 3 and 4: a long name floats the divider left of the keys'
  // edge, and the right key's arrow sits over key 3.
  textEnhanced("kg", 140, top(0) + 1, 1, DO_Show);
  textEnhanced("<", 170, top(0) + 1, 1, DO_Show);
  textEnhanced(">", 186, top(0) + 1, 1, DO_Show);
  textEnhanced("short cwt", 205, top(0) + 1, 1, DO_Show);
  r47_capture_lcd_fill_rect(182, (uint32_t)top(0) + 5, 1, 13, 0);
  // Row 1, keys 1 and 2: a double middle line, floating inside key 2.
  textEnhanced("m", 10, top(1) + 1, 1, DO_Show);
  textEnhanced("<", 40, top(1) + 1, 1, DO_Show);
  textEnhanced(">", 95, top(1) + 1, 1, DO_Show);
  textEnhanced("ft", 110, top(1) + 1, 1, DO_Show);
  r47_capture_lcd_fill_rect(89, (uint32_t)top(1) + 5, 1, 13, 0);
  r47_capture_lcd_fill_rect(91, (uint32_t)top(1) + 5, 1, 13, 0);
  // Row 2, keys 5 and 6: a divider on the keys' edge, after a plain key.
  text("SIN", 140, top(2) + 2, vmNormal);
  textEnhanced("g", 280, top(2) + 1, 1, DO_Show);
  textEnhanced("<", 310, top(2) + 1, 1, DO_Show);
  textEnhanced(">", 340, top(2) + 1, 1, DO_Show);
  textEnhanced("oz", 370, top(2) + 1, 1, DO_Show);
  r47_capture_lcd_fill_rect((uint32_t)KEY_X[5], (uint32_t)top(2) + 5, 1, 13, 0);
}

static void checkPairs(void) {
  draw(drawPairs);
  const r47_softkey_row_t *row0 = &capture()->rows[0];
  CHECK(row0->runCount == 4);
  CHECK(row0->runs[0].slot == 2 && row0->runs[1].slot == 2);
  CHECK(row0->runs[2].slot == 3 && row0->runs[3].slot == 3);
  CHECK(key(0, 2)->pair == R47_SOFTKEY_CAPTURE_PAIR_LEFT);
  CHECK(key(0, 3)->pair == R47_SOFTKEY_CAPTURE_PAIR_RIGHT);
  CHECK(!key(0, 2)->doubleDivider && !key(0, 3)->doubleDivider);
  const r47_softkey_row_t *row1 = &capture()->rows[1];
  CHECK(row1->runs[0].slot == 0 && row1->runs[1].slot == 0);
  CHECK(row1->runs[2].slot == 1 && row1->runs[3].slot == 1);
  CHECK(key(1, 0)->pair == R47_SOFTKEY_CAPTURE_PAIR_LEFT);
  CHECK(key(1, 1)->pair == R47_SOFTKEY_CAPTURE_PAIR_RIGHT);
  CHECK(key(1, 0)->doubleDivider && key(1, 1)->doubleDivider);
  const r47_softkey_row_t *row2 = &capture()->rows[2];
  CHECK(row2->runCount == 5 && row2->runs[0].slot == 2);
  CHECK(row2->runs[1].slot == 4 && row2->runs[2].slot == 4);
  CHECK(row2->runs[3].slot == 5 && row2->runs[4].slot == 5);
  CHECK(key(2, 4)->pair == R47_SOFTKEY_CAPTURE_PAIR_LEFT);
  CHECK(key(2, 5)->pair == R47_SOFTKEY_CAPTURE_PAIR_RIGHT);
  CHECK(!key(2, 4)->doubleDivider && key(2, 2)->pair == 0);
  CHECK(key(0, 0)->pair == 0 && key(0, 4)->pair == 0);
}

// ---- marks, tick, rivets ----------------------------------------------------

static void drawMarks(void) {
  // Each at its key's right end, 7 rows below row 0's top edge.
  uint32_t y = (uint32_t)top(0) + 7;
  r47_capture_RB_UNCHECKED((uint32_t)KEY_X[1] - 10, y);
  r47_capture_RB_CHECKED((uint32_t)KEY_X[2] - 10, y);
  r47_capture_CB_UNCHECKED((uint32_t)KEY_X[3] - 10, y);
  r47_capture_CB_CHECKED((uint32_t)KEY_X[4] - 10, y);
  r47_capture_MB_MACRO((uint32_t)KEY_X[5] - 10, y);
  r47_capture_MB_MACRO_CHECKED((uint32_t)KEY_X[6] - 10, y);
  // Off the mark line: not a key's mark.
  r47_capture_RB_CHECKED((uint32_t)KEY_X[1] - 10, (uint32_t)top(1) + 3);
  r47_capture_plotline1((int16_t)(KEY_X[1] + 5), (int16_t)(top(0) + 3),
                        (int16_t)(KEY_X[1] + 9), (int16_t)(top(0) + 7));
  for (int corner = 0; corner < 4; corner++) {
    r47_capture_lcd_fill_rect((uint32_t)KEY_X[3] + 2 + (corner % 2) * 60,
                              (uint32_t)top(1) + 2 + (corner / 2) * 17, 3, 2,
                              1);
  }
}

static void checkMarks(void) {
  forwarded = 0;
  draw(drawMarks);
  CHECK(forwarded == 12);
  CHECK(key(0, 0)->mark == RB_FALSE && key(0, 1)->mark == RB_TRUE);
  CHECK(key(0, 2)->mark == CB_FALSE && key(0, 3)->mark == CB_TRUE);
  CHECK(key(0, 4)->mark == MB_FALSE && key(0, 5)->mark == MB_TRUE);
  CHECK(key(1, 0)->mark == R47_SOFTKEY_CAPTURE_NO_MARK);
  CHECK(key(0, 1)->tick && !key(0, 0)->tick && !key(1, 1)->tick);
  CHECK(key(1, 3)->rivets == 4 && key(1, 2)->rivets == 0);
}

// ---- strikes, hatch, and the dotted line ------------------------------------

// strokeStrike (softmenus.c): one pixel a column, the strike-out a row higher
// at every column divisible by 3.
static void strike(int row, int slot, bool out, bool black) {
  int y = 240 - row * 23 - (out ? 1 : 9);
  for (int x = slot * 67 + 10; x < slot * 67 + 56; x++) {
    if (out && x % 3 == 0) {
      y--;
    }
    pixel(x, y - 3, black);
  }
}

// diagonalsOnTop (softmenus.c): every sixth column, shifted a column a line.
static void hatch(int row, int slot) {
  int x1 = KEY_X[slot] + 1, x2 = KEY_X[slot + 1], y1 = top(row), y2 = y1 + 23;
  for (int line = y1 + 3; line < y2 - 2; line++) {
    for (int col = x1 + 3 + line % 6; col < x2 - 2; col += 6) {
      pixel(col, line, true);
    }
  }
}

static void drawPixels(void) {
  strike(0, 1, false, true);
  strike(1, 2, true, false);
  hatch(2, 3);
  hatch(2, 4);
  strike(2, 4, false, true);
  // drawKeyFrame's last chunk of a frame can be a column wide, with a fill.
  r47_capture_bitblt24((uint32_t)KEY_X[5] + 20, 1, (uint32_t)top(0) + 4, 1,
                       BLT_OR, BLT_SET);
  // The dotted top line of row 1: four columns black, four white.
  for (int x = 0; x < SCREEN_WIDTH; x++) {
    pixel(x, top(1), x % 8 < 4);
  }
}

static void checkPixels(void) {
  draw(drawPixels);
  CHECK(key(0, 1)->strikeThrough == R47_SOFTKEY_CAPTURE_INK_BLACK);
  CHECK(key(0, 1)->strikeOut == 0 && key(0, 1)->hatch == 0);
  CHECK(key(1, 2)->strikeOut == R47_SOFTKEY_CAPTURE_INK_WHITE);
  CHECK(key(1, 2)->strikeThrough == 0 && key(1, 2)->hatch == 0);
  CHECK(key(2, 3)->hatch == R47_SOFTKEY_CAPTURE_INK_BLACK);
  CHECK(key(2, 3)->strikeThrough == 0 && key(2, 3)->strikeOut == 0);
  CHECK(key(2, 4)->hatch == R47_SOFTKEY_CAPTURE_INK_BLACK);
  CHECK(key(2, 4)->strikeThrough == R47_SOFTKEY_CAPTURE_INK_BLACK);
  CHECK(key(0, 5)->hatch == 0 && key(0, 5)->strikeThrough == 0);
  CHECK(capture()->dottedRow == 1);
  for (int slot = 0; slot < R47_SOFTKEY_CAPTURE_SLOTS; slot++) {
    CHECK(slot == 3 || slot == 4 || key(2, slot)->hatch == 0);
    CHECK(key(1, slot)->hatch == 0);
  }
  // Each call reaches bitblt24 unchanged.
  pixel(7, 9, false);
  CHECK(lastBlit[0] == 7 && lastBlit[1] == 1 && lastBlit[2] == 9);
  CHECK(lastBlit[3] == 1 && lastBlit[4] == BLT_ANDN && lastBlit[5] == BLT_NONE);
}

// ---- overflow -----------------------------------------------------------------

static void drawTooMuch(void) {
  for (int i = 0; i < R47_SOFTKEY_CAPTURE_ROW_RUNS + 1; i++) {
    text("A", 10, top(0) + 1, vmNormal);
  }
  char longText[R47_SOFTKEY_CAPTURE_TEXT_BYTES + 6];
  memset(longText, 'W', sizeof(longText) - 1);
  longText[sizeof(longText) - 1] = 0;
  text(longText, 70, top(1) + 1, vmNormal);
}

static void checkOverflow(void) {
  uint32_t overflows = capture()->overflows;
  draw(drawTooMuch);
  CHECK(capture()->rows[0].runCount == R47_SOFTKEY_CAPTURE_ROW_RUNS);
  CHECK(capture()->overflows == overflows + 2);
  const r47_softkey_run_t *run = &capture()->rows[1].runs[0];
  CHECK(strlen(run->text) == R47_SOFTKEY_CAPTURE_TEXT_BYTES - 1);
  // The count carries over to the next draw.
  draw(drawStrings);
  CHECK(capture()->overflows == overflows + 2);
}

// ---- staleness --------------------------------------------------------------

static void drawClearingAll(void) {
  lcd_fill_rect(0, 0, SCREEN_WIDTH, SCREEN_HEIGHT, 0);
  text("SIN", 10, top(0) + 1, vmNormal);
}

static bool slotsShown(int from, int to, bool shown) {
  for (int row = 0; row < R47_SOFTKEY_CAPTURE_ROWS; row++) {
    for (int slot = from; slot < to; slot++) {
      if (key(row, slot)->shown != shown) {
        return false;
      }
    }
  }
  return true;
}

static void checkStaleness(void) {
  // _selectiveClearScreen (screen.c) clears the menu in two fills, split at
  // column 158, inside key 3.
  draw(drawStrings);
  lcd_fill_rect(0, 171, 158, 69, 0);
  CHECK(slotsShown(0, 2, false) && slotsShown(2, 6, true));
  lcd_fill_rect(158, 171, 242, 69, 0);
  CHECK(allShown(false));

  // A new draw shows every key, and forgets the columns cleared before it.
  draw(drawStrings);
  CHECK(allShown(true));
  lcd_fill_rect(158, 171, 242, 69, 0);
  CHECK(slotsShown(0, 2, true) && slotsShown(3, 6, false));
  CHECK(key(0, 2)->shown);

  // A fill a column short of a key, at either edge, leaves the key shown; the
  // two fills together clear it, and neither key beside it.
  const int first = KEY_X[1] + 1, width = KEY_X[2] - KEY_X[1];
  draw(drawStrings);
  lcd_fill_rect((uint32_t)first + 1, 171, (uint32_t)width - 1, 69, 0);
  CHECK(key(0, 1)->shown);
  draw(drawStrings);
  lcd_fill_rect((uint32_t)first, 171, (uint32_t)width - 1, 69, 0);
  CHECK(key(0, 1)->shown);
  lcd_fill_rect((uint32_t)first + 1, 171, (uint32_t)width - 1, 69, 0);
  CHECK(!key(0, 1)->shown && key(0, 0)->shown && key(0, 2)->shown);

  // An underline's height clears nothing, nor does a fill a row short of a
  // row's bottom; the rows it covers whole it clears.
  draw(drawStrings);
  lcd_fill_rect(0, (uint32_t)top(1) - 2, SCREEN_WIDTH, 2, 0);
  CHECK(allShown(true));
  lcd_fill_rect(0, (uint32_t)top(1), SCREEN_WIDTH, 44, 0);
  for (int slot = 0; slot < R47_SOFTKEY_CAPTURE_SLOTS; slot++) {
    CHECK(key(0, slot)->shown && !key(1, slot)->shown && key(2, slot)->shown);
  }

  // A fill during the draw is the draw's own: it clears nothing.
  draw(drawClearingAll);
  CHECK(allShown(true));
  CHECK(capture()->rows[0].runCount == 1);

  // A screen clear, as lcd_clear_buf reports it.
  r47_softkey_capture_note_fill(0, 0, SCREEN_WIDTH, SCREEN_HEIGHT);
  CHECK(allShown(false));
}

// ---- a draw that leaves the menu off ----------------------------------------

static void drawNothing(void) {}

// _selectiveClearScreen's two fills, and no string after them.
static void drawClearOnly(void) {
  lcd_fill_rect(0, 171, 158, 69, 0);
  lcd_fill_rect(158, 171, 242, 69, 0);
}

static void drawAboveRows(void) {
  lcd_fill_rect(0, 0, SCREEN_WIDTH, (uint32_t)top(2), 0);
}

static void checkFilledRows(void) {
  draw(drawClearOnly);
  CHECK(capture()->filledRows && capture()->rows[0].runCount == 0);
  draw(drawNothing);
  CHECK(!capture()->filledRows);
  draw(drawAboveRows);
  CHECK(!capture()->filledRows);
  draw(drawClearOnly);
  draw(drawStrings);
  CHECK(!capture()->filledRows);
  // A fill outside a draw is not the draw's.
  r47_softkey_capture_note_fill(0, 171, SCREEN_WIDTH, 69);
  CHECK(!capture()->filledRows);
}

// ---- a draw inside a draw ---------------------------------------------------

static int nested;

static void drawNested(void) {
  if (nested++ == 0) {
    text("OUT", 10, top(0) + 1, vmNormal);
    showSoftmenuCurrentPart();
  } else {
    text("IN", 80, top(0) + 1, vmNormal);
  }
}

static void checkNested(void) {
  uint32_t generation = capture()->generation;
  nested = 0;
  draw(drawNested);
  CHECK(capture()->generation == generation + 1);
  CHECK(capture()->rows[0].runCount == 2);
}

int main(void) {
  CHECK(r47_softkey_capture_linked());
  checkStrings();
  checkPairs();
  checkMarks();
  checkPixels();
  checkOverflow();
  checkStaleness();
  checkFilledRows();
  checkNested();
  if (failures > 0) {
    fprintf(stderr, "FAILED: %d checks\n", failures);
    return 1;
  }
  printf("OK: the softkey capture records strings, pairs, marks, ticks, "
         "rivets, strikes, hatch, and the dotted line; overflows count; "
         "fills outside a draw clear keys, and fills during one mark it\n");
  return 0;
}
