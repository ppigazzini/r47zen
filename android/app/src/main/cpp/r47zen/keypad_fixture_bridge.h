#ifndef KEYPAD_FIXTURE_BRIDGE_H
#define KEYPAD_FIXTURE_BRIDGE_H

#include "c47.h"

#include <stdbool.h>
#include <stdint.h>

enum {
  R47_KEYPAD_LABEL_CAPACITY = 128,
  R47_KEYPAD_LABEL_PRIMARY = 0,
  R47_KEYPAD_LABEL_F = 1,
  R47_KEYPAD_LABEL_G = 2,
  R47_KEYPAD_LABEL_LETTER = 3,
  R47_KEYPAD_LABEL_AUX = 4,
  R47_KEYPAD_LABELS_PER_KEY = 5,
  R47_KEYPAD_KEY_COUNT = 43,
  R47_KEYPAD_SCENE_CONTRACT_VERSION = 6,
  R47_KEYPAD_META_SHIFT_F = 0,
  R47_KEYPAD_META_SHIFT_G = 1,
  R47_KEYPAD_META_CALC_MODE = 2,
  R47_KEYPAD_META_USER_MODE = 3,
  R47_KEYPAD_META_ALPHA = 4,
  R47_KEYPAD_META_SOFTMENU_ID = 5,
  R47_KEYPAD_META_SOFTMENU_FIRST_ITEM = 6,
  R47_KEYPAD_META_SOFTMENU_ITEM_COUNT = 7,
  R47_KEYPAD_META_SOFTMENU_VISIBLE_ROW = 8,
  R47_KEYPAD_META_SOFTMENU_PAGE = 9,
  R47_KEYPAD_META_SOFTMENU_PAGE_COUNT = 10,
  R47_KEYPAD_META_SOFTMENU_HAS_PREVIOUS = 11,
  R47_KEYPAD_META_SOFTMENU_HAS_NEXT = 12,
  R47_KEYPAD_META_KEY_ENABLED_OFFSET = 13,
  R47_KEYPAD_META_CONTRACT_VERSION =
      R47_KEYPAD_META_KEY_ENABLED_OFFSET + R47_KEYPAD_KEY_COUNT,
  R47_KEYPAD_META_SOFTMENU_DOTTED_ROW = R47_KEYPAD_META_CONTRACT_VERSION + 1,
  R47_KEYPAD_META_FN_PREVIEW_ACTIVE = R47_KEYPAD_META_SOFTMENU_DOTTED_ROW + 1,
  R47_KEYPAD_META_FN_PREVIEW_KEY = R47_KEYPAD_META_FN_PREVIEW_ACTIVE + 1,
  R47_KEYPAD_META_FN_PREVIEW_ROW = R47_KEYPAD_META_FN_PREVIEW_KEY + 1,
  R47_KEYPAD_META_FN_PREVIEW_STATE = R47_KEYPAD_META_FN_PREVIEW_ROW + 1,
  R47_KEYPAD_META_FN_PREVIEW_TIMEOUT_ACTIVE =
      R47_KEYPAD_META_FN_PREVIEW_STATE + 1,
  R47_KEYPAD_META_FN_PREVIEW_RELEASE_EXEC =
      R47_KEYPAD_META_FN_PREVIEW_TIMEOUT_ACTIVE + 1,
  R47_KEYPAD_META_FN_PREVIEW_NOP_OR_EXECUTED =
      R47_KEYPAD_META_FN_PREVIEW_RELEASE_EXEC + 1,
  R47_KEYPAD_META_STYLE_ROLE_OFFSET =
      R47_KEYPAD_META_FN_PREVIEW_NOP_OR_EXECUTED + 1,
  R47_KEYPAD_META_LABEL_ROLE_OFFSET =
      R47_KEYPAD_META_STYLE_ROLE_OFFSET + R47_KEYPAD_KEY_COUNT,
  R47_KEYPAD_META_LAYOUT_CLASS_OFFSET =
      R47_KEYPAD_META_LABEL_ROLE_OFFSET + R47_KEYPAD_KEY_COUNT,
  R47_KEYPAD_META_SCENE_FLAGS_OFFSET =
      R47_KEYPAD_META_LAYOUT_CLASS_OFFSET + R47_KEYPAD_KEY_COUNT,
  R47_KEYPAD_META_OVERLAY_STATE_OFFSET =
      R47_KEYPAD_META_SCENE_FLAGS_OFFSET + R47_KEYPAD_KEY_COUNT,
  R47_KEYPAD_META_SHOW_VALUE_OFFSET =
      R47_KEYPAD_META_OVERLAY_STATE_OFFSET + R47_KEYPAD_KEY_COUNT,
  R47_KEYPAD_META_LENGTH =
      R47_KEYPAD_META_SHOW_VALUE_OFFSET + R47_KEYPAD_KEY_COUNT,
  // Bits of a key's R47_KEYPAD_META_SCENE_FLAGS_OFFSET lane; KeypadSnapshot.kt
  // decodes the same bits as SCENE_FLAG_*.
  R47_KEYPAD_SCENE_FLAG_SOFTKEY = 1 << 0,
  R47_KEYPAD_SCENE_FLAG_REVERSE_VIDEO = 1 << 1,
  R47_KEYPAD_SCENE_FLAG_TOP_LINE = 1 << 2,
  R47_KEYPAD_SCENE_FLAG_BOTTOM_LINE = 1 << 3,
  R47_KEYPAD_SCENE_FLAG_SHOW_CB = 1 << 4,
  R47_KEYPAD_SCENE_FLAG_SHOW_TEXT = 1 << 5,
  R47_KEYPAD_SCENE_FLAG_SHOW_VALUE = 1 << 6,
  R47_KEYPAD_SCENE_FLAG_STRIKE_OUT = 1 << 7,
  R47_KEYPAD_SCENE_FLAG_STRIKE_THROUGH = 1 << 8,
  R47_KEYPAD_SCENE_FLAG_MENU = 1 << 9,
  R47_KEYPAD_SCENE_FLAG_PREVIEW_TARGET = 1 << 10,
  R47_KEYPAD_SCENE_FLAG_DOTTED_ROW = 1 << 11,
  // What upstream drew on a softkey besides its text and mark, as
  // softkey_capture.h records it: the tick over a key whose double press is
  // blocked or on the stopwatch's top row, the diagonal hatch of
  // diagonalsOnTop, ASSIGN's corner rivets, the half of a conversion pair the
  // key is, and the double divider of a configured pair.
  R47_KEYPAD_SCENE_FLAG_TICK = 1 << 12,
  R47_KEYPAD_SCENE_FLAG_HATCH = 1 << 13,
  R47_KEYPAD_SCENE_FLAG_RIVETS = 1 << 14,
  R47_KEYPAD_SCENE_FLAG_PAIR_LEFT = 1 << 15,
  R47_KEYPAD_SCENE_FLAG_PAIR_RIGHT = 1 << 16,
  R47_KEYPAD_SCENE_FLAG_DOUBLE_DIVIDER = 1 << 17,
  // Upstream drew the key's strikes in the LCD's light ink, not its dark ink.
  R47_KEYPAD_SCENE_FLAG_STRIKE_LIGHT_INK = 1 << 18,
};

