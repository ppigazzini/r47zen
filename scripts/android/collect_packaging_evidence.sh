#!/bin/bash

set -Eeuo pipefail

# shellcheck source=scripts/lib/common.sh
source "$(dirname "${BASH_SOURCE[0]}")/../lib/common.sh"

usage() {
    cat <<'EOF'
Usage:
    scripts/android/collect_packaging_evidence.sh \
    --variant <debug|release> \
    (--apk <path> | --bundle <path>) \
    --output-dir <path> \
    [--artifact-name <file-name>] \
    [--expected-abis <abi[,abi...]>] \
    [--android-sdk-root <path>] \
    [--ndk-version <version>] \
    [--compile-sdk <sdk>] \
    [--cmake-version <version>] \
    [--android-source-repository-url <url>] \
    [--android-source-commit <commit>] \
    [--upstream-source-repository-url <url>] \
    [--upstream-source-commit <commit>] \
    [--upstream-version <version>] \
    [--host-tools <meson v ninja v cc v freetype v>] \
    [--xlsxio-source-repository-url <url>] \
    [--xlsxio-source-commit <commit>] \
    [--application-id <id>] \
    [--version-code <code>] \
    [--version-name <name>] \
    [--signing-mode <debug|prerelease|release|unsigned>] \
    [--ref <git-ref>] \
    [--sha <git-sha>] \
    [--run-id <id>] \
    [--run-attempt <attempt>] \
    [--mapping-file <path>] \
    [--native-symbols <path>]
EOF
}

variant=""
apk_path=""
bundle_path=""
output_dir=""
artifact_name=""
expected_abis=""
android_sdk_root="$(r47_android_sdk_root 2>/dev/null || true)" # --android-sdk-root wins
ndk_version=""
compile_sdk=""
cmake_version=""
android_source_repository_url=""
android_source_commit=""
upstream_source_repository_url=""
upstream_source_commit=""
upstream_version=""
host_tools=""
xlsxio_source_repository_url=""
xlsxio_source_commit=""
application_id=""
version_code=""
version_name=""
signing_mode="unknown"
git_ref=""
git_sha=""
run_id=""
run_attempt=""
mapping_file=""
native_symbols_file=""

while [[ $# -gt 0 ]]; do
    case "$1" in
        --variant)
            variant="$2"
            shift 2
            ;;
        --apk)
            apk_path="$2"
            shift 2
            ;;
        --bundle)
            bundle_path="$2"
            shift 2
            ;;
        --output-dir)
            output_dir="$2"
            shift 2
            ;;
        --artifact-name)
            artifact_name="$2"
            shift 2
            ;;
        --expected-abis)
            expected_abis="$2"
            shift 2
            ;;
        --android-sdk-root)
            android_sdk_root="$2"
            shift 2
            ;;
        --ndk-version)
            ndk_version="$2"
            shift 2
            ;;
        --compile-sdk)
            compile_sdk="$2"
            shift 2
            ;;
        --cmake-version)
            cmake_version="$2"
            shift 2
            ;;
        --android-source-repository-url)
            android_source_repository_url="$2"
            shift 2
            ;;
        --android-source-commit)
            android_source_commit="$2"
            shift 2
            ;;
        --upstream-source-repository-url)
            upstream_source_repository_url="$2"
            shift 2
            ;;
        --upstream-version)
            upstream_version="$2"
            shift 2
            ;;
        --host-tools)
            host_tools="$2"
            shift 2
            ;;
        --upstream-source-commit)
            upstream_source_commit="$2"
            shift 2
            ;;
        --xlsxio-source-repository-url)
            xlsxio_source_repository_url="$2"
            shift 2
            ;;
        --xlsxio-source-commit)
            xlsxio_source_commit="$2"
            shift 2
            ;;
        --application-id)
            application_id="$2"
            shift 2
            ;;
        --version-code)
            version_code="$2"
            shift 2
            ;;
        --version-name)
            version_name="$2"
            shift 2
            ;;
        --signing-mode)
            signing_mode="$2"
            shift 2
            ;;
        --ref)
            git_ref="$2"
            shift 2
            ;;
        --sha)
            git_sha="$2"
            shift 2
            ;;
        --run-id)
            run_id="$2"
            shift 2
            ;;
        --run-attempt)
            run_attempt="$2"
            shift 2
            ;;
        --mapping-file)
            mapping_file="$2"
            shift 2
            ;;
        --native-symbols)
            native_symbols_file="$2"
            shift 2
            ;;
        --help | -h)
            usage
            exit 0
            ;;
        *)
            echo "Unknown argument: $1" >&2
            usage >&2
            exit 1
            ;;
    esac
