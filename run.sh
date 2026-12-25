#!/bin/zsh
set -euo pipefail
ROOT="${0:A:h}"
export AIVRELON_HOME="$ROOT"
if [[ -d "$ROOT/release/apps.noindex/aivrelon.app" ]]; then
  open "$ROOT/release/apps.noindex/aivrelon.app"
else
  export JAVA_HOME="$ROOT/.tools/jdk25/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
  exec "$ROOT/.tools/scala-cli" run "$ROOT" --jvm system --server=false
fi
