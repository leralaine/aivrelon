# aivrelon-27: Hibernate and Spring analyzer, code formatting

Branch `aivrelon-27`, on top of `aivrelon-25`. Asked 26.12.2026.

## What is needed

- A key combination brings code to the conventions: names, indents, line breaks. Mac: Ctrl+Command+L, Windows: Ctrl+Alt+L.
- The analyzer determines whether a lazy link will be loaded: `JOIN FETCH`, `@EntityGraph`, specifications, graphs through `EntityManager`,
  `JpaRepository`, `CrudRepository`, `PagingAndSortingRepository` repositories, JPQL and native queries.
- Check work with Spring.
- An import appears while the name is typed and is removed at once when the name is erased.
