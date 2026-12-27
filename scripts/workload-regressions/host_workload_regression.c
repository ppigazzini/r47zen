#include "keypad_fixture_bridge.h"
#include "host_services.h"
#include "screen.h"

#include <errno.h>
#include <limits.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#ifndef PROGRAMS_DIR
#define PROGRAMS_DIR "PROGRAMS"
#endif

// Take every core declaration from the headers: c47.h, through
// keypad_fixture_bridge.h, declares the core symbols this harness uses, and
// A private copy of an upstream
// prototype stops this file compiling when upstream changes the signature.

// Height of the upstream status bar, in pixel rows. Upstream carries no named
// constant for it: screen.h hardcodes the same geometry in its clear macros,
// where clearScreenStatusBar fills lcd_fill_rect(0, 0, ..., 20) and
// clearScreenExcludingStatusBar fills lcd_fill_rect(0, 20, SCREEN_WIDTH, 220).
// Re-derive this from those macros if upstream ever moves the boundary.
#define STATUS_BAR_ROWS 20u

// First status-bar column that is NOT date, time, or week-of-year. Upstream
// lays the bar out left to right as date/time/WoY and then the mode
// annunciators, and X_REAL_COMPLEX (defines.h) is the origin of the first
// annunciator, so everything left of it is the clock-driven half and
// everything from it rightwards is calculator state. The date can start at
// X_DATE (25, or 1 once the time or WoY shares the row) and the time at
// X_TIME_WOY (12 or 17), so masking from column 0 covers every flag
// combination rather than one.
#define STATUS_BAR_CLOCK_COLUMNS ((uint32_t)X_REAL_COMPLEX)

// Fail the build if a row stops packing into whole octets. compute_display_hash
// consumes each row as SCREEN_WIDTH/8 octets, so a width that is not a multiple
// of 8 would drop every row's trailing pixels from the oracle with no other
// symptom: the digest would stay stable, stay deterministic, and stop covering
// the right edge of the plot.
typedef char
    display_hash_row_packs_into_whole_octets[(SCREEN_WIDTH % 8 == 0) ? 1 : -1];

// The masked strip must also start on an octet boundary, for the same reason:
// the status-bar rows hash (SCREEN_WIDTH - STATUS_BAR_CLOCK_COLUMNS)/8 octets,
// so a boundary off a multiple of 8 would silently drop or duplicate pixels at
// the seam instead of failing.
typedef char display_hash_clock_mask_packs_into_whole_octets
    [(X_REAL_COMPLEX % 8 == 0) ? 1 : -1];

// FNV-1a hash of the final LCD bitmap, masking only the clock-driven columns of
// the status bar. Read every pixel through the same lcd_buffer_pixel_on path the
// screen dump uses, and pack eight pixels into each hashed octet, x ascending,
// most significant bit first. The accessor owns the packed buffer's row stride,
// its two row-header bytes, and its reversed bit order, so the digest is a
// function of pixel coordinates alone: an upstream change to how the framebuffer
// is packed cannot move it while the image holds. Plotting fixtures leave a
// deterministic image rather than a scalar in the X register, so this gives them
// a result oracle the X-register check cannot express.
//
// The octet order is the one PNG, TIFF, BMP, and PBM share: leftmost pixel in
// the high-order bit. Restarting the octet on every row is the load-bearing
// half -- it keeps the digest decomposable by row, so changing the masked
// region drops octets instead of reshuffling all of them.
//
// The packing order is part of what the goldens below pin. Nothing recomputes
// this digest independently, so changing the order silently re-pins a different
// encoding of the same pixels: change it only together with a re-bless.
//
// Mask the clock, not the bar. Only the date/time/WoY columns churn: upstream
// repaints them on the program halt paths in lblGtoXeq.c, so a fixture whose
// final image carries a painted date hashes differently on every calendar day
// and no pinned golden can track it. The rest of the bar is the mode
// annunciators, which are calculator state and belong in the digest for the
// same reason the softmenu rows do -- a golden that moves when they move is the
// oracle catching a regression, not noise. Masking the whole 20 rows instead
// would also discard plot content: in GRAPHMODE upstream clips the bar to
// widthGraphInfoBox and draws the graph canvas from y=0, so rows 0..19 above
// x=160 are plot, not chrome.
static uint64_t compute_display_hash(void) {
  uint64_t hash = 1469598103934665603ull; // FNV-1a 64-bit offset basis
  for (uint32_t y = 0; y < SCREEN_HEIGHT; ++y) {
    const uint32_t first_x =
        (y < STATUS_BAR_ROWS) ? STATUS_BAR_CLOCK_COLUMNS : 0u;
    for (uint32_t x = first_x; x < SCREEN_WIDTH; x += 8u) {
      uint8_t octet = 0u;
      for (uint32_t bit = 0u; bit < 8u; ++bit) {
        octet = (uint8_t)((octet << 1) |
                          (lcd_buffer_pixel_on(x + bit, y) ? 1u : 0u));
      }
      hash ^= (uint64_t)octet;
      hash *= 1099511628211ull; // FNV-1a 64-bit prime
    }
  }
  return hash;
}

typedef struct {
  int16_t func_id;
  uint16_t param;
  bool uses_param;
  atomic_bool done;
} function_worker_t;

