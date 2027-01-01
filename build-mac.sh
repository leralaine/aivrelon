#!/bin/zsh
set -euo pipefail
ROOT="${0:A:h}"
# Uses the project-local tools when present, otherwise JDK 25 and scala-cli from this Mac.
if [[ -d "$ROOT/.tools/jdk25" ]]; then export JAVA_HOME="$ROOT/.tools/jdk25/Contents/Home"
else export JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 25)}"; fi
SCALA_CLI="$ROOT/.tools/scala-cli"
[[ -x "$SCALA_CLI" ]] || SCALA_CLI="$(command -v scala-cli)" || { echo "Install scala-cli first: https://scala-cli.virtuslab.org/install"; exit 1; }
export PATH="$JAVA_HOME/bin:$PATH"
cd "$ROOT"
# A build of one's own carries the number of the last release, so it is not offered that release as news.
TAG="$(git describe --tags --abbrev=0 --match 'v*' 2>/dev/null | sed 's/^v//;s/-.*//' || true)"
VERSION="${AIVRELON_VERSION:-${TAG:-1.0.0}}"

swiftc -O -parse-as-library -swift-version 5 native/VoiceCapture.swift -o native/VoiceCapture -framework AVFoundation -framework Speech
chmod +x native/VoiceCapture
# Holds the pseudo-terminal of the Terminal tab.
mkdir -p .tools
cc -O2 -Wall -o .tools/aivrelon-pty native/pty.c

"$SCALA_CLI" run tools/FetchKtfmt.scala --jvm system --server=false
"$SCALA_CLI" test . --jvm system --server=false 2>&1 | tee .tools/test.log
# A green run does not mean everything was checked: these need a program or a setting that is not here.
sed $'s/\033\\[[0-9;]*m//g' .tools/test.log | sed -n 's/^==> s \(.*\) skipped .*/  \1/p' > .tools/skipped.log
echo "Skipped tests: $(grep -c . .tools/skipped.log || true)"
cat .tools/skipped.log
rm -rf release/aivrelon-input/tools
mkdir -p release/aivrelon-input/native
"$SCALA_CLI" --power package . --assembly --jvm system --server=false -o release/aivrelon-whole.jar --force
# The base leaves the Kotlin compiler, ktfmt and google-java-format to their packs (docs/plugins/packages.md).
"$SCALA_CLI" compile . --print-class-path --jvm system --server=false > release/classpath.txt
java -cp release/aivrelon-whole.jar forge.Main --split-base release/aivrelon-whole.jar release/aivrelon-input/aivrelon.jar @release/classpath.txt
rm -f release/aivrelon-whole.jar release/classpath.txt
cp native/VoiceCapture release/aivrelon-input/native/VoiceCapture
cp .tools/aivrelon-pty release/aivrelon-input/aivrelon-pty

# Build beside the current app and replace it only when everything succeeded.
# Spotlight and Launchpad skip folders that end with .noindex, so they show only the installed app.
APPS="release/apps.noindex"
mkdir -p "$APPS"
STAGE="$APPS/staging"
rm -rf "$STAGE"
jpackage \
  --type app-image \
  --icon native/aivrelon.icns \
  --name aivrelon \
  --app-version "$VERSION" \
  --dest "$STAGE" \
  --input release/aivrelon-input \
  --main-jar aivrelon.jar \
  --main-class forge.Main \
  --mac-package-identifier aivrelon.ide.desktop \
  --add-modules java.desktop,java.logging,java.prefs,java.management,jdk.unsupported,jdk.jcmd,jdk.jfr,jdk.compiler,java.net.http,jdk.jdi,jdk.jdwp.agent,java.se,jdk.zipfs \
  --java-options '-Djavafx.enablePreview=true' \
  --java-options '-XX:AOTCache=$APPDIR/aivrelon.aot' \
  --java-options '--enable-native-access=ALL-UNNAMED' \
  --java-options '--add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED' \
  --java-options '--add-exports=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED' \
  --java-options '--add-exports=jdk.compiler/com.sun.tools.javac.file=ALL-UNNAMED' \
  --java-options '--add-exports=jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED' \
  --java-options '--add-exports=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED' \
  --java-options '--add-exports=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED'

RUNTIME_BIN="$ROOT/$STAGE/aivrelon.app/Contents/runtime/Contents/Home/bin"
mkdir -p "$RUNTIME_BIN"
cp "$JAVA_HOME/bin/java" "$JAVA_HOME/bin/jcmd" "$JAVA_HOME/bin/jfr" "$RUNTIME_BIN/"
chmod +x "$RUNTIME_BIN/java" "$RUNTIME_BIN/jcmd" "$RUNTIME_BIN/jfr"
# The classes a start needs, made ready once: the window comes about a third sooner. It starts the program unseen for a
# few seconds; without the file the program starts as before.
APP="$ROOT/$STAGE/aivrelon.app/Contents/app"
"$RUNTIME_BIN/java" '-Djavafx.enablePreview=true' '--enable-native-access=ALL-UNNAMED' '--add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED' '--add-exports=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED' '--add-exports=jdk.compiler/com.sun.tools.javac.file=ALL-UNNAMED' '--add-exports=jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED' '--add-exports=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED' '--add-exports=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED' -XX:AOTCacheOutput="$APP/aivrelon.aot" -cp "$APP/aivrelon.jar" forge.Main --train > .tools/train.log 2>&1 \
  || { rm -f "$APP/aivrelon.aot"; echo "The start was not prepared, see .tools/train.log"; }
/usr/libexec/PlistBuddy -c "Add :NSSpeechRecognitionUsageDescription string aivrelon uses speech recognition only after you press Voice." "$ROOT/$STAGE/aivrelon.app/Contents/Info.plist"
/usr/libexec/PlistBuddy -c "Set :LSApplicationCategoryType public.app-category.developer-tools" "$ROOT/$STAGE/aivrelon.app/Contents/Info.plist"

codesign --force --deep --sign - "$ROOT/$STAGE/aivrelon.app"
codesign --verify --deep --strict "$ROOT/$STAGE/aivrelon.app"
# Old builds are not kept: they are large and pile up. One that is running is moved aside instead of removed.
if ps -axo command= | awk -v start="$ROOT/$APPS/" 'index($0, start) == 1 { found = 1 } END { exit !found }'; then
  if [[ -d "$APPS/aivrelon.app" ]]; then mv "$APPS/aivrelon.app" "$APPS/aivrelon-backup-$(date +%Y%m%d-%H%M%S).app"; fi
else
  rm -rf "$APPS/aivrelon.app" "$APPS"/aivrelon-backup-*.app(N)
fi
mv "$STAGE/aivrelon.app" "$APPS/aivrelon.app"
rmdir "$STAGE"
echo "Built: $ROOT/$APPS/aivrelon.app"
