#include "c47.h"

// Upstream's print_ir.h declares this with no prototype; this one makes the
// definition below a checked one.
uint32_t getLineDelay(void);

static uint16_t android_ir_line_delay = 0;

uint32_t getLineDelay(void) { return android_ir_line_delay; }

void setLineDelay(uint16_t delay) { android_ir_line_delay = delay; }

void sendByteIR(uint8_t byte) { (void)byte; }

// GTK shows the model's print-out window here; the app, like the firmware, has none.
void printerModelSelected(uint16_t model) { (void)model; }