typedef enum {
  STOP_POLICY_NONE = 0,
  STOP_POLICY_DIRECT_AFTER_ACTIVITY,
} stop_policy_t;

typedef enum {
  WORKLOAD_SOURCE_PROGRAM_FILE = 0,
  WORKLOAD_SOURCE_GLOBAL_LABEL,
} workload_source_t;

typedef struct {
  // The scenario's name, which the runner passes as --program-name: the .p47
  // file, or the file, a colon, and a variant, for a second scenario on one
  // program ("MANSLV2.p47:stop" runs MANSLV2.p47).
  const char *program_name;
  workload_source_t source;
  uint64_t timeout_ms;
  bool resume_pause_with_zero_key;
  bool (*seed_runtime)(void);
  stop_policy_t stop_policy;
  uint64_t stop_after_activity_ms;
  // Numeric oracle: the expected
  // sequence of non-negative integers the X register must contain after the
  // program runs to completion. The comparison ignores display chrome (the
  // vector arrow, decimal points, commas, and whitespace), so an upstream
  // change to how a result is formatted does not break a correct result -- only
  // a changed result does. NULL stays liveness-only. Only set this for fixtures
  // whose result is independently verifiable and that finish (not interrupted)
  // leaving that integer vector in X.
  const int *expected_x_sequence;
  size_t expected_x_sequence_len;
  // Digit oracle for a long-integer result in Y: the digits Y must hold, whole.
  // NULL checks nothing. Only set this for a fixture that finishes and whose
  // digits were computed apart from the core.
  const char *expected_y_digits;
  // Display-hash oracle for plotting fixtures: the FNV-1a hash of the final LCD
  // bitmap with the status bar's clock columns masked (compute_display_hash).
  // Plotting workloads (BinetV4, GudrmPL) leave a deterministic image, not a
  // scalar in X, so this pins their result where the X-register oracle cannot.
  // 0 stays liveness-only. Only set for fixtures that finish (not interrupted)
  // and whose final image is run-to-run deterministic, verified by repeated
  // runs. The hash skips x < STATUS_BAR_CLOCK_COLUMNS on y < STATUS_BAR_ROWS, so
  // a painted date or time cannot make a golden drift by calendar day, while the
  // mode annunciators to their right stay covered -- see compute_display_hash.
  uint64_t expected_display_hash;
} program_fixture_scenario_t;

typedef enum {
  WORKLOAD_RESULT_PASS = 0,
  WORKLOAD_RESULT_FAIL,
  WORKLOAD_RESULT_STOP_TIMEOUT,
} workload_result_t;

static void usage(const char *argv0) {
  fprintf(stderr,
          "Usage: %s --program-root <dir> [--program-name <workload>]\n",
          argv0);
}

static uint64_t monotonic_ms(void) {
  struct timespec ts;
  clock_gettime(CLOCK_MONOTONIC, &ts);
  return (uint64_t)ts.tv_sec * 1000u + (uint64_t)ts.tv_nsec / 1000000u;
}

static uint64_t resolve_program_timeout_ms(uint64_t default_timeout_ms) {
  const char *scale_text = getenv("HOST_WORKLOAD_PROGRAM_TIMEOUT_SCALE");
  char *end = NULL;
  unsigned long long scale = 1u;

  if (scale_text == NULL || scale_text[0] == '\0') {
    return default_timeout_ms;
  }

  errno = 0;
  scale = strtoull(scale_text, &end, 10);
  if (errno != 0 || end == scale_text || *end != '\0' || scale == 0u) {
    fprintf(stderr,
            "WARN: Ignoring invalid HOST_WORKLOAD_PROGRAM_TIMEOUT_SCALE=%s\n",
            scale_text);
    return default_timeout_ms;
  }

  if (default_timeout_ms > UINT64_MAX / (uint64_t)scale) {
    return UINT64_MAX;
  }

  return default_timeout_ms * (uint64_t)scale;
}

// HOST_WORKLOAD_RUN_TO_COMPLETION turns every bounded stop off, so a program
// runs to its own end: the PGO collector sets it, so the work it profiles is the
// program's and not however much a stop window holds on that runner. The
// scenario's timeout_ms stays the safety bound, and the correctness lane, which
// leaves it unset, keeps testing the stop.
static bool run_to_completion_requested(void) {
  const char *value = getenv("HOST_WORKLOAD_RUN_TO_COMPLETION");
  return value != NULL &&
         (strcmp(value, "1") == 0 || strcmp(value, "true") == 0);
}

static bool ensure_directory(const char *path) {
  struct stat st;
  if (stat(path, &st) == 0) {
    return S_ISDIR(st.st_mode);
  }
  return mkdir(path, 0777) == 0;
}

static bool create_runtime_directory(char *buffer, size_t buffer_size) {
  const char *tmp_root = getenv("TMPDIR");
  if (tmp_root == NULL || tmp_root[0] == '\0') {
    tmp_root = "/tmp";
  }

  snprintf(buffer, buffer_size, "%s/r47-workload-regressions-XXXXXX", tmp_root);
  return mkdtemp(buffer) != NULL;
}

