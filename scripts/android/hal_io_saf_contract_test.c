// Host regression guard for the SAF branch of hal/io.c: each file path asks the
// host for the name and folder it should, and a save through a pipe arrives whole
// with nothing reported.
//
// It also holds the SNAP offer: a finished capture goes to the picker once, and
// whatever the answer the private file is gone and the next SNAP has a name. A SNAP
// here is what clipboard_overflow_harness.c measures fnSNAP doing on the real core.
//
// And it holds a running program's READP and IMPORTr to the file X names: asked of
// the work directory by name with no picker, and refused with no request when X
// names no file.
//
// Built without HOST_TOOL_BUILD, so ioFileOpen takes the branch the app takes;
// requestAndroidFile stands in for the picker and r47_upcall_open_named_file for
// WorkDirectory.kt's lookup. Built and run on the Linux host by
// run_hal_io_contract.sh; no emulator or device is required.

#include "c47.h"
#include "hal_io_core_stand_in.h"

#include <errno.h>
#include <limits.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

extern char _ioFileNameOverride[];
extern void set_android_base_path(const char *path);
extern void r47_arm_snap(void);
extern void r47_offer_snap(void);

char *tmpStringLabelOrVariableName;
static char labelStorage[32];

void stringToASCII(const char *in, char *out) { strcpy(out, in); }

static int reports = 0;
// show_warning in hal/io.c reports through it, and so does a capture cut short.
static int warnings = 0;
void r47_upcall_warning(const char *text) {
  (void)text;
  warnings++;
}

void r47_report_file_write_failure(void) { reports++; }

// The core's record of a read's file name, which hal/io.c writes, and the name the
// picker answered with, which jni_storage.c gives it.
char fileNameSelected[stateFileNameVarLength];
static char pickedName[256];
const char *r47_picked_file_name(void) { return pickedName; }

static int requestIsSave;
static char requestName[256];
static int requestCategory;
static int requestAnswer = -1;
static int requests = 0;

int requestAndroidFile(int isSave, const char *defaultName, int fileType) {
  requests++;
  requestIsSave = isSave;
  snprintf(requestName, sizeof(requestName), "%s", defaultName);
  requestCategory = fileType;
  return requestAnswer;
}

static char lookupName[NAME_MAX + 2];
static int lookupCategory;
static int lookupAnswer = -1;
static int lookups = 0;

int r47_upcall_open_named_file(const char *name, int fileType) {
  lookups++;
  snprintf(lookupName, sizeof(lookupName), "%s", name);
  lookupCategory = fileType;
  return lookupAnswer;
}

static int failures = 0;

static void expect_request(ioFilePath_t path, ioFileMode_t mode,
                           const char *label, const char *name, int category) {
  snprintf(labelStorage, sizeof(labelStorage), "%s", label);
  tmpStringLabelOrVariableName = labelStorage;
  requestAnswer = -1;
  requestName[0] = '\0';
  requestCategory = -1;
  int result = ioFileOpen(path, mode);
  int wantSave = mode == ioModeWrite;
  if (result != FILE_CANCEL || requestIsSave != wantSave ||
      strcmp(requestName, name) != 0 || requestCategory != category) {
    fprintf(stderr,
            "FAIL: path %d: result %d, save %d, '%s' in folder %d; want a "
            "canceled request, save %d, '%s' in folder %d\n",
            path, result, requestIsSave, requestName, requestCategory, wantSave,
            name, category);
    failures++;
  } else {
    printf("OK: path %d asks for '%s' in folder %d\n", path, name, category);
  }
}

// A state file picked for a read leaves its name, the last 19 bytes of it, in
// fileNameSelected, as GTK's ioFileOpen records it; a save leaves none.
static void expect_name_recorded(ioFilePath_t path, ioFileMode_t mode,
                                 const char *picked, const char *recorded) {
  snprintf(pickedName, sizeof(pickedName), "%s", picked);
  snprintf(fileNameSelected, sizeof(fileNameSelected), "%s", "stale");
  requestAnswer = open("/dev/null", mode == ioModeRead ? O_RDONLY : O_WRONLY);
  const int result = ioFileOpen(path, mode);
  ioFileClose();
  requestAnswer = -1;
  if (result != FILE_OK || strcmp(fileNameSelected, recorded) != 0) {
    fprintf(stderr,
            "FAIL: path %d of '%s' recorded '%s', result %d; want '%s'\n", path,
            picked, fileNameSelected, result, recorded);
    failures++;
  } else {
    printf("OK: path %d of '%s' records '%s'\n", path, picked, recorded);
  }
}

