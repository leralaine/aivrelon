#!/bin/sh
# Packs every example of examples/plugins and writes catalog.json from their plugin.json files, and makes the packs
# of aivrelon's own code (ContentPacks) from the jars of the class path into packs.json.
# catalog.json is never edited by hand: PluginPublishTest fails when it differs from what this writes.
#   scripts/catalog.sh                 writes catalog.json
#   scripts/catalog.sh --check         only says whether catalog.json is up to date
#   scripts/catalog.sh --packages DIR  also writes the packages and their .sha256 files into DIR
# The packages are published by .github/workflows/rolling.yml to the release "plugins"; docs/plugins/packages.md.
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"
COMMON=$(cd "$(git rev-parse --git-common-dir)/.." && pwd)
T=""
for d in "$ROOT/.tools" "$COMMON/.tools"; do
  if [ -x "$d/scala-cli" ]; then T=$d; break; fi
done
if [ -n "$T" ]; then
  SC="$T/scala-cli"
  if [ -d "$T/jdk25/Contents/Home" ]; then JAVA_HOME="$T/jdk25/Contents/Home"; else JAVA_HOME="$T/jdk25"; fi
  export JAVA_HOME
  PATH="$JAVA_HOME/bin:$PATH"
else
  SC=$(command -v scala-cli) || { echo "scala-cli not found: run ./setup.sh once in the main checkout" >&2; exit 2; }
fi
case "${1:-}" in
  "") extra="" ;;
  --check) extra="--check" ;;
  --packages) [ -n "${2:-}" ] || { echo "Usage: scripts/catalog.sh [--check | --packages DIR]" >&2; exit 2; }
    mkdir -p "$2"; extra=$(cd "$2" && pwd) ;;
  *) echo "Usage: scripts/catalog.sh [--check | --packages DIR]" >&2; exit 2 ;;
esac
# The same flags as scripts/check.sh, so the warm build is shared.
# shellcheck disable=SC2086
"$SC" run . --jvm system --suppress-outdated-dependency-warning -- --write-catalog "$ROOT" $extra
