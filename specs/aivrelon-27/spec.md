# aivrelon-27: анализатор Hibernate и Spring, оформление кода

Ветка `aivrelon-27`, поверх `aivrelon-25`. Попросили 26.12.2026.

## Что нужно

- Комбинация клавиш приводит код к соглашениям: имена, отступы, переносы строк. Mac — Ctrl+Command+L, Windows — Ctrl+Alt+L.
- Анализатор определяет, будет ли подгружена ленивая связь: `JOIN FETCH`, `@EntityGraph`, спецификации, графы через `EntityManager`,
  репозитории `JpaRepository`, `CrudRepository`, `PagingAndSortingRepository`, запросы JPQL и native.
- Проверить работу со Spring.
- Импорт появляется при наборе имени и сразу убирается, когда имя стёрли.
