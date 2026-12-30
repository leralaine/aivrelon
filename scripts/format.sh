#!/bin/sh
# Brings the Scala code into the one shape of .scalafmt.conf. With --test it changes nothing and fails when a file
# would change (the check of CI). The first run downloads scalafmt (about 30 MB) from Maven Central.
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"
COMMON=$(cd "$(git rev-parse --git-common-dir)/.." && pwd)
SC=$(command -v scala-cli || true)
for d in "$ROOT/.tools" "$COMMON/.tools"; do
  if [ -x "$d/scala-cli" ]; then SC="$d/scala-cli"; break; fi
done
[ -n "$SC" ] || { echo "scala-cli not found: run ./setup.sh once" >&2; exit 2; }
exec "$SC" run --jvm system --server=false --scala 2.13 --dep org.scalameta:scalafmt-cli_2.13:3.11.5 \
  --main-class org.scalafmt.cli.Cli -- --config .scalafmt.conf --non-interactive "$@" src test/src tools project.scala
