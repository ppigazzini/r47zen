// What upstream's main-key caption code, which extract_gtk_captions.py copies
// out of gtkGui.c, calls of GTK, recorded instead of drawn: the text a button
// or label is given, the name GTK's CSS styles it by, and whether the view
// shows it. In this build GtkWidget is void (android_mocks.h); every widget the
// copied code names is a caption_widget_t the copy declares.
#ifndef GTK_CAPTION_STANDIN_H
#define GTK_CAPTION_STANDIN_H

#include "c47.h"

#include <stdbool.h>
#include <stdint.h>

typedef char gchar;

typedef struct {
  const char *id;
  char text[128];
  char css[64];
  bool shown;
} caption_widget_t;

#define GTK_LABEL(widget) (widget)
#define GTK_BUTTON(widget) (widget)

void gtk_label_set_label(GtkWidget *widget, const gchar *text);
void gtk_button_set_label(GtkWidget *widget, const gchar *text);
void gtk_widget_set_name(GtkWidget *widget, const gchar *name);
void gtk_widget_show(GtkWidget *widget);
const char *get_button_name(GtkWidget *widget);
void hideAllWidgets(void);
void moveLabels(void);

bool_t check_label_consistency(const uint8_t *lbl, const char *context);
bool debugLabelConsistency(const uint8_t *lbl, const char *ctx,
                           const calcKey_t *key, GtkWidget *btn, bool showBtn);
void labelCaptionNormal(const calcKey_t *key, GtkWidget *button,
                        GtkWidget *lblF, GtkWidget *lblG, GtkWidget *lblL);
void labelCaptionAimFa(const calcKey_t *key, GtkWidget *lblF);
void labelCaptionAim(const calcKey_t *key, GtkWidget *button, GtkWidget *lblG,
                     GtkWidget *lblL);
void labelCaptionTam(const calcKey_t *key, GtkWidget *button);

#endif
