package forge

/** A part of aivrelon that a person takes or leaves: what it turns on in the window and the tools it needs. The editor
  * itself (files, highlighting, search) is the base and no pack. `oneOf` are tools of which one is enough.
  */
case class Pack(
  id: String,
  group: String,
  title: String,
  detail: String,
  languages: Set[Language] = Set.empty,
  panels: Set[String] = Set.empty,
  tabs: Set[String] = Set.empty,
  ai: Boolean = false,
  tools: Vector[Tool] = Vector.empty,
  oneOf: Vector[Tool] = Vector.empty
):
  /** Every tool of the pack is there, and one of `oneOf` when it names any. */
  def ready: Boolean = tools.forall(_.found) && (oneOf.isEmpty || oneOf.exists(_.found))

/** The four answers of the first start. */
enum PackChoice(val title: String, val detail: String):
  case EditorOnly extends PackChoice("Editor only", "Files, highlighting and search. The lightest aivrelon.")
  case Essentials
      extends PackChoice(
        "Editor, Git, terminal and AI",
        "The assistant, MCP and the issue-to-pull-request pipeline, with Git and a terminal."
      )
  case Full extends PackChoice("Full", "Everything: every language with its build, debugger and tests.")
  case Custom extends PackChoice("Custom", "Tick the packs you want.")

