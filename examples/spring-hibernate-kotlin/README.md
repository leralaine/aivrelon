# Пример на Kotlin для анализатора

Те же методы, что в [spring-hibernate](../spring-hibernate), переписанные на Kotlin. Пометка `// lazy` — метод должен падать с
`LazyInitializationException`. Анализатор обязан предупредить ровно там (`KotlinLazySpec`).

Отдельно этот пример **не запускается**: пометки перенесены из Java-примера, где они проверены настоящим Hibernate.
