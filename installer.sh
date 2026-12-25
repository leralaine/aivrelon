#!/bin/zsh
# Packs release/apps.noindex/aivrelon.app (made by build.sh) into a disk image: open it and drag aivrelon to Applications.
set -euo pipefail
ROOT="${0:A:h}"
STAGE="$(mktemp -d)"
trap 'rm -rf "$STAGE"' EXIT
# The app keeps the icon that its user chose inside itself. Everybody else gets the original one, and a valid signature.
ditto --norsrc --noextattr "$ROOT/release/apps.noindex/aivrelon.app" "$STAGE/aivrelon.app"
rm -f "$STAGE/aivrelon.app/Icon"$'\r'
codesign --verify --deep --strict "$STAGE/aivrelon.app"
ln -s /Applications "$STAGE/Applications"
hdiutil create -quiet -volname aivrelon -srcfolder "$STAGE" -fs HFS+ -format ULMO -ov "$ROOT/release/aivrelon-mac.dmg"
echo "Built: $ROOT/release/aivrelon-mac.dmg"
