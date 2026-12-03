// Host regression guard for the hal/lcd.c contracts: the keypad re-read a screen
// write asks for, the bitblt24 blit semantics the upstream core relies on, the
// lcd_buffer polarity those semantics are stated in, and the packed-row change
// detection the Kotlin consumer trusts, and the fills and clears the softkey
// capture hears of.
//
// The calculator thread publishes the keypad/softkey snapshot only when it was
// marked dirty. Dynamic softmenus -- notably the EQN editor (MNU_EQN) -- rebuild
// their softkey labels on the screen-refresh path (refreshScreen -> LCD_write_line)
// with no key event at the instant the labels change. So LCD_write_line MUST mark
// it dirty; decoupling that leaves the EQN softkeys stale (wrong buttons). This test
// fails if that refresh coupling is removed.
//
// Built and run on the Linux host by run_keypad_generation_contract.sh; no
// emulator or device is required.

#include <pthread.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

// The repo-owned HAL header, by a path relative to this file: the staged
// upstream tree also has a hal/lcd.h, and it comes first on the include path.
#include "../../android/app/src/main/cpp/r47zen/hal/lcd.h"

// hal/lcd.c calls these in keypad_scene.c; the test counts the marks.
static uint32_t keypadDirtyMarks = 0;
void r47_keypad_mark_dirty(void) { keypadDirtyMarks++; }
void r47_keypad_publish_if_due(void) {}
void fnScreenDump(uint16_t unused) { (void)unused; }

// hal/lcd.c reports each fill and clear to softkey_capture.c, which takes a
// key out of its capture when fills clear it; the test keeps the last report.
static uint32_t noted[4];
static uint32_t notes = 0;
void r47_softkey_capture_note_fill(uint32_t x, uint32_t y, uint32_t dx,
                                   uint32_t dy) {
  noted[0] = x;
  noted[1] = y;
  noted[2] = dx;
  noted[3] = dy;
  notes++;
}

extern void init_lcd_buffers(void);
extern void LCD_write_line(uint8_t *line_buf);

// Normally provided by android_runtime.c; defined here so the test can link
// against hal/lcd.c alone without pulling in the whole core.
int16_t screenStride = 400;
uint8_t *lcd_buffer = NULL;

// --- bitblt24 blit semantics and lcd_buffer polarity ------------------------
//
// hal/lcd.c implements the upstream bitblt24 contract of src/c47/hal/lcd.h, on
// the lcd_buffer polarity of the upstream simulator HALs (c47-gtk/hal/lcd.c and
// testSuite/hal/lcd.c). Upstream 1560394c moved both onto the DMCP convention:
// a 1 bit is a white pixel and a 0 bit a dark one. BLT_OR draws val's 1 bits
// dark, BLT_ANDN draws them white, and the `fill` argument decides what happens
// to val's 0 bits:
//
//   BLT_NONE - only the pixels where val has a 1 are written.
//   BLT_SET  - the pixels where val has a 0 are written as well: the dx columns
//              are written white before BLT_OR and dark before BLT_ANDN.
//
// Neither half is visible to a build, since every signature is unchanged.
// Upstream 492298ff produced the first caller that depends on BLT_SET,
// softmenus.c drawKeyFrame, and the older Android reading replaced srcbits
// outright, which drew no softkey frame at all. 1560394c produced the first
// core code that writes lcd_buffer bytes itself rather than through bitblt24:
// the function-name box in screen.c clears a bit for a dark pixel
// (lineSetBlackPixel) and sets one for white (lineSetWhiteRange). On the older
// polarity that box drew inverted, and nothing drawn through bitblt24 alone
// could show it, because swapping the two ops and the reader cancels out.
//
// Asserted by dark-pixel population over the whole row, so the checks stay
// valid independently of the Android column mirroring inside bitblt24.

// A row's pixel bytes: two header bytes, then these 50. SCREEN_WIDTH comes
// from the upstream src/c47/defines.h, so the widths are kept local and checked
// against LCD_ROW_SIZE_BYTES, the stride hal/lcd.h owns.
#define ROW_DATA_OFFSET 2u
#define ROW_DATA_BYTES 50u
#define SCREEN_WIDTH_PX 400
#define SCREEN_HEIGHT_PX 240
_Static_assert(ROW_DATA_OFFSET + ROW_DATA_BYTES == LCD_ROW_SIZE_BYTES,
               "a packed row is two header bytes and the pixel bytes");
