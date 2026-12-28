# aivrelon-41: what was done

- In `application*.properties`, `application*.yml`, `bootstrap*` Spring Boot settings and values are suggested (in YAML
  one step at a time). Suggestions come while typing and by **Code → Complete Code**.
- The list is taken from Spring Boot jar files in `~/.m2` and `~/.gradle` of the version named in `pom.xml` or Gradle, and from
  `spring-configuration-metadata.json` of a built project. Project code is not run.
- Checked on `examples/spring-hibernate`: 1968 settings, `spring.jpa.hibernate.ddl` finds `ddl-auto`. All tests passed.
- Nothing was typed in the window itself. Settings of libraries outside Spring Boot (for example springdoc) are visible only after building the project,
  if described in it; mistakes in setting names are not underlined.