static bool copy_file(const char *source_path, const char *destination_path) {
  FILE *source = fopen(source_path, "rb");
  FILE *destination = NULL;
  char buffer[8192];

  if (source == NULL) {
    fprintf(stderr, "ERROR: Failed to open %s: %s\n", source_path,
            strerror(errno));
    return false;
  }

  destination = fopen(destination_path, "wb");
  if (destination == NULL) {
    fprintf(stderr, "ERROR: Failed to open %s: %s\n", destination_path,
            strerror(errno));
    fclose(source);
    return false;
  }

  for (;;) {
    size_t bytes_read = fread(buffer, 1, sizeof(buffer), source);
    if (bytes_read > 0 &&
        fwrite(buffer, 1, bytes_read, destination) != bytes_read) {
      fprintf(stderr, "ERROR: Failed to write %s: %s\n", destination_path,
              strerror(errno));
      fclose(source);
      fclose(destination);
      return false;
    }
    if (bytes_read < sizeof(buffer)) {
      if (ferror(source)) {
        fprintf(stderr, "ERROR: Failed to read %s: %s\n", source_path,
                strerror(errno));
        fclose(source);
        fclose(destination);
        return false;
      }
      break;
    }
  }

  fclose(source);
  fclose(destination);
  return true;
}

static bool stage_program_file(const char *runtime_dir,
                               const char *program_root,
                               const char *program_name) {
  char source_path[PATH_MAX];
  char program_dir[PATH_MAX];
  char destination_path[PATH_MAX];
  // A variant's name carries the file before its colon.
  const size_t file_name_length = strcspn(program_name, ":");

  snprintf(source_path, sizeof(source_path), "%s/%.*s", program_root,
           (int)file_name_length, program_name);
  snprintf(program_dir, sizeof(program_dir), "%s/%s", runtime_dir,
           PROGRAMS_DIR);
  snprintf(destination_path, sizeof(destination_path), "%s/program.p47",
           program_dir);

  if (!ensure_directory(program_dir)) {
    fprintf(stderr, "ERROR: Failed to prepare runtime program dir %s\n",
            program_dir);
    return false;
  }

  return copy_file(source_path, destination_path);
}

// The worker owns the core while it runs. This thread pushes keys and, with no lock,
// samples programRunStop, lastErrorCode, currentLocalStepNumber, and
// temporaryInformation: a data race, which no lane catches, since none builds this
// harness with ThreadSanitizer. The core passes back at the join.
static void *run_function_worker(void *user_data) {
  function_worker_t *worker = (function_worker_t *)user_data;
  r47_keys_claim_calculator_thread();
  if (worker->uses_param) {
    reallyRunFunction(worker->func_id, worker->param);
  } else {
    runFunction(worker->func_id);
  }
  atomic_store(&worker->done, true);
  return NULL;
}

static bool start_worker(function_worker_t *worker, int16_t func_id,
                         uint16_t param, bool uses_param,
                         pthread_t *thread_id) {
  worker->func_id = func_id;
  worker->param = param;
  worker->uses_param = uses_param;
  atomic_store(&worker->done, false);
  if (pthread_create(thread_id, NULL, run_function_worker, worker) != 0) {
    fprintf(stderr, "ERROR: Failed to start worker thread\n");
    return false;
  }
  return true;
}

static bool finish_worker(pthread_t thread_id) {
  return pthread_join(thread_id, NULL) == 0;
}

static bool fail_error(const char *scenario_name, unsigned int error) {
  if (error == ERROR_NONE) {
    return false;
  }

  fprintf(stderr, "ERROR: %s hit calculator error code %u\n", scenario_name,
          error);
  return true;
}

static bool fail_last_error(const char *scenario_name) {
  return fail_error(scenario_name, (unsigned int)lastErrorCode);
}

// What the poll below watches while the worker runs the program. The worker copies it
// at every sleep and every poll of the running program (r47_keys_set_poll_hook), and
// this thread reads only that copy: the core's own state is the worker's alone.
typedef struct {
  unsigned int lastError;
  uint16_t step;
  uint8_t runStop;
  uint8_t tempInfo;
  uint64_t lcdRefreshes;
} watched_t;

static pthread_mutex_t watchedMutex = PTHREAD_MUTEX_INITIALIZER;
static watched_t watched;

static void publish_watched(void) {
  const watched_t now = {(unsigned int)lastErrorCode, currentLocalStepNumber,
                         (uint8_t)programRunStop, (uint8_t)temporaryInformation,
                         r47_get_host_lcd_refresh_count()};
  pthread_mutex_lock(&watchedMutex);
  watched = now;
  pthread_mutex_unlock(&watchedMutex);
}

static watched_t read_watched(void) {
  pthread_mutex_lock(&watchedMutex);
  const watched_t copy = watched;
  pthread_mutex_unlock(&watchedMutex);
  return copy;
}

static bool seed_spiralk_runtime_registers(void) {
  reallocateRegister(REGISTER_J, dtReal34, 0, amNone);
  stringToReal34("2", REGISTER_REAL34_DATA(REGISTER_J));
  return true;
}