done

if [[ -z "$variant" || -z "$output_dir" ]]; then
    echo "Missing required arguments." >&2
    usage >&2
    exit 1
fi

if [[ -n "$apk_path" && -n "$bundle_path" ]]; then
    echo "Provide only one primary artifact: --apk or --bundle." >&2
    exit 1
fi

if [[ -z "$apk_path" && -z "$bundle_path" ]]; then
    echo "Provide one primary artifact with --apk or --bundle." >&2
    exit 1
fi

if [[ -n "$apk_path" && ! -f "$apk_path" ]]; then
    echo "APK not found: $apk_path" >&2
    exit 1
fi

if [[ -n "$bundle_path" && ! -f "$bundle_path" ]]; then
    echo "App bundle not found: $bundle_path" >&2
    exit 1
fi

if [[ -n "$mapping_file" && ! -f "$mapping_file" ]]; then
    echo "Mapping file not found: $mapping_file" >&2
    exit 1
fi

if [[ -n "$native_symbols_file" && ! -f "$native_symbols_file" ]]; then
    echo "Native symbols archive not found: $native_symbols_file" >&2
    exit 1
fi

# Without it the ABI check below would check nothing, and the evidence would still
# pass.
if [[ -z "$expected_abis" ]]; then
    echo "--expected-abis is required: the evidence checks the ABIs the artifact carries." >&2
    exit 1
fi

mkdir -p "$output_dir"

primary_artifact_path="$apk_path"
artifact_type="apk"
if [[ -n "$bundle_path" ]]; then
    primary_artifact_path="$bundle_path"
    artifact_type="aab"
fi

if [[ -z "$artifact_name" ]]; then
    artifact_name="$(basename "$primary_artifact_path")"
fi

release_artifact="$output_dir/$artifact_name"
cp "$primary_artifact_path" "$release_artifact"

tmp_root="${TMPDIR:-$(dirname "$output_dir")}"
mkdir -p "$tmp_root"
tmp_dir="$(mktemp -d "$tmp_root/r47-packaging.XXXXXX")"
cleanup() {
    rm -rf "$tmp_dir"
}
trap cleanup EXIT

write_metadata_line() {
    local key="$1"
    local value="$2"
    local target_file="$3"
    if [[ -n "$value" ]]; then
        printf '%s=%s\n' "$key" "$value" >>"$target_file"
    fi
}

