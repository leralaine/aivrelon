package forge

import java.nio.file.Files
import SentContext.{Fit, Part}

/** What a request carried, the secret filter and the marks of a plan (aivrelon-176). */
class SentContextTest extends munit.FunSuite:
  test("a version is Git's blob id of the text") {
    assume(PlatformTools.program("git").nonEmpty)
    val file = Files.createTempFile("aivrelon-version", ".txt")
    Files.writeString(file, "hello\n")
    val git = VersionControl(file.getParent, Vcs.Git).invoke("hash-object", file.toString).trim
    assertEquals(ContextPack.version("hello\n"), git.take(10))
  }

  test("a pack shortens a long part with a mark, leaves out what finds no room, and lists the same") {
    val pack = ContextPack(room = 3_000)
    val whole = pack.add(Part.File, "a.txt", "small", version = "v1")
    val long = pack.add(Part.Dialog, "dialog", "x" * 5_000, most = 2_000)
    val none = pack.add(Part.Run, "checks", "y" * 2_000)
    pack.leave(Part.File, "b.txt", "no room", "v2", 99)
    val context = pack.result("Claude", 5)
    assertEquals(whole, "small")
    assert(long.length <= 2_000 && long.contains("characters of dialog left out here"), long)
    assert(none.length <= 1_000 && none.contains("characters of checks left out here"), none)
    assertEquals(context.items.map(_.fit), Vector(Fit.Whole, Fit.Shortened, Fit.Shortened, Fit.LeftOut))
    assertEquals(context.items(2).why, "the request was full")
    assertEquals(context.summary, "3 parts sent · 2 shortened · 1 left out")
    val full = ContextPack(room = 100)
    assertEquals(full.add(Part.File, "c.txt", "z" * 1_000), "")
    assertEquals(full.result().items.head.fit, Fit.LeftOut)
  }

  test("the secret filter takes out keys, passwords and tokens, names them by kind and line, keeps code") {
    val key = "ghp_" + "a1B2c3D4e5F6g7H8i9J0k1L2"
    val text =
      s"""val token = parse(input)
         |password: String
         |val apiKey = "sk-live-abc123def456"
         |GITHUB_TOKEN=$key
         |url = https://ann:hunter22@example.com/repo.git
         |Authorization: Bearer abcdefghijklmnop.qrstuv
         |db.password=pass1234
         |HOME_TOKEN=$${SECRET}
         |PASSWORD=correcthorse
         |export TOKEN=abcdefghijklmnop
         |-----BEGIN RSA PRIVATE KEY-----
         |MIIEowIBAAKCAQEA
         |-----END RSA PRIVATE KEY-----
         |after""".stripMargin
    val (clean, removed) = SecretFilter.clean(text)
    assert(clean.contains("val token = parse(input)"), clean)
    assert(clean.contains("password: String"), clean)
    assert(clean.contains("HOME_TOKEN=${SECRET}"), clean)
    Vector(key, "sk-live-abc123def456", "hunter22", "abcdefghijklmnop", "pass1234", "MIIEowIBAAKCAQEA").foreach(
      secret =>
        assert(!clean.contains(secret), s"$secret in:\n$clean")
    )
    assert(clean.contains("https://ann:[secret removed]@example.com"), clean)
    assert(clean.contains("GITHUB_TOKEN=[secret removed]\n"), clean)
    val spaced = SecretFilter.clean("password: \"correct horse battery\"\nhint = \"${PASSWORD}\"")
    assertEquals(spaced._1, "password: \"[secret removed]\"\nhint = \"${PASSWORD}\"")
    assertEquals(SecretFilter.clean("password: \"don't-share-this\"")._1, "password: \"[secret removed]\"")
    assertEquals(SecretFilter.clean("secret = 'say \"hi\" 42'")._1, "secret = '[secret removed]'")
    assertEquals(SecretFilter.clean("password: \"a\\\"correcthorse\"")._1, "password: \"[secret removed]\"")
    assertEquals(
      SecretFilter.clean("password: \"prefix\\\"correcthorse\", next")._1,
      "password: \"[secret removed]\", next"
    )
    assert(clean.endsWith("after"), clean)
    assertEquals(
      removed.map(_.replaceAll(".*, line ", "")).toSet,
      Set("3", "4", "5", "6", "7", "9", "10", "11")
    )
    assert(removed.forall(one => !one.contains("hunter22") && !one.contains(key)), removed)
    // What the AI gives back unchanged gets its values again; a line it changed keeps the mark.
    val answered = clean.replace("after", "after, changed")
    assertEquals(SecretFilter.restore(text, answered), text.replace("after", "after, changed"))
  }

  test("lines that look alike once cleaned get their own values back, or keep the mark when it is not clear") {
    val original = "db:\n  password: \"first1234\"\ncache:\n  password: \"second5678\"\n"
    val (clean, _) = SecretFilter.clean(original)
    assertEquals(SecretFilter.restore(original, clean), original)
    val fewer = clean.replace("cache:\n  password: \"[secret removed]\"\n", "")
    val back = SecretFilter.restore(original, fewer)
    assert(back.contains("[secret removed]") && !back.contains("second5678"), back)
    // A literal mark taken out elsewhere does not cover a line whose secret was not put back.
    val literal = "# the filter writes [secret removed]\npassword: \"first1234\"\n"
    val moved = "  password: \"[secret removed]\"\n"
    assert(SecretFilter.unresolved(literal, SecretFilter.restore(literal, moved)))
    assert(!SecretFilter.unresolved(literal, literal))
  }

  test("an edit written from the cleaned file finds its place and keeps the value behind the mark") {
    val text = "object App:\n  val password = \"hunter2345\"\n  val user = \"ann\"\n"
    val before = "val password = \"[secret removed]\"\n  val user = \"ann\""
    val after = "val password = \"[secret removed]\"\n  val user = \"bob\""
    val (start, end, restored) = SecretFilter.locate(text, before, after).get
    assertEquals(text.substring(0, start) + restored + text.substring(end), text.replace("ann", "bob"))
    assertEquals(SecretFilter.locate(text, "val user", "val name").map(_._3), Some("val name"))
    assertEquals(SecretFilter.locate(text, "val user", "[secret removed]"), None, "a mark that stands for nothing")
    assertEquals(SecretFilter.locate(text + "  val user = \"ann\"\n", "val user", "x"), None, "found twice")
    assertEquals(SecretFilter.locate("val name = \"banana\"", "ana", "x"), None, "found twice, overlapping")
    // Two settings swapped: each keeps its own value; a changed masked line is refused.
    val two = "val dbPassword = \"first1234\"\nval cachePassword = \"second5678\"\n"
    val cleaned = "val dbPassword = \"[secret removed]\"\nval cachePassword = \"[secret removed]\""
    val swapped = "val cachePassword = \"[secret removed]\"\nval dbPassword = \"[secret removed]\""
    assertEquals(SecretFilter.clean(two)._1.trim, cleaned)
    assertEquals(
      SecretFilter.locate(two, cleaned, swapped).map(_._3),
      Some("val cachePassword = \"second5678\"\nval dbPassword = \"first1234\"")
    )
    assertEquals(SecretFilter.locate(two, cleaned, "val db2Password = \"[secret removed]\""), None)
    // A mark at the end of `before` stands for the whole rest of its line.
    val env = "PASSWORD=correcthorse\nOTHER=1\n"
    val (at, to, added) =
      SecretFilter.locate(env, "PASSWORD=[secret removed]", "PASSWORD=[secret removed]\nENABLED=true").get
    assertEquals(env.substring(0, at) + added + env.substring(to), "PASSWORD=correcthorse\nENABLED=true\nOTHER=1\n")
  }

  test("a list goes to JSON and back; an unknown part is dropped, not the list") {
    val context = SentContext(
      Vector(
        SentContext.Item(Part.Rules, "AGENTS.md", "abc", 10, 5, Fit.Shortened, "too long", Vector("a key, line 2")),
        SentContext.Item(Part.File, "b", fit = Fit.LeftOut)
      ),
      "Claude · OPUS",
      42
    )
    val json = SentContext.json(context)
    assertEquals(SentContext.read(json), context)
    json.getAsJsonArray("items").get(1).getAsJsonObject.addProperty("part", "Unknown")
    assertEquals(SentContext.read(json).items.map(_.name), Vector("AGENTS.md"))
  }

  test("the view lists every part with its marks") {
    val context = SentContext(Vector(
      SentContext.Item(Part.Rules, "AGENTS.md", "abc", 100, 100),
      SentContext.Item(Part.File, "big.txt", "def", 300_000, 0, Fit.LeftOut, "no room"),
      SentContext.Item(Part.Dialog, "4 messages", "", 50, 50, removed = Vector("message 2: an access key, line 1"))
    ))
    val lines = ContextView.lines(context)
    assertEquals(lines.head, "What the AI saw · 2 parts sent · 1 left out · 1 secret removed")
    assert(lines.contains("Project rules:"), lines)
    assert(lines.contains("  AGENTS.md @abc · 100 characters"), lines)
    assert(lines.contains("  big.txt @def · 300K characters · LEFT OUT (no room)"), lines)
    assert(lines.exists(_.contains("REMOVED 1 secret: message 2: an access key, line 1")), lines)
  }

  test("a plan's facts are proved by their place in the project; assumptions and misplaced facts are apart") {
    val root = Files.createTempDirectory("aivrelon-marks").toRealPath()
    Files.createDirectories(root.resolve("src"))
    Files.writeString(root.resolve("src/App.scala"), "one\ntwo\nthree\n")
    val plan =
      """Plan:
        |- Fact: the count is kept in `src/App.scala:2`
        |- **Fact:** the window reads it (src/App.scala:99)
        |- Fact: it is fast
        |- Assumption: nobody else writes the file
        |1. Facts: the outside file is read (../etc/passwd:1)
        |A line that mentions a fact: not a mark
        |""".stripMargin
    val marks = PlanMarks.read(plan, Some(root))
    assertEquals(
      marks.map(_.kind),
      Vector.fill(3)(PlanMarks.Kind.Fact) ++
        Vector(PlanMarks.Kind.Assumption, PlanMarks.Kind.Fact)
    )
    assertEquals(marks.map(_.proved), Vector(true, false, false, false, false))
    assertEquals(marks.head.place, Some("src/App.scala" -> 2))
    assertEquals(
      PlanMarks.summary(marks),
      "1 facts with their place in the project, 3 unproved (src/App.scala:99, no place, ../etc/passwd:1), 1 assumptions"
    )
  }
