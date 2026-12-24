@echo off
cd /d "%~dp0"
scala-cli run . --jvm system --server=false
