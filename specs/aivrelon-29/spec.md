# aivrelon-29: Kotlin is read by a real compiler

Branch `aivrelon-29`, from `main`. Asked 26.12.2026: downloading Kotlin libraries was allowed.

## What is needed

- A check of Hibernate lazy links for Kotlin the same as for Java, not a text search.
- **Reformat Code** sets indents, line breaks and import order in Kotlin.

## How we will know it is done

- On an example rewritten from Java the analyzer warns in the same methods and in no others.
- Formatting does not touch code with an error.
- It works in the built application, not only in tests.
