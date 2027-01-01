#!/bin/bash
# Tests and builds aivrelon for Linux: release/aivrelon-<version>-linux-x86_64.tar.gz, and a package on Arch.
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")"
command -v scala-cli >/dev/null || { echo "Install scala-cli first: https://scala-cli.virtuslab.org/install"; exit 1; }
[[ -x "${JAVA_HOME:-}/bin/jpackage" ]] || { echo "Set JAVA_HOME to a full JDK 25"; exit 1; }
export PATH="$JAVA_HOME/bin:$PATH"
# A build of one's own carries the number of the last release, so it is not offered that release as news.
TAG="$(git describe --tags --abbrev=0 --match 'v*' 2>/dev/null | sed 's/^v//;s/-.*//' || true)"
VERSION="${AIVRELON_VERSION:-${TAG:-1.0.0}}"
# Tests and windows need a screen. Without one they get an invisible one.
screen=()
if [[ -z "${DISPLAY:-}" ]]; then command -v xvfb-run >/dev/null || { echo "Install xorg-server-xvfb"; exit 1; }; screen=(xvfb-run -a); fi

scala-cli run tools/FetchKtfmt.scala --jvm system --server=false

mkdir -p .tools
"${screen[@]}" scala-cli test . --jvm system --server=false 2>&1 | tee .tools/test.log
# A green run does not mean everything was checked: these need a program or a setting that is not here.
sed $'s/\033\\[[0-9;]*m//g' .tools/test.log | sed -n 's/^==> s \(.*\) skipped .*/  \1/p' > .tools/skipped.log
echo "Skipped tests: $(grep -c . .tools/skipped.log || true)"
cat .tools/skipped.log
rm -rf release
mkdir -p release/input
# Holds the pseudo-terminal of the Terminal tab.
cc -O2 -Wall -o release/input/aivrelon-pty native/pty.c -lutil
scala-cli --power package . --assembly --jvm system --server=false -o release/aivrelon-whole.jar --force
# The base leaves the Kotlin compiler, ktfmt and google-java-format to their packs (docs/plugins/packages.md).
scala-cli compile . --print-class-path --jvm system --server=false > release/classpath.txt
java -cp release/aivrelon-whole.jar forge.Main --split-base release/aivrelon-whole.jar release/input/aivrelon.jar @release/classpath.txt
rm -f release/aivrelon-whole.jar release/classpath.txt
jpackage --type app-image --name aivrelon --app-version "$VERSION" --icon native/aivrelon.png --dest release --input release/input \
  --main-jar aivrelon.jar --main-class forge.Main --add-modules java.desktop,java.logging,java.prefs,java.management,jdk.unsupported,jdk.jcmd,jdk.jfr,jdk.compiler,java.net.http,jdk.jdi,jdk.jdwp.agent,java.se,jdk.zipfs \
  --java-options '-Djavafx.enablePreview=true' --java-options '-XX:AOTCache=$APPDIR/aivrelon.aot' --java-options '--enable-native-access=ALL-UNNAMED' --java-options '--add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED' --java-options '--add-exports=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED' --java-options '--add-exports=jdk.compiler/com.sun.tools.javac.file=ALL-UNNAMED' --java-options '--add-exports=jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED' --java-options '--add-exports=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED' --java-options '--add-exports=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED'
mkdir -p release/aivrelon/lib/runtime/bin
cp "$JAVA_HOME/bin/java" "$JAVA_HOME/bin/jcmd" "$JAVA_HOME/bin/jfr" release/aivrelon/lib/runtime/bin/
# The classes a start needs, made ready once (see build-mac.sh). Without the file the program starts as before.
APP="$PWD/release/aivrelon/lib/app"
release/aivrelon/lib/runtime/bin/java '-Djavafx.enablePreview=true' '--enable-native-access=ALL-UNNAMED' '--add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED' '--add-exports=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED' '--add-exports=jdk.compiler/com.sun.tools.javac.file=ALL-UNNAMED' '--add-exports=jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED' '--add-exports=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED' '--add-exports=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED' -XX:AOTCacheOutput="$APP/aivrelon.aot" -cp "$APP/aivrelon.jar" forge.Main --train > release/train.log 2>&1 \
  || { rm -f "$APP/aivrelon.aot"; echo "The start was not prepared, see release/train.log"; }
tar -C release -czf "release/aivrelon-$VERSION-linux-x86_64.tar.gz" aivrelon
echo "Built: $PWD/release/aivrelon-$VERSION-linux-x86_64.tar.gz"

if command -v makepkg >/dev/null; then
  rm -rf release/package && mkdir -p release/package
  cp packaging/PKGBUILD packaging/aivrelon.desktop packaging/aivrelon.xml native/aivrelon.png release/package/
  cp -a release/aivrelon release/package/app
  (cd release/package && AIVRELON_VERSION="$VERSION" PKGDEST="$PWD/.." makepkg --force --nodeps)
fi
