# aivrelon-108: a lexer instead of a character-by-character check

Item 5 from docs/code-review-2026-12-27.md. One `Lexer` reads comments and strings of all non-web languages (own rules for each);
the check of brackets and unclosed strings, the search of imports and folding use it. Web languages and C# keep their own masks.
