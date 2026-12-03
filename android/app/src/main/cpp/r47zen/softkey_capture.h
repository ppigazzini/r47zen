// What upstream's softkey code last drew on the three softkey rows, recorded
// as it drew it: softkey_capture.c says how.
#ifndef R47_SOFTKEY_CAPTURE_H
#define R47_SOFTKEY_CAPTURE_H

#include <stdbool.h>
#include <stdint.h>

enum {
  R47_SOFTKEY_CAPTURE_ROWS = 3,
  R47_SOFTKEY_CAPTURE_SLOTS = 6,
  // A row of three conversion pairs draws twelve strings.
  R47_SOFTKEY_CAPTURE_ROW_RUNS = 24,
  R47_SOFTKEY_CAPTURE_TEXT_BYTES = 64,
  R47_SOFTKEY_CAPTURE_NO_MARK = -1,
  R47_SOFTKEY_CAPTURE_PAIR_LEFT = 1,
  R47_SOFTKEY_CAPTURE_PAIR_RIGHT = 2,
  // The ink of a strike or hatch, as bits: both when a key got both.
  R47_SOFTKEY_CAPTURE_INK_BLACK = 1,
  R47_SOFTKEY_CAPTURE_INK_WHITE = 2,
};

// One string drawn on a row, in the core's own encoding.
typedef struct {
  char text[R47_SOFTKEY_CAPTURE_TEXT_BYTES];
  int16_t x, end; // the first column, and the column after the last
  uint8_t slot;   // the key it belongs to, 0 to 5
  uint8_t video;  // videoMode_t
  bool compressed;
} r47_softkey_run_t;

// What upstream drew on one key besides its strings.
typedef struct {
  // Drawn by the last softkey draw, and not cleared since: fills outside a
  // softkey draw covered the key's full height, over all its columns. A draw
  // that covers the key without a fill, such as the ASN browser's key grid,
  // leaves it shown.
  bool shown;
  int8_t mark; // RB_FALSE to MB_TRUE, or R47_SOFTKEY_CAPTURE_NO_MARK
  // The ink of each, or 0: a strike-through, a strike-out, and the diagonal
  // hatch of diagonalsOnTop.
  uint8_t strikeThrough, strikeOut, hatch;
  bool tick;          // a blocked double press, or the stopwatch's top row
  uint8_t rivets;     // ASSIGN's corner rivets
  uint8_t pair;       // R47_SOFTKEY_CAPTURE_PAIR_*, or 0
  bool doubleDivider; // a pair drawn with a double middle line
} r47_softkey_key_t;

typedef struct {
  uint8_t runCount;
  r47_softkey_run_t runs[R47_SOFTKEY_CAPTURE_ROW_RUNS]; // in draw order
  r47_softkey_key_t keys[R47_SOFTKEY_CAPTURE_SLOTS];
} r47_softkey_row_t;

typedef struct {
  r47_softkey_row_t rows[R47_SOFTKEY_CAPTURE_ROWS]; // 0 unshifted, 1 f, 2 g
  int8_t dottedRow; // the row upstream drew a dotted top line over, or -1
  // The last softkey draw filled on the rows. Upstream clears them before it
  // draws a menu there; a draw that leaves the menu off, in a browser, on the
  // blank base menu, or in SHOW, fills nothing there.
  bool filledRows;
  uint32_t generation; // counts the softkey draws
  // Strings the capture could not hold, cut or dropped, since startup.
  // run_softkey_parity_contract.sh fails if upstream's softkeys make one.
  uint32_t overflows;
} r47_softkey_capture_t;

// The capture, written on the calculator thread during the core's draw; read
// it on that thread.
const r47_softkey_capture_t *r47_softkey_capture(void);

// True when softmenus.c was built with softkey_capture_redirect.h, so the
// capture records; a build without it links, but records nothing.
bool r47_softkey_capture_linked(void);

// hal/lcd.c reports every fill and screen clear, so the capture can tell
// which keys a fill outside a softkey draw cleared.
void r47_softkey_capture_note_fill(uint32_t x, uint32_t y, uint32_t dx,
                                   uint32_t dy);

#endif // R47_SOFTKEY_CAPTURE_H
