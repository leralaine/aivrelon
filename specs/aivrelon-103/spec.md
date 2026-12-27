# aivrelon-103: Ложные ошибки Scala

Ветка `aivrelon-103`. Строка в журнале: [docs/ide-gaps.md](../../docs/ide-gaps.md), «Ложные ошибки в Scala».

Проблема: кавычки и скобки внутри комментариев (`// ...`, `/* ... */`) разбирались как код. Отсюда `Unclosed string` и `Unclosed bracket`, хотя код собирается.

Что делаем: в языках с комментариями `//` и `/* */` (Swift, C++, Java, Kotlin, Scala, Go, Rust, C#, JavaScript, TypeScript) комментарии прячутся, как строки. Python и остальные не меняются.
