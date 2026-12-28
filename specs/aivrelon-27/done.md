# aivrelon-27: what was done

- `JavaLazy.scala`: Java is parsed by the compiler; it traces what is loaded, whether there is a transaction and where an object goes
  (helpers, lambdas, loops, other services, the JSON answer of a controller). Warnings appear while typing too.
- `@Transactional`, `@Async`, `@Cacheable`: a call from the same class and private methods.
- `@EntityGraph` on a native query: a separate warning (such a method fails).
- Reformat Code: google-java-format (indents of 4 spaces, lines up to 100), order of imports, names with renaming in other files.
- An import whose name was erased is removed by itself; if the name returns, the same class returns. Adding imports while typing already existed.
- `examples/spring-hibernate`: a real application whose tests prove which methods fail; `SpringExampleSpec` requires
  the analyzer to warn exactly in them.

## What is missing

- Kotlin is checked the old way, by text, and has no indent formatting (only names).
- `if` branches are not told apart; code outside the project is not visible. `spring.jpa.open-in-view` is not read: with it on (the default)
  there will be no exception in a web request, but the warning still appears.
- Links declared in XML and Hibernate's `@Fetch`/`@BatchSize` are not taken into account.
- This branch was not compared in IntelliJ.
