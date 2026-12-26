# Пример на Kotlin для анализатора

Те же методы, что в [spring-hibernate](../spring-hibernate), переписанные на Kotlin. Пометка `// lazy` — метод должен падать с
`LazyInitializationException`. Анализатор обязан предупредить ровно там (`KotlinLazySpec`).

Пометки проверены настоящим Hibernate и H2: `src/test/java/shop/LazyTest.java` (тот же тест, что у Java-примера) прошёл
26.12.2026, Kotlin 2.2.0 с плагинами `spring` и `jpa`. Файла сборки здесь нет: запуск был вручную из библиотек, скачанных для
Java-примера и других проектов.
