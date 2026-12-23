// Measure the keypad scene's main-key labels against what upstream's GTK
// simulator would show in the same core state.
//
// The softkeys come from what upstream drew (softkey_parity.c holds them to
// it); the main keys do not: keypad_scene.c decides each face from the core's
// key tables, porting the caption policy of gtkGui.c. This lane compiles that
// policy itself, labelCaptionNormal, labelCaptionAimFa, labelCaptionAim, and
// labelCaptionTam with the three mode views that call them, copied unchanged
// by extract_gtk_captions.py into gtk_captions.c, against
// gtk_caption_standin.h, which records the text, the CSS name, and the
// visibility each widget is given.
//
// The core asks the GUI for a view through calcModeNormalGui, calcModeAimGui,
// and calcModeTamGui, which the app's HAL leaves empty;
// run_main_key_parity_contract.sh wraps them at link time, so the lane draws
// the view the core asked for last, as the simulator would, after the normal
// view, which the simulator reaches every view from. In each state it compares,
// per main key, the scene's primary, f, g, and letter labels in label mode ON
// with the text of the widget the view shows in that place; a widget the view
// does not show reads as empty.
//
// Each difference falls into a class, CLASS_* below, whose rule says why it is
// there. An unexplained difference fails the run; the others are counted, each
// with an example, so the run measures them.
#include "keypad_fixture_bridge.h"

#include "gtk_caption_standin.h"

#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "gtk_captions.c"

enum { SLOTS = 4 };

static const char *const SLOT_NAMES[SLOTS] = {"primary", "f", "g", "letter"};

typedef enum { VIEW_NORMAL, VIEW_AIM, VIEW_TAM } view_t;

static const char *const VIEW_NAMES[] = {"normal", "aim", "tam"};

static view_t requested_view = VIEW_NORMAL;

void __real_calcModeNormalGui(void);
void __real_calcModeAimGui(void);
void __real_calcModeTamGui(void);

void __wrap_calcModeNormalGui(void) {
  requested_view = VIEW_NORMAL;
  __real_calcModeNormalGui();
}

void __wrap_calcModeAimGui(void) {
  requested_view = VIEW_AIM;
  __real_calcModeAimGui();
}

void __wrap_calcModeTamGui(void) {
  requested_view = VIEW_TAM;
  __real_calcModeTamGui();
}

static caption_widget_t *widget_of(GtkWidget *widget) {
  return (caption_widget_t *)widget;
}

void gtk_label_set_label(GtkWidget *widget, const gchar *text) {
  snprintf(widget_of(widget)->text, sizeof(widget_of(widget)->text), "%s",
           text);
}

void gtk_button_set_label(GtkWidget *widget, const gchar *text) {
  gtk_label_set_label(widget, text);
}

void gtk_widget_set_name(GtkWidget *widget, const gchar *name) {
  snprintf(widget_of(widget)->css, sizeof(widget_of(widget)->css), "%s", name);
}

void gtk_widget_show(GtkWidget *widget) { widget_of(widget)->shown = true; }

const char *get_button_name(GtkWidget *widget) {
  return widget == NULL ? "NULL" : widget_of(widget)->id;
}

void hideAllWidgets(void) {
  for (size_t index = 0; index < sizeof(WIDGETS) / sizeof(WIDGETS[0]);
       index++) {
    WIDGETS[index]->shown = false;
  }
}

void moveLabels(void) {}

// Draw a view from blank widgets, after the normal view, as the simulator draws
// it: a widget the view shows but does not caption keeps the normal view's
// text.
static void draw_view(view_t view) {
  for (size_t index = 0; index < sizeof(WIDGETS) / sizeof(WIDGETS[0]);
       index++) {
    WIDGETS[index]->text[0] = 0;
    WIDGETS[index]->css[0] = 0;
    WIDGETS[index]->shown = false;
  }
  calcModeNormalGuiNow(NULL);
  switch (view) {
  case VIEW_NORMAL:
    break;
  case VIEW_AIM:
    calcModeAimGuiNow(NULL);
    break;
  case VIEW_TAM:
    calcModeTamGuiNow(NULL);
    break;
  }
}

static const char *shown_text(GtkWidget *widget) {
  if (widget == NULL || !widget_of(widget)->shown) {
    return "";
  }
  return widget_of(widget)->text;
}