// NQueens.p47 reads the board size N from X and, with no input, only parks at
// its prompt (the unseeded run yields a default, not a result). Seeding N = 8
// drives a full 8-queens search that runs to completion and leaves the solution
// in X as a string, giving a controlled-input numeric oracle: the expected
// result below is an independently verified valid
// 8-queens solution (a permutation with no shared row, column, or diagonal).
static bool seed_nqueens_n8_input(void) {
  reallocateRegister(REGISTER_X, dtReal34, 0, amNone);
  stringToReal34("8", REGISTER_REAL34_DATA(REGISTER_X));
  return true;
}

// Extract the sequence of non-negative integers embedded in a value string,
// ignoring every non-digit character (display chrome such as the type tag, the
// vector arrow, decimal points, commas, and whitespace). Return the count
// written to out, capped at max.
static size_t extract_int_sequence(const char *s, long *out, size_t max) {
  size_t count = 0;
  const char *p = s;

  while (*p != '\0' && count < max) {
    if (*p >= '0' && *p <= '9') {
      long value = 0;
      while (*p >= '0' && *p <= '9') {
        value = value * 10 + (long)(*p - '0');
        p++;
      }
      out[count++] = value;
    } else {
      p++;
    }
  }

  return count;
}

// Render a register into a stable, type-tagged comparison string so a
// fixture's numeric result can be asserted, not just its liveness. Mirror the
// upstream testSuite printRegisterToString for the result types these fixtures
// produce (long integers, real34 values, strings); other types fall back to
// their type name so a result-type change is still visible.
static void read_register_value_string(calcRegister_t reg, char *out,
                                       size_t out_len) {
  uint32_t data_type = getRegisterDataType(reg);

  if (data_type == dtLongInteger) {
    longInteger_t lgInt;
    char digits[3000];

    convertLongIntegerRegisterToLongInteger(reg, lgInt);
    longIntegerToAllocatedString(lgInt, digits, (int32_t)sizeof(digits));
    longIntegerFree(lgInt);
    snprintf(out, out_len, "longint:%s", digits);
  } else if (data_type == dtReal34) {
    char str[1000];

    real34ToString(REGISTER_REAL34_DATA(reg), str);
    snprintf(out, out_len, "real34:%s", str);
  } else if (data_type == dtString) {
    char str[2000];

    stringToUtf8(REGISTER_STRING_DATA(reg), (uint8_t *)str);
    snprintf(out, out_len, "string:%s", str);
  } else {
    snprintf(out, out_len, "type:%s",
             getRegisterDataTypeName(reg, false, false));
  }
}

