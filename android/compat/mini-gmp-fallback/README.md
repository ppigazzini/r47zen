# mini-gmp Android staging source

This directory is the tracked mini-gmp source staged into
`android/.staged-native/cpp/gmp` for Android builds.

It exists so the Android lane does not depend on an ignored or upstream-owned
`subprojects/gmp-6.2.1/mini-gmp` checkout.

The files are the `mini-gmp` of GMP 6.2.1, `gmp.h` being its `mini-gmp.h`.
`mini-gmp.c` differs from it in the `#include "gmp.h"` that names that header,
and where an `r47zen:` comment says so;
[native core and JNI](../../docs/dev/native-core-and-jni.md) names the host
contract that holds each commented change, so a re-vendor that drops one fails.

Do not treat this directory as a canonical shared-native source root.

Do not add other shared-core snapshots here.
