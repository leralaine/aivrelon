#!/bin/zsh
# Packs release/aivrelon.app (made by build.sh) into a disk image: open it and drag aivrelon to Applications.
set -euo pipefail
ROOT="${0:A:h}"
STAGE="$(mktemp -d)"
trap 'rm -rf "$STAGE"' EXIT
ditto "$ROOT/release/aivrelon.app" "$STAGE/aivrelon.app"
ln -s /Applications "$STAGE/Applications"
hdiutil create -quiet -volname aivrelon -srcfolder "$STAGE" -fs HFS+ -format ULMO -ov "$ROOT/release/aivrelon-mac.dmg"
echo "Built: $ROOT/release/aivrelon-mac.dmg"
