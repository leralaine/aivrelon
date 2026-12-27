#!/bin/sh
# Starts aivrelon: the built app on a Mac, otherwise from the source. On Windows run run.cmd.
ROOT="$(cd "$(dirname "$0")" && pwd)"
if [ "$(uname -s)" != Darwin ]; then
  cd "$ROOT" && exec scala-cli run . --jvm system --server=false "$@"
fi
set -eu
export AIVRELON_HOME="$ROOT"
if [ -d "$ROOT/release/apps.noindex/aivrelon.app" ]; then
  open "$ROOT/release/apps.noindex/aivrelon.app"
else
  export JAVA_HOME="$ROOT/.tools/jdk25/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
  exec "$ROOT/.tools/scala-cli" run "$ROOT" --jvm system --server=false
fi