// WRXPall's bulk export writes one file per program; on Android each would open the
// picker, two per program, and a cancel would not stop the loop. The HAL refuses it, as
// the hardware refuses the item, so the loop asks for nothing.
// Fail unless path is refused at once, with a work directory that takes files:
// no picker request and no file written in it, where a path the SAF branch does
// not take would go on to write the directory's default.dat.
static void expect_refused_without_a_picker(ioFilePath_t path) {
  char base[] = "/tmp/hal-io-refused-XXXXXX";
  if (mkdtemp(base) == NULL) {
    fprintf(stderr, "FATAL: mkdtemp: %s\n", strerror(errno));
    exit(2);
  }
  set_android_base_path(base);
  char written[sizeof(base) + 32];
  snprintf(written, sizeof(written), "%s/default.dat", base);

  const int requestsBefore = requests;
  const int result = ioFileOpen(path, ioModeWrite);
  ioFileClose();
  struct stat info;
  const bool wroteAFile = stat(written, &info) == 0;
  if (result != FILE_ERROR || requests != requestsBefore || wroteAFile) {
    fprintf(stderr,
            "FAIL: path %d: result %d after %d picker request(s)%s; want "
            "FILE_ERROR, none, and no file\n",
            path, result, requests - requestsBefore,
            wroteAFile ? ", and wrote default.dat" : "");
    failures++;
  } else {
    printf("OK: path %d is refused without a picker or a file\n", path);
  }
  unlink(written);
  rmdir(base);
}

// Fail unless the capture is gone, the next SNAP has its name, and the offer asked
// and reported as many times as it should have.
static void expect_snap_settled(const char *what, const char *capture,
                                int wantRequests, int wantReports) {
  if (access(capture, F_OK) == 0 || strcmp(_ioFileNameOverride, capture) != 0 ||
      requests != wantRequests || reports != wantReports) {
    fprintf(
        stderr,
        "FAIL: %s: file %s, name '%s', %d request(s), %d report(s); want %d "
        "and %d\n",
        what, access(capture, F_OK) == 0 ? "kept" : "gone", _ioFileNameOverride,
        requests, reports, wantRequests, wantReports);
    failures++;
  } else {
    printf("OK: %s\n", what);
  }
  requests = 0;
  reports = 0;
}

// What fnSNAP leaves behind: the capture at the name it was given, and no name.
static void take_snap_bytes(const char *content, size_t length) {
  FILE *capture = fopen(_ioFileNameOverride, "wb");
  if (capture == NULL || fwrite(content, 1, length, capture) != length ||
      fclose(capture) != 0) {
    fprintf(stderr, "FATAL: cannot write '%s': %s\n", _ioFileNameOverride,
            strerror(errno));
    exit(2);
  }
  _ioFileNameOverride[0] = '\0';
}

static void take_snap(const char *content) {
  take_snap_bytes(content, strlen(content));
}

// A capture of length bytes whose header, as fnScreenDump writes it, says it holds
// declared bytes.
static void write_bitmap(char *content, size_t length, uint32_t declared) {
  memset(content, 'x', length);
  content[0] = 'B';
  content[1] = 'M';
  for (int i = 0; i < 4; i++) {
    content[2 + i] = (char)(declared >> (8 * i));
  }
}

