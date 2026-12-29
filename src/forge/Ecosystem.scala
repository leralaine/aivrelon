package forge

/** Everything that work in one language needs: parts of the window, ready pieces of code and programs on the computer.
  */
case class Ecosystem(
  language: Language,
  panels: Set[String],
  tabs: Set[String],
  tool: Option[BuildTool],
  needs: Vector[Need]
):
  def kits: Vector[String] = Preset.kits.collect { case (id, kit) if kit.language == language => id }.toVector.sorted

  /** Adds to what there is. Nothing the person has is put away. */
  def add(current: Setup): Setup = current.copy(
    languages = current.languages + language + Language.Text + Language.Json,
    panels = current.panels ++ panels,
    tabs = current.tabs ++ tabs,
    console = true,
    mode = if current.mode == PerformanceMode.Notepad then PerformanceMode.Balanced else current.mode,
    kits = (current.kits ++ kits).distinct,
    tool = current.tool.orElse(tool)
  )

object Ecosystem:
  import Language.*
  private def make(language: Language, panels: String, tabs: String, tool: Option[BuildTool] = None)(needs: Need*) =
    Ecosystem(
      language,
      panels.split(' ').filter(_.nonEmpty).toSet + "vcs",
      Set("Terminal", "Output", "Problems", "Services", "Git", "Pull requests") ++ tabs.split(' ').filter(_.nonEmpty),
      tool,
      needs.toVector
    )

  /** Plain text and JSON need nothing, so they have none. */
  lazy val all: Map[Language, Ecosystem] = Vector(
    make(Swift, "build", "Debug Logs", None)(Need.swift),
    make(Cpp, "build", "Debug Logs Metrics", Some(BuildTool.CMake))(Need.cpp, Need.cmake),
    make(
      Java,
      "build database docker",
      "Debug JVM Logs Metrics",
      Some(BuildTool.Maven)
    )(Need.java, Need.maven, Need.gradle, Need.docker),
    make(
      Kotlin,
      "build database docker",
      "Debug JVM Logs",
      Some(BuildTool.Gradle)
    )(Need.java, Need.kotlin, Need.gradle, Need.docker),
    make(Scala, "build database docker", "JVM Logs")(Need.java, Need.scala, Need.docker),
    make(Go, "database docker", "Debug Logs")(Need.go, Need.docker),
    make(Rust, "build database docker", "Debug Logs Metrics", Some(BuildTool.Cargo))(Need.rust, Need.docker),
    make(Python, "build database docker", "Debug Logs", Some(BuildTool.Python))(Need.python, Need.docker),
    make(CSharp, "database docker", "Debug Tests Logs", Some(BuildTool.DotNet))(Need.dotnet, Need.docker),
    make(JavaScript, "database docker", "Debug Tests Logs")(Need.node, Need.docker),
    make(TypeScript, "database docker", "Debug Tests Logs")(Need.node, Need.docker),
    make(Html, "", "Debug")(Need.node),
    make(Css, "", "")(Need.node)
  ).map(found => found.language -> found).toMap

/** Languages for one direction of work. A language may stand in several. */
case class Direction(title: String, hint: String, languages: Vector[Language])

object Direction:
  import Language.*
  val all: Vector[Direction] = Vector(
    Direction("Android", "Apps for phones with Android", Vector(Kotlin, Java, Cpp)),
    Direction("iOS and Mac", "Apps for iPhone, iPad and Mac", Vector(Swift, Cpp, TypeScript, JavaScript)),
    Direction(
      "Backend",
      "Servers and services",
      Vector(Java, Kotlin, Scala, Go, Python, CSharp, Rust, TypeScript, JavaScript)
    ),
    Direction("Frontend", "Pages and apps in a browser", Vector(TypeScript, JavaScript, Html, Css)),
    Direction("Desktop", "Programs with windows", Vector(Java, Kotlin, Scala, CSharp, Swift, Cpp, Rust, Python)),
    Direction("Data and AI", "Tables, analysis and models", Vector(Python, Scala, Java, Cpp)),
    Direction("Games", "Engines and game logic", Vector(Cpp, CSharp, Java, Rust)),
    Direction("Systems and devices", "Fast programs, boards and controllers", Vector(Cpp, Rust, Go)),
    Direction("Servers and scripts", "Automation and DevOps", Vector(Python, Go, JavaScript)),
    Direction("Texts and settings files", "Notes and configuration", Vector(Text, Json))
  )
