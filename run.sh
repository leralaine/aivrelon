#!/bin/sh
cd "$(dirname "$0")" && exec scala-cli run . --jvm system --server=false "$@"
