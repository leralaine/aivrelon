# aivrelon-111: update everything

At the owner's request: all libraries, tools and downloads to the newest versions.

Kotlin 2.5.0; ktfmt 0.64 (there is no newer) does not work with it, so it is placed as a separate file with its own compiler
(`tools/FetchKtfmt.scala`) and loaded in isolation (`Ktfmt`). The application is ~70 MB larger.
