#!/bin/bash
# The ABIs an Android build packages, as build_android.sh's packaging checks
# expect them. Sourced; defines functions only.
#
# R47_VERIFY_PACKAGING_ABIS, when set, is the list the checks expect; else a
# non-empty -Pr47.abiFilters= argument in R47_GRADLE_ARGS, the one way to change
# the ABIs Gradle builds; else the defaults file's list.

read_property_value() {
    local path="$1"
    local key="$2"

    [ -f "$path" ] || return 1
    sed -n "s/^${key}=//p" "$path" | tail -n1
}

normalize_abi_filter_csv() {
    local raw_csv="$1"
    local normalized_csv=""
    local abi=""
    local -a raw_abis=()

    IFS=',' read -r -a raw_abis <<<"$raw_csv"

    for abi in "${raw_abis[@]}"; do
        abi=$(printf '%s' "$abi" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')
        [ -n "$abi" ] || continue

        if [ -n "$normalized_csv" ]; then
            normalized_csv+=",$abi"
        else
            normalized_csv="$abi"
        fi
    done

    printf '%s\n' "$normalized_csv"
}

resolve_gradle_abi_filters_override() {
    local gradle_arg=""
    local -a parsed_gradle_args=()

    if [ -z "${R47_GRADLE_ARGS-}" ]; then
        return 1
    fi

    read -r -a parsed_gradle_args <<<"${R47_GRADLE_ARGS}"

    for gradle_arg in "${parsed_gradle_args[@]}"; do
        case "$gradle_arg" in
            -Pr47.abiFilters=*)
                printf '%s\n' "${gradle_arg#-Pr47.abiFilters=}"
                return 0
                ;;
        esac
    done

    return 1
}

resolve_packaging_expected_abis() {
    local defaults_file="$1"
    local resolved_abis=""

    if [ -n "${R47_VERIFY_PACKAGING_ABIS-}" ]; then
        resolved_abis=$(normalize_abi_filter_csv "${R47_VERIFY_PACKAGING_ABIS}")
    elif resolved_abis=$(resolve_gradle_abi_filters_override); then
        resolved_abis=$(normalize_abi_filter_csv "$resolved_abis")
    fi

    # Gradle reads an empty r47.abiFilters as absent and builds the defaults
    # file's ABIs, and fails when that file has none; the expectation follows the
    # same file, so the checks never hold the APK to fewer ABIs than it carries.
    if [ -z "$resolved_abis" ]; then
        resolved_abis=$(read_property_value "$defaults_file" R47_DEFAULT_ANDROID_ABI_FILTERS || true)
        resolved_abis=$(normalize_abi_filter_csv "$resolved_abis")
    fi

    if [ -z "$resolved_abis" ]; then
        echo "ERROR: no ABI to expect: R47_DEFAULT_ANDROID_ABI_FILTERS is missing or empty in $defaults_file." >&2
        return 1
    fi

    printf '%s\n' "$resolved_abis"
}
