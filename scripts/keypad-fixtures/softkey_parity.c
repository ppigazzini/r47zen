// Hold the six keypad softkeys to what upstream's own softkey code draws on the
// LCD, and to what pressing each softkey does; and hold the softkey capture
// (android/app/src/main/cpp/r47zen/softkey_capture.c) to the same drawing.
//
// For every softmenu, every page of it, and all three softkey rows, in each
// calculator state of STATES, the lane records what upstream draws, reads what
// the keypad scene exports through r47_get_keypad_meta and r47_get_keypad_labels
// (the app's own reads), and presses each softkey in a child process to see
// whether the press acted.
//
// Upstream's drawing is recorded at link time; run_softkey_parity_contract.sh
// passes the --wrap list. Each wrapper records, then calls the real function:
// - text: the strings showString and showStringEnhanced draw in the standard
//   font on a softkey text line, but for the equation showEquation draws over
//   the rows in the equation editor;
// - marks: the six radio, check, and macro mark functions;
// - single pixels at bitblt24, which setBlackPixel and setWhitePixel reach on
//   this build (hal/lcd.h): strikes, the hatch, and the dotted row;
// - one-pixel-wide fills at lcd_fill_rect: a conversion pair's divider;
// - 3x2 fills at lcd_fill_rect: the corner rivets of a key in ASSIGN;
// - plotline1: the tick on a key whose double press is blocked.
// The capture runs inside a direct call of showSoftmenuCurrentPart, so it holds
// what the menu draw writes, not whether a screen refresh calls the draw.
//
// The softkey capture records the same draw through its own hook, the
// redirect softkey_capture_redirect.h makes in softmenus.c. The lane wraps the
// capture's r47_capture_* functions too, so after every draw it checks three
// things, each an enforced class: the capture holds what the lane recorded;
// every write to the softkey rows went through those functions, but for the
// draw's opening clear and the equation; and no string, mark, or tick written
// to the rows left the capture as it was. Before the states it checks, through
// the real HAL, which fills take a key out of the capture.
//
// Each difference falls into a class. An enforced class fails the run, but in
// the states EXEMPTIONS names; the others are counted and printed with
// examples, so the run measures them. runFunction is wrapped too, so a press
// knows whether it ran an item.
//
// A press reads more of the state than the softkey draw does: a state that sets
// calcMode alone can make every press fail, a plot with no data for one. Such
// states are entered through the core's own functions.
#include "keypad_fixture_bridge.h"
#include "softkey_capture.h"

#include <limits.h>
#include <signal.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/wait.h>
#include <unistd.h>

enum {
  ROWS = 3,
  SLOTS = 6,
  MAX_DRAWN = 1024,
  MAX_STATES = 48,
  EXAMPLES = 4,
  EXAMPLE_LENGTH = 240,
  TEXT_LENGTH = 512,
  // A strike draws a line of about 45 pixels; fewer are a tick or a mark.
  STRIKE_MIN_PIXELS = 30,
  MENU_CHILD_SECONDS = 60,
  // A fork does not inherit an alarm, so each press child sets its own.
  PRESS_CHILD_SECONDS = 10,
  // A run that compares fewer softkeys than this in the fresh calculator has
  // lost its menus, and checks nothing.
  MIN_FRESH_SOFTKEYS = 9000,
};

typedef enum {
  CLASS_TEXT_DIFFERS,
  CLASS_TEXT_EXTRA,
  CLASS_TEXT_MISSING,
  CLASS_VIDEO,
  CLASS_MARK_MISSING,
  CLASS_MARK_EXTRA,
  CLASS_MARK_KIND,
  CLASS_STRIKE,
  CLASS_TICK,
  CLASS_HATCH,
  CLASS_RIVETS,
  CLASS_PAIR,
  CLASS_DOTTED,
  CLASS_PRESS_LABEL_DEAD,
  CLASS_PRESS_LIVE_BLANK,
  CLASS_UPSTREAM_LABEL_DEAD,
  CLASS_UPSTREAM_LIVE_BLANK,
  CLASS_CAPTURE,
  CLASS_UNCAPTURED,
  CLASS_UNRECORDED,
  CLASS_EQUATION,
  CLASS_EMPTY_SLOT,
  CLASS_FALLBACK,
  CLASS_COUNT,
} diff_class_t;

typedef struct {
  const char *name;
  bool enforced;
  const char *meaning;
} class_info_t;

// The enforced classes hold today in every state; each other class is a known
// way the keypad departs from upstream, measured here until it is fixed.
static const class_info_t CLASSES[CLASS_COUNT] = {
    [CLASS_TEXT_DIFFERS] = {"text-differs", true,
                            "both draw a label, with different text"},
    [CLASS_TEXT_EXTRA] = {"text-extra", true,
                          "upstream draws no label, the keypad one"},
    [CLASS_TEXT_MISSING] = {"text-missing", true,
                            "upstream draws a label, the keypad none"},
    [CLASS_VIDEO] = {"video", true,
                     "same text, reverse video on one side only"},
    [CLASS_MARK_MISSING] =
        {"mark-missing", true,
         "same text, upstream draws a mark, the keypad none"},
    [CLASS_MARK_EXTRA] = {"mark-extra", true,
                          "same text, the keypad draws a mark, upstream none"},
    [CLASS_MARK_KIND] = {"mark-kind", true,
                         "both draw a mark, of different kinds"},
    [CLASS_STRIKE] = {"strike", true,
                      "same text, different strike-through, strike-out, or "
                      "strike ink, on a key upstream does not hatch"},
    [CLASS_TICK] = {"tick", true,
                    "upstream draws the tick of a blocked double press or of "
                    "the stopwatch's top row on one side only"},
    [CLASS_HATCH] = {"hatch", true,
                     "upstream draws diagonalsOnTop's hatch on one side only"},
    [CLASS_RIVETS] = {"rivets", true,
                      "upstream draws the ASSIGN corner rivets on one side "
                      "only"},
    [CLASS_PAIR] = {"pair", true,
                    "the key's half of a conversion pair, or the pair's double "
                    "divider, differs"},
    [CLASS_DOTTED] = {"dotted", true,
                      "on a page upstream draws labels on, the dotted row "
                      "differs"},
    [CLASS_PRESS_LABEL_DEAD] = {"press-label-dead", false,
                                "the keypad labels a key whose press does "
                                "nothing"},
    [CLASS_PRESS_LIVE_BLANK] = {"press-live-blank", false,
                                "the keypad leaves blank a key whose press "
                                "acts"},
    [CLASS_UPSTREAM_LABEL_DEAD] = {"upstream-label-dead", false,
                                   "upstream labels a key whose press does "
                                   "nothing"},
    [CLASS_UPSTREAM_LIVE_BLANK] = {"upstream-live-blank", false,
                                   "upstream leaves blank a key whose press "
                                   "acts"},
    [CLASS_CAPTURE] = {"capture", true,
                       "the softkey capture differs from what the lane "
                       "recorded, or overflowed"},
    [CLASS_UNCAPTURED] = {"uncaptured", true,
                          "a write to the softkey rows during a softkey draw "
                          "went around the capture's renamed calls"},
    [CLASS_UNRECORDED] = {"unrecorded", true,
                          "a string, mark, or tick drawn on the softkey rows "
                          "left the capture unchanged"},
    [CLASS_EQUATION] = {"equation", false,
                        "upstream draws the equation over the softkey rows "
                        "during the softkey draw"},
    [CLASS_EMPTY_SLOT] = {"empty-slot", true,
                          "the keypad draws an empty slot where upstream "
                          "labels the key, or a key where upstream leaves "
                          "it blank"},
    [CLASS_FALLBACK] = {"fallback", true,
                        "the keypad showed menu entries for a draw whose "
                        "strings the capture missed"},
};

// The states an enforced class does not hold in today, each for a known way the
// keypad departs from upstream there; the class still counts them.
typedef struct {
  diff_class_t c;
  const char *state;
  const char *why;
} exemption_t;

static const exemption_t EXEMPTIONS[] = {
    {CLASS_DOTTED, "tam-key",
     "upstream draws the key numbers, not the menu, and no dotted row"},
    {CLASS_DOTTED, "plot-stat",
     "upstream draws no dotted row over a statistics plot"},
};
enum { EXEMPTION_COUNT = sizeof(EXEMPTIONS) / sizeof(EXEMPTIONS[0]) };

typedef enum { STRIKE_NONE, STRIKE_THROUGH, STRIKE_OUT } strike_kind_t;

typedef struct {
  char utf8[256];
  int left, right, row, slot, video, order;
} drawn_t;

typedef struct {
  int count, minY, maxY;
  // The ink of the pixels in the strike columns, as softkey_capture.h's bits.
  int ink;
} strike_t;

// Results a child process hands back to the run.
typedef struct {
  long count[MAX_STATES][CLASS_COUNT];
  long softkeys[MAX_STATES];
  long pages[MAX_STATES];
  long menusLeft[MAX_STATES];
  bool ran[MAX_STATES];
  long faults;
  int examples[CLASS_COUNT];
  char example[CLASS_COUNT][EXAMPLES][EXAMPLE_LENGTH];
  char fault[EXAMPLES][EXAMPLE_LENGTH];
  int pressActed;
  int16_t pressItem;
  int pressStatus;
} shared_t;

static shared_t *shared;
static FILE *tsv;
static FILE *out;

// ---- recording upstream's drawing ------------------------------------------

static drawn_t drawn[MAX_DRAWN];
static int drawnCount;
static bool capturing;
static int inText;
static int inMark;
static int markOf[ROWS][SLOTS];
static strike_t strikes[ROWS][SLOTS];
static bool tickOf[ROWS][SLOTS];
static int rivetsOf[ROWS][SLOTS];
static bool pairOf[ROWS][SLOTS];
static bool pairLeftOf[ROWS][SLOTS];
// The lines of each pair's divider, and drawnCount when each row's last pair
// was closed.
static int dividersOf[ROWS][SLOTS];
static int pairClosedAt[ROWS];
// Single pixels in a key's area outside its strike columns: the hatch.
static int hatchOf[ROWS][SLOTS];
static int dottedRow;
// How deep the run is in the capture's r47_capture_* calls, which the lane
// wraps too, and the writes to the softkey rows seen inside and outside them.
static int forwarding;
static int inEquation;
static long bandWritesInside;
static long bandWritesOutside;
static long equationWrites;
static char outsideWrite[EXAMPLE_LENGTH];
static long unrecordedDraws;
static char unrecordedDraw[EXAMPLE_LENGTH];

static int rowTop(int row) { return 217 - 23 * row; }

