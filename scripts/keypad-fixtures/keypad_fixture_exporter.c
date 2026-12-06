#include "keypad_fixture_bridge.h"

#include <errno.h>
#include <limits.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

typedef struct {
  const char *name;
  const char *description;
  // The main-key label mode the scene is resolved in, as the app resolves it.
  int32_t mode;
  bool (*apply)(void);
} scenario_definition_t;

typedef struct {
  int32_t meta[R47_KEYPAD_META_LENGTH];
  char labels[R47_KEYPAD_KEY_COUNT * R47_KEYPAD_LABELS_PER_KEY]
             [R47_KEYPAD_LABEL_CAPACITY];
} scenario_capture_t;

// The name MainKeyDynamicMode stores a label mode under; the core reads any
// other code as ON.
static const char *label_mode_name(int32_t mode) {
  switch (mode) {
  case R47_KEYPAD_MAIN_LABEL_MODE_ALPHA:
    return "alpha";
  case R47_KEYPAD_MAIN_LABEL_MODE_USER:
    return "user";
  case R47_KEYPAD_MAIN_LABEL_MODE_OFF:
    return "off";
  default:
    return "on";
  }
}

static void usage(const char *argv0) {
  fprintf(stderr, "Usage: %s --output-dir <dir> --upstream-commit <sha>\n",
          argv0);
}

static bool ensure_directory(const char *path) {
  struct stat st;
  if (stat(path, &st) == 0) {
    return S_ISDIR(st.st_mode);
  }
  if (mkdir(path, 0777) == 0) {
    return true;
  }
  return errno == EEXIST;
}

static void json_write_string(FILE *stream, const char *value) {
  const unsigned char *cursor = (const unsigned char *)(value ? value : "");
  fputc('"', stream);
  while (*cursor != 0) {
    switch (*cursor) {
    case '\\':
      fputs("\\\\", stream);
      break;
    case '"':
      fputs("\\\"", stream);
      break;
    case '\n':
      fputs("\\n", stream);
      break;
    case '\r':
      fputs("\\r", stream);
      break;
    case '\t':
      fputs("\\t", stream);
      break;
    default:
      if (*cursor < 0x20) {
        fprintf(stream, "\\u%04x", (unsigned int)*cursor);
      } else {
        fputc(*cursor, stream);
      }
      break;
    }
    cursor++;
  }
  fputc('"', stream);
}

static bool write_scene_file(const char *output_dir,
                             const scenario_definition_t *scenario,
                             const scenario_capture_t *capture) {
  char file_path[PATH_MAX];
  FILE *stream;

  snprintf(file_path, sizeof(file_path), "%s/%s.json", output_dir,
           scenario->name);
  stream = fopen(file_path, "w");
  if (stream == NULL) {
    fprintf(stderr, "ERROR: Failed to open %s for writing\n", file_path);
    return false;
  }

  fprintf(stream, "{\n");
  fprintf(stream, "  \"name\": ");
  json_write_string(stream, scenario->name);
  fprintf(stream, ",\n  \"description\": ");
  json_write_string(stream, scenario->description);
  fprintf(stream, ",\n  \"mode\": ");
  json_write_string(stream, label_mode_name(scenario->mode));
  fprintf(stream, ",\n");
  fprintf(stream, "  \"meta\": [");
  for (int index = 0; index < R47_KEYPAD_META_LENGTH; index++) {
    fprintf(stream, "%s%d", index == 0 ? "" : ", ", capture->meta[index]);
  }
  fprintf(stream, "],\n  \"labels\": [\n");
  for (int index = 0; index < R47_KEYPAD_KEY_COUNT * R47_KEYPAD_LABELS_PER_KEY;
       index++) {
    fprintf(stream, "    ");
    json_write_string(stream, capture->labels[index]);
    fprintf(stream, "%s\n",
            index + 1 == R47_KEYPAD_KEY_COUNT * R47_KEYPAD_LABELS_PER_KEY
                ? ""
                : ",");
  }
  fprintf(stream, "  ]\n}\n");
  fclose(stream);
  return true;
}