static workload_result_t
run_program_fixture_workload(const char *runtime_dir, const char *program_root,
                             const program_fixture_scenario_t *scenario) {
  function_worker_t worker;
  pthread_t worker_thread;
  uint64_t activity_started_at = 0;
  bool saw_pause = false;
  bool saw_waiting = false;
  bool saw_view = false;
  bool saw_lcd_refresh = false;
  bool requested_direct_stop = false;
  bool sent_resume_key = false;
  bool uses_param = false;
  calcRegister_t label = INVALID_VARIABLE;
  uint64_t last_direct_stop_request_at = 0;
  uint16_t load_step = 0;
  uint16_t max_step = 0;
  uint16_t run_parameter = NOPARAM;
  uint64_t deadline = 0;
  uint64_t direct_stop_requests = 0;
  uint64_t lcd_refresh_count = 0;
  uint64_t timeout_ms = resolve_program_timeout_ms(scenario->timeout_ms);
  int16_t run_function_id = ITM_RS;
  const stop_policy_t stop_policy =
      run_to_completion_requested() ? STOP_POLICY_NONE : scenario->stop_policy;

  if (scenario->source == WORKLOAD_SOURCE_PROGRAM_FILE) {
    if (!stage_program_file(runtime_dir, program_root,
                            scenario->program_name)) {
      return WORKLOAD_RESULT_FAIL;
    }
  }

  r47_init_runtime();
  if (scenario->seed_runtime != NULL && !scenario->seed_runtime()) {
    fprintf(stderr, "ERROR: %s workload failed to seed runtime state\n",
            scenario->program_name);
    return WORKLOAD_RESULT_FAIL;
  }

  // Every real dispatch path (keyboard, fnRunProgram) clears dynamicMenuItem
  // before touching programs; the harness drives the core directly, so reset it
  // here too. Otherwise fnLoadProgram's goToGlobalStep() takes the dynamic-menu
  // label branch and early-returns without activating the loaded program, and
  // R/S then runs nothing (currentLocalStepNumber stays 0).
  dynamicMenuItem = -1;

  if (scenario->source == WORKLOAD_SOURCE_PROGRAM_FILE) {
    fnLoadProgram(NOPARAM);
    if (fail_last_error(scenario->program_name)) {
      return WORKLOAD_RESULT_FAIL;
    }
    if (numberOfPrograms == 0u) {
      fprintf(stderr, "ERROR: %s workload did not load any programs\n",
              scenario->program_name);
      return WORKLOAD_RESULT_FAIL;
    }
  } else {
    // ALL_LABELS searches the global and the local labels, as a built-in XEQ
    // target needs.
    label = findNamedLabel(scenario->program_name, ALL_LABELS);
    if (label == INVALID_VARIABLE) {
      fprintf(stderr, "ERROR: %s workload could not resolve built-in label\n",
              scenario->program_name);
      return WORKLOAD_RESULT_FAIL;
    }
    run_function_id = ITM_XEQ;
    run_parameter = label;
    uses_param = true;
  }

  load_step = currentLocalStepNumber;
  max_step = currentLocalStepNumber;
  // runProgram pushes the screen once as a run starts, so only a refresh after that one
  // shows the program did something.
  r47_reset_host_lcd_refresh_count();
  publish_watched(); // the state at the load, before the worker owns the core
  r47_keys_set_poll_hook(publish_watched);
  if (!start_worker(&worker, run_function_id, run_parameter, uses_param,
                    &worker_thread)) {
    return WORKLOAD_RESULT_FAIL;
  }

  deadline = monotonic_ms() + timeout_ms;
  while (!atomic_load(&worker.done)) {
    uint64_t now = monotonic_ms();

    if (now >= deadline) {
      break;
    }

    const watched_t seen = read_watched();
    // A stop this loop sent can land inside the solver, which then reports
    // "Solver abort": the answer to that stop, not a fault of the workload.
    if (!(requested_direct_stop && seen.lastError == ERROR_SOLVER_ABORT) &&
        fail_error(scenario->program_name, seen.lastError)) {
      return WORKLOAD_RESULT_FAIL;
    }

    if (seen.step > max_step) {
      max_step = seen.step;
    }
    saw_view = saw_view || seen.tempInfo == TI_VIEW_REGISTER;
    saw_waiting = saw_waiting || seen.runStop == PGM_WAITING;
    lcd_refresh_count = seen.lcdRefreshes;
    saw_lcd_refresh = saw_lcd_refresh || lcd_refresh_count > 1u;

    if (seen.runStop == PGM_PAUSED) {
      saw_pause = true;
      if (scenario->resume_pause_with_zero_key && !sent_resume_key) {
        r47_key_push(1);
        usleep(20000);
        r47_key_push(0);
        sent_resume_key = true;
      }
    }

    if ((max_step > load_step || saw_pause || saw_waiting || saw_view ||
         saw_lcd_refresh) &&
        activity_started_at == 0u) {
      activity_started_at = now;
    }

    if (stop_policy == STOP_POLICY_DIRECT_AFTER_ACTIVITY &&
        activity_started_at != 0u &&
        now - activity_started_at >= scenario->stop_after_activity_ms &&
        now - last_direct_stop_request_at >= 250u &&
        (seen.runStop == PGM_RUNNING || seen.runStop == PGM_PAUSED)) {
      // R/S, as the keypad sends it: the running program polls for it.
      r47_key_push(36);
      r47_key_push(0);
      requested_direct_stop = true;
      last_direct_stop_request_at = now;
      direct_stop_requests++;
    }

    usleep(5000);
  }

  if (!atomic_load(&worker.done)) {
    if (stop_policy == STOP_POLICY_DIRECT_AFTER_ACTIVITY &&
        activity_started_at != 0u) {
      fprintf(stderr,
              "WARN: %s bounded interrupt timed out "
              "(timeoutMs=%llu, directStop=%s, directStopRequests=%llu, "
              "runStop=%u)\n",
              scenario->program_name, (unsigned long long)timeout_ms,
              requested_direct_stop ? "yes" : "no",
              (unsigned long long)direct_stop_requests,
              (unsigned int)programRunStop);
      return WORKLOAD_RESULT_STOP_TIMEOUT;
    }
    fprintf(stderr, "ERROR: %s workload timed out (timeoutMs=%llu)\n",
            scenario->program_name, (unsigned long long)timeout_ms);
    return WORKLOAD_RESULT_FAIL;
  }
  if (!finish_worker(worker_thread)) {
    fprintf(stderr, "ERROR: Failed to join %s worker thread\n",
            scenario->program_name);
    return WORKLOAD_RESULT_FAIL;
  }
  r47_keys_set_poll_hook(NULL);
  r47_keys_claim_calculator_thread();
  // The loop above polls every 5 ms while the worker runs, so an error that ends
  // the program between two polls is seen only here. The R/S this harness sends
  // can land inside the solver, which then reports "Solver abort": the answer to
  // that stop, not a fault of the workload.
  if (!(requested_direct_stop && lastErrorCode == ERROR_SOLVER_ABORT) &&
      fail_last_error(scenario->program_name)) {
    return WORKLOAD_RESULT_FAIL;
  }

  saw_pause = saw_pause || programRunStop == PGM_PAUSED;
  saw_waiting = saw_waiting || programRunStop == PGM_WAITING;
  saw_view = saw_view || temporaryInformation == TI_VIEW_REGISTER;
  lcd_refresh_count = r47_get_host_lcd_refresh_count();
  saw_lcd_refresh = saw_lcd_refresh || lcd_refresh_count > 1u;

  if (max_step <= load_step && !saw_pause && !saw_waiting && !saw_view &&
      !saw_lcd_refresh) {
    fprintf(stderr,
            "ERROR: %s workload never showed run activity after load "
            "(load_step=%u, max_step=%u, tempInfo=%u, runStop=%u, "
            "lcdRefreshes=%llu)\n",
            scenario->program_name, (unsigned int)load_step,
            (unsigned int)max_step, (unsigned int)temporaryInformation,
            (unsigned int)programRunStop,
            (unsigned long long)r47_get_host_lcd_refresh_count());
    return WORKLOAD_RESULT_FAIL;
  }
  if (programRunStop == PGM_RUNNING || programRunStop == PGM_PAUSED) {
    fprintf(stderr,
            "ERROR: %s workload finished in an unexpected run state %u\n",
            scenario->program_name, (unsigned int)programRunStop);
    return WORKLOAD_RESULT_FAIL;
  }
  // A bounded-stop scenario tests the stop only if its R/S was pushed: a program
  // that ends by itself inside the window would pass without it.
  if (stop_policy == STOP_POLICY_DIRECT_AFTER_ACTIVITY &&
      !requested_direct_stop) {
    fprintf(stderr,
            "ERROR: %s finished before any direct stop was requested, so the "
            "stop seam went untested\n",
            scenario->program_name);
    return WORKLOAD_RESULT_FAIL;
  }
  // Every long integer the core allocates through GMP must be freed by the time
  // a program ends: upstream's own self-check in items.c holds gmpMemInBytes at
  // 0 after each operation outside a solver, an integral, or a plot. GMP hands
  // the hooks each block's real size, as its manual's Custom Allocation says, so
  // a non-zero count is a leaked long integer, which ASan would report only at
  // exit.
  // R47_WORKLOAD_SEED_GMP_LEAK=1 leaks one on purpose, to prove this fires.
  const char *seed_gmp_leak = getenv("R47_WORKLOAD_SEED_GMP_LEAK");
  if (seed_gmp_leak != NULL && strcmp(seed_gmp_leak, "1") == 0) {
    mpz_t leaked;
    mpz_init_set_ui(leaked, 1u);
  }
  if (gmpMemInBytes != 0u) {
    fprintf(stderr,
            "ERROR: %s left %zu bytes of GMP memory allocated; a long integer "
            "was not freed\n",
            scenario->program_name, gmpMemInBytes);
    return WORKLOAD_RESULT_FAIL;
  }

  char x_value[3200];
  read_register_value_string(REGISTER_X, x_value, sizeof(x_value));
  fprintf(stderr, "INFO: %s X register = %s\n", scenario->program_name,
          x_value);
  if (scenario->expected_x_sequence != NULL) {
    long actual_sequence[64];
    size_t actual_len = extract_int_sequence(x_value, actual_sequence,
                                             sizeof(actual_sequence) /
                                                 sizeof(actual_sequence[0]));

    bool sequence_matches = actual_len == scenario->expected_x_sequence_len;
    for (size_t i = 0; sequence_matches && i < actual_len; ++i) {
      if (actual_sequence[i] != (long)scenario->expected_x_sequence[i]) {
        sequence_matches = false;
      }
    }

    if (!sequence_matches) {
      fprintf(stderr,
              "ERROR: %s workload produced the wrong result: X=%s (parsed %zu "
              "integers; the verified solution has %zu)\n",
              scenario->program_name, x_value, actual_len,
              scenario->expected_x_sequence_len);
      return WORKLOAD_RESULT_FAIL;
    }
  }
  if (scenario->expected_y_digits != NULL) {
    char y_value[3200];
    read_register_value_string(REGISTER_Y, y_value, sizeof(y_value));
    const char *y_digits =
        strncmp(y_value, "longint:", 8) == 0 ? y_value + 8 : NULL;
    if (y_digits == NULL ||
        strcmp(y_digits, scenario->expected_y_digits) != 0) {
      fprintf(stderr,
              "ERROR: %s workload produced the wrong result: Y=%s, not the "
              "%zu verified digits\n",
              scenario->program_name, y_value,
              strlen(scenario->expected_y_digits));
      return WORKLOAD_RESULT_FAIL;
    }
  }

  const uint64_t display_hash = compute_display_hash();
  fprintf(stderr, "INFO: %s display hash = 0x%016llx\n", scenario->program_name,
          (unsigned long long)display_hash);
  if (scenario->expected_display_hash != 0u &&
      display_hash != scenario->expected_display_hash) {
    fprintf(stderr,
            "ERROR: %s produced the wrong final display: hash=0x%016llx "
            "(expected 0x%016llx)\n",
            scenario->program_name, (unsigned long long)display_hash,
            (unsigned long long)scenario->expected_display_hash);
    return WORKLOAD_RESULT_FAIL;
  }

  fprintf(stderr,
          "PASS: %s workload loaded and ran (load_step=%u, max_step=%u, "
          "pause=%s, waiting=%s, view=%s, lcdRefreshes=%llu, directStop=%s, "
          "directStopRequests=%llu, x=%s)\n",
          scenario->program_name, (unsigned int)load_step,
          (unsigned int)max_step, saw_pause ? "yes" : "no",
          saw_waiting ? "yes" : "no", saw_view ? "yes" : "no",
          (unsigned long long)r47_get_host_lcd_refresh_count(),
          requested_direct_stop ? "yes" : "no",
          (unsigned long long)direct_stop_requests, x_value);
  return WORKLOAD_RESULT_PASS;
}

