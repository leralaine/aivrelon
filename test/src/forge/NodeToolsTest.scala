package forge

import munit.FunSuite
import java.nio.file.{Files, Path}

class NodeToolsTest extends FunSuite:
  override def munitTimeout =
    scala.concurrent.duration.Duration(if sys.env.contains("AIVRELON_REAL_PACKAGES") then 1200 else 170, "s")
  private def folder(files: (String, String)*): Path =
    val root = Files.createTempDirectory("aivrelon-node").toRealPath()
    files.foreach { (name, text) =>
      Files.createDirectories(root.resolve(name).getParent)
      Files.writeString(root.resolve(name), text)
    }
    root
  private val node = PlatformTools.program("node")

  test("problems of TypeScript, .NET and ESLint") {
    val root = Path.of("/work").toAbsolutePath
    val text =
      s"src/a.ts(3,5): error TS2322: Type 'x' is not (y).\n${root.resolve("b/C.cs")}(1,2,1,9): warning CS0168: Unused [${root.resolve("b/b.csproj")}]\n${root.resolve("b/C.cs")}(1,2,1,9): warning CS0168: Unused [${root.resolve("b/b.csproj")}]\nDone"
    assertEquals(
      Checks.compiler(root, root, text),
      Vector(
        Diagnostic(3, 5, "Type 'x' is not (y).", "", None, "TS 2322", false, Some("src/a.ts")),
        Diagnostic(1, 2, "Unused", "", None, "CS0168", true, Some("b/C.cs"))
      )
    )
    val lint = s"""noise [{"filePath":${CodeServer.json(
        root.resolve("a.js").toString
      )},"messages":[{"ruleId":"no-var","severity":1,"message":"No var","line":2,"column":3}]}]"""
    assertEquals(
      Checks.eslint(root, lint.drop(6)),
      Vector(Diagnostic(2, 3, "No var", "", None, "ESLint no-var", true, Some("a.js")))
    )
    assertEquals(Checks.eslint(root, "Oops"), Vector.empty)
  }
  test("the report of Vitest and Jest") {
    val file = Path.of("/w/a.test.ts").toAbsolutePath
    val text = s"""{"testResults":[{"name":${CodeServer.json(file.toString)},"status":"failed","assertionResults":[{"ancestorTitles":["sum"],"title":"adds","status":"passed","duration":1.5,"location":{"line":3,"column":1}},
      {"ancestorTitles":[],"title":"fails","status":"failed","failureMessages":["Error: no\\n    at a.test.ts:9:4"]},{"ancestorTitles":[],"title":"later","status":"pending"}]},{"name":"x","status":"failed","message":"cannot import","assertionResults":[]}]}"""
    val found = Tests.jest(text)
    assertEquals(
      found.map(item => (item.name, item.state, item.line)),
      Vector(
        ("sum > adds", TestState.Passed, Some(3)),
        ("fails", TestState.Failed, Some(9)),
        ("later", TestState.Skipped, None),
        ("The file does not start", TestState.Failed, None)
      )
    )
  }
  test("tests of Node.js run and tell the line that failed") {
    assume(node.nonEmpty, "Node is not installed")
    val root = folder(
      "package.json" -> """{"name":"a","type":"module"}""",
      "test/a.test.js" ->
        "import { test, describe, it } from \"node:test\";\nimport assert from \"node:assert/strict\";\ndescribe(\"sum\", () => {\n  it(\"adds\", () => assert.equal(1 + 1, 2));\n  it(\"fails\", () => {\n    assert.equal(1, 2);\n  });\n});\ntest(\"later\", { skip: true }, () => {});\n"
    )
    val project = NodeProject.open(root).get
    def run(test: Option[String]) =
      val plan = Tests.plan(project, None, test).fold(reason => fail(reason), identity)
      plan.read(ToolRun(plan.command, plan.folder).result())
    val found = run(None)
    assertEquals(
      found.map(item => (item.name, item.state, item.line)),
      Vector(
        ("sum > adds", TestState.Passed, Some(4)),
        ("sum > fails", TestState.Failed, Some(6)),
        ("later", TestState.Skipped, Some(9))
      )
    )
    assertEquals(found.head.file, Some(root.resolve("test/a.test.js")))
    assert(found(1).message.contains("1 !== 2"), found(1).message)
    assertEquals(run(Some("sum > adds")).filter(_.state != TestState.Skipped).map(_.name), Vector("sum > adds"))
  }
  test("ESLint and TypeScript of a real project") {
    assume(sys.env.contains("AIVRELON_WEB_PROJECT"), "needs a real project in AIVRELON_WEB_PROJECT")
    sys.env.get("AIVRELON_WEB_PROJECT").foreach { place =>
      val project = NodeProject.open(Path.of(place)).get
      val commands = Checks.commands(project)
      assertEquals(commands.map(_._1), Vector("TypeScript", "ESLint"))
      val lint = project.tool("eslint", "eslint").get.toString
      val found = Checks.eslint(
        project.folder,
        ToolRun(
          Vector(
            "node",
            lint,
            "--stdin",
            "--stdin-filename",
            project.folder.resolve("src/x.ts").toString,
            "--format",
            "json"
          ),
          project.folder,
          Some("export const a: any = 1;\n")
        ).result().output
      )
      assertEquals(found.map(_.source), Vector("ESLint @typescript-eslint/no-explicit-any"))
      val checked = ToolRun(commands.head._2, project.folder).result()
      assertEquals((checked.exit, Checks.compiler(project.folder, project.folder, checked.all)), (0, Vector.empty))
    }
  }
  test("new projects start with files that work") {
    val parent = folder()
    val express = Starter.web.find(_.title.contains("Express")).get
    val made = Starter.prepare(express, parent, "shop").fold(reason => fail(reason), identity)
    assertEquals(NodeProject.open(made).map(_.scripts.map(_._1)), Some(Vector("start", "dev", "test")))
    assert(Starter.prepare(express, parent, "shop").isLeft)
    Vector("", "Shop", "../x", "a b", "-a", "a;b").foreach(name => assert(!express.fits(name), name))
    assert(Starter.web.forall(starter => starter.fits(starter.name) && starter.commands("my-app").nonEmpty))
    val plain = Starter.prepare(Starter.web.last, parent, "plain").fold(reason => fail(reason), identity)
    if node.nonEmpty then
      assertEquals(ToolRun(Vector("node", "src/index.ts"), plain).result().output.trim, "Hello, world")
      val plan = Tests.plan(NodeProject.open(plain).get, None, None).toOption.get
      assertEquals(plan.read(ToolRun(plan.command, plan.folder).result()).map(_.state), Vector(TestState.Passed))
  }

  /** Asks npm for real packages, so it runs only on a computer made for that. */
  test("every library makes its project") {
    assume(sys.env.contains("AIVRELON_REAL_PACKAGES"), "asks npm for packages; set AIVRELON_REAL_PACKAGES")
    if sys.env.contains("AIVRELON_REAL_PACKAGES") then
      val parent = folder()
      val wanted = sys.env("AIVRELON_REAL_PACKAGES").split(";").toSet
      Starter.web.filter(starter => wanted("all") || wanted(starter.title)).foreach { starter =>
        val made =
          Starter.prepare(starter, parent, "app" + Starter.web.indexOf(starter)).fold(reason => fail(reason), identity)
        starter.commands(made.getFileName.toString).foreach { command =>
          val result = ToolRun(command, if starter.inside then made else parent).result()
          assertEquals(result.exit, 0, starter.title + "\n" + result.all.takeRight(3000))
        }
        val project = NodeProject.open(made).getOrElse(fail(starter.title + " made no package.json"))
        println(starter.title + ": " + project.libraries.map(_.title) + " " + project.tests + " TypeScript " +
          project.typescript.map(_._2))
        if !project.installed then assertEquals(ToolRun(project.manager.install, made).result().exit, 0)
        if project.typescript.nonEmpty then
          val code = "export const wrong: number = \"a\";\n"
          val file = made.toRealPath().resolve("src/wrong.ts")
          Files.createDirectories(file.getParent)
          val server = TypeScript.start(
            TypeScript.choose(NodeProject.open(made), None),
            made.toRealPath()
          ).fold(reason => fail(reason), identity)
          Files.writeString(file, code)
          server.show(file, code)
          assertEquals(server.problems(file).get.filter(_.serious).map(_.code), Vector("2322"), starter.title)
          server.close()
          Files.delete(file)
        Generators.of(project).foreach { (_, kinds) =>
          val result = ToolRun(Generators.command(project, "service", "users/list").get, made).result()
          assertEquals(result.exit, 0, result.all)
          assert(Files.isDirectory(made.resolve(if project.has(WebLibrary.Angular) then "src/app/users"
          else "src/users")))
        }
        val plan = Tests.plan(project, None, None).toOption.get
        if Set("Node.js with Express", "TypeScript", "NestJS", "Angular")(starter.title) then
          val result = ToolRun(plan.command, plan.folder, environment = plan.environment).result()
          val found = plan.read(result)
          println(found)
          assert(
            found.nonEmpty && found.forall(_.state == TestState.Passed) && found.exists(_.file.nonEmpty),
            starter.title + "\n" + found + result.all.takeRight(3000)
          )
      }
  }
  test("addresses of a running server are found in its words") {
    assertEquals(
      RunPanel.local("  \u001b[32m➜\u001b[39m  Local:   \u001b[36mhttp://localhost:\u001b[1m5173\u001b[22m/\u001b[39m"),
      Some("http://localhost:5173/")
    )
    assertEquals(RunPanel.local("on http://0.0.0.0:3000."), Some("http://localhost:3000"))
    assertEquals(RunPanel.local("see https://vite.dev/config"), None)
  }
  test("files that belong together and the class of a tag") {
    val all = Vector(
      "src/app/app.ts",
      "src/app/app.html",
      "src/app/app.css",
      "src/app/app.spec.ts",
      "src/app/app.config.ts",
      "src/app/menu.component.ts",
      "src/app/menu.component.html",
      "src/Card.tsx",
      "src/Card.module.css",
      "Card.tsx"
    )
    assertEquals(
      RelatedFiles.of("src/app/app.ts", all),
      Vector("src/app/app.css", "src/app/app.html", "src/app/app.spec.ts")
    )
    assertEquals(RelatedFiles.of("src/app/menu.component.html", all), Vector("src/app/menu.component.ts"))
    assertEquals(RelatedFiles.of("src/Card.tsx", all), Vector("src/Card.module.css"))
    assert(RelatedFiles.selector("app-menu", "@Component({ selector: 'app-menu', x })") &&
      !RelatedFiles.selector("app-menu", "selector: 'app-menu-item'"))
  }
