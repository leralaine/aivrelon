#!/bin/sh
# Starts a task: the next free number, a worktree on fresh origin/main, spec.md and the row in specs/README.md.
#   scripts/new-task.sh "Short title in English"
# Prints the folder of the worktree; work and commit there.
set -eu
[ $# -ge 1 ] || { echo 'usage: scripts/new-task.sh "Short title"' >&2; exit 2; }
title=$1
MAIN=$(cd "$(git rev-parse --git-common-dir)/.." && pwd)
cd "$MAIN"
git fetch -q origin
# The highest number among all branches (local and on GitHub) and the folders in specs/ of main.
last=$( { git branch -a --format='%(refname:short)'; git ls-tree --name-only origin/main specs/; } |
  sed -n -E 's/.*aivrelon-([0-9]+)$/\1/p' | sort -n | tail -1)
n=$(( ${last:-0} + 1 ))
branch="aivrelon-$n"
dir="$MAIN/.claude/worktrees/$branch"
git worktree add -q -b "$branch" "$dir" origin/main
# Without the upstream unset, the new branch follows main and push goes to the wrong place (docs/ide-gaps.md, Commit & push).
git -C "$dir" branch -q --unset-upstream 2>/dev/null || true
# Fetch and push in a worktree look for github_known_hosts in its own git folder (aivrelon-124).
common=$(git rev-parse --git-common-dir)
if [ -f "$common/github_known_hosts" ]; then
  cp "$common/github_known_hosts" "$(git -C "$dir" rev-parse --git-dir)/" 2>/dev/null || true
fi
mkdir -p "$dir/specs/$branch"
cat > "$dir/specs/$branch/spec.md" <<EOF
# $branch: $title

Problem:

What changes:

How we check (tests by name, \`scripts/check.sh ...\`):
EOF
# The row goes after the last row of the table, not after the text below it.
awk -v row="| [$branch]($branch/spec.md) | $title | In progress |" '
  { lines[NR] = $0 } /^\| \[aivrelon-/ { last = NR }
  END { for (i = 1; i <= NR; i++) { print lines[i]; if (i == last) print row } }' \
  "$dir/specs/README.md" > "$dir/specs/README.md.new" && mv "$dir/specs/README.md.new" "$dir/specs/README.md"
echo "$dir"
