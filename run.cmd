@echo off
cd /d "%~dp0"
call scala-cli run tools/FetchKtfmt.scala --jvm system --server=false || exit /b 1
scala-cli run . --jvm system --server=false