static bool write_manifest(const char *output_dir, const char *upstream_commit,
                           const scenario_definition_t *scenarios,
                           size_t scenario_count) {
  char file_path[PATH_MAX];
  FILE *stream;

  snprintf(file_path, sizeof(file_path), "%s/manifest.json", output_dir);
  stream = fopen(file_path, "w");
  if (stream == NULL) {
    fprintf(stderr, "ERROR: Failed to open %s for writing\n", file_path);
    return false;
  }

  fprintf(stream, "{\n");
  fprintf(stream, "  \"upstreamCommit\": ");
  json_write_string(stream, upstream_commit);
  fprintf(stream,
          ",\n  \"metaLength\": %d,\n"
          "  \"keyCount\": %d,\n"
          "  \"labelsPerKey\": %d,\n"
          "  \"scenarios\": [\n",
          R47_KEYPAD_META_LENGTH, R47_KEYPAD_KEY_COUNT,
          R47_KEYPAD_LABELS_PER_KEY);

  for (size_t index = 0; index < scenario_count; index++) {
    fprintf(stream, "    {\"name\": ");
    json_write_string(stream, scenarios[index].name);
    fprintf(stream, ", \"file\": ");
    char file_name[128];
    snprintf(file_name, sizeof(file_name), "%s.json", scenarios[index].name);
    json_write_string(stream, file_name);
    fprintf(stream, ", \"description\": ");
    json_write_string(stream, scenarios[index].description);
    fprintf(stream, "}%s\n", index + 1 == scenario_count ? "" : ",");
  }

  fprintf(stream, "  ]\n}\n");
  fclose(stream);
  return true;
}

static bool refresh_after_state_change(void) {
  r47_force_refresh();
  return true;
}

static bool apply_default_keypad(void) { return true; }

static bool apply_shift_f_preview(void) {
  shiftF = true;
  shiftG = false;
  return refresh_after_state_change();
}

static bool apply_shift_g_preview(void) {
  shiftF = false;
  shiftG = true;
  return refresh_after_state_change();
}

static bool apply_alpha_upper(void) {
  shiftF = false;
  shiftG = false;
  catalog = CATALOG_NONE;
  tam.mode = 0;
  tam.alpha = false;
  previousCalcMode = CM_NORMAL;
  calcMode = CM_AIM;
  alphaCase = AC_UPPER;
  showSoftmenu(-MNU_ALPHA);
  return refresh_after_state_change();
}

static bool apply_alpha_lower(void) {
  shiftF = false;
  shiftG = false;
  catalog = CATALOG_NONE;
  tam.mode = 0;
  tam.alpha = false;
  previousCalcMode = CM_NORMAL;
  calcMode = CM_AIM;
  alphaCase = AC_LOWER;
  showSoftmenu(-MNU_ALPHA);
  return refresh_after_state_change();
}

static bool apply_alpha_prog_transition(void) {
  shiftF = false;
  shiftG = false;
  catalog = CATALOG_NONE;
  tam.mode = 0;
  tam.alpha = false;
  previousCalcMode = CM_AIM;
  calcMode = CM_ASSIGN;
  alphaCase = AC_UPPER;
  showSoftmenu(-MNU_ALPHA);
  return refresh_after_state_change();
}

static bool apply_catalog_state(void) {
  shiftF = false;
  shiftG = false;
  tam.mode = 0;
  tam.alpha = false;
  previousCalcMode = CM_NORMAL;
  calcMode = CM_NORMAL;
  catalog = CATALOG_FCNS;
  showSoftmenu(-MNU_ALPHA);
  return refresh_after_state_change();
}