static void check_snap(void) {
  static char bitmap[11];
  write_bitmap(bitmap, sizeof(bitmap), sizeof(bitmap));
  char base[] = "/tmp/hal-io-snap-XXXXXX";
  if (mkdtemp(base) == NULL) {
    fprintf(stderr, "FATAL: mkdtemp: %s\n", strerror(errno));
    exit(2);
  }
  set_android_base_path(base);
  char capture[sizeof(base) + 16];
  snprintf(capture, sizeof(capture), "%s/snap.bmp", base);
  requests = 0;
  reports = 0;

  r47_offer_snap();
  if (requests != 0 || _ioFileNameOverride[0] != '\0') {
    fprintf(stderr, "FAIL: an offer ran before anything was armed\n");
    failures++;
  }

  snprintf(_ioFileNameOverride, sizeof(capture), "%s", capture);
  take_snap("left by a process that died");
  r47_arm_snap();
  expect_snap_settled("arming drops a capture a dead process left", capture, 0,
                      0);

  r47_offer_snap();
  expect_snap_settled("an armed name asks for nothing", capture, 0, 0);

  // The name going empty is the signal, not the file being there.
  FILE *present = fopen(capture, "wb");
  if (present == NULL || fclose(present) != 0) {
    fprintf(stderr, "FATAL: cannot write '%s': %s\n", capture, strerror(errno));
    exit(2);
  }
  r47_offer_snap();
  if (requests != 0 || access(capture, F_OK) != 0) {
    fprintf(stderr, "FAIL: an armed name offered the file beside it\n");
    failures++;
  }
  unlink(capture);

  // A short capture, the size SNAP writes, and exact multiples of the copy's chunk.
  static const size_t sizes[] = {sizeof(bitmap), 12610, 4096, 8192};
  for (size_t i = 0; i < sizeof(sizes) / sizeof(sizes[0]); i++) {
    static char content[16384];
    static char received[sizeof(content)];
    write_bitmap(content, sizes[i], (uint32_t)sizes[i]);
    int ends[2];
    if (pipe(ends) != 0) {
      fprintf(stderr, "FATAL: pipe: %s\n", strerror(errno));
      exit(2);
    }
    take_snap_bytes(content, sizes[i]);
    requestAnswer = ends[1];
    const int requestsBefore = requests;
    r47_offer_snap();
    if (requests == requestsBefore) {
      close(ends[1]); // nothing took the picker's end, so nothing will close it
    }
    ssize_t count = read(ends[0], received, sizeof(received) - 1);
    char extra;
    ssize_t atEnd = read(ends[0], &extra, 1);
    close(ends[0]);
    size_t nameLength = strlen(requestName);
    if (count != (ssize_t)sizes[i] ||
        memcmp(received, content, sizes[i]) != 0 || atEnd != 0 ||
        requestIsSave != 1 || requestCategory != 3 ||
        nameLength != strlen("20261106-14000000.bmp") ||
        strcmp(requestName + nameLength - 6, "00.bmp") != 0) {
      fprintf(stderr,
              "FAIL: a capture of %zu bytes sent %zd, end %zd, as save %d of "
              "'%s' in folder %d\n",
              sizes[i], count, atEnd, requestIsSave, requestName,
              requestCategory);
      failures++;
    }
    expect_snap_settled(
        "a capture reaches the picker's file as a BMP in SCREENS", capture, 1,
        0);
  }

  // A capture the disk cut short: its header names more bytes than the file holds.
  static char cut[4096];
  write_bitmap(cut, sizeof(cut), 12610);
  take_snap_bytes(cut, sizeof(cut));
  requestAnswer = -1;
  warnings = 0;
  r47_offer_snap();
  expect_snap_settled("a capture cut short asks for nothing", capture, 0, 0);
  if (warnings != 1) {
    fprintf(stderr, "FAIL: a capture cut short gave %d warnings, not 1\n",
            warnings);
    failures++;
  }

  take_snap_bytes(bitmap, sizeof(bitmap));
  requestAnswer = -1;
  r47_offer_snap();
  expect_snap_settled("a canceled picker drops the capture", capture, 1, 0);

  take_snap_bytes(bitmap, sizeof(bitmap));
  requestAnswer = open("/dev/full", O_WRONLY);
  r47_offer_snap();
  expect_snap_settled("a capture the file refuses is reported", capture, 1, 1);

  _ioFileNameOverride[0] = '\0';
  requestAnswer = -1;
  r47_offer_snap();
  expect_snap_settled("a capture the core could not write offers nothing",
                      capture, 0, 0);

  static const char *const folders[] = {STATE_DIR, PROGRAMS_DIR, SAVE_DIR};
  for (size_t i = 0; i < sizeof(folders) / sizeof(folders[0]); i++) {
    char folder[sizeof(base) + 32];
    snprintf(folder, sizeof(folder), "%s/%s", base, folders[i]);
    rmdir(folder);
  }
  rmdir(base);
}

// Open path with X holding x (NULL: a real number) while the program is in state run.
static int open_with_x(ioFilePath_t path, const char *x, uint8_t run) {
  setX(x);
  programRunStop = run;
  requests = 0;
  lookups = 0;
  lookupName[0] = '\0';
  lookupCategory = -1;
  snprintf(fileNameSelected, sizeof(fileNameSelected), "%s", "stale");
  const int result = ioFileOpen(path, ioModeRead);
  ioFileClose();
  programRunStop = PGM_STOPPED;
  return result;
}