static GtkWidget *view_widget(view_t view, int key, int slot) {
  switch (view) {
  case VIEW_AIM:
    return AIM_KEYS[key][slot];
  case VIEW_TAM:
    return TAM_KEYS[key][slot];
  case VIEW_NORMAL:
  default:
    return NORMAL_KEYS[key][slot];
  }
}

// Press and release each key of a space-separated sequence, softkeys "1" to "6"
// and the others by their two-digit index in kbd_std, through the app's key
// path, refreshing after each, as keypad_fixture_exporter.c does.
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

static bool state_default(void) { return true; }

static bool state_user(void) {
  setSystemFlag(FLAG_USER);
  r47_force_refresh();
  return true;
}

// User assignments GTK's normal caption renames, which no default layout
// carries: LINPOL in each lane of key 7, which GTK shows as LNP in all three,
// and MyMenu in the f and g lanes of key 8, which it shows as CUST in g only.
static bool state_user_renamed(void) {
  kbd_usr[6].primary = ITM_LINPOL;
  kbd_usr[6].fShifted = ITM_LINPOL;
  kbd_usr[6].gShifted = ITM_LINPOL;
  kbd_usr[7].fShifted = -MNU_MyMenu;
  kbd_usr[7].gShifted = -MNU_MyMenu;
  setSystemFlag(FLAG_USER);
  r47_force_refresh();
  return true;
}

static bool state_shift_f(void) { return press_keys("10"); }

static bool state_shift_g(void) { return press_keys("11"); }

// f XEQ enters alpha entry; f R/S enters PEM first.
static bool state_alpha(void) { return press_keys("10 17"); }

static bool state_pem(void) { return press_keys("10 35"); }

static bool state_pem_alpha(void) { return press_keys("10 35 10 17"); }

// f . after a digit starts the number's unit, whose letters the keys then type.
static bool state_unit(void) { return press_keys("28 10 34"); }

static bool state_pem_unit(void) { return press_keys("10 35 28 10 34"); }

// AIM with NUM on draws the digits a key types (numlockReplacements).
static bool state_alpha_numlock(void) {
  if (!press_keys("10 17")) {
    return false;
  }
  setSystemFlag(FLAG_NUMLOCK);
  r47_force_refresh();
  return true;
}

// The complex unit j instead of i, which renames the labels that carry it.
static bool state_complex_j(void) {
  setSystemFlag(FLAG_CPXj);
  r47_force_refresh();
  return true;
}

static bool state_tam_keyg(void) {
  tamEnterMode(ITM_KEYG);
  r47_force_refresh();
  return true;
}

static bool state_tam_sto(void) {
  tamEnterMode(ITM_STO);
  r47_force_refresh();
  return true;
}

// g up opens the register browser; g + opens CONST.
static bool state_register_browser(void) { return press_keys("11 22"); }

static bool state_cnst_catalog(void) { return press_keys("11 36"); }

typedef struct {
  const char *name;
  bool (*apply)(void);
} state_t;

static const state_t STATES[] = {
    {"default", state_default},
    {"user", state_user},
    {"user-renamed", state_user_renamed},
    {"shift-f", state_shift_f},
    {"shift-g", state_shift_g},
    {"alpha", state_alpha},
    {"pem", state_pem},
    {"pem-alpha", state_pem_alpha},
    {"unit", state_unit},
    {"pem-unit", state_pem_unit},
    {"alpha-numlock", state_alpha_numlock},
    {"complex-j", state_complex_j},
    {"tam-keyg", state_tam_keyg},
    {"tam-sto", state_tam_sto},
    {"register-browser", state_register_browser},
    {"cnst-catalog", state_cnst_catalog},
};

static int32_t meta[R47_KEYPAD_META_LENGTH];
static char labels[R47_KEYPAD_KEY_COUNT * R47_KEYPAD_LABELS_PER_KEY]
                  [R47_KEYPAD_LABEL_CAPACITY];

