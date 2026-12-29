package forge

class SecretLookTest extends munit.FunSuite:
  // The samples are put together here, so that no scanner takes them for real keys.
  private val key = "ghp_" + "a1B2" * 9

  test("keys and passwords among arguments are noticed") {
    Seq(
      Vector("curl", "-H", "Authorization: Bearer " + "abc123" * 4),
      Vector("deploy", key),
      Vector("deploy", "--api-key=" + "x" * 12),
      Vector("tool", "--password", "hunter2"),
      Vector("env", "DB_PASSWORD=hunter2"),
      Vector("psql", "postgres://me:hunter2@localhost/db")
    ).foreach(argv => assert(SecretLook.find(argv).nonEmpty, argv.mkString(" ")))
    assert(!SecretLook.find(Vector("deploy", key)).get.contains(key))
  }

  test("ordinary commands are left alone") {
    Seq(
      Vector("git", "status", "--short"),
      Vector("tool", "--token-file", "secrets.txt"),
      Vector("tool", "--token", "$TOKEN"),
      Vector("env", "TOKEN=$TOKEN"),
      Vector("npm", "test"),
      Vector("git", "clone", "https://github.com/leralaine/aivrelon.git"),
      Vector("tool", "--password", "--verbose")
    ).foreach(argv => assertEquals(SecretLook.find(argv), None, argv.mkString(" ")))
  }