// A running program's READP and IMPORTr ask the work directory for the file X names,
// in its folder, with no picker, and a found one opens with its name recorded, the
// last 19 bytes of it, as a picked one's is.
static void expect_named_in_x(ioFilePath_t path, const char *x,
                              const char *name, int category,
                              const char *recorded) {
  lookupAnswer = open("/dev/null", O_RDONLY);
  const int result = open_with_x(path, x, PGM_RUNNING);
  lookupAnswer = -1;
  if (result != FILE_OK || requests != 0 || lookups != 1 ||
      strcmp(lookupName, name) != 0 || lookupCategory != category ||
      strcmp(fileNameSelected, recorded) != 0) {
    fprintf(
        stderr,
        "FAIL: path %d with X '%s': result %d, %d picker(s), %d lookup(s) of "
        "'%s' in folder %d, recorded '%s'; want FILE_OK, none, one of '%s' in "
        "folder %d, recorded '%s'\n",
        path, x, result, requests, lookups, lookupName, lookupCategory,
        fileNameSelected, name, category, recorded);
    failures++;
  } else {
    printf("OK: a running program's path %d opens '%s' in folder %d\n", path,
           name, category);
  }
}

// X that names no file is FILE_ERROR, which the core reports as a file it cannot
// read, before any lookup or picker.
static void expect_x_refused(ioFilePath_t path, const char *what,
                             const char *x) {
  const int result = open_with_x(path, x, PGM_RUNNING);
  if (result != FILE_ERROR || requests != 0 || lookups != 0) {
    fprintf(
        stderr,
        "FAIL: path %d with %s: result %d after %d picker(s) and %d lookup(s); "
        "want FILE_ERROR and neither\n",
        path, what, result, requests, lookups);
    failures++;
  } else {
    printf("OK: a running program's path %d refuses %s\n", path, what);
  }
}

static void check_file_named_in_x(void) {
  expect_named_in_x(ioPathLoadProgram, "PRIME", "PRIME.p47", 1, "PRIME.p47");
  expect_named_in_x(ioPathRegImport, "PRIME", "PRIME.d47", 4, "PRIME.d47");
  expect_named_in_x(ioPathLoadProgram, "a-long-program-name",
                    "a-long-program-name.p47", 1, "ng-program-name.p47");

  // X leads through a folder below PROGRAMS or DATA, as upstream's INST47 does, and
  // the name recorded is the file's alone.
  expect_named_in_x(ioPathLoadProgram, "ALMA47/NAVINIT", "ALMA47/NAVINIT.p47",
                    1, "NAVINIT.p47");
  expect_named_in_x(ioPathRegImport, "SKY/2027/ALC", "SKY/2027/ALC.d47", 4,
                    "ALC.d47");

  // The longest name a folder holds, NAME_MAX bytes with the extension, is asked for;
  // one byte more is refused.
  char longest[NAME_MAX + 2];
  memset(longest, 'A', sizeof(longest));
  longest[NAME_MAX - strlen(PRGM_EXT)] = '\0';
  char longestFile[NAME_MAX + 2];
  snprintf(longestFile, sizeof(longestFile), "%s%s", longest, PRGM_EXT);
  expect_named_in_x(ioPathLoadProgram, longest, longestFile, 1,
                    "AAAAAAAAAAAAAAA.p47");
  longest[NAME_MAX - strlen(PRGM_EXT)] = 'A';
  longest[NAME_MAX - strlen(PRGM_EXT) + 1] = '\0';
  expect_x_refused(ioPathLoadProgram, "a name past NAME_MAX", longest);

  expect_x_refused(ioPathLoadProgram, "a real number in X", NULL);
  expect_x_refused(ioPathRegImport, "a real number in X", NULL);
  expect_x_refused(ioPathLoadProgram, "an empty string", "");
  expect_x_refused(ioPathLoadProgram, "a string cut inside a glyph", "AB\x80");
  expect_x_refused(ioPathLoadProgram, "a '..', which leaves the folder",
                   "../PRIME");
  expect_x_refused(ioPathRegImport, "a '..' behind a folder",
                   "SKY/../../STATE/PRIME");
  expect_x_refused(ioPathLoadProgram, "a '.' for a folder", "./PRIME");
  expect_x_refused(ioPathLoadProgram, "a path from the root", "/PRIME");
  expect_x_refused(ioPathLoadProgram, "a folder with no name",
                   "ALMA47//NAVINIT");
  expect_x_refused(ioPathLoadProgram, "a folder and no file", "ALMA47/");

  // A name the work directory does not hold is the core's file it cannot read.
  const int missing = open_with_x(ioPathLoadProgram, "MISSING", PGM_RUNNING);
  if (missing != FILE_ERROR || lookups != 1 || requests != 0) {
    fprintf(
        stderr,
        "FAIL: a name the work directory lacks: result %d after %d lookup(s) "
        "and %d picker(s); want FILE_ERROR, one, and none\n",
        missing, lookups, requests);
    failures++;
  } else {
    printf("OK: a name the work directory lacks is FILE_ERROR\n");
  }

  // Only a running program names its file: a READP from the keys, a paused or a
  // stopped program's, asks the picker as before, and so does every other file a
  // running program opens.
  const int failuresBefore = failures;
  static const uint8_t notRunning[] = {PGM_STOPPED, PGM_PAUSED, PGM_WAITING,
                                       PGM_SINGLE_STEP};
  for (size_t i = 0; i < sizeof(notRunning) / sizeof(notRunning[0]); i++) {
    const int result = open_with_x(ioPathLoadProgram, "PRIME", notRunning[i]);
    if (result != FILE_CANCEL || requests != 1 || lookups != 0) {
      fprintf(
          stderr,
          "FAIL: READP in run state %d: result %d after %d picker(s) and %d "
          "lookup(s); want the picker alone\n",
          notRunning[i], result, requests, lookups);
      failures++;
    }
  }
  const int state = open_with_x(ioPathLoadStateFile, "PRIME", PGM_RUNNING);
  if (state != FILE_CANCEL || requests != 1 || lookups != 0) {
    fprintf(stderr,
            "FAIL: a running program's state file load: result %d after %d "
            "picker(s) and %d lookup(s); want the picker alone\n",
            state, requests, lookups);
    failures++;
  }
  if (failures == failuresBefore) {
    printf(
        "OK: READP outside a run, and a running program's other files, ask the "
        "picker\n");
  }
}

