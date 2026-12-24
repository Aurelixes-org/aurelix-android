#!/usr/bin/env bash
set -euo pipefail

# Build sing-box libbox.aar for Aurelix for Android via gomobile.
# Output defaults to core/vpn/libs/libbox.aar (ignored by Git).

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

SING_BOX_VERSION="${SING_BOX_VERSION:-v1.14.11}"
GO_BUILD_TAGS="with_gvisor,with_quic,with_utls,with_clash_api,badlinkname,tfogo_checklinkname0"
ABIS="arm64-v8a"
OUTPUT_PATH="$REPO_ROOT/core/vpn/libs/libbox.aar"
ANDROID_API_LEVEL="26"
CHECK_ONLY="false"

usage() {
  cat <<EOF
Usage: $(basename "$0") [options]

Build sing-box libbox.aar from official SagerNet/sing-box source.

Options:
  --abi <list>       Comma-separated Android ABIs (default: arm64-v8a)
                     Supported: arm64-v8a, armeabi-v7a, x86_64, x86
                     Example: --abi arm64-v8a,x86_64
  --version <tag>    SagerNet/sing-box Git tag (default: $SING_BOX_VERSION)
  --output <path>    Output AAR path (default: core/vpn/libs/libbox.aar)
  --check-only       Validate arguments and prerequisites without compiling
  -h, --help         Show this help message
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --abi)
      [[ $# -ge 2 ]] || { echo "Error: --abi requires a value" >&2; exit 1; }
      ABIS="$2"
      shift 2
      ;;
    --version)
      [[ $# -ge 2 ]] || { echo "Error: --version requires a value" >&2; exit 1; }
      SING_BOX_VERSION="$2"
      shift 2
      ;;
    --output)
      [[ $# -ge 2 ]] || { echo "Error: --output requires a value" >&2; exit 1; }
      OUTPUT_PATH="$2"
      shift 2
      ;;
    --check-only)
      CHECK_ONLY="true"
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Error: Unknown option '$1'" >&2
      usage >&2
      exit 1
      ;;
  esac
done

# Validate and map Android ABIs to gomobile targets
GOMOBILE_TARGETS=""
IFS=',' read -r -a ABI_LIST <<< "$ABIS"
if [[ ${#ABI_LIST[@]} -eq 0 ]]; then
  echo "Error: At least one ABI must be specified." >&2
  exit 1
fi

for raw_abi in "${ABI_LIST[@]}"; do
  abi="${raw_abi//[[:space:]]/}"
  case "$abi" in
    arm64-v8a)   target="android/arm64" ;;
    armeabi-v7a) target="android/arm" ;;
    x86_64)      target="android/amd64" ;;
    x86)         target="android/386" ;;
    *)
      echo "Error: Unsupported ABI '$abi'. Supported: arm64-v8a, armeabi-v7a, x86_64, x86" >&2
      exit 1
      ;;
  esac
  if [[ -z "$GOMOBILE_TARGETS" ]]; then
    GOMOBILE_TARGETS="$target"
  else
    GOMOBILE_TARGETS="${GOMOBILE_TARGETS},${target}"
  fi
done

# Auto-detect ANDROID_NDK_HOME from standard SDK locations if not explicitly exported
if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
  for sdk_root in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do
    if [[ -n "$sdk_root" && -d "$sdk_root/ndk" ]]; then
      latest_ndk="$(ls -1 "$sdk_root/ndk" 2>/dev/null | sort -V | tail -n 1 || true)"
      if [[ -n "$latest_ndk" && -d "$sdk_root/ndk/$latest_ndk" ]]; then
        export ANDROID_NDK_HOME="$sdk_root/ndk/$latest_ndk"
        break
      fi
    fi
  done
fi

# Include GOPATH/bin in PATH so gomobile/gobind installed via `go install` are found
if command -v go >/dev/null 2>&1; then
  GO_BIN_DIR="$(go env GOPATH)/bin"
  export PATH="$GO_BIN_DIR:$PATH"
fi

# Check required toolchain prerequisites
MISSING_DEPS=()
command -v git >/dev/null 2>&1 || MISSING_DEPS+=("git")
command -v go >/dev/null 2>&1 || MISSING_DEPS+=("go")
command -v gomobile >/dev/null 2>&1 || MISSING_DEPS+=("gomobile (install via: go install -v github.com/sagernet/gomobile/cmd/gomobile@v0.1.13 && go install -v github.com/sagernet/gomobile/cmd/gobind@v0.1.13 && gomobile init)")
if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
  MISSING_DEPS+=("ANDROID_NDK_HOME environment variable (install Android NDK via Android Studio SDK Manager or 'brew install --cask android-ndk')")
elif [[ ! -d "$ANDROID_NDK_HOME" ]]; then
  MISSING_DEPS+=("ANDROID_NDK_HOME directory does not exist: $ANDROID_NDK_HOME")
fi

if [[ ${#MISSING_DEPS[@]} -gt 0 ]]; then
  echo "Error: Missing required build prerequisites:" >&2
  for dep in "${MISSING_DEPS[@]}"; do
    echo "  - $dep" >&2
  done
  exit 1
fi

echo "==> sing-box version : $SING_BOX_VERSION"
echo "==> Go build tags    : $GO_BUILD_TAGS"
echo "==> Android ABIs     : $ABIS ($GOMOBILE_TARGETS)"
echo "==> Output AAR       : $OUTPUT_PATH"

if [[ "$CHECK_ONLY" == "true" ]]; then
  echo "Prerequisite check passed (--check-only)."
  exit 0
fi

WORK_DIR="$(mktemp -d "${TMPDIR:-/tmp}/aurelix-libbox.XXXXXX")"
cleanup() {
  rm -rf "$WORK_DIR"
}
trap cleanup EXIT

echo "==> Cloning SagerNet/sing-box ($SING_BOX_VERSION)..."
git clone --depth 1 --branch "$SING_BOX_VERSION" https://github.com/SagerNet/sing-box.git "$WORK_DIR/sing-box"

mkdir -p "$(dirname "$OUTPUT_PATH")"

echo "==> Building libbox.aar with gomobile..."
(
  cd "$WORK_DIR/sing-box"
  SING_BOX_CLEAN_VERSION="${SING_BOX_VERSION#v}"
  gomobile bind \
    -v \
    -androidapi "$ANDROID_API_LEVEL" \
    -target "$GOMOBILE_TARGETS" \
    -javapkg="io.nekohasekai" \
    -libname="box" \
    -tags "$GO_BUILD_TAGS" \
    -trimpath \
    -buildvcs=false \
    -ldflags="-X github.com/sagernet/sing-box/constant.Version=${SING_BOX_CLEAN_VERSION} -X runtime.godebugDefault=multipathtcp=0,tlssha1=1 -checklinkname=0 -s -w -buildid=" \
    -o "$OUTPUT_PATH" \
    ./experimental/libbox
)

if command -v shasum >/dev/null 2>&1; then
  SHA256="$(shasum -a 256 "$OUTPUT_PATH" | awk '{print $1}')"
elif command -v sha256sum >/dev/null 2>&1; then
  SHA256="$(sha256sum "$OUTPUT_PATH" | awk '{print $1}')"
else
  SHA256="unavailable"
fi

echo "==> Built: $OUTPUT_PATH"
echo "==> SHA-256: $SHA256"
