# aivrelon-103: False Scala errors

Branch `aivrelon-103`. The line in the log: [docs/ide-gaps.md](../../docs/ide-gaps.md), "False errors in Scala".

Problem: quotes and brackets inside comments (`// ...`, `/* ... */`) were read as code. Hence `Unclosed string` and `Unclosed bracket`, although the code builds.

What we do: in languages with `//` and `/* */` comments (Swift, C++, Java, Kotlin, Scala, Go, Rust, C#, JavaScript, TypeScript) comments are hidden like strings. Python and others do not change.
