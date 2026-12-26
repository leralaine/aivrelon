# aivrelon-41: что сделано

- В `application*.properties`, `application*.yml`, `bootstrap*` подсказываются настройки Spring Boot и значения (в YAML —
  по одной ступени). Подсказки выходят при наборе и по **Code → Complete Code**.
- Список берётся из jar-файлов Spring Boot в `~/.m2` и `~/.gradle` той версии, что названа в `pom.xml` или Gradle, и из
  `spring-configuration-metadata.json` собранного проекта. Код проекта не запускается.
- Проверено на `examples/spring-hibernate`: 1968 настроек, `spring.jpa.hibernate.ddl` находит `ddl-auto`. Все тесты прошли.
- В самом окне не печатали. Настройки библиотек не из Spring Boot (например springdoc) видны только после сборки проекта,
  если они в нём описаны; ошибки в именах настроек не подчёркиваются.