static bool apply_dotted_row_state(void) {
  int32_t meta[R47_KEYPAD_META_LENGTH];
  static char labels[R47_KEYPAD_KEY_COUNT * R47_KEYPAD_LABELS_PER_KEY]
                    [R47_KEYPAD_LABEL_CAPACITY];

  shiftF = false;
  shiftG = false;
  catalog = CATALOG_NONE;
  tam.mode = 0;
  tam.alpha = false;
  previousCalcMode = CM_NORMAL;
  calcMode = CM_NORMAL;

  showSoftmenu(-MNU_BITS);
  r47_force_refresh();
  r47_fill_keypad_snapshot(meta, labels, R47_KEYPAD_MAIN_LABEL_MODE_ON);
  if (meta[R47_KEYPAD_META_SOFTMENU_DOTTED_ROW] >= 0) {
    return true;
  }

  fprintf(stderr,
          "ERROR: MNU_BITS did not expose a dotted-row softmenu state\n");
  return false;
}

static bool apply_static_single_scene(void) {
  showSoftmenu(-MNU_HOME);
  return refresh_after_state_change();
}

static bool apply_tam_scene(void) {
  shiftF = false;
  shiftG = false;
  catalog = CATALOG_NONE;
  previousCalcMode = CM_NORMAL;
  calcMode = CM_NORMAL;
  tam.alpha = false;
  tam.mode = TM_VALUE;
  showSoftmenu(-MNU_HOME);
  return refresh_after_state_change();
}

// Press and release each key of a space-separated sequence, softkeys "1" to "6"
// and the others by their two-digit index in kbd_std, through r47_send_sim_key,
// the app's key path, and refresh the screen after each, as the app does; the
// seq- states of softkey_parity.c drive keys the same way.
static bool press_keys(const char *sequence) {
  char keys[128];
  snprintf(keys, sizeof(keys), "%s", sequence);
  char *save = NULL;
  for (char *key = strtok_r(keys, " ", &save); key != NULL;
       key = strtok_r(NULL, " ", &save)) {
    const bool softkey = key[1] == 0;
    r47_send_sim_key(key, softkey, false);
    r47_send_sim_key(key, softkey, true);
    r47_force_refresh();
  }
  return true;
}

static bool show_menu(int16_t menu) {
  showSoftmenu(menu);
  return refresh_after_state_change();
}

// g + opens CONST, a catalog of constants.
static bool apply_cnst_catalog(void) { return press_keys("11 36"); }

// Mass conversions: pairs, some names too long for their key.
static bool apply_conversion_mass(void) { return show_menu(-MNU_CONVM); }

// System flags: check boxes and radio buttons.
static bool apply_sysfl_checkboxes(void) { return show_menu(-MNU_SYSFL); }

// f 3 opens FLAGS; with CPXj set, the complex items read j.
static bool apply_flags_cpxj(void) {
  setSystemFlag(FLAG_CPXj);
  return press_keys("10 30");
}

// The matrix editor on a 2 by 2 matrix.
static bool apply_mim_index(void) {
  if (!initMatrixRegister(REGISTER_X, 2, 2, false)) {
    fprintf(stderr, "ERROR: no 2 by 2 matrix for the matrix editor\n");
    return false;
  }
  fnEditMatrix(REGISTER_X);
  return refresh_after_state_change();
}

// KEYG waits for a key number: upstream draws the numbers, not a menu.
static bool apply_tam_key_numbers(void) {
  tamEnterMode(ITM_KEYG);
  return refresh_after_state_change();
}

// g up opens the register browser.
static bool apply_register_browser(void) { return press_keys("11 22"); }

// f R/S enters PEM, f XEQ alpha entry in it.
static bool apply_pem_alpha(void) { return press_keys("10 35 10 17"); }

// f XEQ alpha entry: keys 5 and 6 carry the blocked-double-press tick.
static bool apply_doubletap_alpha(void) { return press_keys("10 17"); }

// ASSIGN with SIN picked, over MyAlpha: rivets on every slot it can go to.
static bool apply_assign_rivets(void) {
  fnAssign(0);
  itemToBeAssigned = ITM_sin;
  updateAssignTamBuffer();
  return show_menu(-MNU_MyAlpha);
}