_Static_assert(ROW_DATA_BYTES * 8u == SCREEN_WIDTH_PX,
               "a packed row holds one bit per pixel of a scanline");

// Upstream src/c47/hal/lcd.h: blt_op_t, blt_fill_t, and the two lcd_fill_rect
// values, whose names say the opposite of what they fill.
#define BLT_OR 0
#define BLT_ANDN 1
#define BLT_XOR 2
#define BLT_NONE 0
#define BLT_SET 1
#define LCD_SET_VALUE 0
#define LCD_EMPTY_VALUE 255

extern void bitblt24(uint32_t x, uint32_t dx, uint32_t y, uint32_t val,
                     int blt_op, int fill);
extern void lcd_fill_rect(uint32_t x, uint32_t y, uint32_t dx, uint32_t dy,
                          int val);
extern void lcd_clear_buf(void);
extern bool lcd_buffer_pixel_on(uint32_t x, uint32_t y);
extern uint8_t *packedDisplayBuffer;
extern pthread_mutex_t packedDisplayMutex;
extern _Atomic uint32_t packedDisplayGeneration;

#define ROW_STRIDE LCD_ROW_SIZE_BYTES

// Row 0 only; the dirty flag and row-index header bytes are left untouched.
static void fill_row(uint8_t value) {
  memset(lcd_buffer + ROW_DATA_OFFSET, value, ROW_DATA_BYTES);
}

static int count_zero_bits(const uint8_t *bytes) {
  int bits = 0;
  for (unsigned int i = 0; i < ROW_DATA_BYTES; i++) {
    for (uint8_t byte = (uint8_t)~bytes[i]; byte; byte >>= 1) {
      bits += byte & 1u;
    }
  }
  return bits;
}

static int expect_dark_pixels(const char *what, int expected) {
  const int actual = count_zero_bits(lcd_buffer + ROW_DATA_OFFSET);
  if (actual != expected) {
    fprintf(stderr, "FAIL: %s: expected %d dark pixel(s) in the row, got %d\n",
            what, expected, actual);
    return 1;
  }
  printf("OK: %s (%d dark pixel(s))\n", what, actual);
  return 0;
}

static int check_bitblt24_fill_semantics(void) {
  const uint32_t dx = 24u;
  int failures = 0;

  // BLT_OR + BLT_SET writes the dx columns white first, so val == 0 blanks
  // them. The pre-492298ff reading left the row untouched here.
  fill_row(0x00u);
  bitblt24(0u, dx, 0u, 0u, BLT_OR, BLT_SET);
  failures |= expect_dark_pixels("BLT_OR with BLT_SET whitens the dx columns",
                                 SCREEN_WIDTH_PX - (int)dx);

  // BLT_ANDN + BLT_SET writes the dx columns dark first, so val == 0 leaves
  // them dark. The pre-492298ff reading left the row untouched here too.
  fill_row(0xFFu);
  bitblt24(0u, dx, 0u, 0u, BLT_ANDN, BLT_SET);
  failures |= expect_dark_pixels("BLT_ANDN with BLT_SET darkens the dx columns",
                                 (int)dx);

  // BLT_SET must not widen a partial value: only val's 1 bits are drawn dark
  // over the whitened columns, so an alternating pattern darkens exactly half.
  fill_row(0x00u);
  bitblt24(0u, dx, 0u, 0xAAAAAAu, BLT_OR, BLT_SET);
  failures |= expect_dark_pixels("BLT_OR with BLT_SET writes val's 0 bits white",
                                 SCREEN_WIDTH_PX - (int)dx / 2);

  // BLT_NONE is the untouched half of the contract: only val's 1 bits are
  // written, the 0 bits leave the destination alone.
  fill_row(0xFFu);
  bitblt24(0u, dx, 0u, 0xFFFFFFu, BLT_OR, BLT_NONE);
  failures |= expect_dark_pixels("BLT_OR with BLT_NONE darkens only val's 1 bits",
                                 (int)dx);

  // "Value of fill doesn't apply for BLT_XOR" -- both fills must agree.
  fill_row(0xFFu);
  bitblt24(0u, dx, 0u, 0xFFFFFFu, BLT_XOR, BLT_SET);
  failures |= expect_dark_pixels("BLT_XOR ignores BLT_SET", (int)dx);

  // lcd_fill_rect maps LCD_SET_VALUE to BLT_ANDN and so fills white, and
  // LCD_EMPTY_VALUE to BLT_OR and so fills dark. Every upstream eraser passes
  // LCD_SET_VALUE, so reading the names literally blacks out the screen.
  fill_row(0x00u);
  lcd_fill_rect(0u, 0u, SCREEN_WIDTH_PX, 1u, LCD_SET_VALUE);
  failures |= expect_dark_pixels("lcd_fill_rect with LCD_SET_VALUE fills white",
                                 0);
  lcd_fill_rect(0u, 0u, SCREEN_WIDTH_PX, 1u, LCD_EMPTY_VALUE);
  failures |= expect_dark_pixels("lcd_fill_rect with LCD_EMPTY_VALUE fills dark",
                                 SCREEN_WIDTH_PX);

  return failures;
}

