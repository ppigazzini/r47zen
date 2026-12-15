# Android Native Entry Surface

Only two tracked native surfaces are live under this directory:

- `CMakeLists.txt`
- `r47zen/`

Shared native inputs are staged into `android/.staged-native/cpp` during the
Android build.

The build reads the core from the staging root alone, so no copy of it belongs
here:
[build-and-source-layout.md](../../../../docs/dev/build-and-source-layout.md#canonical-versus-staged-native-inputs)
names the paths that must stay absent, and the build fails when one appears.

GMP is neither staged nor tracked: `CMakeLists.txt` runs
`scripts/android/build_gmp.sh` at configure time, which builds the release
`android/r47-defaults.properties` pins with this library's compiler and flags,
and links `lib/libgmp.a` from the directory it prints.
