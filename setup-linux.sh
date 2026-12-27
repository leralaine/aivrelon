#!/bin/bash
# One command from a fresh download to the app: fetches JDK 25 and Scala CLI into .tools when this computer has none, then builds.
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")"
TOOLS="$PWD/.tools"
SCALA_CLI_VERSION=1.20.0
mkdir -p "$TOOLS"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

fail() { echo "$1" >&2; exit 1; }
# fetch <address> <file> <sha256>: nothing that does not match its checksum is used.
fetch() {
  curl -fL --progress-bar "$1" -o "$2"
  [[ "$(sha256sum "$2" | cut -d' ' -f1)" == "$3" ]] || fail "The checksum of $1 does not match. Nothing was installed."
}
[[ "$(uname -m)" == x86_64 ]] || fail "Only x86_64 is supported for now."
jdk25() { [[ -x "$1/bin/jpackage" ]] && "$1/bin/java" -version 2>&1 | grep -q 'version "25'; }

if jdk25 "$TOOLS/jdk25"; then export JAVA_HOME="$TOOLS/jdk25"; echo "JDK 25: already in .tools"
elif [[ -n "${JAVA_HOME:-}" ]] && jdk25 "$JAVA_HOME"; then echo "JDK 25: already on this computer"
else
  echo "JDK 25: downloading Temurin from adoptium.net"
  curl -fsSL "https://api.adoptium.net/v3/assets/latest/25/hotspot?architecture=x64&image_type=jdk&os=linux&vendor=eclipse" -o "$TMP/jdk.json"
  # "package" holds the archive; the answer has no installer for Linux.
  package="$(tr -d '\n' < "$TMP/jdk.json" | grep -o '"package" *: *{[^}]*}' | head -1)"
  link="$(sed -n 's/.*"link" *: *"\([^"]*\)".*/\1/p' <<< "$package")"
  sum="$(sed -n 's/.*"checksum" *: *"\([^"]*\)".*/\1/p' <<< "$package")"
  [[ -n "$link" && -n "$sum" ]] || fail "adoptium.net answered in a way this script does not understand."
  fetch "$link" "$TMP/jdk.tar.gz" "$sum"
  rm -rf "$TOOLS/jdk25"; mkdir -p "$TOOLS/jdk25"
  tar -xzf "$TMP/jdk.tar.gz" -C "$TOOLS/jdk25" --strip-components=1
  export JAVA_HOME="$TOOLS/jdk25"
fi

if [[ -x "$TOOLS/scala-cli" ]]; then echo "Scala CLI: already in .tools"
elif command -v scala-cli >/dev/null; then echo "Scala CLI: already on this computer"
else
  echo "Scala CLI: downloading $SCALA_CLI_VERSION from github.com/VirtusLab/scala-cli"
  fetch "https://github.com/VirtusLab/scala-cli/releases/download/v$SCALA_CLI_VERSION/scala-cli-x86_64-pc-linux.gz" "$TMP/scala-cli.gz" 851f337e64168fcb884d747ec44d45ced66b4426ce2b0a1b95c920118e197d29
  gunzip -c "$TMP/scala-cli.gz" > "$TOOLS/scala-cli"
  chmod +x "$TOOLS/scala-cli"
fi
export PATH="$TOOLS:$JAVA_HOME/bin:$PATH"

# Building needs a few things of the system, which only the system can install.
if [[ -z "${DISPLAY:-}${WAYLAND_DISPLAY:-}" ]] && ! command -v xvfb-run >/dev/null; then
  fail "No screen was found. Run this in a desktop session, or install xorg-server-xvfb."
fi
command -v cc >/dev/null || fail "No C compiler was found. Install gcc (Arch: sudo pacman -S base-devel; Debian and Ubuntu: sudo apt install build-essential) and run this again."
[[ "${1:-}" == "--tools-only" ]] && { echo "Tools are ready."; exit 0; }
exec ./build-linux.sh
