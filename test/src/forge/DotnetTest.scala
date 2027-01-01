package forge

import munit.FunSuite
import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit

class DotnetTest extends FunSuite:
  private val real = sys.env.contains("AIVRELON_REAL_DOTNET")
  override def munitTimeout = scala.concurrent.duration.Duration(if real then 1200 else 60, "s")
  private def folder(files: (String, String)*): Path =
    val root = Files.createTempDirectory("aivrelon-dotnet").toRealPath()
    files.foreach { (name, text) =>
      Files.createDirectories(root.resolve(name).getParent)
      Files.writeString(root.resolve(name), text)
    }
    root
  private def masked(code: String) = CSharp.mask(code).replaceAll(" +", " ").trim

  test("strings and comments of C#") {
    assertEquals(masked("""var a = "x{"; // {"""), "var a = ;")
    assertEquals(masked("""var a = @"c:\"; b();"""), "var a = ; b();")
    assertEquals(masked("var a = @\"one \"\"two\"\" {\"; b();"), "var a = ; b();")
    assertEquals(masked("""var a = $"x {Name(")")} {{no}} {b:0.0}"; c();"""), "var a = Name( ) b:0.0 ; c();")
    assertEquals(masked("var a = \"\"\"\n { \" {\n \"\"\"; b();"), "var a = \n \n ; b();")
    assertEquals(masked("var a = $$\"\"\"{\"x\": {{Value}}}\"\"\"; b();"), "var a = Value ; b();")
    assertEquals(masked("char a = '\"'; char b = '\\''; c(\"\");"), "char a = ; char b = ; c( );")
    Vector("\"", "$\"{", "@\"", "$\"{a", "\"\"\"", "'", "/*", "$@\"{\"", "$", "@", "$\"\\").foreach(text =>
      assertEquals(CSharp.mask(text).length, text.length)
    )
    val line = "public int Go(string @class) => $\"{Name}\".Length + 1_000; // end"
    val styles = CSharp.styles(line)
    assertEquals(
      (
        styles(0),
        styles(11),
        styles(line.indexOf("Name")),
        styles(line.indexOf("{")),
        styles(line.indexOf("class")),
        styles.last
      ),
      ("keyword", "call", "type-name", "string", null, "comment")
    )
  }
  test("usings are found, sorted and added") {
    val code =
      "#nullable enable\nusing Xunit;\nusing System.Text;\nusing static System.Math;\nusing Json = System.Text.Json;\nusing System;\n\nnamespace A;\n\nclass B\n{\n    void C()\n    {\n        using var file = Open();\n        using (var x = Open()) { }\n    }\n}\n"
    val block = Imports.block(Language.CSharp, code)
    assertEquals(block, Some(ImportBlock(1, 5, 5)))
    assertEquals(
      Imports.organize(Language.CSharp, code).linesIterator.slice(1, 6).toVector,
      Vector(
        "using System;",
        "using System.Text;",
        "using Xunit;",
        "using static System.Math;",
        "using Json = System.Text.Json;"
      )
    )
    val more =
      Imports.put(
        Language.CSharp,
        "using System;\nusing Xunit;\n\nclass A { }\n",
        "System.Text.StringBuilder",
        StarLimits()
      )
    assertEquals(more, "using System;\nusing System.Text;\nusing Xunit;\n\nclass A { }\n")
    assertEquals(Imports.put(Language.CSharp, more, "System.Text.Encoding", StarLimits()), more)
    assertEquals(
      Imports.put(Language.CSharp, "namespace A;\n\nclass B { }\n", "System.Text.StringBuilder", StarLimits()),
      "using System.Text;\n\nnamespace A;\n\nclass B { }\n"
    )
  }
  test("missing usings: usual ones are known, names of the file are not types") {
    val project = CSharpNames.scan(
      "namespace Shop.Models\n{\n    public record Order(int Id)\n    {\n        class Inner { }\n    }\n    enum Kind { A }\n}\n"
    )
    assertEquals(project.classes, Set("Shop.Models.Order", "Shop.Models.Kind"))
    val index = ClassIndex.standard(Language.CSharp) ++ project ++
      ClassIndex.Found(Set.empty, CSharpNames.everywhere(Vector("<ImplicitUsings>enable</ImplicitUsings>")))
    def missing(code: String, index: ClassIndex = index) =
      Imports.missing(Language.CSharp, code, index).map(item => item.name -> item.choices)
    val code =
      "namespace Shop.Web;\n\n[JsonSerializable(typeof(Order))]\npublic class Page<T>\n{\n    public string Regex { get; set; } = \"\";\n    public void Process() { }\n    List<Order> all = new();\n    StringBuilder text = new StringBuilder();\n    void Go(CancellationToken token) => Console.WriteLine(JsonSerializer.Serialize(all));\n}\n"
    assertEquals(
      missing(code).toMap,
      Map(
        "JsonSerializable" -> Vector("System.Text.Json.Serialization.JsonSerializable"),
        "Order" -> Vector("Shop.Models.Order"),
        "StringBuilder" -> Vector("System.Text.StringBuilder"),
        "JsonSerializer" -> Vector("System.Text.Json.JsonSerializer")
      )
    )
    assertEquals(
      missing("using System.Text;\nnamespace Shop.Models.Web;\nclass A { Order a; StringBuilder b; }"),
      Vector.empty
    )
    // An old project writes every using itself.
    val old = ClassIndex.standard(Language.CSharp) ++
      ClassIndex.Found(Set.empty, CSharpNames.everywhere(Vector("<Project/>")))
    assertEquals(missing("class A { List<int> b = null; }", old).map(_._1), Vector("List"))
  }
  test("projects are read without starting anything") {
    val root = folder(
      "Shop.slnx" -> "<Solution/>",
      "Directory.Build.props" ->
        "<Project><PropertyGroup><TargetFramework>net10.0</TargetFramework></PropertyGroup></Project>",
      "Directory.Packages.props" ->
        "<Project><ItemGroup><PackageVersion Include=\"Dapper\" Version=\"2.1.0\"/></ItemGroup></Project>",
      "src/Shop/Shop.csproj" ->
        "\ufeff<Project Sdk=\"Microsoft.NET.Sdk.Web\">\r\n<ItemGroup><PackageReference Include=\"Dapper\"/><ProjectReference Include=\"..\\Core\\Core.csproj\"/></ItemGroup></Project>",
      "src/Shop/bin/Old.csproj" -> "<Project/>",
      "src/Shop/obj/x.cs" -> "",
      "src/Shop/Program.cs" -> "\ufeffvar a = 1;\r\n",
      "src/Core/Core.csproj" ->
        "<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><TargetFrameworks>net8.0;net10.0</TargetFrameworks></PropertyGroup></Project>",
      "tools/bin/run.py" -> "",
      "test/Tests/Tests.csproj" ->
        "<Project Sdk=\"Microsoft.NET.Sdk\"><ItemGroup><PackageReference Include=\"Microsoft.NET.Test.Sdk\"><Version>17.0.0</Version></PackageReference></ItemGroup></Project>",
      "bad/bad.csproj" -> "<!DOCTYPE a [<!ENTITY x SYSTEM \"file:///etc/hosts\">]><Project>&x;</Project>"
    )
    val found = Dotnet.find(root).get
    assertEquals(found.projects.map(_.name), Vector("Core", "Shop", "Tests"))
    assertEquals(found.solution, Some(root.resolve("Shop.slnx")))
    val shop = found.projects(1)
    assertEquals(
      (shop.runs, shop.web, shop.frameworks, shop.packages, shop.references),
      (
        true,
        true,
        Vector("net10.0"),
        Vector(DotnetProject.Package("Dapper", "2.1.0")),
        Vector(root.resolve("src/Core/Core.csproj"))
      )
    )
    assertEquals(
      (found.projects(0).runs, found.projects(0).frameworks, found.projects(2).tests),
      (false, Vector("net8.0", "net10.0"), true)
    )
    assertEquals(found.of(root.resolve("src/Shop/Pages/A.cs")).map(_.name), Some("Shop"))
    val project = Project.scan(root)
    assert(
      !project.files.exists(file => file.name.contains("/obj/") || file.name.contains("Shop/bin")),
      project.files.map(_.name).toString
    )
    assert(project.files.exists(_.name == "tools/bin/run.py"))
    // The hidden mark at the start of a file is kept, but nobody sees it.
    val program = project.files.find(_.name.endsWith("Program.cs")).get
    project.load(program)
    assertEquals((program.code, project.dirty(program)), ("var a = 1;\n", false))
    program.code = "var a = 2;\n"
    project.save(program)
    assertEquals(Files.readString(root.resolve("src/Shop/Program.cs")), "\ufeffvar a = 2;\r\n")
  }
  test("what can run, packages, problems and reports") {
    def runs(code: String) = EntryPoint.runnable(SourceFile("Program.cs", Language.CSharp, code))
    assert(runs("using System;\n\n// hi\nConsole.WriteLine(1);\nclass A { }") &&
      runs("class A { static async Task<int> Main(string[] args) { } }") &&
      !runs("using System;\nnamespace A;\npublic class B { }") && !runs(""))
    assert(Vector("Dapper", "Dapper@2.1.0", "Microsoft.Data.Sqlite").forall(Dotnet.packageName) &&
      !Vector("", "a b", "--source", "a;b", "a@").exists(Dotnet.packageName))
    val root = Path.of("/w").toAbsolutePath
    assertEquals(
      Dotnet.problems(
        root,
        s"${root.resolve("a.csproj")} : error NU1101: Unable to find package x. [${root.resolve("a.csproj")}]\n${root.resolve("P.cs")}(2,3): error CS0103: No name [${root.resolve("a.csproj")}]\n    0 Error(s)"
      ).map(item => (item.file, item.line, item.source)),
      Vector((Some("P.cs"), 2, "CS0103"), (Some("a.csproj"), 1, "NU1101"))
    )
    assertEquals(
      Dotnet.outdated(
        """{"projects":[{"frameworks":[{"topLevelPackages":[{"id":"A","resolvedVersion":"1.0","latestVersion":"2.0"},{"id":"B","resolvedVersion":"1.0","latestVersion":"Not found at the sources"}]}]}]}"""
      ),
      Vector(("A", "1.0", "2.0"))
    )
    val code = folder("CartTests.cs" -> "class CartTests { }")
    val file = code.resolve("CartTests.cs")
    val report = code.resolve("a.trx")
    Files.writeString(
      report,
      s"""<?xml version="1.0"?><TestRun xmlns="http://microsoft.com/schemas/VisualStudio/TeamTest/2010"><Results>
      <UnitTestResult testId="1" testName="Shop.CartTests.Adds(a: 1)" duration="00:00:01.0050000" outcome="Passed"/>
      <UnitTestResult testId="2" testName="Shop.CartTests.Fails" duration="00:00:00.0010000" outcome="Failed"><Output><ErrorInfo><Message>Expected 1</Message><StackTrace>   at Shop.CartTests.Fails() in $file:line 7</StackTrace></ErrorInfo></Output></UnitTestResult>
      <UnitTestResult testId="2" testName="Shop.CartTests.Later" outcome="NotExecuted"/></Results>
      <TestDefinitions><UnitTest id="1"><TestMethod className="Shop.CartTests" name="Adds"/></UnitTest><UnitTest id="2"><TestMethod className="Shop.CartTests" name="Fails"/></UnitTest></TestDefinitions></TestRun>"""
    )
    val results = Dotnet.results(DotnetProject.read(report).get, name => Option.when(name == "CartTests")(file))
    assertEquals(
      results.map(item => (item.name, item.state, item.millis, item.line)),
      Vector(
        ("Adds(a: 1)", TestState.Passed, 1005L, None),
        ("Fails", TestState.Failed, 1L, Some(7)),
        ("Later", TestState.Skipped, 0L, None)
      )
    )
    assert(results.forall(_.file.contains(file)) && Tests.file("test/Shop.Tests/Cart.cs") &&
      Tests.file("CartTests.cs") && !Tests.file("src/Latest.cs"))
  }

  /** Needs the .NET SDK and the internet. */
  test("real projects are made, built, tested and understood") {
    assume(real, "needs .NET; set AIVRELON_REAL_DOTNET")
    if real then
      val parent = folder()
      Dotnet.starters.foreach { starter =>
        val made = Starter.prepare(starter, parent, starter.name).fold(reason => fail(reason), identity)
        starter.commands(starter.name).foreach { command =>
          val result = ToolRun(command, parent, environment = Dotnet.environment).result()
          assertEquals(result.exit, 0, starter.title + "\n" + result.all.takeRight(3000))
        }
        val found = Dotnet.find(made).getOrElse(fail(starter.title))
        println(starter.title + ": " + found.solution.map(_.getFileName) + " " +
          found.projects.map(item => (item.name, item.runs, item.tests, item.frameworks, item.kinds)))
        val build =
          ToolRun(Vector("dotnet", "build", found.whole.get.toString), made, environment = Dotnet.environment).result()
        assertEquals(
          (build.exit, Dotnet.problems(made, build.all).filterNot(_.warning)),
          (0, Vector.empty),
          build.all.takeRight(3000)
        )
        assertEquals(found.projects.exists(_.runs), starter.title != "Library with tests")
      }
      val console = parent.resolve("MyApp")
      val program = console.resolve("Program.cs").toRealPath()
      assert(EntryPoint.runnable(SourceFile(
        "Program.cs",
        Language.CSharp,
        Files.readString(program).stripPrefix("\ufeff")
      )))
      assertEquals(
        ToolRun(
          Vector("dotnet", "run", "--project", console.resolve("MyApp.csproj").toString),
          console,
          environment = Dotnet.environment
        ).result().output.trim,
        "Hello, World!"
      )
      // Tests: one that passes and one that fails, with its line.
      val library = parent.resolve("MyLibrary").toRealPath()
      val checks = library.resolve("test/MyLibrary.Tests/SumTests.cs")
      Files.writeString(
        checks,
        "namespace MyLibrary.Tests;\n\npublic class SumTests\n{\n    [Fact]\n    public void Adds() => Assert.Equal(2, 1 + 1);\n\n    [Fact]\n    public void Fails()\n    {\n        Assert.Equal(3, 1 + 1);\n    }\n}\n"
      )
      val all = Dotnet.find(library).get
      def tested(file: Option[Path]) =
        val plan = Dotnet.tests(all, all.whole.get, file, None).fold(reason => fail(reason), identity)
        val result = ToolRun(plan.command, plan.folder, environment = plan.environment).result()
        val found = plan.read(result)
        assert(found.nonEmpty, result.all.takeRight(3000))
        found
      assertEquals(
        tested(Some(checks)).map(item => (item.name, item.state, item.line, item.file)),
        Vector(("Adds", TestState.Passed, None, Some(checks)), ("Fails", TestState.Failed, Some(11), Some(checks)))
      )
      assertEquals(tested(None).size, 3)
      // A package comes and goes, an error is found.
      val app = Dotnet.find(console).get
      val added = ToolRun(
        Dotnet.add(app.projects.head, "Newtonsoft.Json@13.0.1"),
        console,
        environment = Dotnet.environment
      ).result()
      assertEquals(added.exit, 0, added.all)
      assertEquals(
        Dotnet.find(console).get.projects.head.packages,
        Vector(DotnetProject.Package("Newtonsoft.Json", "13.0.1"))
      )
      val old = ToolRun(
        Vector("dotnet", "list", app.projects.head.file.toString, "package", "--outdated", "--format", "json"),
        console,
        environment = Dotnet.environment
      ).result()
      assertEquals(Dotnet.outdated(old.output).map(_._1), Vector("Newtonsoft.Json"), old.all)
      val code =
        "namespace MyApp;\n\npublic class Person\n{\n    public string Name { get; set; } = \"\";\n    public string All() => new StringBuilder(Name).ToString();\n}\n"
      val person = console.toRealPath().resolve("Person.cs")
      Files.writeString(person, code)
      val broken = ToolRun(
        Vector("dotnet", "build", app.projects.head.file.toString),
        console.toRealPath(),
        environment = Dotnet.environment
      ).result()
      assertEquals(
        Dotnet.problems(console.toRealPath(), broken.all).filterNot(_.warning).map(item =>
          (item.file, item.line, item.source)
        ),
        Vector((Some("Person.cs"), 6, "CS0246")),
        broken.all
      )
      Dotnet.server match
        case None                   => println("No C# language server here")
        case Some((title, command)) =>
          val loaded = java.util.concurrent.CountDownLatch(1)
          val server = Dotnet.startServer(
            console.toRealPath(),
            command
          ).fold(reason => fail(reason), identity).asInstanceOf[LanguageServer]
          val before = server.notified
          server.notified = (method, data) => {
            if method == "workspace/projectInitializationComplete" then loaded.countDown(); before(method, data)
          }
          server.show(person, code)
          assert(loaded.await(120, TimeUnit.SECONDS), "The projects did not load")
          val problems = Iterator.continually {
            val found = server.problems(person).get(60, TimeUnit.SECONDS).filter(_.serious);
            if found.isEmpty then Thread.sleep(1000); found
          }.take(30).find(_.nonEmpty).getOrElse(Vector.empty)
          println(title + ": " + problems)
          assertEquals(problems.map(_.code), Vector("CS0246"))
          val fixes = server.fixes(person, problems.head).get(60, TimeUnit.SECONDS)
          println(fixes.map(_.title))
          val using = fixes.find(_.title.startsWith("using System.Text")).getOrElse(fail(fixes.map(_.title).toString))
          assertEquals(TextEdit.apply(code, using.edits(person)).linesIterator.next(), "using System.Text;")
          assertEquals(server.definition(person, Spot(5, 47)).get(60, TimeUnit.SECONDS).map(_.at.line), Vector(4))
          assertEquals(
            server.rename(person, Spot(5, 47), "FullName").get(60, TimeUnit.SECONDS).toOption.get(person).size,
            2
          )
          val typing = code.replace("new StringBuilder(Name).ToString()", "Name.")
          server.show(person, typing)
          val list =
            server.complete(person, TextEdit.spot(typing, typing.indexOf("Name.;") + 5)).get(60, TimeUnit.SECONDS)
          assert(list.exists(_.label == "Length"), list.take(20).toString)
          server.close()
  }
