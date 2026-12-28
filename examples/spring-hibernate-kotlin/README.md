# A Kotlin example for the analyzer

The same methods as in [spring-hibernate](../spring-hibernate), rewritten in Kotlin. The `// lazy` mark means the method must fail with
`LazyInitializationException`. The analyzer has to warn exactly there (`KotlinLazySpec`).

The marks were checked with real Hibernate and H2: `src/test/java/shop/LazyTest.java` (the same test as in the Java example) passed on
26.12.2026, Kotlin 2.2.0 with the `spring` and `jpa` plugins. There is no build file here: it was run by hand from libraries downloaded for
the Java example and other projects.
