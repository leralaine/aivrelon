#!/bin/sh
# Fast check for agents: compiles and runs only the tests related to the changed files.
#   scripts/check.sh              changed files against main, plus uncommitted ones
#   scripts/check.sh Keymap Theme  these suites (forge.KeymapTest, forge.ThemeTest ...)
#   scripts/check.sh --all        every test
# Prints only errors, failures and the totals; the whole log is in $LOG.
# The flags never change: scala-cli keeps one warm build per set of flags, and a new set
# (another --test-only, --server=false ...) compiles everything again.
set -euf  # -f: the suite patterns below must reach munit unexpanded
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
# resources/ktfmt (68 MB) is not in Git: without it ReformatTest fails with None.get. A worktree takes the main checkout's copy.
k=resources/ktfmt/ktfmt.jar.bin
if [ ! -f "$ROOT/$k" ] && [ -f "$ROOT/tools/FetchKtfmt.scala" ]; then
  if [ -f "$COMMON/$k" ]; then
    mkdir -p "$ROOT/resources/ktfmt"; cp -c "$COMMON/$k" "$ROOT/$k" 2>/dev/null || cp "$COMMON/$k" "$ROOT/$k"
  else
    echo "note: $k is missing, ReformatTest will fail; fetch it once: $SC run tools/FetchKtfmt.scala --jvm system" >&2
  fi
fi
ESC=$(printf '\033')
LOG="${TMPDIR:-/tmp}/aivrelon-check-$(basename "$ROOT").log"

suites=""
if [ "${1:-}" = "--all" ]; then
  suites="--all"
elif [ $# -gt 0 ]; then
  for name in "$@"; do
    case "$name" in *Test|*Spec) suites="$suites forge.$name.*" ;; *) suites="$suites forge.${name}Test.* forge.${name}Spec.*" ;; esac
  done
else
  base=$(git merge-base HEAD origin/main 2>/dev/null || git merge-base HEAD main 2>/dev/null || echo HEAD)
  changed=$( { git diff --name-only "$base" -- src test; git ls-files --others --exclude-standard -- src test; } | grep '\.scala$' | sort -u || true)
  files=""
  for f in $changed; do
    [ -f "$f" ] || continue
    case "$f" in
      test/*) files="$files $f" ;;
      src/*)
        names=$(sed -n -E 's/^(final |sealed |abstract |case |private\[forge\] )*(object|class|trait|enum) ([A-Z][A-Za-z0-9_]*).*/\3/p' "$f" | sort -u)
        for n in $names; do files="$files $(grep -rlw "$n" test/src 2>/dev/null || true)"; done ;;
    esac
  done
  for f in $(echo "$files" | tr ' ' '\n' | sort -u); do
    for s in $(sed -n -E 's/^(final )?class ([A-Za-z0-9_]+) extends [A-Za-z0-9_.]*Suite([^A-Za-z0-9_].*)?$/\2/p' "$f"); do suites="$suites forge.$s.*"; done
  done
  # Nothing related: compile both scopes and start no suite.
  [ -n "$suites" ] || suites="forge.NoRelatedTests.*"
fi

echo "suites:${suites}"
start=$(date +%s)
set +e
if [ "$suites" = "--all" ]; then
  "$SC" test . --jvm system --suppress-outdated-dependency-warning >"$LOG" 2>&1
else
  # shellcheck disable=SC2086
  # -v names every test in the log ("  + name 0.01s" under "forge.Suite:"): the check recipe of .aivrelon/recipes.toml
  # reads the names from there for the Feature Passport. It goes to munit, not to scala-cli, so the build stays warm.
  "$SC" test . --jvm system --suppress-outdated-dependency-warning -- $suites -v >"$LOG" 2>&1
fi
rc=$?
set -e
# A warning that -Werror makes an error stops the compilation, yet scala-cli still runs the tests it compiled before:
# their result says nothing about this code.
if grep -q 'Error compiling project' "$LOG"; then
  rc=1
  echo "compilation failed: the tests below ran on the classes of an earlier compilation"
fi
# Compile errors, then each failed test with the lines that explain it. JavaFX CSS warnings and the like stay in the log.
sed "s/${ESC}\[[0-9;]*m//g" "$LOG" | grep -E '^\[error\]' | head -40 || true
sed "s/${ESC}\[[0-9;]*m//g" "$LOG" | grep -E -A8 '^==> X' | grep -vE '^(WARNING|[A-Z][a-z]{2} [0-9]+, [0-9]{4} |Test run |==> i |forge\.[A-Za-z0-9_]+: finished|forge\.[A-Za-z0-9_]+:$|forge\..* started$|  \+ |--$)' | head -80 || true
ran=$(sed "s/${ESC}\[[0-9;]*m//g" "$LOG" | grep -E 'finished: ' | grep -vc ' 0 total' || true)
skipped=$(sed "s/${ESC}\[[0-9;]*m//g" "$LOG" | grep -c '^==> s' || true)
echo "exit=$rc suites_run=$ran skipped=$skipped time=$(( $(date +%s) - start ))s log=$LOG"
exit $rc