static int check_polarity(void) {
  int failures = 0;

  // A cleared screen is white: lcd_clear_buf writes 0xFF, and no pixel of it
  // may read as on through the accessor the screen and menu dumps use.
  lcd_clear_buf();
  int on = 0;
  for (uint32_t y = 0; y < SCREEN_HEIGHT_PX; y++) {
    for (uint32_t x = 0; x < SCREEN_WIDTH_PX; x++) {
      on += lcd_buffer_pixel_on(x, y) ? 1 : 0;
    }
  }
  if (on != 0) {
    fprintf(stderr,
            "FAIL: lcd_clear_buf left %d pixel(s) reading as on; a 1 bit must "
            "be white\n",
            on);
    failures |= 1;
  } else {
    printf("OK: lcd_clear_buf leaves every pixel off\n");
  }

  // A byte written directly, the way screen.c lineSetBlackPixel does, reads as
  // on where its bit is 0. Byte 2 holds the rightmost eight columns (the row is
  // mirrored), so clearing its low bit darkens x = SCREEN_WIDTH - 1.
  lcd_buffer[ROW_DATA_OFFSET] &= (uint8_t)~1u;
  if (!lcd_buffer_pixel_on(SCREEN_WIDTH_PX - 1u, 0u) ||
      lcd_buffer_pixel_on(SCREEN_WIDTH_PX - 2u, 0u)) {
    fprintf(stderr,
            "FAIL: a cleared lcd_buffer bit did not read as the one dark "
            "pixel at x = %d\n",
            SCREEN_WIDTH_PX - 1);
    failures |= 1;
  } else {
    printf("OK: a cleared lcd_buffer bit reads as a dark pixel\n");
  }

  // The packed snapshot handed to Kotlin keeps a 1 bit as a dark pixel, which
  // is what PackedLcdRaster paints as text, so LCD_write_line inverts.
  // lcd_buffer row 0 carries row id SCREEN_HEIGHT - 1 and lands in snapshot
  // row 0.
  bitblt24(0u, 24u, 0u, 0xFFFFFFu, BLT_OR, BLT_NONE);
  lcd_buffer[0] = 1u;
  LCD_write_line(lcd_buffer);
  const int dark = count_zero_bits(lcd_buffer + ROW_DATA_OFFSET);
  const int packed_set =
      ROW_DATA_BYTES * 8 - count_zero_bits(packedDisplayBuffer + ROW_DATA_OFFSET);
  if (packed_set != dark) {
    fprintf(stderr,
            "FAIL: the packed snapshot row has %d set bit(s) for %d dark "
            "pixel(s); LCD_write_line must invert\n",
            packed_set, dark);
    failures |= 1;
  } else {
    printf("OK: LCD_write_line packs %d dark pixel(s) as set bits\n", dark);
  }

  return failures;
}

// --- packed-row change detection and the snapshot take ----------------------
//
// LCD_write_line alone tells a changed row from one the core rewrote unchanged,
// so it alone sets a packed row's flag and bumps packedDisplayGeneration;
// PackedLcdRaster decodes every flagged row without comparing. A flag on an
// unchanged row costs a JNI copy and a decode, and a missing flag on a changed
// row leaves the LCD stale. lcd_try_take_packed_snapshot is the consumer's half:
// it hands over every row, flagged or not, and clears the flags it delivered.

static uint8_t taken[SCREEN_HEIGHT_PX * ROW_STRIDE];