void r47_native_preinit_path(const char *path);
void r47_init_runtime(void);
bool r47_runtime_ready(void);
void r47_force_refresh(void);
void r47_send_sim_key(const char *keyId, bool isFn, bool isRelease);
bool r47_paste_number(const char *tokens);
void r47_fill_keyboard_state(int32_t *fill);
void r47_get_keypad_meta(int32_t *fill, bool isDynamic);
bool r47_try_copy_app_keypad_snapshot(
    int32_t *fill,
    char labels[R47_KEYPAD_KEY_COUNT * R47_KEYPAD_LABELS_PER_KEY]
               [R47_KEYPAD_LABEL_CAPACITY],
    int32_t mainKeyDynamicMode);
void r47_get_keypad_labels(
    char labels[R47_KEYPAD_KEY_COUNT * R47_KEYPAD_LABELS_PER_KEY]
               [R47_KEYPAD_LABEL_CAPACITY],
    bool isDynamic);
// Softkeys that showed their menu entry since startup because a draw put a
// menu on the rows and the softkey capture recorded no string of it;
// run_softkey_parity_contract.sh fails on any. Calculator thread only.
uint32_t r47_keypad_softkey_fallbacks(void);
// Copy the packed LCD snapshot into dst, SCREEN_HEIGHT * LCD_ROW_SIZE_BYTES
// bytes, and clear its row flags; false before r47_runtime_ready() or while the
// core holds the snapshot lock. getPackedDisplayBuffer's whole native half.
bool r47_try_take_packed_display(uint8_t *dst);
uint64_t r47_get_host_lcd_refresh_count(void);
void r47_reset_host_lcd_refresh_count(void);

#endif
