@echo off
setlocal
cd /d "%~dp0"
where scala-cli >nul 2>nul || (echo Install scala-cli first: https://scala-cli.virtuslab.org/install & exit /b 1)
if not defined JAVA_HOME (echo Install JDK 25 and set JAVA_HOME & exit /b 1)
if not exist "%JAVA_HOME%\bin\jpackage.exe" (echo JAVA_HOME must point to a full JDK 25 & exit /b 1)

call scala-cli test . --jvm system --server=false || exit /b 1
if not exist release\input mkdir release\input
call scala-cli --power package . --assembly --jvm system --server=false -o release\input\aivrelon.jar --force || exit /b 1
if exist release\aivrelon (echo Move or delete release\aivrelon, then build again & exit /b 1)
"%JAVA_HOME%\bin\jpackage.exe" --type app-image --name aivrelon --dest release --input release\input --main-jar aivrelon.jar --main-class forge.Main --add-modules java.desktop,java.logging,java.prefs,java.management,jdk.unsupported,jdk.jcmd,jdk.jfr --java-options "--enable-native-access=ALL-UNNAMED" || exit /b 1
for %%f in (java jcmd jfr) do copy /y "%JAVA_HOME%\bin\%%f.exe" release\aivrelon\runtime\bin\ >nul
echo Built: %cd%\release\aivrelon\aivrelon.exe
