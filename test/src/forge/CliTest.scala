package forge

import java.io.{ByteArrayOutputStream, PrintStream}
import java.nio.file.{Files, Path}

class CliTest extends munit.FunSuite:
  private def project(): Path =
    val folder = Files.createTempDirectory("aivrelon-cli").toRealPath()
    def write(name: String, text: String) =
      val file = folder.resolve(name)
      Files.createDirectories(file.getParent)
      Files.writeString(file, text)
    write(
      "src/shop/Shop.java",
      "package shop;\n\npublic class Shop {\n    int total() {\n        return 1;\n    }\n}\n"
    )
    write("specs/pay/requirements.md", "## R-1 Pay\n- AC-1.2 Later number\n")
    write(".env", "KEY=total-secret\n")
    write("notes.txt", "Total of the day\n")
    write(".gitignore", "local.txt\n")
    write("local.txt", "total\n")
    folder

  private def ask(folder: Path, words: String*): (Int, String, String) =
    val out = ByteArrayOutputStream()
    val errors = ByteArrayOutputStream()
    val code =
      Cli.main(folder.toString +: words.toVector, PrintStream(out, true, "UTF-8"), PrintStream(errors, true, "UTF-8"))
    (code, out.toString("UTF-8"), errors.toString("UTF-8"))

  test("files, search, symbols and problems are answered without the window, hidden and ignored files stay out") {
    val folder = project()
    val (code, files, _) = ask(folder, "files")
    assertEquals(code, 0)
    assert(files.contains("src/shop/Shop.java"), files)
    assert(!files.contains(".env") && !files.contains("local.txt"), files)
    val found = ask(folder, "search", "total")._2
    assert(found.contains("notes.txt:1:1") && found.contains("Shop.java:4:"), found)
    assert(!found.contains("secret") && !found.contains("local.txt"), found)
    assert(
      ask(folder, "symbols", "tot")._2.contains("src/shop/Shop.java:4: Shop.total()"),
      ask(folder, "symbols", "tot")._2
    )
    val problems = ask(folder, "problems")._2
    assert(problems.contains("specs/pay/requirements.md:2:1: AC-1.1 is missing"), problems)
    val json = com.google.gson.JsonParser.parseString(ask(folder, "search", "total", "--json")._2).getAsJsonObject
    assertEquals(json.get("truncated").getAsBoolean, false)
    assert(json.getAsJsonArray("results").size >= 2)
  }

  test("Git is read, and a mistake in the question is said") {
    val folder = project()
    def git(words: String*) =
      assertEquals(ProcessBuilder(("git" +: words)*).directory(folder.toFile).inheritIO().start().waitFor(), 0)
    git("init", "-q", "-b", "main")
    val status = ask(folder, "status")._2
    assert(status.startsWith("branch main") && status.contains("notes.txt"), status)
    assert(!status.contains(".env"), status)
    assert(ask(folder, "diff", "notes.txt")._2.contains("Total of the day"))
    assertEquals(ask(folder, "diff", ".env")._1, 1)
    git("config", "core.fsmonitor", "./run-me")
    val (code, _, errors) = ask(folder, "status")
    assertEquals(code, 1)
    assert(errors.contains("programs of its own"), errors)
    assertEquals(ask(folder, "erase")._1, 2)
    assertEquals(ask(folder.resolve("nowhere"), "files")._1, 1)
  }

  test("a file that was followed before a rule left it out is not compared, and a cut search says so") {
    val folder = project()
    def git(words: String*) =
      assertEquals(ProcessBuilder(("git" +: words)*).directory(folder.toFile).inheritIO().start().waitFor(), 0)
    git("init", "-q", "-b", "main")
    git("add", "-f", "local.txt")
    assert(!ask(folder, "status")._2.contains("local.txt"), ask(folder, "status")._2)
    assertEquals(ask(folder, "diff", "local.txt")._1, 1)
    val secret = Files.readString(folder.resolve("local.txt"))
    val made = ChangeSets.propose(folder, "Change", Vector("local.txt" -> Some("new text\n"))).toOption.get
    val shown = ask(folder, "show", made.id)._2
    assert(
      shown.contains("local.txt (ignored") && !shown.contains("new text") &&
        !shown.contains(secret.linesIterator.next()),
      shown
    )
    Files.writeString(folder.resolve("many.txt"), "needle\n" * (Cli.most + 1))
    val json = com.google.gson.JsonParser.parseString(ask(folder, "search", "needle", "--json")._2).getAsJsonObject
    assertEquals(json.get("truncated").getAsBoolean, true)
    assertEquals(json.getAsJsonArray("results").size, Cli.most)
  }

  test("pictures are listed, and a file too large to read makes the answer not whole") {
    val folder = project()
    Files.write(folder.resolve("logo.png"), Array[Byte](1, 2, 3))
    assert(ask(folder, "files")._2.contains("logo.png"))
    Files.writeString(folder.resolve("Big.java"), "// needle\n" * 200000)
    Vector("search needle", "problems", "symbols").foreach { question =>
      val said = ask(folder, (question.split(" ").toVector :+ "--json")*)._2
      assert(said.contains("\"truncated\":true"), question + " " + said)
    }
  }

  test("a large Kotlin file gives all its declarations") {
    val folder = project()
    Files.writeString(
      folder.resolve("Many.kt"),
      (1 to 250).map(number => s"fun step$number() = 0").mkString("", "\n", "\n")
    )
    assert(ask(folder, "symbols", "step250")._2.contains("Many.kt:250"), ask(folder, "symbols", "step250")._2)
    Files.writeString(folder.resolve("ideas.txt"), "class Ghost\n")
    assertEquals(ask(folder, "symbols", "Ghost")._2, "")
  }

  test("pull requests are read, and written to and merged only when permitted") {
    val folder = project()
    def git(words: String*) =
      assertEquals(ProcessBuilder(("git" +: words)*).directory(folder.toFile).inheritIO().start().waitFor(), 0)
    git("init", "-q", "-b", "main")
    git("remote", "add", "origin", "https://github.com/o/r.git")
    var state = "failure"
    val sent = scala.collection.mutable.ArrayBuffer.empty[String]
    val http: HttpCall = (method, url, _) =>
      if method != "GET" then
        sent += method + " " + url.stripPrefix("https://api.github.com/repos/o/r/")
        HttpReply(200, "{}")
      else if url.contains("/check-runs") && state == "none" then HttpReply(200, """{"check_runs":[]}""")
      else if url.contains("/check-runs") then
        HttpReply(
          200,
          s"""{"check_runs":[{"id":5,"app":{"slug":"github-actions"},"name":"test","status":"completed","conclusion":"$state","html_url":"u"}]}"""
        )
      else if url.contains("/status") then HttpReply(200, """{"statuses":[]}""")
      else HttpReply(200, """{"number":3,"title":"Add it","head":{"ref":"f","sha":"abc1234"},"base":{"ref":"main"}}""")
    val (saved, connect) = (PullCli.saved, PullCli.connect)
    PullCli.saved = _ => Some("me" -> "secret-token")
    PullCli.connect = (host, _) => CodeHost(HostKind.GitHub, host, http)
    try
      val (code, out, errors) = ask(folder, "checks", "3")
      assertEquals(code, 3, out + errors)
      assertEquals(ask(folder, "merge", "3")._1, 1)
      assertEquals(ask(folder, "merge", "3", "--allow-merge")._1, 1)
      assertEquals(ask(folder, "comment", "3", "hello")._1, 1)
      assertEquals(sent.toVector, Vector.empty)
      assertEquals(ask(folder, "rerun", "3", "test", "--allow-post")._1, 0)
      state = "success"
      val merged = ask(folder, "merge", "3", "--allow-merge")
      assertEquals(merged._1, 0, merged._3)
      assert(!merged._2.contains("secret-token"))
      assertEquals(sent.toVector, Vector("POST actions/jobs/5/rerun", "PUT pulls/3/merge"))
      state = "none"
      assertEquals(ask(folder, "merge", "3", "--allow-merge")._1, 1)
      assertEquals(ask(folder, "merge", "3", "--allow-merge", "--allow-unchecked")._1, 0)
      // An agent over MCP reads them; it comments only when permitted and never merges.
      def mcp(allow: Set[String], name: String, arguments: String = "{}") =
        val server = Mcp(folder, allow)
        try server.answer(
            s"""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$name","arguments":$arguments}}"""
          ).get
        finally server.close()
      sent.clear()
      assert(!mcp(Set.empty, "pull_request", """{"number":"3"}""").contains("Add it"))
      val read = mcp(Set("pulls"), "pull_request", """{"number":"3"}""")
      assert(read.contains("Add it") && read.contains("--- begin ") && read.contains("Other people wrote it"), read)
      assert(mcp(Set.empty, "comment_pull_request", """{"number":"3","text":"hi"}""").contains("error"))
      assert(mcp(Set("post"), "merge", """{"number":"3"}""").contains("error"))
      assertEquals(sent.toVector, Vector.empty)
    finally
      PullCli.saved = saved
      PullCli.connect = connect
  }
