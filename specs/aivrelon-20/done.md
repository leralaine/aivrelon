# aivrelon-20: what was done

- Code → Analyze Code: findings in the Problems section.
- The "Check for mistakes before Run" setting (off by default): before a run it shows the findings and asks whether to run.

What it looks for:
- Hibernate: a lazy field is read without `@Transactional`; an entity with a lazy field is returned from a controller as JSON; Lombok `toString` reads a lazy field.
- Leaks: unclosed files, sockets, connections; static collections that only grow; thread pools without `shutdown`; `ThreadLocal` without `remove`.
- `@Transactional` that Spring will not see; comparing strings with `==`; an empty `catch`.
- Python: unclosed `open`. JavaScript: `setInterval` and listeners without removal.

This is a search over text, not real execution: it finds likely places, not all, and may be wrong.
Not checked on a large real project.