// TVM: its variables as softkeys.
static bool apply_tvm(void) { return show_menu(-MNU_TVM); }

typedef struct {
  int key_code;
  const char *f_menu;
  const char *g_menu;
} user_menu_assignment_t;

// User menus on the USER keyboard: 7-glyph names, the longest a name can be
// (validateName), on every key of the ENTER row and of the second matrix row,
// and 4-glyph names on the bottom row. Every f and g label of those rows opens
// a menu, so no plain label is left to compare a marker against.
static const char *const USER_MENU_NAMES[] = {"SURVEYS", "GEOMTRY", "SURV",
                                              "GEOM"};
static const user_menu_assignment_t USER_MENU_ASSIGNMENTS[] = {
    {13, "SURVEYS", "GEOMTRY"}, {14, "SURVEYS", "GEOMTRY"},
    {15, "SURVEYS", "GEOMTRY"}, {16, "SURVEYS", "GEOMTRY"},
    {17, "SURVEYS", "GEOMTRY"}, {23, "SURVEYS", "GEOMTRY"},
    {24, "SURVEYS", "GEOMTRY"}, {25, "SURVEYS", "GEOMTRY"},
    {26, "SURVEYS", "GEOMTRY"}, {27, "SURVEYS", "GEOMTRY"},
    {33, "SURV", "GEOM"},       {34, "SURV", "GEOM"},
    {35, "SURV", "GEOM"},       {36, "SURV", "GEOM"},
    {37, "SURV", "GEOM"},
};

static int find_user_menu(const char *name) {
  for (int index = 0; index < (int)numberOfUserMenus; index++) {
    if (strcmp(userMenus[index].menuName, name) == 0) {
      return index;
    }
  }
  return -1;
}

// Assign a user menu as ASSIGN does: assignToKey reads the item from
// itemToBeAssigned and the shift layer from shiftF and shiftG.
static bool assign_user_menu(int key_code, bool on_g, const char *name) {
  char key_index[3];
  int menu = find_user_menu(name);

  if (menu < 0) {
    fprintf(stderr, "ERROR: user menu %s does not exist\n", name);
    return false;
  }
  previousCalcMode = CM_NORMAL;
  shiftF = !on_g;
  shiftG = on_g;
  itemToBeAssigned = (int16_t)(ASSIGN_USER_MENU - menu);
  snprintf(key_index, sizeof(key_index), "%02d", key_code - 1);
  assignToKey(key_index);
  return true;
}

static bool apply_user_menus_scene(void) {
  int32_t meta[R47_KEYPAD_META_LENGTH];
  static char labels[R47_KEYPAD_KEY_COUNT * R47_KEYPAD_LABELS_PER_KEY]
                    [R47_KEYPAD_LABEL_CAPACITY];
  const size_t name_count =
      sizeof(USER_MENU_NAMES) / sizeof(USER_MENU_NAMES[0]);
  const size_t assignment_count =
      sizeof(USER_MENU_ASSIGNMENTS) / sizeof(USER_MENU_ASSIGNMENTS[0]);

  for (size_t index = 0; index < name_count; index++) {
    createMenu(USER_MENU_NAMES[index]);
    if (find_user_menu(USER_MENU_NAMES[index]) < 0) {
      fprintf(stderr, "ERROR: the core refused the user menu %s\n",
              USER_MENU_NAMES[index]);
      return false;
    }
  }
  for (size_t index = 0; index < assignment_count; index++) {
    const user_menu_assignment_t *assignment = &USER_MENU_ASSIGNMENTS[index];
    if (!assign_user_menu(assignment->key_code, false, assignment->f_menu) ||
        !assign_user_menu(assignment->key_code, true, assignment->g_menu)) {
      return false;
    }
  }

  shiftF = false;
  shiftG = false;
  catalog = CATALOG_NONE;
  tam.mode = 0;
  tam.alpha = false;
  previousCalcMode = CM_NORMAL;
  calcMode = CM_NORMAL;
  setSystemFlag(FLAG_USER);
  r47_force_refresh();

  // Refuse a scene in which the core did not show what was assigned.
  r47_fill_keypad_snapshot(meta, labels, R47_KEYPAD_MAIN_LABEL_MODE_ON);
  if (meta[R47_KEYPAD_META_USER_MODE] == 0) {
    fprintf(stderr, "ERROR: the USER keyboard is not on\n");
    return false;
  }
  for (size_t index = 0; index < assignment_count; index++) {
    const user_menu_assignment_t *assignment = &USER_MENU_ASSIGNMENTS[index];
    int base = (assignment->key_code - 1) * R47_KEYPAD_LABELS_PER_KEY;
    if (strcmp(labels[base + R47_KEYPAD_LABEL_F], assignment->f_menu) != 0 ||
        strcmp(labels[base + R47_KEYPAD_LABEL_G], assignment->g_menu) != 0) {
      fprintf(stderr, "ERROR: key %d shows f '%s' and g '%s', not %s and %s\n",
              assignment->key_code, labels[base + R47_KEYPAD_LABEL_F],
              labels[base + R47_KEYPAD_LABEL_G], assignment->f_menu,
              assignment->g_menu);
      return false;
    }
  }
  return true;
}