validate_compliance_assets_layout() {
    local destination_dir="$1"
    local compliance_dir="$destination_dir/compliance-assets"
    local duplicate_paths=()

    if [[ ! -d "$compliance_dir" ]]; then
        echo "Missing compliance-assets directory in packaging evidence output." >&2
        exit 1
    fi

    for duplicate_path in COPYING LICENSE.txt SOURCE THIRD-PARTY.spdx.json repo-notices; do
        if [[ -e "$destination_dir/$duplicate_path" ]]; then
            duplicate_paths+=("$duplicate_path")
        fi
    done

    if [[ ${#duplicate_paths[@]} -gt 0 ]]; then
        echo "Compliance evidence must live under compliance-assets only; found duplicate top-level entries:" >&2
        printf '  %s\n' "${duplicate_paths[@]}" >&2
        exit 1
    fi

    if [[ -f "$destination_dir/PACKAGED-COMPLIANCE-ASSETS.txt" ]]; then
        if grep -Ev '^compliance-assets/' "$destination_dir/PACKAGED-COMPLIANCE-ASSETS.txt" >/dev/null 2>&1; then
            echo "PACKAGED-COMPLIANCE-ASSETS.txt must reference compliance-assets/ paths only." >&2
            exit 1
        fi
    fi
}

require_packaged_compliance_assets() {
    local destination_dir="$1"
    local artifact_label="$2"

    if [[ ! -s "$destination_dir/PACKAGED-COMPLIANCE-ASSETS.txt" ]]; then
        echo "Did not find packaged compliance assets while inspecting the ${artifact_label}." >&2
        exit 1
    fi
}

if [[ "$artifact_type" == "apk" || "$artifact_type" == "aab" ]]; then
    unpack_dir="$tmp_dir/${artifact_type}-unpacked"
    mkdir -p "$unpack_dir"
    unzip -q "$primary_artifact_path" -d "$unpack_dir"
fi

# A 16 KB page device maps GNU_RELRO read-only by whole pages, so the segment must
# end on a 16 KB boundary or where its LOAD ends.
page_alignment_check="$(dirname "$0")/../r47_contracts/page_alignment_16k.py"
check_relro() {
    local so_file="$1" headers_text="$2"
    local headers_file="$tmp_dir/program-headers.txt"
    printf '%s\n' "$headers_text" >"$headers_file"
    python3 "$page_alignment_check" relro "$headers_file" ||
        {
            echo "${so_file#"$unpack_dir"/} does not end its RELRO on a 16 KB page." >&2
            exit 1
        }
}

# The ABI directories under LIB_ROOT must be exactly --expected-abis; the list
# goes into abis.txt.
check_abis() {
    local lib_root="$1"
    local expected_file="$tmp_dir/expected-abis.txt"
    local actual_file="$output_dir/abis.txt"
    tr ',' '\n' <<<"$expected_abis" | sed '/^$/d' | sort >"$expected_file"
    if [[ -d "$lib_root" ]]; then
        find "$lib_root" -mindepth 1 -maxdepth 1 -type d -printf '%f\n' | sort >"$actual_file"
    else
        : >"$actual_file"
    fi
    cat "$actual_file"
    if ! diff -u "$expected_file" "$actual_file" >&2; then
        echo "The artifact's ABIs under ${lib_root#"$unpack_dir/"} are not --expected-abis ${expected_abis}." >&2
        exit 1
    fi
}

# Cryptographic signer identity, recorded at build time where the artifact is
# freshly produced and cannot yet be tampered. The APK path uses apksigner and
# the AAB path uses keytool; both normalize to lowercase hex with no separators
# so the two artifacts' certs can be compared downstream. Stays "unknown" for an
# unsigned artifact or when the tool is unavailable.
signing_cert_sha256="unknown"

if [[ "$artifact_type" == "apk" ]]; then
    if [[ -z "$android_sdk_root" ]]; then
        echo "APK evidence collection requires --android-sdk-root." >&2
        exit 1
    fi

    bash "$(dirname "$0")/check_compliance_assets.sh" "$unpack_dir" "assets" "$output_dir"

    # The instrumented tests' PROGRAMS fixtures belong to the test APK alone.
    if [[ -e "$unpack_dir/assets/program-fixtures" ]]; then
        echo "The APK carries assets/program-fixtures; test data must stay in the androidTest APK." >&2
        exit 1
    fi

    check_abis "$unpack_dir/lib"

    # The pinned build-tools, never the newest one installed, so the evidence
    # records the zipalign and apksigner the build itself ran.
    build_tools_version="$(r47_default R47_DEFAULT_ANDROID_BUILD_TOOLS_VERSION)"
    zipalign_bin="$android_sdk_root/build-tools/$build_tools_version/zipalign"

    if [[ -z "$zipalign_bin" || ! -x "$zipalign_bin" ]]; then
        echo "Unable to locate zipalign in the pinned build-tools $build_tools_version under $android_sdk_root/build-tools." >&2
        exit 1
    fi

    # The storage tests' host activity and document provider join a release
    # manifest only when an instrumented lane asks for them
    # (r47.includeInstrumentationHost), and so does gwpAsanMode="always", which
    # crashes on what it finds; a shipped APK declares none of the three.
    aapt2_bin="$android_sdk_root/build-tools/$build_tools_version/aapt2"
    [[ -x "$aapt2_bin" ]] || {
        echo "Unable to locate aapt2 in the pinned build-tools $build_tools_version." >&2
        exit 1
    }
    manifest_tree="$("$aapt2_bin" dump xmltree --file AndroidManifest.xml "$primary_artifact_path")"
    for test_host in StorageAccessTestActivity RecordingDocumentProvider; do
        if grep -q "$test_host" <<<"$manifest_tree"; then
            echo "The APK manifest declares $test_host, a test host." >&2
            exit 1
        fi
    done
    if grep -q "gwpAsanMode" <<<"$manifest_tree"; then
        echo "The APK manifest sets gwpAsanMode, which only test builds set." >&2
        exit 1
    fi

    # The runner image's binutils objdump, not the NDK's llvm-objdump: the
    # signing jobs run this script, and they install only build-tools, fresh,
    # because the cached NDK is one an upstream-running build job wrote. GNU
    # objdump reads any ELF's program headers and prints the same LOAD lines.
    if ! command -v objdump >/dev/null 2>&1; then
        echo "objdump (binutils) is not on PATH; the ELF LOAD alignment check needs it." >&2
        exit 1
    fi

    apksigner_bin="$android_sdk_root/build-tools/$build_tools_version/apksigner"
    if [[ -n "$apksigner_bin" && -x "$apksigner_bin" ]]; then
        if apksigner_certs="$("$apksigner_bin" verify --print-certs "$primary_artifact_path" 2>/dev/null)"; then
            apk_cert_digest="$(
                printf '%s\n' "$apksigner_certs" |
                    sed -n 's/.*certificate SHA-256 digest: *\([0-9a-fA-F]*\).*/\1/p' |
                    head -n 1 | tr 'A-F' 'a-f'
            )"
            if [[ -n "$apk_cert_digest" ]]; then
                signing_cert_sha256="$apk_cert_digest"
            fi
        fi
    fi

    "$zipalign_bin" -c -P 16 -v 4 "$primary_artifact_path" | tee "$output_dir/zipalign.txt"

    # R8 must leave every name the native bridge looks up; a renamed one fails
    # only on a device, when the library loads or a callback runs.
    bash "$(dirname "${BASH_SOURCE[0]}")/check_jni_surface.sh" \
        --apk "$primary_artifact_path" --android-sdk-root "$android_sdk_root"

    elf_report="$output_dir/elf-load-segments.txt"
    below_16k_report="$tmp_dir/elf-load-segments-below-16k.txt"
    : >"$elf_report"
    so_count=0
    while IFS= read -r -d '' so_file; do
        so_count=$((so_count + 1))
        # A library objdump cannot read, or one with no LOAD segment, must
        # fail here: otherwise it adds no line to the report and the 16 KB
        # check below passes it unseen.
        if ! headers="$(objdump -p "$so_file")"; then
            echo "objdump could not read ${so_file#"$unpack_dir"/}." >&2
            exit 1
        fi
        load_lines="$(grep 'LOAD' <<<"$headers" || true)"
        if [[ -z "$load_lines" ]]; then
            echo "objdump found no LOAD segment in ${so_file#"$unpack_dir"/}." >&2
            exit 1
        fi
        {
            echo "== ${so_file#"$unpack_dir"/} =="
            printf '%s\n' "$load_lines"
            echo
        } >>"$elf_report"
        bash "$(dirname "$0")/check_shipped_symbols.sh" "$so_file"
        check_relro "$so_file" "$headers"
    done < <(find "$unpack_dir/lib" -type f -name '*.so' -print0)
    if [[ "$so_count" -eq 0 ]]; then
        echo "The APK carries no native library under lib/; the ELF LOAD alignment check has nothing to read." >&2
        exit 1
    fi

    awk '
        /^== / {
            current = $0
            next
        }

        /align 2\*\*[0-9]+/ {
            if (match($0, /align 2\*\*[0-9]+/)) {
                exponent_text = $0
                sub(/.*align 2\*\*/, "", exponent_text)
                sub(/[^0-9].*$/, "", exponent_text)
                exponent = exponent_text + 0
                if (exponent < 14) {
                    if (current != "" && current != last_header) {
                        print current
                        last_header = current
                    }
                    print $0
                }
            }
        }
    ' "$elf_report" >"$below_16k_report"

    if [[ -s "$below_16k_report" ]]; then
        cat "$below_16k_report" >&2
        echo "Detected a native library LOAD segment aligned below 16 KB." >&2
        exit 1
    fi
fi

if [[ "$artifact_type" == "aab" ]]; then
    bash "$(dirname "$0")/check_compliance_assets.sh" "$unpack_dir" "base/assets" "$output_dir"
    # The bundle is what Play builds every device's APK from.
    check_abis "$unpack_dir/base/lib"
    while IFS= read -r -d '' so_file; do
        bash "$(dirname "$0")/check_shipped_symbols.sh" "$so_file"
        check_relro "$so_file" "$(objdump -p "$so_file")"
    done < <(find "$unpack_dir/base/lib" -type f -name '*.so' -print0)
    # Play builds each device's APK from this setting.
    if [[ ! -f "$unpack_dir/BundleConfig.pb" ]]; then
        echo "The bundle carries no BundleConfig.pb." >&2
        exit 1
    fi
    python3 "$page_alignment_check" bundle-config "$unpack_dir/BundleConfig.pb"

    if command -v keytool >/dev/null 2>&1; then
        if aab_certs="$(keytool -printcert -jarfile "$primary_artifact_path" 2>/dev/null)"; then
            aab_cert_digest="$(
                printf '%s\n' "$aab_certs" |
                    sed -n 's/.*SHA256: *\([0-9A-Fa-f:]*\).*/\1/p' |
                    head -n 1 | tr -d ':' | tr 'A-F' 'a-f'
            )"
            if [[ -n "$aab_cert_digest" ]]; then
                signing_cert_sha256="$aab_cert_digest"
            fi
        fi
    fi
fi

validate_compliance_assets_layout "$output_dir"

if [[ "$artifact_type" == "apk" || "$artifact_type" == "aab" ]]; then
    require_packaged_compliance_assets "$output_dir" "$artifact_type"
fi

if [[ -n "$mapping_file" ]]; then
    cp "$mapping_file" "$output_dir/$(basename "$mapping_file")"
fi

if [[ -n "$native_symbols_file" ]]; then
    cp "$native_symbols_file" "$output_dir/$(basename "$native_symbols_file")"
fi

if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$release_artifact" >"$output_dir/SHA256SUMS.txt"
elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$release_artifact" >"$output_dir/SHA256SUMS.txt"
else
    echo "Neither sha256sum nor shasum is available." >&2
    exit 1
fi

build_metadata_file="$output_dir/BUILD-METADATA.txt"
: >"$build_metadata_file"
write_metadata_line "ref" "$git_ref" "$build_metadata_file"
write_metadata_line "sha" "$git_sha" "$build_metadata_file"
write_metadata_line "run_id" "$run_id" "$build_metadata_file"
write_metadata_line "run_attempt" "$run_attempt" "$build_metadata_file"
write_metadata_line "upstream_url" "$upstream_source_repository_url" "$build_metadata_file"
write_metadata_line "upstream_commit" "$upstream_source_commit" "$build_metadata_file"
# The upstream release the core is, from read_upstream_version.sh in the build job:
# empty when the core commit is no release tag. The line is written either way, since
# read_build_metadata.sh refuses a missing key and the notes read an empty one as a
# custom build.
if [[ ! "$upstream_version" =~ ^[0-9A-Za-z.-]{0,40}$ ]]; then
    echo "Refusing the upstream version '${upstream_version}'." >&2
    exit 1
fi
printf 'upstream_version=%s\n' "$upstream_version" >>"$build_metadata_file"
# The host tools that generated shipped code, from describe_host_tools.sh in the
# build job, which ran upstream code: one plain line or none.
if [[ -n "$host_tools" && ! "$host_tools" =~ ^[A-Za-z0-9\ ._()+-]{1,200}$ ]]; then
    echo "Refusing the host tool record '${host_tools}'." >&2
    exit 1
fi
write_metadata_line "host_tools" "$host_tools" "$build_metadata_file"
write_metadata_line "upstream_license_file" "compliance-assets/COPYING" "$build_metadata_file"
write_metadata_line "android_source_repository_url" "$android_source_repository_url" "$build_metadata_file"
write_metadata_line "android_source_commit" "$android_source_commit" "$build_metadata_file"
write_metadata_line "source_manifest_file" "compliance-assets/SOURCE" "$build_metadata_file"
write_metadata_line "xlsxio_url" "$xlsxio_source_repository_url" "$build_metadata_file"
write_metadata_line "xlsxio_commit" "$xlsxio_source_commit" "$build_metadata_file"
write_metadata_line "xlsxio_license_file" "compliance-assets/LICENSE.txt" "$build_metadata_file"
if [[ -f "$output_dir/compliance-assets/THIRD-PARTY.spdx.json" ]]; then
    write_metadata_line "spdx_inventory_file" "compliance-assets/THIRD-PARTY.spdx.json" "$build_metadata_file"
fi
write_metadata_line "application_id" "$application_id" "$build_metadata_file"
write_metadata_line "version_code" "$version_code" "$build_metadata_file"
write_metadata_line "version_name" "$version_name" "$build_metadata_file"
write_metadata_line "compile_sdk" "$compile_sdk" "$build_metadata_file"
write_metadata_line "cmake_version" "$cmake_version" "$build_metadata_file"
write_metadata_line "ndk_version" "$ndk_version" "$build_metadata_file"
write_metadata_line "android_variant" "$variant" "$build_metadata_file"
write_metadata_line "artifact_type" "$artifact_type" "$build_metadata_file"
write_metadata_line "artifact_name" "$artifact_name" "$build_metadata_file"
write_metadata_line "artifact_signed" "$signing_mode" "$build_metadata_file"
write_metadata_line "artifact_signing_cert_sha256" "$signing_cert_sha256" "$build_metadata_file"

echo "Packaging evidence written to $output_dir"
