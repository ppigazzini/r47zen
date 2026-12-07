# Android Native Entry Surface

Only two tracked native surfaces are live under this directory:

- `CMakeLists.txt`
- `r47zen/`

Shared native inputs are staged into `android/.staged-native/cpp` during the
Android build.

The paths `android/app/src/main/cpp/{c47,decNumberICU,generated,gmp}` hold no
tracked file: the build reads the core from the staging root alone. If they
appear, treat that as a staging bug.

Public checkouts keep one explicit staging-only mini-gmp fallback under
`android/compat/mini-gmp-fallback`.