// A difference between the scene and GTK falls into the first class whose rule
// explains it. Only an unexplained one fails the run; the others are counted,
// each with an example, so the run measures them.
typedef enum {
  CLASS_SAME,
  // The core holds f or g, and the scene previews that layer on the key face:
  // an app feature GTK lacks. It is held to GTK all the same: the face shows
  // the text GTK gives the key's f or g label.
  CLASS_SHIFT_PREVIEW,
  // The same, for a key whose f label GTK draws as a faceplate glyph, a
  // hamburger and an arrow, where the preview shows the function's name.
  CLASS_PREVIEW_GLYPH,
  // The app keeps CASE UP and CASE DN whole where GTK's AIM cuts them to CASE.
  CLASS_CASE_WHOLE,
  // The view sets a label's text but does not show it, and the scene holds
  // the same text: for a letter, the app's KeypadTopology decides whether it is
  // drawn; for an f or g label, the app draws it and GTK does not.
  CLASS_HIDDEN_LETTER,
  CLASS_HIDDEN_SHIFT_LABEL,
  // GTK shows a letter on a key the scene lays out in the ALPHA class, where
  // the app draws no letter.
  CLASS_ALPHA_LETTER,
  CLASS_UNEXPLAINED,
  CLASS_COUNT
} difference_class_t;

static const char *const CLASS_NAMES[CLASS_COUNT] = {
    "same",          "shift-preview",      "preview-glyph", "case-whole",
    "hidden-letter", "hidden-shift-label", "alpha-letter",  "unexplained"};

enum { SLOT_PRIMARY, SLOT_F, SLOT_G, SLOT_LETTER };

static int class_totals[CLASS_COUNT];
static char class_examples[CLASS_COUNT][256];

static bool starts_with_hamburger(const char *text) {
  uint8_t hamburger[8];
  stringToUtf8(STD_HAMBURGER, hamburger);
  return strncmp(text, (const char *)hamburger, strlen((char *)hamburger)) == 0;
}

// The GTK widget a scene label is compared with. The app draws a shift key's
// hint alone, and the scene carries it in the f label, where GTK sets its g.
static GtkWidget *compared_widget(view_t view, int key, int slot) {
  if (meta[R47_KEYPAD_META_LAYOUT_CLASS_OFFSET + key] ==
          R47_KEYPAD_LAYOUT_CLASS_STATIC_SINGLE &&
      (slot == SLOT_F || slot == SLOT_G)) {
    return view_widget(view, key, slot == SLOT_F ? SLOT_G : SLOT_F);
  }
  return view_widget(view, key, slot);
}

// Classify one label; *reference is the GTK text the class holds it to.
static difference_class_t classify(view_t view, int key, int slot,
                                   const char *scene, const char **reference) {
  const int layout_class = meta[R47_KEYPAD_META_LAYOUT_CLASS_OFFSET + key];
  GtkWidget *widget = compared_widget(view, key, slot);
  const char *gtk = shown_text(widget);
  const char *raw = widget == NULL ? "" : widget_of(widget)->text;

  *reference = gtk;
  if (strcmp(scene, gtk) == 0) {
    return CLASS_SAME;
  }
  if (view == VIEW_NORMAL && slot == SLOT_PRIMARY && (shiftF || shiftG)) {
    const char *layer =
        shown_text(view_widget(view, key, shiftF ? SLOT_F : SLOT_G));
    if (strcmp(scene, layer) == 0) {
      *reference = layer;
      return CLASS_SHIFT_PREVIEW;
    }
    if (shiftF && starts_with_hamburger(layer)) {
      *reference = layer;
      return CLASS_PREVIEW_GLYPH;
    }
  }
  if (view == VIEW_AIM && slot == SLOT_F && strcmp(gtk, "CASE") == 0 &&
      (strcmp(scene, "CASE UP") == 0 || strcmp(scene, "CASE DN") == 0)) {
    return CLASS_CASE_WHOLE;
  }
  if (widget != NULL && !widget_of(widget)->shown && strcmp(scene, raw) == 0) {
    *reference = raw;
    return slot == SLOT_LETTER ? CLASS_HIDDEN_LETTER : CLASS_HIDDEN_SHIFT_LABEL;
  }
  if (slot == SLOT_LETTER && scene[0] == 0 &&
      layout_class == R47_KEYPAD_LAYOUT_CLASS_ALPHA) {
    return CLASS_ALPHA_LETTER;
  }
  return CLASS_UNEXPLAINED;
}