object Packs:
  import Language.*
  import Toolchain as T

  /** What the base always has: text, JSON and the languages of a page. */
  val base: Set[Language] = Set(Text, Json, Html, Css)
  private val programming = Set("Output", "Problems", "Services", "Tests", "Debug")

  val all: Vector[Pack] = Vector(
    Pack(
      "git",
      "Working",
      "Git",
      "Source control: changes, history, branches, conflicts and pull requests",
      panels = Set("vcs"),
      tabs = Set("Git", "Pull requests"),
      tools = Vector(T.git)
    ),
    Pack("terminal", "Working", "Terminal", "A shell in the folder of the project", tabs = Set("Terminal")),
    Pack(
      "ai",
      "Working",
      "AI",
      "The assistant, MCP and the issue-to-pull-request pipeline. Needs Claude Code or Codex",
      ai = true,
      oneOf = Vector(T.claude, T.codex)
    ),
    Pack(
      "python",
      "Languages",
      "Python",
      "The interpreter, a virtual environment, pip, the debugger, pytest and checks while you type",
      Set(Python),
      Set("build"),
      programming,
      tools = Vector(T.python)
    ),
    Pack(
      "java",
      "Languages",
      "Java",
      "JDK 25, Maven and Gradle, the debugger, tests and the Java language server",
      Set(Java),
      Set("build"),
      programming + "JVM",
      tools = Vector(T.java, T.maven, T.gradle, T.javaFormat)
    ),
    Pack(
      "kotlin",
      "Languages",
      "Kotlin",
      "The Kotlin compiler with JDK and Gradle, the debugger, tests and the Kotlin language server",
      Set(Kotlin, Java),
      Set("build"),
      programming + "JVM",
      tools = Vector(T.java, T.kotlin, T.gradle, T.kotlinCode)
    ),
    Pack(
      "scala",
      "Languages",
      "Scala",
      "Scala CLI with JDK: runs, tests, the worksheet and the debugger",
      Set(Scala, Java),
      Set("build"),
      programming + "JVM",
      tools = Vector(T.java, T.scala)
    ),
    Pack(
      "web",
      "Languages",
      "JavaScript and TypeScript",
      "Node.js with npm, TypeScript, the debugger and tests",
      Set(JavaScript, TypeScript),
      Set.empty,
      programming,
      tools = Vector(T.node)
    ),
    Pack(
      "dotnet",
      "Languages",
      "C# and .NET",
      "The .NET SDK, tests and the C# language server",
      Set(CSharp),
      Set("build"),
      programming,
      tools = Vector(T.dotnet)
    ),
    Pack(
      "go",
      "Languages",
      "Go",
      "The Go compiler, modules and tests",
      Set(Go),
      Set.empty,
      programming,
      tools = Vector(T.go)
    ),
    Pack(
      "rust",
      "Languages",
      "Rust",
      "rustup with the stable compiler and cargo",
      Set(Rust),
      Set("build"),
      programming,
      tools = Vector(T.rust)
    ),
    Pack(
      "cpp",
      "Languages",
      "C and C++",
      "A compiler and CMake",
      Set(Cpp),
      Set("build"),
      programming,
      tools = Vector(T.cpp, T.cmake)
    ),
    Pack(
      "swift",
      "Languages",
      "Swift",
      "The Swift compiler and packages; apps for iPhone and Mac with Xcode",
      Set(Swift),
      Set.empty,
      programming,
      tools = Vector(T.swift)
    ),
    Pack(
      "android",
      "Languages",
      "Android",
      "The Android SDK, with Kotlin and Java",
      Set(Kotlin, Java),
      Set("build"),
      programming,
      tools = Vector(T.java, T.android)
    ),
    Pack(
      "docker",
      "Services",
      "Docker",
      "Containers in the Docker panel",
      panels = Set("docker"),
      tools = Vector(T.docker)
    ),
    Pack(
      "database",
      "Services",
      "Database",
      "PostgreSQL, MySQL and SQLite in the Database panel",
      panels = Set("database")
    )
  )

  val groups: Vector[String] = all.map(_.group).distinct
  def find(id: String): Option[Pack] = all.find(_.id == id)

  /** The packs of a choice. Custom has none of its own: it keeps what is ticked. */
  def of(choice: PackChoice): Set[String] = choice match
    case PackChoice.EditorOnly => Set.empty
    case PackChoice.Essentials => Set("git", "terminal", "ai")
    case PackChoice.Full       => all.map(_.id).toSet
    case PackChoice.Custom     => Set.empty

  /** The choice these packs are, or Custom. */
  def choice(ids: Set[String]): PackChoice =
    Vector(
      PackChoice.EditorOnly,
      PackChoice.Essentials,
      PackChoice.Full
    ).find(of(_) == ids).getOrElse(PackChoice.Custom)

  /** The window these packs make. Without a pack it is the Notepad profile. Kits, starters and presets stay. */
  def setup(ids: Set[String], current: Setup): Setup =
    val chosen = all.filter(pack => ids(pack.id))
    val tabs = chosen.flatMap(_.tabs).toSet
    current.copy(
      languages = base ++ chosen.flatMap(_.languages),
      panels = chosen.flatMap(_.panels).toSet,
      tabs = if chosen.isEmpty then Set("Output") else tabs + "Output",
      console = chosen.exists(pack => pack.tabs.nonEmpty),
      mode = if chosen.isEmpty then PerformanceMode.Notepad else PerformanceMode.Balanced
    )

  /** Which packs the window has now, for a person who chose before packs existed. */
  def on(current: Setup, ai: Boolean): Set[String] =
    if current.mode == PerformanceMode.Notepad then Set.empty
    else
      all.filter(pack =>
        (pack.languages.isEmpty || pack.languages.subsetOf(current.languages)) &&
          pack.panels.subsetOf(current.panels) && (pack.tabs -- programming).subsetOf(current.tabs) &&
          (!pack.ai || ai) &&
          (pack.languages.nonEmpty || pack.panels.nonEmpty || pack.tabs.nonEmpty || pack.ai)
      ).map(_.id).toSet

  /** The tools of these packs, each once: those of `oneOf` only when none of them is there, and then the first. */
  def tools(ids: Set[String]): Vector[Tool] =
    all.filter(pack => ids(pack.id)).flatMap(pack =>
      pack.tools ++ Option.when(pack.oneOf.nonEmpty && !pack.oneOf.exists(_.found))(pack.oneOf.head)
    ).distinctBy(_.id)

  /** Every tool a pack may need, for the window: those of `oneOf` all. */
  def shown(ids: Set[String]): Vector[Tool] =
    all.filter(pack => ids(pack.id)).flatMap(pack => pack.tools ++ pack.oneOf).distinctBy(_.id)

  def ids(text: String): Set[String] = text.split(',').map(_.trim).filter(id => find(id).nonEmpty).toSet
  def text(ids: Set[String]): String = all.map(_.id).filter(ids).mkString(",")
