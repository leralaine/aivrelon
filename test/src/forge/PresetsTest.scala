package forge

import java.nio.file.{Files, Path}

import scala.util.Try

class PresetsTest extends munit.FunSuite:
  // Compilers and packages take their time, above all on Windows.
  override val munitTimeout = scala.concurrent.duration.Duration(15, "min")
  private def folder(): Path = Files.createTempDirectory("aivrelon-presets").toRealPath()

  test("every preset is whole and differs from its neighbours") {
    assertEquals(Preset.all.map(_.id).distinct.size, Preset.all.size)
    val titles = Starter.all.map(_.title)
    assertEquals(titles.distinct.size, titles.size)
    Preset.all.foreach { preset =>
      assert(preset.starter.forall(titles.contains), preset.id + " " + preset.starter)
      assert(preset.panels.subsetOf(Setup.panels.map(_._1).toSet) && preset.tabs.subsetOf(Setup.tabs.toSet), preset.id)
      assert(preset.languages(Language.Text), preset.id)
      assert(preset.detail.nonEmpty && Preset.setup(Vector(preset)).presets == Vector(preset.id))
    }
    assertEquals(Preset.kits.keySet -- Preset.all.flatMap(_.kit), Set.empty[String])
    // The names and the lists of code pieces do not count here: something in the window must be different.
    Preset.all.groupBy(_.group).foreach { (group, all) =>
      all.combinations(2).foreach { pair =>
        val Vector(a, b) =
          pair.map(preset => (preset.languages, preset.panels, preset.tabs, preset.starter, preset.mode)): @unchecked
        assertNotEquals(a, b, group + ": " + pair.map(_.title))
      }
    }
    // Every language of aivrelon that people write programs in has at least two kinds of work.
    val groups = Preset.all.groupBy(_.group).view.mapValues(_.size).toMap
    assert(
      Vector(
        "Python",
        "Kotlin",
        "Java",
        "JavaScript and TypeScript",
        "C# and .NET",
        "Swift",
        "C++",
        "Go",
        "Rust"
      ).forall(groups(_) >= 2),
      groups.toString
    )
  }
  test("pieces of code can be filled in") {
    Preset.kits.foreach { (id, kit) =>
      assertEquals(kit.pieces.map(_.label).distinct.size, kit.pieces.size, id)
      kit.pieces.foreach { piece =>
        val made = SnippetText(piece.insert, piece.fields)
        assert(piece.label.matches("[a-z]+"), id + " " + piece.label)
        assert(
          piece.fields.forall(field => SnippetField.valid(field.name) && made.places.exists(_.name == field.name)),
          id + " " + piece.label + " " + piece.fields
        )
        assert(
          piece.insert.split("\\$END\\$", -1).length == 2 && !made.text.contains("$END") &&
            !"\\$[A-Za-z_]+\\$".r.findFirstIn(made.text).isDefined,
          id + " " + piece.label + "\n" + made.text
        )
      }
    }
    assertEquals(Preset.pieces(Vector("python-data", "python"), Language.Python, "cs").map(_.label), Vector("csv"))
    assertEquals(Preset.pieces(Vector("python-data"), Language.Go, "cs"), Vector.empty)
    assertEquals(Preset.pieces(Vector("web-node"), Language.TypeScript, "ser").map(_.label), Vector("server"))
  }
  test("presets add up") {
    val both = Preset.setup(Vector("python-data", "kotlin-android").flatMap(Preset.find))
    assert(Set(Language.Python, Language.Kotlin, Language.Java).subsetOf(both.languages) &&
      !both.languages(Language.Rust))
    assertEquals(both.panels, Set("vcs", "database", "build"))
    assertEquals((both.tool, both.starter, both.console), (Some(BuildTool.Gradle), Some("Data analysis"), true))
    assertEquals(Preset.setup(Vector("notes", "go-cli").flatMap(Preset.find)).mode, PerformanceMode.Balanced)
    val notes = Preset.setup(Preset.find("notes").toVector)
    assertEquals((notes.mode, notes.console), (PerformanceMode.Notepad, false))
    assertEquals(Preset.setup(Vector.empty), Setup.simple)
  }
  test("every preset for code keeps Tests and Debug") {
    Preset.all.filter(_.mode != PerformanceMode.Notepad).foreach(preset =>
      assert(Set("Tests", "Debug").subsetOf(preset.tabs), preset.title + ": " + preset.tabs)
    )
  }
  test("presets that name different tools say which one is used") {
    val chosen = Vector("python", "java-web").flatMap(Preset.find)
    val said = Preset.disagreements(chosen)
    assertEquals(said.size, 1, said.toString)
    assert(said.head.startsWith("Build tool: Python (") && said.head.contains("Maven ("), said.head)
    assert(said.head.contains("An open project uses its own tool."))
    assertEquals(Preset.disagreements(Vector("java-web").flatMap(Preset.find)), Vector.empty)
  }
  test("a setup is written, read and compared") {
    val next = Preset.setup(Vector("python-web", "net-web").flatMap(Preset.find))
    assertEquals(Setup.read(next.json), Some(next))
    assertEquals(Setup.read(Setup.simple.json), Some(Setup.simple))
    assertEquals(Vector("", "{}", "[]", "nonsense").flatMap(Setup.read), Vector.empty)
    assertEquals(next.changes(next), Vector.empty)
    val changes = Setup.simple.changes(next)
    assert(
      changes.contains(SetupChange("Docker panel", true)) && changes.contains(SetupChange("Rust", false)) &&
        changes.contains(SetupChange("FastAPI as the web framework", true)),
      changes.toString
    )
    assert(changes.map(_.on) == changes.map(_.on).sortBy(!_))
  }
  test("the state takes a setup and gives it back") {
    val state = IdeState()
    assertEquals(state.setup.tabs, Setup.tabs.toSet)
    val ai = (state.aiEnabled.get(), state.aiCodeAccess.get(), state.theme.get())
    val next = Preset.setup(Preset.find("rust-web").toVector)
    state.setup = next
    assertEquals(state.setup, next)
    assertEquals((state.aiEnabled.get(), state.aiCodeAccess.get(), state.theme.get()), ai)
  }
  test("programs of a project run where they lie") {
    val root = folder()
    def file(name: String, language: Language, text: String) =
      val path = root.resolve(name)
      Files.createDirectories(path.getParent)
      Files.writeString(path, text)
      InPlace.of(SourceFile(name, language, text), path, root)
    val script = Path.of("tools").resolve("a.py").toString
    assertEquals(
      file("tools/a.py", Language.Python, "print(1)"),
      Some(root -> Vector(Vector(PythonHome.name, "-u", script)))
    )
    val python = PythonHome.inside(root)
    Files.createDirectories(python.getParent)
    Files.writeString(python, "")
    python.toFile.setExecutable(true)
    assertEquals(
      file("tools/a.py", Language.Python, "print(1)"),
      Some(root -> Vector(Vector(python.toString, "-u", script)))
    )
    assertEquals(file("cmd/tool/main.go", Language.Go, "package main"), None)
    Files.writeString(root.resolve("go.mod"), "module x")
    assertEquals(
      file("cmd/tool/main.go", Language.Go, "package main"),
      Some(root.resolve("cmd/tool") -> Vector(Vector("go", "run", ".")))
    )
    Files.writeString(root.resolve("Cargo.toml"), "")
    assertEquals(file("src/main.rs", Language.Rust, "fn main() {}"), Some(root -> Vector(Vector("cargo", "run"))))
    assertEquals(file("examples/a.rs", Language.Rust, "fn main() {}"), None)
    assertEquals(file("src/App.kt", Language.Kotlin, "fun main() {}"), None)
    Files.writeString(
      root.resolve("build.gradle.kts"),
      "plugins { application }\napplication { mainClass = \"AppKt\" }"
    )
    assertEquals(
      file("src/App.kt", Language.Kotlin, "fun main() {}"),
      Some(root -> Vector(Vector("gradle", "--console=plain", "run")))
    )
  }
  test("a program named inside a folder is found there") {
    val at = folder()
    val name = if PlatformTools.windows then "bin\\say.cmd" else "bin/say"
    Files.createDirectories(at.resolve("bin"))
    Files.writeString(at.resolve(name), if PlatformTools.windows then "@echo here" else "#!/bin/sh\necho here\n")
    at.resolve(name).toFile.setExecutable(true)
    assertEquals(ToolRun(Vector(name), at).result().output.trim, "here")
    assertEquals((PlatformTools.inside(at, "git"), PlatformTools.inside(at, at.toString)), ("git", at.toString))
  }
  test("a program gets one variable with the folders, however it was spelled") {
    val environment = java.util.HashMap[String, String](java.util.Map.of("Path", "old", "HOME", "h"))
    PlatformTools.putPath(environment, "new")
    assertEquals(
      environment,
      java.util.HashMap[String, String](java.util.Map.of("PATH", "new", "HOME", "h")): java.util.Map[String, String]
    )
  }
  test("a helper that keeps the output open is not waited for") {
    val at = folder()
    val name = if PlatformTools.windows then "leave.cmd" else "leave.sh"
    Files.writeString(
      at.resolve(name),
      if PlatformTools.windows then "@echo said\r\n@start /b ping -n 40 127.0.0.1\r\n"
      else "#!/bin/sh\necho said\nsleep 40 &\n"
    )
    at.resolve(name).toFile.setExecutable(true)
    val started = System.nanoTime()
    val result = ToolRun(Vector(at.resolve(name).toString), at).result()
    assert(result.output.contains("said"), result.all)
    assert(System.nanoTime() - started < 25_000_000_000L)
  }
  test("a Scala program is recognised and run") {
    val root = folder()
    Files.writeString(root.resolve("project.scala"), "//> using scala 3\n")
    val path = root.resolve("Main.scala")
    val text = "@main def run(): Unit = println(1)\n"
    Files.writeString(path, text)
    val file = SourceFile("Main.scala", Language.Scala, text)
    assert(EntryPoint.runnable(file) && !EntryPoint.runnable(SourceFile("A.scala", Language.Scala, "class A")))
    assertEquals(
      InPlace.of(file, path, root),
      Some(root -> Vector(Vector(ScalaHome.name, "run", ".", "--server=false", "--jvm", "system")))
    )
    Files.writeString(root.resolve("build.sbt"), "")
    assertEquals(InPlace.of(file, path, root).map(_._2), Some(Vector(Vector("sbt", "run"))))
    assertEquals((Language.of("sc"), Language.of("sbt")), (Some(Language.Scala), Some(Language.Scala)))
  }

  /** `here` needs nothing from the internet. The rest runs where downloads are allowed. */
  private def real(starter: Starter, runs: String, says: String, checks: Vector[String] = Vector.empty): Unit =
    val parent = folder()
    val made = Starter.prepare(starter, parent, starter.name).fold(reason => fail(reason), identity)
    def run(command: Vector[String], at: Path = made) =
      val program = PlatformTools.program(command.head).getOrElse(command.head)
      println("Runs: " + command.mkString(" "))
      val result = ToolRun(program +: command.tail, at, minutes = 6).result()
      // CMake says only that there is no compiler. Why, it writes into its own log.
      def why = Try(Files.readString(
        at.resolve("build/CMakeFiles/CMakeConfigureLog.yaml")
      ).linesIterator.filter(_.toLowerCase.contains("error")).take(30).mkString("\n")).getOrElse("")
      assertEquals(
        result.exit,
        0,
        starter.title + "\n" + command + "\n" + result.all.takeRight(4000) +
          (if result.exit == 0 then "" else "\n" + why)
      )
      result.all
    starter.commands(starter.name).foreach(run(_))
    if runs.nonEmpty then
      // The file of the project, not one of the same name among its packages.
      val path = Files.walk(made).filter(file =>
        !made.relativize(file).startsWith(".venv") && file.toString.replace('\\', '/').endsWith("/" + runs)
      ).findFirst().orElseThrow()
      val text = Files.readString(path)
      val language = Language.of(runs.split('.').last).get
      assert(EntryPoint.runnable(SourceFile(runs, language, text)), starter.title)
      val (at, commands) = InPlace.of(SourceFile(runs, language, text), path, made).getOrElse(fail(starter.title))
      if says.nonEmpty then assert(commands.map(run(_, at)).last.contains(says), starter.title)
    if checks.nonEmpty then run(checks)
    println("Made: " + starter.title)
  private def there(program: String) = PlatformTools.program(program).nonEmpty
  private def starter(title: String) = Starter.languages.find(_.title == title).get
  test("projects that need no internet are made and run") {
    if there(PythonHome.name) then real(starter("Script"), "script.py", "script.py")
    if there("go") then
      real(starter("Go program"), "main.go", "Hello, world", Vector("go", "test", "./..."))
      real(starter("Go web service"), "main.go", "", Vector("go", "vet", "./..."))
  }
  test("projects with packages are made and run") {
    assume(sys.env.contains("AIVRELON_REAL_LANGUAGES"), "starts real projects; set AIVRELON_REAL_LANGUAGES")
    def python(title: String, runs: String, says: String, checks: String*) =
      real(starter(title), runs, says, checks.toVector)
    python("Python program", "main.py", "Hello, world")
    python("Data analysis", "analysis.py", "chart.png")
    python("Machine learning", "train.py", "accuracy")
    python("FastAPI service", "main.py", "")
    if there(ScalaHome.name) then
      real(
        starter("Scala program"),
        "src/Main.scala",
        "Hello, world",
        Vector(ScalaHome.name, "test", ".", "--server=false")
      )
      real(starter("Scala web service"), "src/Main.scala", "", Vector(ScalaHome.name, "compile", ".", "--server=false"))
    if there("cargo") then
      real(starter("Rust program"), "src/main.rs", "Hello, world!")
      real(starter("Rust web service"), "src/main.rs", "", Vector("cargo", "check"))
    if there("gradle") then
      real(starter("Java program"), "App.java", "Hello")
      real(starter("Kotlin program"), "App.kt", "Hello")
    if there("cmake") then
      real(starter("C++ program"), "", "", Vector("cmake", "--build", "build"))
      real(starter("Game loop"), "", "", Vector("cmake", "--build", "build"))
  }