// MANSLV2 solves cos x = x by secant steps to 1000 digits and leaves the root
// as an XFN triplet: X the multiplier 1E-999, Y these digits, the root's first
// 999 after "0.", and Z the carry. They are the Dottie number's, which
// test_manslv2_root_contract.py computes apart from the core, by Newton's
// method in Python's decimal module, and holds this copy and
// ProgramFixtureInstrumentedTest.kt's to; the root's next digits, 0295, keep
// the cut away from a rounding edge.
static const char kManslv2RootDigits[] =
    "7390851332151606416553120876738734040134117589007574649656806357732846"
    "5488354759459937610693176653184980124664398716302771490369130842031578"
    "0440574620778688524903891539289438845095234801335631276772231580956353"
    "7765724512043734199364335125384097800343406467004794021434780802718018"
    "8377113613820420663163350372779916967312232300613886582036217708109978"
    "9706268424058809489868326186060048589895854872573676401507522760818039"
    "1459518101628159120096461646067544051326415171064466281109360825848783"
    "7138395555617514149471593900627752756325863493886973014083665152511520"
    "4267885153025294171803651764201770860718992760160987432715455226756579"
    "8246297611775539616699549311158566534834953838523159636025274995587252"
    "5066664013131874013925388880552061869859213925252854154110791002998282"
    "9298640521690465547366968714387356460065212254689149975920969975850136"
    "4249508565047324972584248371554836483437275837467525453358006642004788"
    "3971885848901453115506041781233704777395347171034511958546007265614647"
    "2141978753738802368";