static bool all_packed_rows_flagged(void) {
  for (unsigned int row = 0; row < SCREEN_HEIGHT_PX; row++) {
    if (packedDisplayBuffer[row * ROW_STRIDE] != 1u) {
      return false;
    }
  }
  return true;
}

static bool any_packed_row_flagged(void) {
  for (unsigned int row = 0; row < SCREEN_HEIGHT_PX; row++) {
    if (packedDisplayBuffer[row * ROW_STRIDE] != 0u) {
      return true;
    }
  }
  return false;
}

// Run straight after init_lcd_buffers, before any row is written.
static int check_first_frame_flags(void) {
  if (!all_packed_rows_flagged()) {
    fprintf(stderr, "FAIL: init_lcd_buffers did not flag every packed row\n");
    return 1;
  }
  printf("OK: init_lcd_buffers flags every packed row for the first copy\n");
  return 0;
}

// Run after check_polarity, which leaves lcd_buffer row 0 published.
static int check_packed_change_detection(void) {
  int failures = 0;

  if (!lcd_try_take_packed_snapshot(taken)) {
    fprintf(stderr, "FAIL: lcd_try_take_packed_snapshot refused a free lock\n");
    return 1;
  }
  uint32_t before = packedDisplayGeneration;
  lcd_buffer[0] = 1u;
  LCD_write_line(lcd_buffer);
  if (packedDisplayBuffer[0] != 0u || packedDisplayGeneration != before) {
    fprintf(stderr,
            "FAIL: LCD_write_line flagged a row whose pixels did not change\n");
    failures |= 1;
  } else {
    printf("OK: an unchanged row stays unflagged\n");
  }

  lcd_buffer[ROW_DATA_OFFSET] ^= 0x01u;
  lcd_buffer[0] = 1u;
  LCD_write_line(lcd_buffer);
  if (packedDisplayBuffer[0] != 1u || packedDisplayGeneration == before) {
    fprintf(stderr, "FAIL: LCD_write_line did not flag a changed row\n");
    failures |= 1;
  } else {
    printf("OK: a changed row is flagged and bumps packedDisplayGeneration\n");
  }

  return failures;
}

static int check_snapshot_take(void) {
  int failures = 0;

  // A held lock refuses the take and leaves both buffers alone.
  memset(taken, 0xA5, sizeof(taken));
  pthread_mutex_lock(&packedDisplayMutex);
  const bool took_while_held = lcd_try_take_packed_snapshot(taken);
  pthread_mutex_unlock(&packedDisplayMutex);
  if (took_while_held || taken[0] != 0xA5u || !any_packed_row_flagged()) {
    fprintf(stderr,
            "FAIL: lcd_try_take_packed_snapshot copied or cleared while the "
            "core held packedDisplayMutex\n");
    failures |= 1;
  } else {
    printf("OK: a held snapshot lock refuses the take\n");
  }

  // A free lock hands over every row, flagged or not, then clears the flags.
  uint8_t expected[sizeof(taken)];
  memcpy(expected, packedDisplayBuffer, sizeof(expected));
  if (!lcd_try_take_packed_snapshot(taken) ||
      memcmp(taken, expected, sizeof(taken)) != 0 ||
      any_packed_row_flagged()) {
    fprintf(stderr,
            "FAIL: lcd_try_take_packed_snapshot did not copy the whole "
            "snapshot and clear every row flag\n");
    failures |= 1;
  } else {
    printf("OK: the take copies every row and clears every flag\n");
  }

  if (lcd_try_take_packed_snapshot(NULL)) {
    fprintf(stderr, "FAIL: lcd_try_take_packed_snapshot accepted a NULL dst\n");
    failures |= 1;
  }

  return failures;
}

// --- packed wire format ------------------------------------------------------
//
// One dark pixel drawn at (x, y) through bitblt24 must reach the packed
// snapshot at row y, pixel byte (ROW_DATA_BYTES - 1 - x / 8), bit mask
// (0x80 >> x % 8), and nowhere else in that row. PackedLcdRaster decodes by the
// same rule (R47LcdContract on the Kotlin side), so a change to either half
// fails here or in PackedLcdRasterTest, never in neither.

