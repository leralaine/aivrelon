@echo off
setlocal
cd /d "%~dp0"
where scala-cli >nul 2>nul || (echo Install scala-cli first: https://scala-cli.virtuslab.org/install & exit /b 1)
if not defined JAVA_HOME (echo Install JDK 25 and set JAVA_HOME & exit /b 1)
if not exist "%JAVA_HOME%\bin\jpackage.exe" (echo JAVA_HOME must point to a full JDK 25 & exit /b 1)

call scala-cli run tools/FetchKtfmt.scala --jvm system --server=false || exit /b 1
if not exist .tools mkdir .tools
call scala-cli test . --jvm system --server=false > .tools\test.log 2>&1 || (type .tools\test.log & exit /b 1)
type .tools\test.log
rem A green run does not mean everything was checked: these need a program or a setting that is not here.
echo Skipped tests:
findstr /c:" skipped " .tools\test.log
ver >nul
rem A build of one's own carries the number of the last release, so it is not offered that release as news.
if not defined AIVRELON_VERSION for /f "tokens=1 delims=-" %%v in ('git describe --tags --abbrev^=0 2^>nul') do set TAG=%%v
if not defined AIVRELON_VERSION if defined TAG set AIVRELON_VERSION=%TAG:~1%
if not defined AIVRELON_VERSION set AIVRELON_VERSION=1.0.0
if not exist release\input mkdir release\input
call scala-cli --power package . --assembly --jvm system --server=false -o release\aivrelon-whole.jar --force || exit /b 1
rem The base leaves the Kotlin compiler, ktfmt and google-java-format to their packs (docs/plugins/packages.md).
call scala-cli compile . --print-class-path --jvm system --server=false > release\classpath.txt || exit /b 1
"%JAVA_HOME%\bin\java.exe" -cp release\aivrelon-whole.jar forge.Main --split-base release\aivrelon-whole.jar release\input\aivrelon.jar @release\classpath.txt || exit /b 1
del release\aivrelon-whole.jar release\classpath.txt
if exist release\aivrelon (echo Move or delete release\aivrelon, then build again & exit /b 1)
"%JAVA_HOME%\bin\jpackage.exe" --type app-image --name aivrelon --app-version %AIVRELON_VERSION% --icon native\aivrelon.ico --dest release --input release\input --main-jar aivrelon.jar --main-class forge.Main --add-modules java.desktop,java.logging,java.prefs,java.management,jdk.unsupported,jdk.jcmd,jdk.jfr,jdk.compiler,java.net.http,jdk.jdi,jdk.jdwp.agent,java.se,jdk.zipfs --java-options "-XX:AOTCache=$APPDIR\aivrelon.aot" --java-options "--enable-native-access=ALL-UNNAMED" --java-options "--add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED" --java-options "--add-exports=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED" --java-options "--add-exports=jdk.compiler/com.sun.tools.javac.file=ALL-UNNAMED" --java-options "--add-exports=jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED" --java-options "--add-exports=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED" --java-options "--add-exports=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED" || exit /b 1
for %%f in (java jcmd jfr) do copy /y "%JAVA_HOME%\bin\%%f.exe" release\aivrelon\runtime\bin\ >nul
rem The classes a start needs, made ready once (see build-mac.sh). Without the file the program starts as before.
release\aivrelon\runtime\bin\java.exe -Djavafx.enablePreview=true --enable-native-access=ALL-UNNAMED --add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED --add-exports=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED --add-exports=jdk.compiler/com.sun.tools.javac.file=ALL-UNNAMED --add-exports=jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED --add-exports=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED --add-exports=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED -XX:AOTCacheOutput=release\aivrelon\app\aivrelon.aot -cp release\aivrelon\app\aivrelon.jar forge.Main --train >release\train.log 2>&1 || (del release\aivrelon\app\aivrelon.aot 2>nul & echo The start was not prepared, see release\train.log)
echo Built: %cd%\release\aivrelon\aivrelon.exe

rem The setup program needs WiX Toolset 3 (https://wixtoolset.org). Skipped when it is missing.
where candle >nul 2>nul || (echo WiX 3 not found, setup program skipped & exit /b 0)
"%JAVA_HOME%\bin\jpackage.exe" --type exe --name aivrelon --app-version %AIVRELON_VERSION% --vendor aivrelon --description "aivrelon IDE" --app-image release\aivrelon --dest release\setup --win-per-user-install --win-dir-chooser --win-menu --win-shortcut --win-upgrade-uuid 6f0c3b1e-52a7-4c1b-9b83-7d1f0a6e4c25 || exit /b 1
move /y release\setup\aivrelon-%AIVRELON_VERSION%.exe release\aivrelon-setup.exe >nul
echo Built: %cd%\release\aivrelon-setup.exe