static const program_fixture_scenario_t kProgramFixtureScenarios[] = {
    {.program_name = "BinetV4.p47",
     .source = WORKLOAD_SOURCE_PROGRAM_FILE,
     .timeout_ms = 20000u,
     .resume_pause_with_zero_key = false,
     .seed_runtime = NULL,
     .stop_policy = STOP_POLICY_NONE,
     .stop_after_activity_ms = 0u,
     // A regression pin, not an independent oracle: the hash is this harness's
     // own recorded output, so it proves the final image did not change, not
     // that it is right. Re-pin only with a bitmap diff that accounts for every
     // moved pixel, as the GudrmPL entry below describes. Run-to-run
     // deterministic over repeated host runs: BinetV4 parks at its plot prompt,
     // leaving a stable final image. BinetV4 does not end in
     // GRAPHMODE: its rows 0..19 are status bar at full width, measured as the
     // ten date cells at x 25..102 (pitch 8 from X_DATE) plus annunciator runs
     // at 138-149, 160-165, 186-216, 264-290 and 315-327. The date is masked and
     // the annunciators are not, so a mode regression moves this golden and a
     // new calendar day does not. Each re-bless and its bitmap diff is in the
     // commit that made it.
     .expected_display_hash = 0x015d36bb0e5925faull},
    {.program_name = "GudrmPL.p47",
     .source = WORKLOAD_SOURCE_PROGRAM_FILE,
     .timeout_ms = 20000u,
     .resume_pause_with_zero_key = false,
     .seed_runtime = NULL,
     .stop_policy = STOP_POLICY_NONE,
     .stop_after_activity_ms = 0u,
     // A regression pin, not an independent oracle: the hash is this harness's
     // own recorded output. Verified run-to-run deterministic over repeated host
     // runs; GudrmPL runs the Gudermannian plot to natural completion. Unlike the other fixtures it
     // ends in GRAPHMODE and paints no status bar at all: its rows 0..19 carry
     // only plot frame, measured at x 158-159, 279-281 and 386-390. Masking the
     // whole band would have discarded those 94 pixels for no gain, which is why
     // the mask is columns rather than rows.
     // All three softkey rows are inside the digest (measured 838 + 705 + 733
     // pixels over y 171..239). GudrmPL ends PLSTAT then PLTFCNS, so upstream
     // fnPseudoMenu in softmenus.c decides which softmenu it lands on and can
     // move this golden with every plot-area row bit-identical. That is wanted:
     // a moved pin is the harness catching changed chrome. Diff the two
     // bitmaps by row before re-blessing -- a diff confined to y >= 171 is
     // changed chrome, a plot-area row that moves is a changed result.
     .expected_display_hash = 0xac3443a946abd291ull},
    {.program_name = "MANSLV2.p47",
     .source = WORKLOAD_SOURCE_PROGRAM_FILE,
     .timeout_ms = 15000u,
     .resume_pause_with_zero_key = false,
     .seed_runtime = NULL,
     // The solve converges and ends by itself, measured at 1.27 s from load at
     // -O2 on one host on upstream 7d89b4833c, and must leave the root.
     .stop_policy = STOP_POLICY_NONE,
     .stop_after_activity_ms = 0u,
     .expected_y_digits = kManslv2RootDigits},
    {.program_name = "MANSLV2.p47:stop",
     .source = WORKLOAD_SOURCE_PROGRAM_FILE,
     .timeout_ms = 15000u,
     .resume_pause_with_zero_key = false,
     .seed_runtime = NULL,
     // Liveness-only, by design: STOP_POLICY_DIRECT_AFTER_ACTIVITY interrupts the
     // run after sustained activity, so there is no completed state to assert.
     // This scenario proves the bounded-interrupt path stays responsive (it stops
     // on request without hanging); the MANSLV2.p47 scenario above holds the
     // result.
     // Keep the window a fifth of MANSLV2's natural run, the 1.27 s above: a
     // window near it lets a fast machine finish first and fail the stop-seam
     // check. ProgramFixtureInstrumentedTest.kt holds the same window. The PGO
     // collector runs it to that end instead (HOST_WORKLOAD_RUN_TO_COMPLETION),
     // under timeout_ms.
     .stop_policy = STOP_POLICY_DIRECT_AFTER_ACTIVITY,
     .stop_after_activity_ms = 250u},
    {.program_name = "NQueens.p47",
     .source = WORKLOAD_SOURCE_PROGRAM_FILE,
     .timeout_ms = 20000u,
     .resume_pause_with_zero_key = true,
     .seed_runtime = seed_nqueens_n8_input,
     .stop_policy = STOP_POLICY_NONE,
     .stop_after_activity_ms = 0u,
     // Independently verified valid 8-queens solution (see seed_nqueens_n8_input).
     // Asserted as an integer sequence so an upstream change to the vector's
     // display format, its spacing or its separators, does not break a
     // still-correct result.
     .expected_x_sequence = (const int[]){8, 4, 1, 3, 6, 2, 7, 5},
     .expected_x_sequence_len = 8},
    {.program_name = "SPIRALk.p47",
     .source = WORKLOAD_SOURCE_PROGRAM_FILE,
     .timeout_ms = 20000u,
     .resume_pause_with_zero_key = true,
     .seed_runtime = seed_spiralk_runtime_registers,
     .stop_policy = STOP_POLICY_NONE,
     .stop_after_activity_ms = 0u,
     // The final X, 150, is the program's own loop limit: step 38 enters 150 and
     // x<=? Y jumps to EXIT once the size it computed, then in Y, reaches it. So
     // the pin shows the run reached EXIT, not that the size is right; nothing
     // here asserts Y. Its final plot IMAGE stays
     // un-oracled because it is NOT reproducible across machines: the number of
     // points plotted before it finishes depends on the pause/resume interleaving
     // (a pinned hash 0x8cfc1f2910613f3c locally failed CI with
     // 0xeae799e2c2ad6d93, and a later host run under the column mask produced a
     // third value again), so expected_display_hash stays 0.
     // extract_int_sequence reads 150 from the
     // "longint:150" register string. SPIRALk does paint a softmenu despite
     // ending on a plot: its bottom softkey row (y 217..239) is byte-identical
     // to BinetV4's, so "a plot fixture has no menu" is not a safe assumption.
     .expected_x_sequence = (const int[]){150},
     .expected_x_sequence_len = 1,
     .expected_display_hash = 0u},
};

