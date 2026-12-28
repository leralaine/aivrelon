# aivrelon-40: what was done

- `.http` / `.rest` files as in IntelliJ IDEA: `###` between requests, `@name = value` and `{{name}}`, headers, body.
- **Run → Send HTTP Request** (Ctrl/⌘+Enter) or the ordinary run button on such a file: the answer in a separate window (code,
  time, headers, body; JSON indented, up to 1 MiB). Redirects are not followed, we wait 30 seconds.
- Example: `examples/fastapi-shop/requests.http`.
- All tests passed, sending was checked on a trial server inside a test. Not pressed in the window itself. No `< file` and no response
  check scripts.
