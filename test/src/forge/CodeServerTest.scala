package forge

import munit.FunSuite
import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit

class CodeServerTest extends FunSuite:
  override def munitTimeout = scala.concurrent.duration.Duration(120, "s")
  private def folder(files: (String, String)*): Path =
    val root = Files.createTempDirectory("aivrelon-code").toRealPath()
    files.foreach { (name, text) =>
      Files.createDirectories(root.resolve(name).getParent)
      Files.writeString(root.resolve(name), text)
    }
    root

  test("edits speak of the text before them") {
    val text = "ab\ncd\n"
    assertEquals(
      TextEdit(
        text,
        Vector(
          TextEdit(Spot(0, 0), Spot(0, 1), "X"),
          TextEdit(Spot(1, 1), Spot(1, 2), "YY"),
          TextEdit(Spot(0, 0), Spot(0, 0), "+")
        )
      ),
      "+Xb\ncYY\n"
    )
    assertEquals(TextEdit.spot(text, 4), Spot(1, 1))
    assertEquals(TextEdit.offset(text, Spot(9, 9)), text.length)
  }
  test("messages are read by their length in bytes") {
    val in = java.io.ByteArrayInputStream(
      "Content-Length: 4\r\nX: y\r\n\r\nпоContent-Length: 2\r\n\r\n{}Content-Length: 9\r\n\r\n{".getBytes("UTF-8")
    )
    assertEquals(Vector.fill(3)(ServerProcess.read(in)), Vector(Some("по"), Some("{}"), None))
  }
  test("package.json tells the libraries, the commands and the package manager") {
    val root = folder(
      "package.json" ->
        """{"name":"shop","scripts":{"dev":"vite","x":1},"dependencies":{"react":"^19"},"devDependencies":{"vitest":"1","typescript":"~5.9"}}""",
      "pnpm-lock.yaml" -> "",
      "apps/api/package.json" -> """{"dependencies":{"@nestjs/core":"11"},"packageManager":"yarn@4.1.0"}""",
      "broken/package.json" -> "{"
    )
    val found = NodeProject.find(root)
    assertEquals(
      found.map(item => (item.name, item.manager, item.libraries, item.tests)),
      Vector(
        ("shop", PackageManager.Pnpm, Vector(WebLibrary.React, WebLibrary.TypeScript), TestRunner.Vitest),
        ("api", PackageManager.Yarn, Vector(WebLibrary.Nest), TestRunner.Node)
      )
    )
    assertEquals(found.head.scripts, Vector("dev" -> "vite", "x" -> "1"))
    assert(!found.head.installed)
    assertEquals(NodeProject.of(found, root.resolve("apps/api/src/a.ts")).map(_.name), Some("api"))
  }
  test("only names of packages reach the command line") {
    Vector("react", "@types/node", "vite@7.1.0", "lodash.get", "a@^1.2").foreach(name =>
      assert(NodeProject.packageName(name), name)
    )
    Vector("", "-g", "a b", "a&b", "../x", "https://x.y/z", "a@$(b)", "@a", "A;b").foreach(name =>
      assert(!NodeProject.packageName(name), name)
    )
    assertEquals(PackageManager.Npm.add(Vector("a"), true), Vector("npm", "install", "--save-dev", "a"))
    assertEquals(
      NodeProject.outdated(
        """{"a":{"current":"1","latest":"2"},"b":{"latest":"3"},"c":{"current":"1","latest":"1"}}"""
      ),
      Vector(("a", "1", "2"), ("b", "—", "3"))
    )
  }

  private def check(start: Path => Option[Either[String, CodeServer]]): Unit =
    val app = "import { useState } from \"react\";\n\nexport const n: number = greet(\"x\");\nconst s = new Sho\n"
    val root = folder(
      "package.json" -> """{"name":"a","type":"module"}""",
      "tsconfig.json" ->
        """{"compilerOptions":{"strict":true,"module":"esnext","moduleResolution":"bundler","jsx":"react-jsx","noEmit":true},"include":["src"]}""",
      "src/lib.ts" ->
        "export function greet(name: string): string {\n  return \"Hi \" + name;\n}\nexport class Shop { total = 1 }\n",
      "src/app.ts" -> app
    )
    start(root).foreach { made =>
      val server = made.fold(reason => fail(reason), identity)
      def get[T](answer: java.util.concurrent.CompletableFuture[T]): T = answer.get(40, TimeUnit.SECONDS)
      try
        val (file, lib) = (root.resolve("src/app.ts"), root.resolve("src/lib.ts"))
        server.show(file, app)
        val problems = get(server.problems(file)).filter(_.serious)
        assert(
          problems.exists(item => item.code == "2304" && item.message.contains("greet") && item.from == Spot(2, 25)),
          problems.toString
        )
        val fixes = get(server.fixes(file, problems.find(_.message.contains("greet")).get))
        val add = fixes.find(_.title.toLowerCase.contains("import")).getOrElse(fail(fixes.toString))
        val fixed = TextEdit(app, add.edits(file))
        assert(fixed.contains("import { greet } from \"./lib"), fixed)
        val list = get(server.complete(file, Spot(3, 17)))
        val shop = list.find(_.label == "Shop").getOrElse(fail(list.take(5).toString))
        assert(TextEdit(app, get(server.extra(file, Spot(3, 17), shop))).contains("import { Shop } from"))
        server.show(file, fixed)
        val at = TextEdit.spot(fixed, fixed.indexOf("greet(") + 1)
        assertEquals(
          get(server.problems(file)).filter(_.serious).map(_.code).filterNot(Set("2304", "2307", "2552")),
          Vector("2322")
        )
        assertEquals(get(server.definition(file, at)).map(_.file), Vector(lib))
        assert(get(server.describe(file, at)).contains("name: string"))
        assertEquals(get(server.references(file, at)).map(_.file).toSet, Set(file, lib))
        val renamed = get(server.rename(file, at, "hello")).fold(reason => fail(reason), identity)
        assertEquals(renamed.keySet, Set(file, lib))
        assert(TextEdit(fixed, renamed(file)).contains("= hello(\"x\")"))
        assert(get(server.rename(file, TextEdit.spot(fixed, fixed.indexOf("\n\n") + 1), "x")).isLeft)
        val tidy = TextEdit(fixed, get(server.organize(file, removeOnly = true)))
        assert(!tidy.contains("useState") && tidy.contains("greet"), tidy)
      finally server.close()
      Thread.sleep(300)
      assert(!server.alive)
    }
  test("TypeScript of the computer answers") {
    check(root => TypeScript.shared().map(program => TypeScript.start(TypeScript.Choice.Shared(program), root)))
  }
  test("TypeScript of a project answers") {
    assume(sys.env.contains("AIVRELON_WEB_PROJECT"), "needs a real project in AIVRELON_WEB_PROJECT")
    check(root =>
      sys.env.get("AIVRELON_WEB_PROJECT").map { place =>
        val choice = TypeScript.choose(NodeProject.open(Path.of(place)), None)
        assert(choice.isInstanceOf[TypeScript.Choice.Own], choice.toString)
        TypeScript.start(choice, root)
      }
    )
  }

  test("edits a program asks for are made only for the waiting command and its one file") {
    val (file, other) = (Path.of("/p/A.java"), Path.of("/p/B.java"))
    val edit = Vector(TextEdit(Spot(0, 0), Spot(0, 0), "x"))
    assert(CodeServer.applied(Some(file), Map(file -> edit)))
    // The editor drops edits of another file or of several, so the program must not be told they were made.
    assert(!CodeServer.applied(Some(file), Map(other -> edit)))
    assert(!CodeServer.applied(Some(file), Map(file -> edit, other -> edit)))
    assert(!CodeServer.applied(Some(file), Map.empty))
    // No command waits: nobody makes them.
    assert(!CodeServer.applied(None, Map(file -> edit)))
  }