// The USER keyboard with f held: with no shift held, label mode USER shows what
// ON shows.
static bool apply_user_menus_shift_f(void) {
  if (!apply_user_menus_scene()) {
    return false;
  }
  shiftF = true;
  return refresh_after_state_change();
}

static bool capture_scenario(const scenario_definition_t *scenario,
                             scenario_capture_t *capture) {
  static scenario_capture_t in_on;

  r47_init_runtime();
  if (!scenario->apply()) {
    return false;
  }

  r47_fill_keypad_snapshot(capture->meta, capture->labels, scenario->mode);
  if (scenario->mode == R47_KEYPAD_MAIN_LABEL_MODE_ON) {
    return true;
  }
  // A scene in another mode that shows what ON shows tests nothing of its mode.
  r47_fill_keypad_snapshot(in_on.meta, in_on.labels,
                           R47_KEYPAD_MAIN_LABEL_MODE_ON);
  if (memcmp(&in_on, capture, sizeof(in_on)) == 0) {
    fprintf(stderr, "ERROR: %s shows in mode %s what it shows in mode on\n",
            scenario->name, label_mode_name(scenario->mode));
    return false;
  }
  return true;
}

static bool create_runtime_directory(char *buffer, size_t buffer_size) {
  const char *tmp_root = getenv("TMPDIR");
  if (tmp_root == NULL || tmp_root[0] == 0) {
    tmp_root = "/tmp";
  }

  snprintf(buffer, buffer_size, "%s/r47-keypad-fixtures-XXXXXX", tmp_root);
  return mkdtemp(buffer) != NULL;
}

