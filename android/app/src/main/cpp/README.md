# Android Native Entry Surface

Only two tracked native surfaces are live under this directory:

- `CMakeLists.txt`
- `r47zen/`

Shared native inputs are staged into `android/.staged-native/cpp` during the
Android build.

The build reads the core from the staging root alone, so no copy of it belongs
here:
[01-build-and-source-layout.md](../../../../docs/dev/01-build-and-source-layout.md#canonical-versus-staged-native-inputs)
names the paths that must stay absent, and the build fails when one appears.

Public checkouts keep one explicit staging-only mini-gmp fallback under
`android/compat/mini-gmp-fallback`.
