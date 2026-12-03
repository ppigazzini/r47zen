// Force-included into upstream's softmenus.c alone, by CMakeLists.txt and
// keypad_host_build.sh. In that file only, it renames the calls that draw a
// softkey to softkey_capture.c's r47_capture_* functions, which record each
// draw and then make it, and it renames the file's own definition of
// showSoftmenuCurrentPart, so the one every other file calls is
// softkey_capture.c's, which runs the capture around upstream's draw.
//
// The preprocessor applies the renames before the compiler sees the file, so
// no optimization, ThinLTO's included, can take a call around the capture.
// The file holds #defines only, since it is included before everything else.
#ifndef R47_SOFTKEY_CAPTURE_REDIRECT_H
#define R47_SOFTKEY_CAPTURE_REDIRECT_H

#define showSoftmenuCurrentPart r47_upstream_showSoftmenuCurrentPart

#define showString r47_capture_showString
#define showStringEnhanced r47_capture_showStringEnhanced
#define RB_UNCHECKED r47_capture_RB_UNCHECKED
#define RB_CHECKED r47_capture_RB_CHECKED
#define CB_UNCHECKED r47_capture_CB_UNCHECKED
#define CB_CHECKED r47_capture_CB_CHECKED
#define MB_MACRO r47_capture_MB_MACRO
#define MB_MACRO_CHECKED r47_capture_MB_MACRO_CHECKED
#define plotline1 r47_capture_plotline1
#define bitblt24 r47_capture_bitblt24
#define lcd_fill_rect r47_capture_lcd_fill_rect

#endif // R47_SOFTKEY_CAPTURE_REDIRECT_H