int main(void) {
  check_snap();
  check_file_named_in_x();

  expect_request(ioPathRegExport, ioModeWrite, "", "data.d47", 4);
  expect_request(ioPathRegImport, ioModeRead, "", "data.d47", 4);
  expect_request(ioPathSaveStateFile, ioModeWrite, "", "state.s47", 0);
  expect_request(ioPathLoadStateFile, ioModeRead, "", "state.s47", 0);
  expect_request(ioPathManualSave, ioModeWrite, "", "R47.sav", 2);
  expect_request(ioPathSaveProgram, ioModeWrite, "PRIME", "PRIME.p47", 1);
  expect_request(ioPathSaveProgram, ioModeWrite, "", "program.p47", 1);
  expect_request(ioPathLoadProgram, ioModeRead, "", "program.p47", 1);
  expect_request(ioPathExportRTFProgram, ioModeWrite, "PRIME", "PRIME.rtf", 1);
  expect_name_recorded(ioPathLoadStateFile, ioModeRead, "mystate.s47",
                       "mystate.s47");
  expect_name_recorded(ioPathLoadStateFile, ioModeRead,
                       "a-very-long-state-file-name.s47",
                       "state-file-name.s47");
  expect_name_recorded(ioPathSaveStateFile, ioModeWrite, "mystate.s47", "");
  expect_refused_without_a_picker(ioPathSaveAllPrograms);
  expect_refused_without_a_picker(ioPathExportRTFAllPrograms);

  int ends[2];
  if (pipe(ends) != 0) {
    fprintf(stderr, "FATAL: pipe: %s\n", strerror(errno));
    return 2;
  }

  // A save writes the pipe DocumentTransfer drains. fsync on it answers EINVAL,
  // which loses nothing, so a whole save reports nothing.
  static const char payload[] = "DATA_FILE_REVISION\n0\n";
  requestAnswer = ends[1];
  reports = 0;
  if (ioFileOpen(ioPathRegExport, ioModeWrite) != FILE_OK) {
    fprintf(stderr, "FAIL: a save to a pipe was refused\n");
    failures++;
  } else {
    ioFileWrite(payload, sizeof(payload) - 1);
    ioFileClose();
    char received[sizeof(payload)] = {0};
    ssize_t count = read(ends[0], received, sizeof(received));
    char extra;
    ssize_t atEnd = read(ends[0], &extra, 1);
    if (count != (ssize_t)sizeof(payload) - 1 ||
        strcmp(received, payload) != 0 || atEnd != 0 || reports != 0) {
      fprintf(stderr,
              "FAIL: the pipe got %zd bytes, end %zd, with %d report(s)\n",
              count, atEnd, reports);
      failures++;
    } else {
      printf("OK: a save through a pipe arrives whole and reports nothing\n");
    }
  }
  close(ends[0]);

  return failures == 0 ? 0 : 1;
}
