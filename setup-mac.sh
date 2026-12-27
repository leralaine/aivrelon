#!/bin/zsh
# One command from a fresh download to the app: fetches JDK 25 and Scala CLI into .tools when this Mac has none, then builds.
set -euo pipefail
ROOT="${0:A:h}"
TOOLS="$ROOT/.tools"
SCALA_CLI_VERSION=1.20.0
mkdir -p "$TOOLS"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

fail() { echo "$1" >&2; exit 1; }
# fetch <address> <file> <sha256>: nothing that does not match its checksum is used.
fetch() {
  curl -fL --progress-bar "$1" -o "$2"
  [[ "$(shasum -a 256 "$2" | cut -d' ' -f1)" == "$3" ]] || fail "The checksum of $1 does not match. Nothing was installed."
}

case "$(uname -m)" in
  arm64) JDK_ARCH=aarch64; CLI=scala-cli-aarch64-apple-darwin; CLI_SUM=6719daf5cc13d15eb61e8ffcf024e21618f18428a294d6fa33e0161f4d7eb342 ;;
  x86_64) JDK_ARCH=x64; CLI=scala-cli-x86_64-apple-darwin; CLI_SUM=c5adaf088cbf785354ce24e43578cb7af06fa75cc906afd186771feb3232e7e7 ;;
  *) fail "This processor is not supported: $(uname -m)" ;;
esac

if [[ -x "$TOOLS/jdk25/Contents/Home/bin/jpackage" ]]; then echo "JDK 25: already in .tools"
elif /usr/libexec/java_home -v 25 >/dev/null 2>&1 && [[ -x "$(/usr/libexec/java_home -v 25)/bin/jpackage" ]]; then echo "JDK 25: already on this Mac"
else
  echo "JDK 25: downloading Temurin from adoptium.net"
  curl -fsSL "https://api.adoptium.net/v3/assets/latest/25/hotspot?architecture=$JDK_ARCH&image_type=jdk&os=mac&vendor=eclipse" -o "$TMP/jdk.json"
  fetch "$(plutil -extract 0.binary.package.link raw -o - "$TMP/jdk.json")" "$TMP/jdk.tar.gz" "$(plutil -extract 0.binary.package.checksum raw -o - "$TMP/jdk.json")"
  rm -rf "$TOOLS/jdk25"; mkdir -p "$TOOLS/jdk25"
  tar -xzf "$TMP/jdk.tar.gz" -C "$TOOLS/jdk25" --strip-components=1
fi

if [[ -x "$TOOLS/scala-cli" ]]; then echo "Scala CLI: already in .tools"
elif command -v scala-cli >/dev/null; then echo "Scala CLI: already on this Mac"
else
  echo "Scala CLI: downloading $SCALA_CLI_VERSION from github.com/VirtusLab/scala-cli"
  fetch "https://github.com/VirtusLab/scala-cli/releases/download/v$SCALA_CLI_VERSION/$CLI.gz" "$TMP/scala-cli.gz" "$CLI_SUM"
  gunzip -c "$TMP/scala-cli.gz" > "$TOOLS/scala-cli"
  chmod +x "$TOOLS/scala-cli"
fi

# The voice input is written in Swift.
xcrun -f swiftc >/dev/null 2>&1 || { xcode-select --install || true; fail "Apple's command line tools are needed. Finish their installation in the window that opened, then run this again."; }

[[ "${1:-}" == "--tools-only" ]] && { echo "Tools are ready."; exit 0; }
"$ROOT/build.sh"
echo
echo "Done: $ROOT/release/apps.noindex/aivrelon.app"
