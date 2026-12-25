@echo off
rem One command from a fresh download to the app: fetches JDK 25 and Scala CLI when this computer has none, then builds.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0setup.ps1" %*