// Compare one state; return the number of unexplained differences.
static int compare_state(const state_t *state, FILE *tsv) {
  int counts[CLASS_COUNT] = {0};

  r47_fill_keypad_snapshot(meta, labels, R47_KEYPAD_MAIN_LABEL_MODE_ON);
  const view_t view = requested_view;
  draw_view(view);
  for (int key = 0; key < R47_KEYPAD_MAIN_KEY_COUNT; key++) {
    for (int slot = 0; slot < SLOTS; slot++) {
      const char *scene = labels[key * R47_KEYPAD_LABELS_PER_KEY + slot];
      GtkWidget *widget = compared_widget(view, key, slot);
      const char *gtk = "";
      const difference_class_t found = classify(view, key, slot, scene, &gtk);
      counts[found]++;
      class_totals[found]++;
      if (found != CLASS_SAME && class_examples[found][0] == 0) {
        snprintf(class_examples[found], sizeof(class_examples[found]),
                 "%s, key %d %s: scene '%s', GTK '%s'", state->name, key + 1,
                 SLOT_NAMES[slot], scene, gtk);
      }
      if (found == CLASS_UNEXPLAINED) {
        printf("UNEXPLAINED %s, key %d %s: scene '%s', GTK '%s'\n", state->name,
               key + 1, SLOT_NAMES[slot], scene, gtk);
      }
      if (tsv != NULL) {
        fprintf(tsv, "%s\t%s\t%d\t%s\t%s\t%d\t%s\t%s\t%s\t%s\t%s\n",
                state->name, VIEW_NAMES[view], key + 1, SLOT_NAMES[slot],
                CLASS_NAMES[found],
                meta[R47_KEYPAD_META_LAYOUT_CLASS_OFFSET + key], scene, gtk,
                widget == NULL ? "" : widget_of(widget)->id,
                widget == NULL ? "" : widget_of(widget)->text,
                widget == NULL ? "" : widget_of(widget)->css);
      }
    }
  }
  printf("%-17s view %-6s", state->name, VIEW_NAMES[view]);
  for (int found = 0; found < CLASS_COUNT; found++) {
    if (counts[found] > 0) {
      printf("  %s %d", CLASS_NAMES[found], counts[found]);
    }
  }
  printf("\n");
  return counts[CLASS_UNEXPLAINED];
}

static bool create_runtime_directory(char *buffer, size_t buffer_size) {
  const char *tmp_root = getenv("TMPDIR");
  if (tmp_root == NULL || tmp_root[0] == 0) {
    tmp_root = "/tmp";
  }
  snprintf(buffer, buffer_size, "%s/r47-main-key-parity-XXXXXX", tmp_root);
  return mkdtemp(buffer) != NULL;
}

int main(int argc, char **argv) {
  char runtime_dir[PATH_MAX];
  FILE *tsv = NULL;
  int total = 0;

  if (argc == 3 && strcmp(argv[1], "--tsv") == 0) {
    tsv = fopen(argv[2], "w");
    if (tsv == NULL) {
      fprintf(stderr, "ERROR: cannot write %s\n", argv[2]);
      return 1;
    }
    fprintf(tsv, "state\tview\tkey\tslot\tclass\tscene_class\tscene\tgtk\t"
                 "gtk_widget\t"
                 "gtk_text\tgtk_css\n");
  } else if (argc != 1) {
    fprintf(stderr, "usage: %s [--tsv <file>]\n", argv[0]);
    return 2;
  }
  if (!create_runtime_directory(runtime_dir, sizeof(runtime_dir))) {
    fprintf(stderr, "ERROR: Failed to create runtime directory\n");
    return 1;
  }
  r47_native_preinit_path(runtime_dir);

  for (size_t index = 0; index < sizeof(STATES) / sizeof(STATES[0]); index++) {
    requested_view = VIEW_NORMAL;
    r47_init_runtime();
    if (!STATES[index].apply()) {
      fprintf(stderr, "ERROR: state %s did not apply\n", STATES[index].name);
      return 1;
    }
    total += compare_state(&STATES[index], tsv);
  }
  if (tsv != NULL) {
    fclose(tsv);
  }
  printf("--- %zu states of %d main keys, %d labels each ---\n",
         sizeof(STATES) / sizeof(STATES[0]), R47_KEYPAD_MAIN_KEY_COUNT, SLOTS);
  for (int found = 0; found < CLASS_COUNT; found++) {
    printf("%-18s %4d%s%s\n", CLASS_NAMES[found], class_totals[found],
           class_examples[found][0] == 0 ? "" : "  e.g. ",
           class_examples[found]);
  }
  if (total > 0) {
    printf(
        "FAIL: %d main-key labels differ from upstream's GTK caption with no "
        "class to explain them\n",
        total);
    return 1;
  }
  return 0;
}
