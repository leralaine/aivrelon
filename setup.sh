#!/bin/sh
# One command from a fresh download to the app. On Windows run setup.cmd.
cd "$(dirname "$0")" || exit 1
case "$(uname -s)" in
  Darwin) exec ./setup-mac.sh "$@" ;;
  Linux) exec ./setup-linux.sh "$@" ;;
  *) echo "Run setup.cmd on Windows." >&2; exit 1 ;;
esac