static const program_fixture_scenario_t *
find_program_fixture_scenario(const char *program_name) {
  for (size_t index = 0; index < sizeof(kProgramFixtureScenarios) /
                                     sizeof(kProgramFixtureScenarios[0]);
       ++index) {
    if (strcmp(kProgramFixtureScenarios[index].program_name, program_name) ==
        0) {
      return &kProgramFixtureScenarios[index];
    }
  }

  return NULL;
}

int main(int argc, char **argv) {
  const char *program_root = NULL;
  const char *program_name = NULL;
  char runtime_dir[PATH_MAX];
  char resolved_program_root[PATH_MAX];

  for (int index = 1; index < argc; index++) {
    if (strcmp(argv[index], "--program-root") == 0 && index + 1 < argc) {
      // The core moves the working directory to its DATA folder, so a relative root
      // is resolved before it does.
      program_root = realpath(argv[++index], resolved_program_root);
      if (program_root == NULL) {
        fprintf(stderr, "ERROR: %s names no folder\n", argv[index]);
        return 1;
      }
      continue;
    }
    if (strcmp(argv[index], "--program-name") == 0 && index + 1 < argc) {
      program_name = argv[++index];
      continue;
    }

    usage(argv[0]);
    return 1;
  }

  if (program_root == NULL) {
    usage(argv[0]);
    return 1;
  }
  if (!create_runtime_directory(runtime_dir, sizeof(runtime_dir))) {
    fprintf(stderr, "ERROR: Failed to create runtime directory\n");
    return 1;
  }

  r47_native_preinit_path(runtime_dir);
  r47_init_runtime();

  if (program_name != NULL) {
    workload_result_t result;
    const program_fixture_scenario_t *scenario =
        find_program_fixture_scenario(program_name);

    if (scenario == NULL) {
      fprintf(stderr, "ERROR: Unknown host workload %s\n", program_name);
      return 1;
    }

    result = run_program_fixture_workload(runtime_dir, program_root, scenario);
    if (result == WORKLOAD_RESULT_STOP_TIMEOUT) {
      return 3;
    }
    return result == WORKLOAD_RESULT_PASS ? 0 : 1;
  }

  for (size_t index = 0; index < sizeof(kProgramFixtureScenarios) /
                                     sizeof(kProgramFixtureScenarios[0]);
       ++index) {
    workload_result_t result = run_program_fixture_workload(
        runtime_dir, program_root, &kProgramFixtureScenarios[index]);
    if (result == WORKLOAD_RESULT_STOP_TIMEOUT) {
      return 3;
    }
    if (result != WORKLOAD_RESULT_PASS) {
      return 1;
    }
  }

  return 0;
}