static int check_packed_pixel_position(void) {
  static const uint32_t xs[] = {0u, 1u, 7u, 8u, 199u, 392u, 399u};
  static const uint32_t ys[] = {0u, 137u, 239u};
  int failures = 0;
  for (size_t yi = 0; yi < sizeof(ys) / sizeof(ys[0]); yi++) {
    const uint32_t y = ys[yi];
    uint8_t *line = lcd_buffer + y * ROW_STRIDE;
    for (size_t xi = 0; xi < sizeof(xs) / sizeof(xs[0]); xi++) {
      const uint32_t x = xs[xi];
      memset(line + ROW_DATA_OFFSET, 0xFF, ROW_DATA_BYTES);
      bitblt24(x, 1u, y, 1u, BLT_OR, BLT_NONE);
      LCD_write_line(line);
      const uint8_t *packed = packedDisplayBuffer + y * ROW_STRIDE + ROW_DATA_OFFSET;
      const unsigned int byte_index = ROW_DATA_BYTES - 1u - x / 8u;
      const uint8_t mask = (uint8_t)(0x80u >> (x % 8u));
      int stray = 0;
      for (unsigned int b = 0; b < ROW_DATA_BYTES; b++) {
        const uint8_t want = (b == byte_index) ? mask : 0u;
        stray += packed[b] != want;
      }
      if (!lcd_buffer_pixel_on(x, y) || stray != 0) {
        fprintf(stderr,
                "FAIL: a dark pixel at (%u, %u) is not alone at packed byte %u "
                "mask 0x%02x\n",
                (unsigned int)x, (unsigned int)y, byte_index, mask);
        failures |= 1;
      }
    }
    memset(line + ROW_DATA_OFFSET, 0xFF, ROW_DATA_BYTES);
    LCD_write_line(line);
  }
  if (failures == 0) {
    printf("OK: a dark pixel at (x, y) packs to byte %u - x / 8, mask 0x80 >> "
           "x %% 8, of row y\n",
           ROW_DATA_BYTES - 1u);
  }
  return failures;
}

// lcd_fill_rect reports the rectangle it filled, lcd_clear_buf the whole
// screen, and a fill lcd_fill_rect refuses, past the screen, reports nothing:
// the softkey capture would otherwise keep a key a browser cleared, or drop
// one nothing cleared.
static int check_capture_reports(void) {
  const uint32_t before = notes;
  lcd_fill_rect(5, 171, 10, 20, LCD_SET_VALUE);
  if (notes != before + 1 || noted[0] != 5 || noted[1] != 171 ||
      noted[2] != 10 || noted[3] != 20) {
    fprintf(stderr, "FAIL: lcd_fill_rect did not report the rectangle it "
                    "filled to the softkey capture\n");
    return 1;
  }
  lcd_fill_rect(395, 0, 10, 1, LCD_SET_VALUE);
  if (notes != before + 1) {
    fprintf(stderr, "FAIL: lcd_fill_rect reported a fill it refused\n");
    return 1;
  }
  lcd_clear_buf();
  if (notes != before + 2 || noted[0] != 0 || noted[1] != 0 ||
      noted[2] != SCREEN_WIDTH_PX || noted[3] != SCREEN_HEIGHT_PX) {
    fprintf(stderr, "FAIL: lcd_clear_buf did not report the whole screen to "
                    "the softkey capture\n");
    return 1;
  }
  printf("OK: lcd_fill_rect and lcd_clear_buf report to the softkey capture\n");
  return 0;
}

int main(void) {
  init_lcd_buffers();
  if (lcd_buffer == NULL) {
    fprintf(stderr, "FAIL: init_lcd_buffers did not allocate lcd_buffer\n");
    return 1;
  }

  if (check_first_frame_flags() != 0) {
    return 1;
  }

  const uint32_t before = keypadDirtyMarks;

  // Refresh one row, exactly as the upstream refresh path does for a changed
  // line. This must invalidate the keypad snapshot for the consumer.
  lcd_buffer[0] = 1u;  // mark row 0 dirty
  LCD_write_line(lcd_buffer);

  if (keypadDirtyMarks == before) {
    fprintf(stderr,
            "FAIL: LCD_write_line did not mark the keypad dirty. EQN and other "
            "dynamic softkeys would go stale.\n");
    return 1;
  }

  printf("OK: LCD_write_line marked the keypad dirty\n");

  return check_bitblt24_fill_semantics() | check_polarity() |
         check_packed_change_detection() | check_snapshot_take() |
         check_packed_pixel_position() | check_capture_reports();
}
