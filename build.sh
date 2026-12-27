#!/bin/sh
# Builds aivrelon for this system. On Windows run build.cmd.
cd "$(dirname "$0")" || exit 1
case "$(uname -s)" in
  Darwin) exec ./build-mac.sh "$@" ;;
  Linux) exec ./build-linux.sh "$@" ;;
  *) echo "Run build.cmd on Windows." >&2; exit 1 ;;
esac