int main(int argc, char **argv) {
  const char *output_dir = NULL;
  const char *upstream_commit = NULL;
  char runtime_dir[PATH_MAX];
  scenario_capture_t capture;

  const scenario_definition_t scenarios[] = {
      {"default-keypad", "Default keypad scene", R47_KEYPAD_MAIN_LABEL_MODE_ON,
       apply_default_keypad},
      {"shift-f-preview", "F-shift preview row", R47_KEYPAD_MAIN_LABEL_MODE_ON,
       apply_shift_f_preview},
      {"shift-g-preview", "G-shift preview row", R47_KEYPAD_MAIN_LABEL_MODE_ON,
       apply_shift_g_preview},
      {"alpha-upper", "Uppercase alpha keypad", R47_KEYPAD_MAIN_LABEL_MODE_ON,
       apply_alpha_upper},
      {"alpha-lower", "Lowercase alpha keypad", R47_KEYPAD_MAIN_LABEL_MODE_ON,
       apply_alpha_lower},
      {"alpha-prog-transition", "Alphabetic transition with PROG-facing layout",
       R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_alpha_prog_transition},
      {"catalog-state", "Catalog-driven alpha scene",
       R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_catalog_state},
      {"dotted-row-state", "Softmenu scene with dotted-row indicator",
       R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_dotted_row_state},
      {"static-single-scene", "Static-single top-label layout scene",
       R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_static_single_scene},
      {"tam-scene", "TAM layout-class scene", R47_KEYPAD_MAIN_LABEL_MODE_ON,
       apply_tam_scene},
      {"user-menus-scene", "USER keyboard with user menus on f and g",
       R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_user_menus_scene},
      {"cnst-catalog", "CONST, reached by g +", R47_KEYPAD_MAIN_LABEL_MODE_ON,
       apply_cnst_catalog},
      {"conversion-mass", "Mass conversion pairs",
       R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_conversion_mass},
      {"sysfl-checkboxes", "System flags as check boxes and radio buttons",
       R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_sysfl_checkboxes},
      {"flags-cpxj", "FLAGS, reached by f 3, with CPXj set",
       R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_flags_cpxj},
      {"mim-index", "Matrix editor on a 2 by 2 matrix",
       R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_mim_index},
      {"tam-key-numbers", "KEYG waiting for a key number",
       R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_tam_key_numbers},
      {"register-browser", "Register browser, reached by g up",
       R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_register_browser},
      {"pem-alpha", "Alpha entry in PEM, reached by f R/S, f XEQ",
       R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_pem_alpha},
      {"doubletap-alpha", "Alpha entry with the blocked-double-press tick",
       R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_doubletap_alpha},
      {"assign-rivets", "ASSIGN with SIN picked, over MyAlpha",
       R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_assign_rivets},
      {"tvm", "TVM variables", R47_KEYPAD_MAIN_LABEL_MODE_ON, apply_tvm},
      {"shift-f-preview-alpha-mode", "F-shift preview row, labels in ALPHA",
       R47_KEYPAD_MAIN_LABEL_MODE_ALPHA, apply_shift_f_preview},
      {"user-menus-shift-f-user-mode",
       "USER keyboard with user menus and f held, labels in USER",
       R47_KEYPAD_MAIN_LABEL_MODE_USER, apply_user_menus_shift_f},
      {"alpha-upper-off-mode", "Uppercase alpha keypad, labels OFF",
       R47_KEYPAD_MAIN_LABEL_MODE_OFF, apply_alpha_upper},
  };

  for (int index = 1; index < argc; index++) {
    if (strcmp(argv[index], "--output-dir") == 0 && index + 1 < argc) {
      output_dir = argv[++index];
      continue;
    }
    if (strcmp(argv[index], "--upstream-commit") == 0 && index + 1 < argc) {
      upstream_commit = argv[++index];
      continue;
    }
    usage(argv[0]);
    return 1;
  }

  if (output_dir == NULL || upstream_commit == NULL) {
    usage(argv[0]);
    return 1;
  }

  if (!ensure_directory(output_dir)) {
    fprintf(stderr, "ERROR: Failed to create output directory %s\n",
            output_dir);
    return 1;
  }

  if (!create_runtime_directory(runtime_dir, sizeof(runtime_dir))) {
    fprintf(stderr, "ERROR: Failed to create runtime directory\n");
    return 1;
  }

  r47_native_preinit_path(runtime_dir);

  for (size_t index = 0; index < sizeof(scenarios) / sizeof(scenarios[0]);
       index++) {
    if (!capture_scenario(&scenarios[index], &capture)) {
      return 1;
    }
    if (!write_scene_file(output_dir, &scenarios[index], &capture)) {
      return 1;
    }
  }

  if (!write_manifest(output_dir, upstream_commit, scenarios,
                      sizeof(scenarios) / sizeof(scenarios[0]))) {
    return 1;
  }

  return 0;
}