static int rowOfText(uint32_t y) {
  for (int row = 0; row < ROWS; row++) {
    if ((int)y == rowTop(row) + 1 || (int)y == rowTop(row) + 2) {
      return row;
    }
  }
  return -1;
}

static int rowOfArea(int y) {
  for (int row = 0; row < ROWS; row++) {
    if (y > rowTop(row) && y < rowTop(row) + 23) {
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

static void recordText(const char *s, uint32_t x, uint32_t end, uint32_t y,
                       videoMode_t video) {
  int row = rowOfText(y);
  if (!capturing || inEquation || drawnCount >= MAX_DRAWN || row < 0) {
    return;
  }
  drawn_t *d = &drawn[drawnCount];
  memset(d->utf8, 0, sizeof(d->utf8));
  stringToUtf8(s, (uint8_t *)d->utf8);
  d->left = (int)x;
  d->right = (int)end;
  d->row = row;
  d->slot = slotOfX((d->left + d->right) / 2);
  d->video = video;
  d->order = drawnCount;
  drawnCount++;
}

uint32_t __real_showString(const char *str, const font_t *font, uint32_t x,
                           uint32_t y, videoMode_t videoMode,
                           bool_t showLeadingCols, bool_t showEndingCols);
uint32_t __wrap_showString(const char *str, const font_t *font, uint32_t x,
                           uint32_t y, videoMode_t videoMode,
                           bool_t showLeadingCols, bool_t showEndingCols);
uint32_t __wrap_showString(const char *str, const font_t *font, uint32_t x,
                           uint32_t y, videoMode_t videoMode,
                           bool_t showLeadingCols, bool_t showEndingCols) {
  inText++;
  uint32_t end = __real_showString(str, font, x, y, videoMode, showLeadingCols,
                                   showEndingCols);
  inText--;
  if (font == &standardFont) {
    recordText(str, x, end, y, videoMode);
  }
  return end;
}

uint32_t __real_showStringEnhanced(const char *string, const font_t *font,
                                   uint32_t x, uint32_t y,
                                   videoMode_t videoMode,
                                   bool_t showLeadingCols,
                                   bool_t showEndingCols, uint8_t compress1,
                                   uint8_t raise1, uint8_t noShow1,
                                   uint8_t boldString1, bool_t lf);
uint32_t __wrap_showStringEnhanced(const char *string, const font_t *font,
                                   uint32_t x, uint32_t y,
                                   videoMode_t videoMode,
                                   bool_t showLeadingCols,
                                   bool_t showEndingCols, uint8_t compress1,
                                   uint8_t raise1, uint8_t noShow1,
                                   uint8_t boldString1, bool_t lf);
uint32_t __wrap_showStringEnhanced(const char *string, const font_t *font,
                                   uint32_t x, uint32_t y,
                                   videoMode_t videoMode,
                                   bool_t showLeadingCols,
                                   bool_t showEndingCols, uint8_t compress1,
                                   uint8_t raise1, uint8_t noShow1,
                                   uint8_t boldString1, bool_t lf) {
  inText++;
  uint32_t end = __real_showStringEnhanced(
      string, font, x, y, videoMode, showLeadingCols, showEndingCols, compress1,
      raise1, noShow1, boldString1, lf);
  inText--;
  // A NO_Show call only measures the string.
  if (font == &standardFont && noShow1 == DO_Show) {
    recordText(string, x, end, y, videoMode);
  }
  return end;
}

static void recordPixel(uint32_t x, uint32_t y, int ink) {
  if (!capturing || inMark || inText) {
    return;
  }
  if (x == 0) {
    for (int row = 0; row < ROWS; row++) {
      if ((int)y == rowTop(row)) {
        dottedRow = row;
      }
    }
  }
  int row = rowOfArea((int)y);
  // A strike spans x*67+10 to x*67+55 of its slot; a single pixel in a key's
  // area outside that is the hatch's.
  int slot = (int)x / 67;
  if (row < 0) {
    return;
  }
  if (slot >= SLOTS || (int)x < slot * 67 + 10 || (int)x >= slot * 67 + 56) {
    int key = slotOfX((int)x);
    if (key >= 0) {
      hatchOf[row][key]++;
    }
    return;
  }
  strike_t *s = &strikes[row][slot];
  s->ink |= ink;
  if (s->count == 0 || (int)y < s->minY) {
    s->minY = (int)y;
  }
  if (s->count == 0 || (int)y > s->maxY) {
    s->maxY = (int)y;
  }
  s->count++;
}

void __real_bitblt24(uint32_t x, uint32_t dx, uint32_t y, uint32_t val,
                     int blt_op, int fill);
void __wrap_bitblt24(uint32_t x, uint32_t dx, uint32_t y, uint32_t val,
                     int blt_op, int fill);
// The softkey rows, from the first row's top edge to the screen's bottom.
static bool inBand(uint32_t y, uint32_t dy) {
  return (int)(y + dy) > rowTop(ROWS - 1) && y < SCREEN_HEIGHT;
}

// A write to the rows during a softkey draw goes through the capture's renamed
// calls, but for two of upstream's own: the draw first clears the menu rows
// (clearScreenOld, in screen.c), before anything goes through the capture, and
// in the equation editor it draws the equation over them (showEquation), which
// is no softkey's.
static void noteBandWrite(const char *what, uint32_t x, uint32_t y, uint32_t dx,
                          uint32_t dy, bool clears) {
  if (!capturing || !inBand(y, dy)) {
    return;
  }
  if (forwarding > 0) {
    bandWritesInside++;
  } else if (inEquation > 0) {
    equationWrites++;
  } else if (clears && bandWritesInside == 0) {
    return;
  } else if (bandWritesOutside++ == 0) {
    snprintf(outsideWrite, sizeof(outsideWrite), "%s at x %u y %u, %u by %u%s",
             what, x, y, dx, dy, inText ? ", in a text call" : "");
  }
}

void __wrap_bitblt24(uint32_t x, uint32_t dx, uint32_t y, uint32_t val,
                     int blt_op, int fill) {
  noteBandWrite("bitblt24", x, y, dx, 1, false);
  // setBlackPixel and setWhitePixel set one pixel with no fill;
  // drawKeyFrame's blits set a fill.
  if (dx == 1 && val == 1 && fill == BLT_NONE &&
      (blt_op == BLT_OR || blt_op == BLT_ANDN)) {
    recordPixel(x, y,
                blt_op == BLT_OR ? R47_SOFTKEY_CAPTURE_INK_BLACK
                                 : R47_SOFTKEY_CAPTURE_INK_WHITE);
  }
  __real_bitblt24(x, dx, y, val, blt_op, fill);
}

// A divider closes a conversion pair: give the last four strings drawn on its
// row, the pair's two names and two arrows, to the pair's two keys by draw
// order. showKey2 draws the left key's two first, and floats the divider
// between the names, so in a pair too long for its keys the right key's arrow
// can sit left of the edge of the keys, and position would put it on the
// wrong key. The pair's left key is the one its first string starts in;
// softkey_capture.c takes it from the divider instead, so each rule checks
// the other. A second line with no string since the first makes the divider
// double.
static void closePair(int row) {
  int pieces[4], found = 0;
  for (int i = drawnCount - 1; i >= 0 && found < 4; i--) {
    if (drawn[i].row == row) {
      pieces[found++] = i;
    }
  }
  if (found == 0) {
    return;
  }
  int left = slotOfX(drawn[pieces[found - 1]].left + 1);
  if (left < 0 || left + 1 >= SLOTS) {
    return;
  }
  if (pairOf[row][left] && pairClosedAt[row] == drawnCount) {
    dividersOf[row][left]++;
    dividersOf[row][left + 1]++;
    return;
  }
  for (int k = 0; k < found; k++) {
    drawn[pieces[k]].slot = k < 2 ? left + 1 : left;
  }
  pairOf[row][left] = true;
  pairOf[row][left + 1] = true;
  pairLeftOf[row][left] = true;
  dividersOf[row][left] = 1;
  dividersOf[row][left + 1] = 1;
  pairClosedAt[row] = drawnCount;
}

void __real_lcd_fill_rect(uint32_t x, uint32_t y, uint32_t dx, uint32_t dy,
                          int val);
void __wrap_lcd_fill_rect(uint32_t x, uint32_t y, uint32_t dx, uint32_t dy,
                          int val);
void __wrap_lcd_fill_rect(uint32_t x, uint32_t y, uint32_t dx, uint32_t dy,
                          int val) {
  noteBandWrite("lcd_fill_rect", x, y, dx, dy, val == LCD_SET_VALUE);
  if (capturing && !inText && !inMark) {
    int row = rowOfArea((int)y);
    if (row >= 0 && dx == 1 && dy >= 10) {
      closePair(row);
    } else if (row >= 0 && dx == 3 && dy == 2) {
      int slot = slotOfX((int)x);
      if (slot >= 0) {
        rivetsOf[row][slot]++;
      }
    }
  }
  __real_lcd_fill_rect(x, y, dx, dy, val);
}

static void recordMark(uint32_t xx, uint32_t yy, int state) {
  if (!capturing) {
    return;
  }
  for (int row = 0; row < ROWS; row++) {
    if ((int)yy == rowTop(row) + 7) {
      int slot = slotOfX((int)xx + 5);
      if (slot >= 0) {
        markOf[row][slot] = state;
      }
    }
  }
}

#define WRAP_MARK(name, state)                                                 \
  void __real_##name(uint32_t xx, uint32_t yy);                                \
  void __wrap_##name(uint32_t xx, uint32_t yy);                                \
  void __wrap_##name(uint32_t xx, uint32_t yy) {                               \
    recordMark(xx, yy, state);                                                 \
    inMark++;                                                                  \
    __real_##name(xx, yy);                                                     \
    inMark--;                                                                  \
  }
WRAP_MARK(RB_UNCHECKED, RB_FALSE)
WRAP_MARK(RB_CHECKED, RB_TRUE)
WRAP_MARK(CB_UNCHECKED, CB_FALSE)
WRAP_MARK(CB_CHECKED, CB_TRUE)
WRAP_MARK(MB_MACRO, MB_FALSE)
WRAP_MARK(MB_MACRO_CHECKED, MB_TRUE)

void __real_plotline1(int16_t xo, int16_t yo, int16_t xn, int16_t yn);
void __wrap_plotline1(int16_t xo, int16_t yo, int16_t xn, int16_t yn);
void __wrap_plotline1(int16_t xo, int16_t yo, int16_t xn, int16_t yn) {
  if (capturing) {
    int row = rowOfArea(yo);
    int slot = slotOfX(xo);
    if (row >= 0 && slot >= 0) {
      tickOf[row][slot] = true;
    }
  }
  inText++;
  __real_plotline1(xo, yo, xn, yn);
  inText--;
}

// ---- the capture's own calls -----------------------------------------------
//
// softmenus.c calls softkey_capture.c's r47_capture_* functions in place of
// the draw functions (softkey_capture_redirect.h). The lane wraps those too,
// so it knows which writes to the softkey rows went through the capture: any
// other write during a softkey draw went around it. A string, mark, or tick
// that writes the rows and leaves the capture as it was is one it dropped.

static r47_softkey_capture_t beforeContent;

static long contentStart(void) {
  if (forwarding++ == 0) {
    memcpy(&beforeContent, r47_softkey_capture(), sizeof(beforeContent));
  }
  return bandWritesInside;
}

static void contentEnd(long writes, const char *what, const char *text,
                       uint32_t x, uint32_t y) {
  if (--forwarding > 0 || !capturing || bandWritesInside == writes ||
      memcmp(&beforeContent, r47_softkey_capture(), sizeof(beforeContent)) !=
          0) {
    return;
  }
  if (unrecordedDraws++ == 0) {
    char utf8[TEXT_LENGTH] = {0};
    if (text != NULL) {
      stringToUtf8(text, (uint8_t *)utf8);
    }
    snprintf(unrecordedDraw, sizeof(unrecordedDraw),
             "%s \"%.120s\" at x %u y %u", what, utf8, x, y);
  }
}

uint32_t __real_r47_capture_showString(const char *string, const font_t *font,
                                       uint32_t x, uint32_t y,
                                       videoMode_t videoMode,
                                       bool_t showLeadingCols,
                                       bool_t showEndingCols);
uint32_t __wrap_r47_capture_showString(const char *string, const font_t *font,
                                       uint32_t x, uint32_t y,
                                       videoMode_t videoMode,
                                       bool_t showLeadingCols,
                                       bool_t showEndingCols);
uint32_t __wrap_r47_capture_showString(const char *string, const font_t *font,
                                       uint32_t x, uint32_t y,
                                       videoMode_t videoMode,
                                       bool_t showLeadingCols,
                                       bool_t showEndingCols) {
  long writes = contentStart();
  uint32_t end = __real_r47_capture_showString(string, font, x, y, videoMode,
                                               showLeadingCols, showEndingCols);
  contentEnd(writes, "showString", string, x, y);
  return end;
}

uint32_t __real_r47_capture_showStringEnhanced(
    const char *string, const font_t *font, uint32_t x, uint32_t y,
    videoMode_t videoMode, bool_t showLeadingCols, bool_t showEndingCols,
    uint8_t compress1, uint8_t raise1, uint8_t noShow1, uint8_t boldString1,
    bool_t lf);
uint32_t __wrap_r47_capture_showStringEnhanced(
    const char *string, const font_t *font, uint32_t x, uint32_t y,
    videoMode_t videoMode, bool_t showLeadingCols, bool_t showEndingCols,
    uint8_t compress1, uint8_t raise1, uint8_t noShow1, uint8_t boldString1,
    bool_t lf);
uint32_t __wrap_r47_capture_showStringEnhanced(
    const char *string, const font_t *font, uint32_t x, uint32_t y,
    videoMode_t videoMode, bool_t showLeadingCols, bool_t showEndingCols,
    uint8_t compress1, uint8_t raise1, uint8_t noShow1, uint8_t boldString1,
    bool_t lf) {
  long writes = contentStart();
  uint32_t end = __real_r47_capture_showStringEnhanced(
      string, font, x, y, videoMode, showLeadingCols, showEndingCols, compress1,
      raise1, noShow1, boldString1, lf);
  contentEnd(writes, "showStringEnhanced", string, x, y);
  return end;
}

#define WRAP_CAPTURE_MARK(name)                                                \
  void __real_r47_capture_##name(uint32_t xx, uint32_t yy);                    \
  void __wrap_r47_capture_##name(uint32_t xx, uint32_t yy);                    \
  void __wrap_r47_capture_##name(uint32_t xx, uint32_t yy) {                   \
    long writes = contentStart();                                              \
    __real_r47_capture_##name(xx, yy);                                         \
    contentEnd(writes, #name, NULL, xx, yy);                                   \
  }
WRAP_CAPTURE_MARK(RB_UNCHECKED)
WRAP_CAPTURE_MARK(RB_CHECKED)
WRAP_CAPTURE_MARK(CB_UNCHECKED)
WRAP_CAPTURE_MARK(CB_CHECKED)
WRAP_CAPTURE_MARK(MB_MACRO)
WRAP_CAPTURE_MARK(MB_MACRO_CHECKED)

void __real_r47_capture_plotline1(int16_t xo, int16_t yo, int16_t xn,
                                  int16_t yn);
void __wrap_r47_capture_plotline1(int16_t xo, int16_t yo, int16_t xn,
                                  int16_t yn);
void __wrap_r47_capture_plotline1(int16_t xo, int16_t yo, int16_t xn,
                                  int16_t yn) {
  long writes = contentStart();
  __real_r47_capture_plotline1(xo, yo, xn, yn);
  contentEnd(writes, "plotline1", NULL, (uint32_t)xo, (uint32_t)yo);
}

void __real_showEquation(uint16_t equationId, uint16_t startAt,
                         uint16_t cursorAt, bool_t dryRun, bool_t *cursorShown,
                         bool_t *rightEllipsis);
void __wrap_showEquation(uint16_t equationId, uint16_t startAt,
                         uint16_t cursorAt, bool_t dryRun, bool_t *cursorShown,
                         bool_t *rightEllipsis);
void __wrap_showEquation(uint16_t equationId, uint16_t startAt,
                         uint16_t cursorAt, bool_t dryRun, bool_t *cursorShown,
                         bool_t *rightEllipsis) {
  inEquation++;
  __real_showEquation(equationId, startAt, cursorAt, dryRun, cursorShown,
                      rightEllipsis);
  inEquation--;
}

// Pixels and fills: frames, backgrounds, and lines the capture keeps only
// some of by design.
void __real_r47_capture_bitblt24(uint32_t x, uint32_t dx, uint32_t y,
                                 uint32_t val, int blt_op, int fill);
void __wrap_r47_capture_bitblt24(uint32_t x, uint32_t dx, uint32_t y,
                                 uint32_t val, int blt_op, int fill);
void __wrap_r47_capture_bitblt24(uint32_t x, uint32_t dx, uint32_t y,
                                 uint32_t val, int blt_op, int fill) {
  forwarding++;
  __real_r47_capture_bitblt24(x, dx, y, val, blt_op, fill);
  forwarding--;
}

void __real_r47_capture_lcd_fill_rect(uint32_t x, uint32_t y, uint32_t dx,
                                      uint32_t dy, int val);
void __wrap_r47_capture_lcd_fill_rect(uint32_t x, uint32_t y, uint32_t dx,
                                      uint32_t dy, int val);
void __wrap_r47_capture_lcd_fill_rect(uint32_t x, uint32_t y, uint32_t dx,
                                      uint32_t dy, int val) {
  forwarding++;
  __real_r47_capture_lcd_fill_rect(x, y, dx, dy, val);
  forwarding--;
}

static void startCapture(void) {
  drawnCount = 0;
  memset(strikes, 0, sizeof(strikes));
  memset(tickOf, 0, sizeof(tickOf));
  memset(rivetsOf, 0, sizeof(rivetsOf));
  memset(pairOf, 0, sizeof(pairOf));
  memset(pairLeftOf, 0, sizeof(pairLeftOf));
  memset(hatchOf, 0, sizeof(hatchOf));
  memset(dividersOf, 0, sizeof(dividersOf));
  memset(pairClosedAt, 0, sizeof(pairClosedAt));
  bandWritesInside = 0;
  bandWritesOutside = 0;
  equationWrites = 0;
  unrecordedDraws = 0;
  for (int row = 0; row < ROWS; row++) {
    for (int slot = 0; slot < SLOTS; slot++) {
      markOf[row][slot] = NOVAL;
    }
  }
  dottedRow = -1;
  capturing = true;
}

// ---- what a press does ------------------------------------------------------

static int itemsRun;

void __real_runFunction(int16_t func);
void __wrap_runFunction(int16_t func);
void __wrap_runFunction(int16_t func) {
  if (func != ITM_NOP && func != ITM_NULL) {
    itemsRun++;
  }
  __real_runFunction(func);
}

// What a press did, as bits; a press with none of them did nothing. The TSV's
// acted column holds the bits, so a key the lane calls live says why.
enum {
  ACTED_ITEM = 1 << 0,    // runFunction ran an item other than NOP and NULL
  ACTED_ERROR = 1 << 1,   // the press raised an error
  ACTED_MODE = 1 << 2,    // calcMode changed
  ACTED_MENU = 1 << 3,    // the softmenu stack or its page changed
  ACTED_TAM = 1 << 4,     // the command-line argument state changed
  ACTED_AIM = 1 << 5,     // the alpha or number entry buffer changed
  ACTED_PROGRAM = 1 << 6, // program memory or the program step changed
  ACTED_ASSIGN = 1 << 7,  // the item being assigned, or an assignment, changed
};

// The effects the key's own item explains. A number entry closes, AIM leaves,
// and PEM moves program memory on any softkey press, blank or not, so a press
// with only those did nothing a label could tell; a menu change counts when the
// key's item is a menu.
static bool keyActed(int bits, int16_t item) {
  return (bits & (ACTED_ITEM | ACTED_TAM | ACTED_ASSIGN)) != 0 ||
         ((bits & ACTED_MENU) != 0 && item < 0);
}

typedef struct {
  uint8_t calcMode;
  int16_t menu, firstItem, menuBelow;
  tamState_t tam;
  char aim[256];
  uint8_t *freeProgramByte;
  uint16_t step;
  int16_t assigning;
  uint32_t assignments;
} press_digest_t;

// FNV-1a over the MyMenu and MyAlpha assignments and the user menus: a press
// that assigns changes them and nothing else the digest holds.
static uint32_t hashBytes(uint32_t h, const void *bytes, size_t size) {
  for (size_t i = 0; i < size; i++) {
    h = (h ^ ((const uint8_t *)bytes)[i]) * 16777619u;
  }
  return h;
}

static uint32_t assignmentHash(void) {
  uint32_t h = 2166136261u;
  h = hashBytes(h, userMenuItems, sizeof(userMenuItems));
  h = hashBytes(h, userAlphaItems, sizeof(userAlphaItems));
  h = hashBytes(h, kbd_usr, sizeof(kbd_usr));
  if (userMenus != NULL) {
    h = hashBytes(h, userMenus, numberOfUserMenus * sizeof(userMenus[0]));
  }
  return h;
}

static void digest(press_digest_t *d) {
  memset(d, 0, sizeof(*d));
  d->calcMode = calcMode;
  d->menu = softmenuStack[0].softmenuId;
  d->firstItem = softmenuStack[0].firstItem;
  d->menuBelow = softmenuStack[1].softmenuId;
  memcpy(&d->tam, &tam, sizeof(tam));
  snprintf(d->aim, sizeof(d->aim), "%s", aimBuffer ? aimBuffer : "");
  d->freeProgramByte = firstFreeProgramByte;
  d->step = currentLocalStepNumber;
  d->assigning = itemToBeAssigned;
  d->assignments = assignmentHash();
}

static int actedBits(const press_digest_t *a, const press_digest_t *b) {
  int bits = 0;
  bits |= itemsRun > 0 ? ACTED_ITEM : 0;
  bits |= lastErrorCode != 0 ? ACTED_ERROR : 0;
  bits |= a->calcMode != b->calcMode ? ACTED_MODE : 0;
  bits |= a->menu != b->menu || a->firstItem != b->firstItem ||
                  a->menuBelow != b->menuBelow
              ? ACTED_MENU
              : 0;
  bits |= memcmp(&a->tam, &b->tam, sizeof(a->tam)) != 0 ? ACTED_TAM : 0;
  bits |= strcmp(a->aim, b->aim) != 0 ? ACTED_AIM : 0;
  bits |= a->freeProgramByte != b->freeProgramByte || a->step != b->step
              ? ACTED_PROGRAM
              : 0;
  bits |= a->assigning != b->assigning || a->assignments != b->assignments
              ? ACTED_ASSIGN
              : 0;
  return bits;
}

// Press softkey slot of row in a child, on a copy of this process's state;
// return the ACTED_* bits of what the press did.
static int pressActs(int row, int slot) {
  shared->pressActed = -1;
  fflush(NULL);
  pid_t pid = fork();
  if (pid == 0) {
    alarm(PRESS_CHILD_SECONDS);
    // A double-press check would hold the press for a timer; the lane asks what
    // a single press does.
    clearSystemFlag(FLAG_G_DOUBLETAP);
    shiftF = row == 1;
    shiftG = row == 2;
    char data[2] = {(char)('1' + slot), 0};
    // The item the press looks up, as btnFnPressed does; run first, so that
    // whatever the lookup sets is in both digests.
    shared->pressItem = determineFunctionKeyItem_C47(data, shiftF, shiftG);
    press_digest_t before, after;
    digest(&before);
    itemsRun = 0;
    lastErrorCode = 0;
    btnFnPressed(data);
    btnFnReleased(data);
    digest(&after);
    shared->pressActed = actedBits(&before, &after);
    _exit(0);
  }
  int status = 0;
  waitpid(pid, &status, 0);
  shared->pressStatus = status;
  return shared->pressActed;
}

// ---- calculator states --------------------------------------------------------

static void makeReal(const char *name) {
  allocateNamedVariable(name, dtReal34, REAL34_SIZE_IN_BLOCKS);
  calcRegister_t r = findNamedVariable(name);
  if (r != INVALID_VARIABLE) {
    real34Copy(const34_0, REGISTER_REAL34_DATA(r));
  }
}

static void assignMy(int position, int16_t item) {
  itemToBeAssigned = item;
  assignToMyMenu((uint16_t)position);
}

static void assignUser(int position, int16_t item) {
  itemToBeAssigned = item;
  assignToUserMenu((uint16_t)position);
}

// Items of every softkey form: a radio button, a checkbox, a write-protected
// flag, a constant, a conversion pair, values and settings composed into the
// label, a menu, and the first named variable.
static const int16_t MIXED_ITEMS[18] = {
    ITM_DEG,   SFL_AUTOFF,       SFL_ASLIFT,   CST_36,     ITM_WHtoJ,
    ITM_JtoWH, VAR_NPPER,        ITM_DENMAX2,  ITM_GAP_RX, ITM_DRM,
    ITM_op_j,  ITM_SET_42ALPHAX, ITM_DSPCYCLE, ITM_GRP_L,  -MNU_CONST,
    -MNU_TVM,  VAR_LX,           ITM_AMORT_P1};

static void stateUser(void) {
  // A seven-letter name is wider than a softkey.
  makeReal("WWWWWWW");
  makeReal("ABCDEFG");
  makeReal("x1");
  for (int i = 0; i < 18; i++) {
    assignMy(i, MIXED_ITEMS[i]);
  }
  assignMy(15, (int16_t)ASSIGN_NAMED_VARIABLES);
  // UTEST holds the items in reverse, but for key 13: JtoWH on key 12 with
  // CALtoJ, of one type and not each other's partner, is a configured pair,
  // which draws a double divider, where MyMenu's standard pair draws one.
  createMenu("UTEST");
  for (int i = 0; i < 18; i++) {
    if (!setCurrentUserMenu(-MNU_DYNAMIC, "UTEST")) {
      return;
    }
    assignUser(i, i == 13 ? ITM_CALtoJ : MIXED_ITEMS[17 - i]);
  }
  setCurrentUserMenu(-MNU_DYNAMIC, "UTEST");
}

static void stateFlags(void) {
  flipSystemFlag(FLAG_HPCONV);
  setSystemFlag(FLAG_CPXj);
  flipSystemFlag(FLAG_DREAL);
  flipSystemFlag(FLAG_PFX_ALL);
  flipSystemFlag(FLAG_MNUp1);
  setSystemFlag(FLAG_POLAR);
  flipSystemFlag(FLAG_ASLIFT);
  flipSystemFlag(FLAG_AUTOFF);
}

static void stateRadixComma(void) {
  // 49152 selects the radix separator (fnSetGapChar).
  fnSetGapChar((uint16_t)(49152 | ITM_COMMA));
}

static void stateMatrixEditor(void) {
  if (initMatrixRegister(REGISTER_X, 2, 2, false)) {
    fnEditMatrix(REGISTER_X);
  }
}

// Enter each mode through the function its key runs, which sets what the press
// path reads beside calcMode: the mode to return to, the entry buffer, the
// program step.
static void enterAim(void) { calcModeAim(NOPARAM); }
static void enterPem(void) { fnPem(NOPARAM); }
static void enterAssign(void) { fnAssign(0); }
static void enterFlagBrowser(void) { flagBrowser(GLOBAL_FLAGS_SCREEN); }
static void enterRegisterBrowser(void) { registerBrowser(NOPARAM); }
static void enterAsnBrowser(void) { fnAsnViewer(NOPARAM); }

// A number being keyed in: NIM holds the digit typed.
static void enterNim(void) { addItemToNimBuffer(ITM_1); }

// ASSIGN with SIN picked: a softkey press now assigns it there.
static void stateAssignItem(void) {
  fnAssign(0);
  itemToBeAssigned = ITM_sin;
  updateAssignTamBuffer();
}

static void setReal(calcRegister_t regist, int32_t value) {
  reallocateRegister(regist, dtReal34, REAL34_SIZE_IN_BLOCKS, amNone);
  int32ToReal34(value, REGISTER_REAL34_DATA(regist));
}

// Plot three points, as a user does, with Sigma+ and PLOT. A press in a plot
// redraws it; with no data, or with no plot started, the redraw raises
// ERROR_NO_SUMMATION_DATA and leaves the plot, whatever the key.
static void statePlot(void) {
  for (int32_t i = 1; i <= 3; i++) {
    setReal(REGISTER_X, i);
    setReal(REGISTER_Y, i * i);
    fnSigmaAddRem(SIGMA_PLUS);
  }
  fnPlotStat(PLOT_START);
}

static void stateBlankBase(void) {
  clearSystemFlag(FLAG_BASE_MYM);
  clearSystemFlag(FLAG_BASE_HOME);
}

// An equation the solver works on, as EQN NEW then SOLVE leaves it: the MVAR
// menu lists its variables.
static void stateEquation(void) {
  fnEqNew(NOPARAM);
  setEquation(currentFormula, "A+B=C");
  currentSolverStatus = SOLVER_STATUS_USES_FORMULA | SOLVER_STATUS_INTERACTIVE;
}

// Time value of money with every variable set: the TVM and AMORT keys show
// values.
static void stateTvm(void) {
  setReal(RESERVED_VARIABLE_NPPER, 360);
  setReal(RESERVED_VARIABLE_IPONA, 6);
  setReal(RESERVED_VARIABLE_PV, 100000);
  setReal(RESERVED_VARIABLE_PMT, -600);
  setReal(RESERVED_VARIABLE_FV, 1);
}

// Start a command-line argument as its command does: tamEnterMode also sets
// the function, the bounds, and the operation the press path reads.
static void tamValue(void) { tamEnterMode(ITM_FIX); }
static void tamRegister(void) { tamEnterMode(ITM_ISG); }
static void tamFlag(void) { tamEnterMode(ITM_FS); }
static void tamLabel(void) { tamEnterMode(ITM_GTO); }
static void tamKey(void) { tamEnterMode(ITM_KEYG); }

static void none(void) {}

typedef struct {
  const char *name;
  void (*setup)(void);
  uint8_t calcMode;
  uint16_t tamMode;
  // The menus the state shows in use; NULL for every menu.
  const int16_t *menus;
  // A key sequence, or NULL. A sequence state shows no menu by itself: from a
  // fresh calculator it presses and releases each key, softkeys "1" to "6" and
  // the others by their two-digit index in kbd_std, through r47_send_sim_key,
  // the app's own key path, then refreshes the screen as the app does, and
  // checks every softkey draw that refresh made, as a page.
  const char *keys;
} state_t;

static const int16_t GRAPH_MENUS[] = {-MNU_PLOT_FUNC, 0};
static const int16_t PLOT_MENUS[] = {-MNU_PLOT_STAT, 0};
static const int16_t BASE_MENUS[] = {-MNU_MyMenu, 0};
static const int16_t EQUATION_MENUS[] = {-MNU_MVAR, -MNU_EQN, -MNU_Solver,
                                         -MNU_Sf, 0};
static const int16_t TVM_MENUS[] = {-MNU_TVM, -MNU_AMORT, 0};
static const int16_t ASSIGN_MENUS[] = {-MNU_HOME, -MNU_MyMenu, -MNU_MyAlpha,
                                       -MNU_PFN, 0};

static const state_t STATES[] = {
    {"fresh", none, CM_NORMAL, 0, NULL},
    {"flags", stateFlags, CM_NORMAL, 0, NULL},
    {"radix-comma", stateRadixComma, CM_NORMAL, 0, NULL},
    {"user", stateUser, CM_NORMAL, 0, NULL},
    {"equation", stateEquation, CM_NORMAL, 0, EQUATION_MENUS},
    {"tvm", stateTvm, CM_NORMAL, 0, TVM_MENUS},
    {"aim", enterAim, CM_AIM, 0, NULL},
    {"pem", enterPem, CM_PEM, 0, NULL},
    {"nim", enterNim, CM_NIM, 0, NULL},
    {"assign", enterAssign, CM_ASSIGN, 0, NULL},
    {"assign-item", stateAssignItem, CM_ASSIGN, 0, ASSIGN_MENUS},
    {"tam-value", tamValue, CM_NORMAL, TM_VALUE, NULL},
    {"tam-register", tamRegister, CM_NORMAL, TM_REGISTER, NULL},
    {"tam-flagr", tamFlag, CM_NORMAL, TM_FLAGR, NULL},
    {"tam-label", tamLabel, CM_NORMAL, TM_LABEL, NULL},
    {"tam-key", tamKey, CM_NORMAL, TM_KEY, NULL},
    {"mim", stateMatrixEditor, CM_MIM, 0, NULL},
    {"eim", none, CM_EIM, 0, NULL},
    {"timer", none, CM_TIMER, 0, NULL},
    {"graph", none, CM_GRAPH, 0, GRAPH_MENUS},
    {"plot-stat", statePlot, CM_PLOT_STAT, 0, PLOT_MENUS},
    {"listxy", statePlot, CM_LISTXY, 0, PLOT_MENUS},
    {"blank-base", stateBlankBase, CM_NORMAL, 0, BASE_MENUS},
    {"flag-browser", enterFlagBrowser, CM_FLAG_BROWSER, 0, NULL},
    {"register-browser", enterRegisterBrowser, CM_REGISTER_BROWSER, 0, NULL},
    {"asn-browser", enterAsnBrowser, CM_ASN_BROWSER, 0, NULL},
    // f 2 opens UNITCONV; down, down, up page it; EXIT closes it.
    {"seq-pages", none, CM_NORMAL, 0, NULL, "10 29 27 27 22 32"},
    // f 2 opens UNITCONV; then f, f again, g, g again over it; EXIT.
    {"seq-shifts", none, CM_NORMAL, 0, NULL, "10 29 10 10 11 11 32"},
    // f + opens the catalog, paged twice; g + CONST.
    {"seq-catalog", none, CM_NORMAL, 0, NULL, "10 36 27 27 32"},
    {"seq-const", none, CM_NORMAL, 0, NULL, "11 36 27 32"},
    // f 3 FLAGS, g up the register browser, f 6 MATX.
    {"seq-flags", none, CM_NORMAL, 0, NULL, "10 30 27 32"},
    {"seq-register-browser", none, CM_NORMAL, 0, NULL, "11 22 27 22 32"},
    {"seq-matx", none, CM_NORMAL, 0, NULL, "10 25 27 32"},
    // STO waits for its register, 1 starts the number, EXIT cancels; then
    // STO 1 1 stores.
    {"seq-tam", none, CM_NORMAL, 0, NULL, "06 28 32 06 28 28"},
    // f R/S enters PEM; f XEQ alpha, 7 an N, EXIT, EXIT, f R/S leaves.
    {"seq-pem-alpha", none, CM_NORMAL, 0, NULL, "10 35 10 17 18 32 32 10 35"},
    // g DRG ASSIGN; softkey 1 picks; EXIT, EXIT.
    {"seq-assign", none, CM_NORMAL, 0, NULL, "11 09 1 32 32"},
    // f x EQN; softkey 1; 7; EXIT, EXIT.
    {"seq-equation", none, CM_NORMAL, 0, NULL, "10 26 1 18 32 32"},
    // g 2 CLK, g / PLOTTING, f / STAT, g ENTER CPX.
    {"seq-clock", none, CM_NORMAL, 0, NULL, "11 29 27 32"},
    {"seq-plotting", none, CM_NORMAL, 0, NULL, "11 21 27 32"},
    {"seq-stat", none, CM_NORMAL, 0, NULL, "10 21 27 32"},
    {"seq-cpx", none, CM_NORMAL, 0, NULL, "11 12 32"},
    // f XEQ alpha; N, O; up and down change the case; EXIT.
    {"seq-alpha", none, CM_NORMAL, 0, NULL, "10 17 18 19 22 27 32"},
};
enum { STATE_COUNT = sizeof(STATES) / sizeof(STATES[0]) };
_Static_assert(STATE_COUNT <= MAX_STATES, "raise MAX_STATES");

static void applyMode(const state_t *state) {
  calcMode = state->calcMode;
  if (state->calcMode == CM_AIM) {
    alphaCase = AC_UPPER;
  }
  tam.mode = state->tamMode;
  if (state->tamMode == TM_KEY) {
    tam.keyInputFinished = false;
  }
}

static bool stateShowsMenu(const state_t *state, int16_t menuItem) {
  if (state->menus == NULL) {
    return true;
  }
  for (const int16_t *m = state->menus; *m != 0; m++) {
    if (*m == menuItem) {
      return true;
    }
  }
  return false;
}

// ---- comparing ----------------------------------------------------------------

static int32_t meta[R47_KEYPAD_META_LENGTH];
static char labels[R47_KEYPAD_KEY_COUNT * R47_KEYPAD_LABELS_PER_KEY]
                  [R47_KEYPAD_LABEL_CAPACITY];

// --self-test: the class whose fault the lane injects, or -1.
static int injected = -1;
static void inject(void);

static void exportRow(int row) {
  bool_t f = shiftF, g = shiftG;
  shiftF = row == 1;
  shiftG = row == 2;
  r47_get_keypad_meta(meta, true);
  r47_get_keypad_labels(labels, true);
  shiftF = f;
  shiftG = g;
  if (injected >= 0) {
    inject();
  }
}

static strike_kind_t upstreamStrike(int row, int slot) {
  const strike_t *s = &strikes[row][slot];
  if (s->count < STRIKE_MIN_PIXELS) {
    return STRIKE_NONE;
  }
  return s->minY == s->maxY ? STRIKE_THROUGH : STRIKE_OUT;
}

static strike_kind_t keypadStrike(int32_t flags) {
  if (flags & R47_KEYPAD_SCENE_FLAG_STRIKE_OUT) {
    return STRIKE_OUT;
  }
  return flags & R47_KEYPAD_SCENE_FLAG_STRIKE_THROUGH ? STRIKE_THROUGH
                                                      : STRIKE_NONE;
}

// Compose what upstream drew on one key, left to right, one space between
// pieces; *video gets the video mode of the pieces, -1 for none.
static void upstreamText(int row, int slot, char *out, size_t size,
                         int *video) {
  out[0] = 0;
  *video = -1;
  bool used[MAX_DRAWN] = {false};
  for (;;) {
    int next = -1;
    for (int i = 0; i < drawnCount; i++) {
      if (!used[i] && drawn[i].row == row && drawn[i].slot == slot &&
          (next < 0 || drawn[i].left < drawn[next].left)) {
        next = i;
      }
    }
    if (next < 0) {
      return;
    }
    used[next] = true;
    if (out[0] != 0) {
      strncat(out, " ", size - strlen(out) - 1);
    }
    strncat(out, drawn[next].utf8, size - strlen(out) - 1);
    *video = drawn[next].video;
  }
}

// The capture's text for one key, composed as upstreamText composes the
// lane's.
static void capturedText(const r47_softkey_row_t *r, int slot, char *out,
                         size_t size, int *video) {
  out[0] = 0;
  *video = -1;
  bool used[R47_SOFTKEY_CAPTURE_ROW_RUNS] = {false};
  for (;;) {
    int next = -1;
    for (int i = 0; i < r->runCount; i++) {
      if (!used[i] && r->runs[i].slot == slot &&
          (next < 0 || r->runs[i].x < r->runs[next].x)) {
        next = i;
      }
    }
    if (next < 0) {
      return;
    }
    used[next] = true;
    char utf8[TEXT_LENGTH] = {0};
    stringToUtf8(r->runs[next].text, (uint8_t *)utf8);
    if (out[0] != 0) {
      strncat(out, " ", size - strlen(out) - 1);
    }
    strncat(out, utf8, size - strlen(out) - 1);
    *video = r->runs[next].video;
  }
}

static strike_kind_t capturedStrike(const r47_softkey_key_t *key) {
  if (key->strikeOut != 0) {
    return STRIKE_OUT;
  }
  return key->strikeThrough != 0 ? STRIKE_THROUGH : STRIKE_NONE;
}

static void tsvField(const char *s) {
  for (const char *c = s; *c; c++) {
    fputc(*c == '\t' || *c == '\n' ? ' ' : *c, tsv);
  }
}

static void count(int state, diff_class_t c, const char *menu, int first,
                  int row, int slot, const char *up, const char *ours) {
  shared->count[state][c]++;
  if (shared->examples[c] < EXAMPLES) {
    snprintf(shared->example[c][shared->examples[c]++], EXAMPLE_LENGTH,
             "%s %s from item %d row %d key %d: upstream \"%s\", keypad \"%s\"",
             STATES[state].name, menu, first, row, slot + 1, up, ours);
  }
}

static void fault(const char *format, ...) {
  if (shared->faults < EXAMPLES) {
    va_list args;
    va_start(args, format);
    vsnprintf(shared->fault[shared->faults], EXAMPLE_LENGTH, format, args);
    va_end(args);
  }
  shared->faults++;
}

// Count a difference that belongs to a page, not to one key.
static void countPage(int state, diff_class_t c, const char *menu, int first,
                      const char *why) {
  shared->count[state][c]++;
  if (shared->examples[c] < EXAMPLES) {
    snprintf(shared->example[c][shared->examples[c]++], EXAMPLE_LENGTH,
             "%s %s from item %d: %s", STATES[state].name, menu, first, why);
  }
}

// What the capture holds after one softkey draw against what the lane's own
// wraps recorded during it.
static void captureDiffers(uint32_t generation, char *why, size_t size) {
  const r47_softkey_capture_t *c = r47_softkey_capture();
  if (c->generation != generation + 1) {
    snprintf(why, size, "the draw moved the generation from %u to %u",
             generation, c->generation);
    return;
  }
  if (c->overflows != 0) {
    snprintf(why, size, "the capture overflowed %u times", c->overflows);
    return;
  }
  if (c->dottedRow != dottedRow) {
    snprintf(why, size, "dotted row %d, the lane's %d", c->dottedRow,
             dottedRow);
    return;
  }
  for (int row = 0; row < ROWS; row++) {
    for (int slot = 0; slot < SLOTS; slot++) {
      const r47_softkey_key_t *key = &c->rows[row].keys[slot];
      char ours[TEXT_LENGTH], lanes[TEXT_LENGTH];
      int ourVideo, laneVideo;
      capturedText(&c->rows[row], slot, ours, sizeof(ours), &ourVideo);
      upstreamText(row, slot, lanes, sizeof(lanes), &laneVideo);
      int laneMark = markOf[row][slot] == NOVAL ? R47_SOFTKEY_CAPTURE_NO_MARK
                                                : markOf[row][slot];
      bool laneHatch = hatchOf[row][slot] > 0;
      const char *what = NULL;
      if (strcmp(ours, lanes) != 0 || ourVideo != laneVideo) {
        what = "text or video";
      } else if (!key->shown) {
        what = "not shown";
      } else if (key->mark != laneMark) {
        what = "mark";
      } else if (key->tick != tickOf[row][slot]) {
        what = "tick";
      } else if (key->rivets != rivetsOf[row][slot]) {
        what = "rivets";
      } else if ((key->pair != 0) != pairOf[row][slot]) {
        what = "pair";
      } else if (key->doubleDivider != (dividersOf[row][slot] > 1)) {
        what = "double divider";
      } else if ((key->hatch != 0) != laneHatch) {
        what = "hatch";
      } else if (!laneHatch &&
                 capturedStrike(key) != upstreamStrike(row, slot)) {
        what = "strike";
      } else if (!laneHatch && capturedStrike(key) != STRIKE_NONE &&
                 (key->strikeOut | key->strikeThrough) !=
                     strikes[row][slot].ink) {
        what = "strike ink";
      }
      if (what != NULL) {
        snprintf(why, size, "row %d key %d: %s, captured \"%s\", lane \"%s\"",
                 row, slot + 1, what, ours, lanes);
        return;
      }
    }
  }
}

// The capture's lane classes for one softkey draw.
static void checkCapture(int state, const char *menu, int first,
                         uint32_t generation) {
  char why[EXAMPLE_LENGTH] = {0};
  captureDiffers(generation, why, sizeof(why));
  if (why[0] != 0) {
    countPage(state, CLASS_CAPTURE, menu, first, why);
  }
  if (bandWritesOutside > 0) {
    snprintf(why, sizeof(why), "%ld writes, the first %.180s",
             bandWritesOutside, outsideWrite);
    countPage(state, CLASS_UNCAPTURED, menu, first, why);
  }
  if (unrecordedDraws > 0) {
    snprintf(why, sizeof(why), "%ld draws, the first %.180s", unrecordedDraws,
             unrecordedDraw);
    countPage(state, CLASS_UNRECORDED, menu, first, why);
  }
  if (equationWrites > 0) {
    snprintf(why, sizeof(why), "%ld writes", equationWrites);
    countPage(state, CLASS_EQUATION, menu, first, why);
  }
}

static void comparePage(int state, int m, const char *menu, int first) {
  uint32_t fallbacks = r47_keypad_softkey_fallbacks();
  exportRow(0);
  int ourDotted = meta[R47_KEYPAD_META_SOFTMENU_DOTTED_ROW];
  bool upstreamDrew = false;
  for (int row = 0; row < ROWS; row++) {
    exportRow(row);
    for (int slot = 0; slot < SLOTS; slot++) {
      int keyCode = 38 + slot;
      const char *ours = labels[(keyCode - 1) * R47_KEYPAD_LABELS_PER_KEY +
                                R47_KEYPAD_LABEL_PRIMARY];
      int32_t flags = meta[R47_KEYPAD_META_SCENE_FLAGS_OFFSET + keyCode - 1];
      int32_t ourMark =
          meta[R47_KEYPAD_META_OVERLAY_STATE_OFFSET + keyCode - 1];
      char up[TEXT_LENGTH];
      int video;
      upstreamText(row, slot, up, sizeof(up), &video);
      upstreamDrew |= up[0] != 0;
      int upMark = markOf[row][slot];
      bool ourReverse = (flags & R47_KEYPAD_SCENE_FLAG_REVERSE_VIDEO) != 0;
      bool sameText = up[0] != 0 && strcmp(up, ours) == 0;
      // The press classes measure; the self-test does not press.
      int actedHow = injected >= 0 ? 0 : pressActs(row, slot);
      int16_t looked = shared->pressItem;
      bool acted = actedHow > 0 && keyActed(actedHow, looked);
      if (actedHow < 0) {
        int status = shared->pressStatus;
        fault("%s %s from item %d row %d key %d: the press of item %d %s %d",
              STATES[state].name, menu, first, row, slot + 1, looked,
              WIFSIGNALED(status) && WTERMSIG(status) == SIGALRM
                  ? "timed out, status"
                  : "died, status",
              status);
      }

      shared->softkeys[state]++;
      if (up[0] != 0 && ours[0] != 0 && !sameText) {
        count(state, CLASS_TEXT_DIFFERS, menu, first, row, slot, up, ours);
      } else if (up[0] == 0 && ours[0] != 0) {
        count(state, CLASS_TEXT_EXTRA, menu, first, row, slot, up, ours);
      } else if (up[0] != 0 && ours[0] == 0) {
        count(state, CLASS_TEXT_MISSING, menu, first, row, slot, up, ours);
      }
      if (sameText && (video == vmReverse) != ourReverse) {
        count(state, CLASS_VIDEO, menu, first, row, slot, up, ours);
      }
      if (sameText && upMark >= 0 && ourMark < 0) {
        count(state, CLASS_MARK_MISSING, menu, first, row, slot, up, ours);
      }
      if (sameText && upMark < 0 && ourMark >= 0) {
        count(state, CLASS_MARK_EXTRA, menu, first, row, slot, up, ours);
      }
      if (upMark >= 0 && ourMark >= 0 && upMark != ourMark) {
        count(state, CLASS_MARK_KIND, menu, first, row, slot, up, ours);
      }
      // The hatch sets pixels in a strike's columns too, so a hatched key's
      // strike is not told apart, as in captureDiffers.
      strike_kind_t upStrike = upstreamStrike(row, slot);
      bool upLightInk =
          upStrike != STRIKE_NONE &&
          (strikes[row][slot].ink & R47_SOFTKEY_CAPTURE_INK_WHITE) != 0;
      bool ourLightInk = keypadStrike(flags) != STRIKE_NONE &&
                         (flags & R47_KEYPAD_SCENE_FLAG_STRIKE_LIGHT_INK);
      if (sameText && hatchOf[row][slot] == 0 &&
          (upStrike != keypadStrike(flags) || upLightInk != ourLightInk)) {
        count(state, CLASS_STRIKE, menu, first, row, slot, up, ours);
      }
      if (tickOf[row][slot] != ((flags & R47_KEYPAD_SCENE_FLAG_TICK) != 0)) {
        count(state, CLASS_TICK, menu, first, row, slot, up, ours);
      }
      if ((hatchOf[row][slot] > 0) !=
          ((flags & R47_KEYPAD_SCENE_FLAG_HATCH) != 0)) {
        count(state, CLASS_HATCH, menu, first, row, slot, up, ours);
      }
      if ((rivetsOf[row][slot] > 0) !=
          ((flags & R47_KEYPAD_SCENE_FLAG_RIVETS) != 0)) {
        count(state, CLASS_RIVETS, menu, first, row, slot, up, ours);
      }
      int32_t upPair = 0;
      if (pairOf[row][slot]) {
        upPair = pairLeftOf[row][slot] ? R47_KEYPAD_SCENE_FLAG_PAIR_LEFT
                                       : R47_KEYPAD_SCENE_FLAG_PAIR_RIGHT;
      }
      if (dividersOf[row][slot] > 1) {
        upPair |= R47_KEYPAD_SCENE_FLAG_DOUBLE_DIVIDER;
      }
      if (upPair != (flags & (R47_KEYPAD_SCENE_FLAG_PAIR_LEFT |
                              R47_KEYPAD_SCENE_FLAG_PAIR_RIGHT |
                              R47_KEYPAD_SCENE_FLAG_DOUBLE_DIVIDER))) {
        count(state, CLASS_PAIR, menu, first, row, slot, up, ours);
      }
      bool ourEnabled =
          meta[R47_KEYPAD_META_KEY_ENABLED_OFFSET + keyCode - 1] != 0;
      if (ourEnabled != (up[0] != 0)) {
        count(state, CLASS_EMPTY_SLOT, menu, first, row, slot, up, ours);
      }
      if (actedHow >= 0 && ours[0] != 0 && !acted) {
        count(state, CLASS_PRESS_LABEL_DEAD, menu, first, row, slot, up, ours);
      }
      if (ours[0] == 0 && acted) {
        count(state, CLASS_PRESS_LIVE_BLANK, menu, first, row, slot, up, ours);
      }
      if (actedHow >= 0 && up[0] != 0 && !acted) {
        count(state, CLASS_UPSTREAM_LABEL_DEAD, menu, first, row, slot, up,
              ours);
      }
      if (up[0] == 0 && acted) {
        count(state, CLASS_UPSTREAM_LIVE_BLANK, menu, first, row, slot, up,
              ours);
      }

      fprintf(tsv, "%s\t%d\t", STATES[state].name, m);
      tsvField(menu);
      fprintf(tsv, "\t%d\t%d\t%d\t", first, row, slot);
      tsvField(up);
      fprintf(tsv, "\t%d\t%d\t%d\t%d\t", video, upMark,
              upstreamStrike(row, slot), tickOf[row][slot]);
      tsvField(ours);
      fprintf(tsv, "\t%d\t%d\t%d\t%d\t%d\t%d\t%d\n", flags, ourMark, actedHow,
              looked, acted, dottedRow, ourDotted);
    }
  }
  if (upstreamDrew && ourDotted != dottedRow) {
    char up[16], ours[16];
    snprintf(up, sizeof(up), "row %d", dottedRow);
    snprintf(ours, sizeof(ours), "row %d", ourDotted);
    count(state, CLASS_DOTTED, menu, first, -1, -1, up, ours);
  }
  if (r47_keypad_softkey_fallbacks() != fallbacks) {
    countPage(state, CLASS_FALLBACK, menu, first,
              "the keypad showed the menu's entries");
  }
}

static void checkMenu(int state, int m) {
  const state_t *s = &STATES[state];
  int16_t menuItem = softmenu[m].menuItem;
  char menu[64] = {0};

  r47_init_runtime();
  shiftF = false;
  shiftG = false;
  s->setup();
  applyMode(s);
  showSoftmenu(menuItem);
  applyMode(s);
  r47_force_refresh();
  stringToUtf8(indexOfItems[-menuItem].itemSoftmenuName, (uint8_t *)menu);

  // The pages a user reaches: a menu key moves a catalog by a row and any other
  // menu by its three rows (keyboard.c, the menu up and down keys). Between
  // them, a user menu's lookup reads past its 18 entries.
  int step = catalog == CATALOG_NONE ? 18 : 6;
  int lastFirst = -1;
  for (int page = 0;; page++) {
    exportRow(0);
    int first = page * step;
    if (page > 0 && first >= meta[R47_KEYPAD_META_SOFTMENU_ITEM_COUNT]) {
      return;
    }
    softmenuStack[0].firstItem = (int16_t)first;
    applyMode(s);
    r47_force_refresh();
    applyMode(s);
    uint32_t generation = r47_softkey_capture()->generation;
    startCapture();
    showSoftmenuCurrentPart();
    if (injected == CLASS_UNCAPTURED) {
      // A write to a softkey row the capture's renamed calls did not make.
      lcd_fill_rect(10, (uint32_t)rowTop(0) + 6, 3, 1, LCD_EMPTY_VALUE);
    }
    capturing = false;
    // A stale capture: one draw behind the draw the lane recorded.
    checkCapture(state, menu, first,
                 generation + (injected == CLASS_CAPTURE ? 1u : 0u));
    if (softmenuStack[0].softmenuId != m) {
      // The menu left at once: it needs a context the state does not give, an
      // equation or a program.
      shared->menusLeft[state]++;
      return;
    }
    exportRow(0);
    int actualFirst = meta[R47_KEYPAD_META_SOFTMENU_FIRST_ITEM];
    if (actualFirst == lastFirst) {
      return;
    }
    lastFirst = actualFirst;
    shared->pages[state]++;
    comparePage(state, m, menu, actualFirst);
  }
}

static bool exempt(diff_class_t c, int state) {
  for (int e = 0; e < EXEMPTION_COUNT; e++) {
    if (EXEMPTIONS[e].c == c &&
        strcmp(EXEMPTIONS[e].state, STATES[state].name) == 0) {
      return true;
    }
  }
  return false;
}

static void report(void) {
  // A sequence's pages are the steps that drew the softkeys, and its "left"
  // the steps that drew none.
  fprintf(out, "%-20s %9s %7s %5s", "state", "softkeys", "pages", "left");
  for (int c = 0; c < CLASS_COUNT; c++) {
    fprintf(out, " %s", CLASSES[c].name);
  }
  fprintf(out, "\n");
  for (int s = 0; s < STATE_COUNT; s++) {
    fprintf(out, "%-20s %9ld %7ld %5ld", STATES[s].name, shared->softkeys[s],
            shared->pages[s], shared->menusLeft[s]);
    for (int c = 0; c < CLASS_COUNT; c++) {
      fprintf(out, " %*ld", (int)strlen(CLASSES[c].name), shared->count[s][c]);
    }
    fprintf(out, "\n");
  }
  fprintf(out, "\n");
  for (int c = 0; c < CLASS_COUNT; c++) {
    long total = 0;
    for (int s = 0; s < STATE_COUNT; s++) {
      total += shared->count[s][c];
    }
    fprintf(out, "%s %s: %ld, %s\n",
            CLASSES[c].enforced ? "ENFORCED" : "MEASURED", CLASSES[c].name,
            total, CLASSES[c].meaning);
    for (int e = 0; e < shared->examples[c]; e++) {
      fprintf(out, "    %s\n", shared->example[c][e]);
    }
    for (int e = 0; e < EXEMPTION_COUNT; e++) {
      if (EXEMPTIONS[e].c == c) {
        fprintf(out, "    exempt in %s: %s\n", EXEMPTIONS[e].state,
                EXEMPTIONS[e].why);
      }
    }
  }
}

// ---- the capture's staleness ----------------------------------------------

// Whether every key from slot `from` to `to` - 1, on every row, is shown.
static bool keysShown(int from, int to, bool shown) {
  const r47_softkey_capture_t *c = r47_softkey_capture();
  for (int row = 0; row < ROWS; row++) {
    for (int slot = from; slot < to; slot++) {
      if (c->rows[row].keys[slot].shown != shown) {
        return false;
      }
    }
  }
  return true;
}

// Through the real HAL: a key leaves the capture when fills outside a softkey
// draw clear its full height, as clearScreen does, or the two fills
// _selectiveClearScreen (screen.c) clears the menu with, split inside key 3;
// a fill no taller than an underline leaves it.
static void checkStaleness(void) {
  r47_init_runtime();
  showSoftmenuCurrentPart();
  if (!keysShown(0, SLOTS, true)) {
    fault("staleness: a softkey draw left a key not shown");
  }
  lcd_fill_rect(LeftGraphInfoX, topLeftMenuInclBorderY, widthGraphInfoBox,
                menuHeightInclBorder, LCD_SET_VALUE);
  if (!keysShown(0, 2, false) || !keysShown(2, SLOTS, true)) {
    fault("staleness: the menu clear's left fill did not clear keys 1 and 2 "
          "alone");
  }
  lcd_fill_rect(widthGraphInfoBox, topLeftMenuInclBorderY, widthGraphInclBorder,
                menuHeightInclBorder, LCD_SET_VALUE);
  if (!keysShown(0, SLOTS, false)) {
    fault("staleness: the menu clear's two fills left a key shown");
  }
  showSoftmenuCurrentPart();
  lcd_fill_rect(0, (uint32_t)rowTop(1) - 2, SCREEN_WIDTH, 2, LCD_SET_VALUE);
  if (!keysShown(0, SLOTS, true)) {
    fault("staleness: a fill two rows tall cleared a key");
  }
  clearScreen(0);
  if (!keysShown(0, SLOTS, false)) {
    fault("staleness: clearScreen left a key shown");
  }
  showSoftmenuCurrentPart();
  lcd_clear_buf();
  if (!keysShown(0, SLOTS, false)) {
    fault("staleness: lcd_clear_buf left a key shown");
  }
}

// ---- the fallback -----------------------------------------------------------

// Whether row 0 of the export shows text on every key that holds some, and
// enables exactly those.
static bool exportRowShows(bool text) {
  exportRow(0);
  bool any = false;
  for (int slot = 0; slot < SLOTS; slot++) {
    int keyCode = 38 + slot;
    const char *label = labels[(keyCode - 1) * R47_KEYPAD_LABELS_PER_KEY +
                               R47_KEYPAD_LABEL_PRIMARY];
    bool enabled = meta[R47_KEYPAD_META_KEY_ENABLED_OFFSET + keyCode - 1] != 0;
    if (enabled != (label[0] != 0) || (!text && label[0] != 0)) {
      return false;
    }
    any |= label[0] != 0;
  }
  return any == text;
}

// The export shows the menu's entries only for a draw that put a menu on the
// rows and left no string in the capture: the capture is edited into each
// case, a missed draw and a draw that left the menu off.
static void checkFallback(void) {
  r47_init_runtime();
  showSoftmenuCurrentPart();
  r47_softkey_capture_t *c = (r47_softkey_capture_t *)r47_softkey_capture();
  uint32_t fallbacks = r47_keypad_softkey_fallbacks();
  if (!c->filledRows || !exportRowShows(true) ||
      r47_keypad_softkey_fallbacks() != fallbacks) {
    fault("fallback: the home menu's draw did not export as drawn");
    return;
  }
  for (int row = 0; row < ROWS; row++) {
    c->rows[row].runCount = 0;
  }
  // The fallback logs once, on stderr: expected here.
  int saved = dup(STDERR_FILENO);
  if (freopen("/dev/null", "w", stderr) == NULL) {
    fault("fallback: stderr");
    return;
  }
  bool shownEntries = exportRowShows(true);
  fflush(stderr);
  dup2(saved, STDERR_FILENO);
  close(saved);
  if (!shownEntries || r47_keypad_softkey_fallbacks() == fallbacks) {
    fault("fallback: a draw the capture missed did not export the menu's "
          "entries, counted");
  }
  fallbacks = r47_keypad_softkey_fallbacks();
  c->filledRows = false;
  if (!exportRowShows(false) || r47_keypad_softkey_fallbacks() != fallbacks) {
    fault("fallback: a draw that left the menu off did not export blank keys");
  }
}

// ---- key sequences --------------------------------------------------------------

// The softkey draws a sequence step's refresh makes. Every call of
// showSoftmenuCurrentPart outside softmenus.c reaches this wrapper; inside it,
// only fnMenuDump, a PC tool, calls it. Outside a step it draws, as the lane's
// own calls want.
void __real_showSoftmenuCurrentPart(void);
static bool recordingStep;
static int stepDraws;
static uint32_t stepGeneration;

void __wrap_showSoftmenuCurrentPart(void) {
  if (!recordingStep) {
    __real_showSoftmenuCurrentPart();
    return;
  }
  // The last draw of the step is what the LCD shows after it.
  stepGeneration = r47_softkey_capture()->generation;
  startCapture();
  __real_showSoftmenuCurrentPart();
  capturing = false;
  stepDraws++;
}

static void runSequence(int state) {
  const state_t *s = &STATES[state];
  // The calculator's own flags, double-press check included, as the app runs.
  r47_init_runtime();
  char keys[128];
  snprintf(keys, sizeof(keys), "%s", s->keys);
  char *save = NULL;
  int step = 0;
  for (char *key = strtok_r(keys, " ", &save); key != NULL;
       key = strtok_r(NULL, " ", &save)) {
    step++;
    bool softkey = key[1] == 0;
    recordingStep = true;
    stepDraws = 0;
    r47_send_sim_key(key, softkey, false);
    r47_send_sim_key(key, softkey, true);
    r47_force_refresh();
    recordingStep = false;
    char label[64];
    snprintf(label, sizeof(label), "step %d key %s", step, key);
    if (stepDraws == 0) {
      // The screen kept the rows the last draw left; the step checks nothing.
      shared->menusLeft[state]++;
      continue;
    }
    shared->pages[state]++;
    int first = softmenuStack[0].firstItem;
    checkCapture(state, label, first, stepGeneration);
    comparePage(state, softmenuStack[0].softmenuId, label, first);
  }
}

// ---- the self-test ----------------------------------------------------------------

// Each fault below, injected alone into what the lane reads, must be counted by
// its class: a wrong field on every softkey of the published scene, a stale
// capture, and a write to the rows around the capture. The two classes left,
// unrecorded and fallback, watch the capture's own code, not the scene.
static const diff_class_t SELF_TEST_CLASSES[] = {
    CLASS_TEXT_DIFFERS, CLASS_TEXT_EXTRA, CLASS_TEXT_MISSING, CLASS_VIDEO,
    CLASS_MARK_MISSING, CLASS_MARK_EXTRA, CLASS_MARK_KIND,    CLASS_STRIKE,
    CLASS_TICK,         CLASS_HATCH,      CLASS_RIVETS,       CLASS_PAIR,
    CLASS_DOTTED,       CLASS_EMPTY_SLOT, CLASS_CAPTURE,      CLASS_UNCAPTURED,
};
enum {
  SELF_TEST_COUNT = sizeof(SELF_TEST_CLASSES) / sizeof(SELF_TEST_CLASSES[0])
};
// Check boxes and radio buttons, conversion pairs, and a dotted row.
static const int16_t SELF_TEST_MENUS[] = {-MNU_SYSFL, -MNU_CONVM, -MNU_BITS, 0};

static void inject(void) {
  for (int key = 38; key < 38 + SLOTS; key++) {
    char *label =
        labels[(key - 1) * R47_KEYPAD_LABELS_PER_KEY + R47_KEYPAD_LABEL_PRIMARY];
    int32_t *flags = &meta[R47_KEYPAD_META_SCENE_FLAGS_OFFSET + key - 1];
    int32_t *mark = &meta[R47_KEYPAD_META_OVERLAY_STATE_OFFSET + key - 1];
    int32_t *enabled = &meta[R47_KEYPAD_META_KEY_ENABLED_OFFSET + key - 1];
    switch (injected) {
      case CLASS_TEXT_DIFFERS:
        label[0] = label[0] == '~' ? '#' : label[0] != 0 ? '~' : 0;
        break;
      case CLASS_TEXT_EXTRA:
        if (label[0] == 0) {
          strcpy(label, "~");
        }
        break;
      case CLASS_TEXT_MISSING:
        label[0] = 0;
        break;
      case CLASS_VIDEO:
        *flags ^= R47_KEYPAD_SCENE_FLAG_REVERSE_VIDEO;
        break;
      case CLASS_MARK_MISSING:
        *mark = -1;
        break;
      case CLASS_MARK_EXTRA:
        *mark = *mark < 0 ? 0 : *mark;
        break;
      case CLASS_MARK_KIND:
        *mark = *mark < 0 ? *mark : *mark ^ 1;
        break;
      case CLASS_STRIKE:
        *flags ^= R47_KEYPAD_SCENE_FLAG_STRIKE_THROUGH;
        break;
      case CLASS_TICK:
        *flags ^= R47_KEYPAD_SCENE_FLAG_TICK;
        break;
      case CLASS_HATCH:
        *flags ^= R47_KEYPAD_SCENE_FLAG_HATCH;
        break;
      case CLASS_RIVETS:
        *flags ^= R47_KEYPAD_SCENE_FLAG_RIVETS;
        break;
      case CLASS_PAIR:
        *flags ^= R47_KEYPAD_SCENE_FLAG_PAIR_LEFT;
        break;
      case CLASS_EMPTY_SLOT:
        *enabled = !*enabled;
        break;
      default:
        break;
    }
  }
  if (injected == CLASS_DOTTED) {
    meta[R47_KEYPAD_META_SOFTMENU_DOTTED_ROW]++;
  }
}

// Run the fresh state over SELF_TEST_MENUS; the counts land in state 0's.
static void selfTestRun(void) {
  memset(shared->count[0], 0, sizeof(shared->count[0]));
  for (const int16_t *item = SELF_TEST_MENUS; *item != 0; item++) {
    int m = 0;
    while (softmenu[m].menuItem != 0 && softmenu[m].menuItem != *item) {
      m++;
    }
    if (softmenu[m].menuItem == 0) {
      fault("self-test: menu %d is not in softmenu[]", *item);
      continue;
    }
    fflush(NULL);
    pid_t pid = fork();
    if (pid == 0) {
      alarm(MENU_CHILD_SECONDS);
      checkMenu(0, m);
      fflush(NULL);
      _exit(0);
    }
    int status = 0;
    waitpid(pid, &status, 0);
    if (!WIFEXITED(status) || WEXITSTATUS(status) != 0) {
      fault("self-test: menu %d died, status %d", *item, status);
    }
  }
}

static bool selfTest(void) {
  bool passed = true;
  injected = -1;
  selfTestRun();
  for (int c = 0; c < CLASS_COUNT; c++) {
    if (CLASSES[c].enforced && shared->count[0][c] > 0) {
      fprintf(out, "SELF-TEST: with nothing injected, %s counts %ld\n",
              CLASSES[c].name, shared->count[0][c]);
      passed = false;
    }
  }
  for (int i = 0; i < SELF_TEST_COUNT; i++) {
    injected = SELF_TEST_CLASSES[i];
    selfTestRun();
    long caught = shared->count[0][injected];
    fprintf(out, "SELF-TEST %s %s: %ld\n", caught > 0 ? "caught" : "MISSED",
            CLASSES[injected].name, caught);
    passed &= caught > 0;
  }
  injected = -1;
  memset(shared->count[0], 0, sizeof(shared->count[0]));
  memset(shared->examples, 0, sizeof(shared->examples));
  shared->softkeys[0] = 0;
  shared->pages[0] = 0;
  shared->menusLeft[0] = 0;
  return passed && shared->faults == 0;
}

int main(int argc, char **argv) {
  const char *tsvPath = NULL;
  const char *only = NULL;
  for (int i = 1; i < argc; i++) {
    if (strcmp(argv[i], "--tsv") == 0 && i + 1 < argc) {
      tsvPath = argv[++i];
    } else if (strcmp(argv[i], "--state") == 0 && i + 1 < argc) {
      only = argv[++i];
    } else {
      fprintf(stderr, "usage: %s [--tsv <file>] [--state <name>]\n", argv[0]);
      return 2;
    }
  }
  if (!r47_softkey_capture_linked()) {
    fprintf(stderr,
            "FAULT: softmenus.c was built without the softkey capture's "
            "redirect\n");
    return 1;
  }
  tsv = fopen(tsvPath ? tsvPath : "/dev/null", "w");
  if (tsv == NULL) {
    perror(tsvPath);
    return 2;
  }
  fprintf(tsv, "state\tmenu\tname\tfirst\trow\tslot\tupstream\tvideo\tmark\t"
               "strike\ttick\tkeypad\tflags\toverlay\tpress_bits\titem\t"
               "acted\tdotted\tkeypad_dotted\n");
  shared = mmap(NULL, sizeof(*shared), PROT_READ | PROT_WRITE,
                MAP_SHARED | MAP_ANONYMOUS, -1, 0);
  if (shared == MAP_FAILED) {
    perror("mmap");
    return 2;
  }
  memset(shared, 0, sizeof(*shared));

  char runtimeDir[PATH_MAX];
  const char *tmpRoot = getenv("TMPDIR");
  snprintf(runtimeDir, sizeof(runtimeDir), "%s/r47-softkey-parity-XXXXXX",
           tmpRoot && tmpRoot[0] ? tmpRoot : "/tmp");
  if (mkdtemp(runtimeDir) == NULL) {
    perror("mkdtemp");
    return 2;
  }
  r47_native_preinit_path(runtimeDir);
  // The core prints its own trace on stdout: send it to /dev/null, and the
  // report to the stdout the run was given.
  out = fdopen(dup(STDOUT_FILENO), "w");
  if (out == NULL || freopen("/dev/null", "w", stdout) == NULL) {
    perror("stdout");
    return 2;
  }

  fflush(NULL);
  pid_t stalenessPid = fork();
  if (stalenessPid == 0) {
    alarm(MENU_CHILD_SECONDS);
    checkStaleness();
    checkFallback();
    fflush(NULL);
    _exit(0);
  }
  int stalenessStatus = 0;
  waitpid(stalenessPid, &stalenessStatus, 0);
  if (!WIFEXITED(stalenessStatus) || WEXITSTATUS(stalenessStatus) != 0) {
    fault("staleness: the check died, status %d", stalenessStatus);
  }
  bool selfTestPassed = selfTest();

  for (int s = 0; s < STATE_COUNT; s++) {
    if (only != NULL && strcmp(only, STATES[s].name) != 0) {
      continue;
    }
    shared->ran[s] = true;
    if (STATES[s].keys != NULL) {
      fflush(NULL);
      pid_t pid = fork();
      if (pid == 0) {
        alarm(MENU_CHILD_SECONDS);
        runSequence(s);
        fflush(NULL);
        _exit(0);
      }
      int status = 0;
      waitpid(pid, &status, 0);
      if (!WIFEXITED(status) || WEXITSTATUS(status) != 0) {
        fault("%s: the sequence died, status %d", STATES[s].name, status);
      }
      continue;
    }
    for (int m = 0; softmenu[m].menuItem != 0; m++) {
      if (!stateShowsMenu(&STATES[s], softmenu[m].menuItem)) {
        continue;
      }
      fflush(NULL);
      pid_t pid = fork();
      if (pid == 0) {
        alarm(MENU_CHILD_SECONDS);
        checkMenu(s, m);
        fflush(NULL);
        _exit(0);
      }
      int status = 0;
      waitpid(pid, &status, 0);
      if (!WIFEXITED(status) || WEXITSTATUS(status) != 0) {
        fault("%s menu %d: the check died, status %d", STATES[s].name, m,
              status);
      }
    }
  }
  fclose(tsv);

  report();
  bool failed = false;
  for (int c = 0; c < CLASS_COUNT; c++) {
    for (int s = 0; s < STATE_COUNT; s++) {
      failed |= CLASSES[c].enforced && !exempt(c, s) && shared->count[s][c] > 0;
    }
  }
  for (int s = 0; s < STATE_COUNT; s++) {
    if (shared->ran[s] && shared->softkeys[s] == 0) {
      fprintf(out, "FAULT: state %s compared no softkey\n", STATES[s].name);
      failed = true;
    }
  }
  if (shared->faults > 0) {
    fprintf(out, "FAULT: %ld checks failed, died, or did not finish\n",
            shared->faults);
    for (int e = 0; e < shared->faults && e < EXAMPLES; e++) {
      fprintf(out, "    %s\n", shared->fault[e]);
    }
    failed = true;
  }
  if (only == NULL && shared->softkeys[0] < MIN_FRESH_SOFTKEYS) {
    fprintf(out,
            "FAULT: %ld softkeys compared in the fresh calculator, under %d\n",
            shared->softkeys[0], MIN_FRESH_SOFTKEYS);
    failed = true;
  }
  if (!selfTestPassed) {
    fprintf(out, "FAULT: the self-test missed an injected fault\n");
    failed = true;
  }
  fprintf(out, "%s\n", failed ? "FAILED" : "PASSED");
  fflush(out);
  return failed ? 1 : 0;
}
