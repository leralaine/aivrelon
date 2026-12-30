package forge

import com.google.gson.{JsonArray, JsonObject, JsonParser}
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** What a preset may change. Accounts, AI and the look are not here: only the user decides about those. */
case class Setup(
  languages: Set[Language],
  panels: Set[String],
  tabs: Set[String],
  console: Boolean,
  mode: PerformanceMode,
  kits: Vector[String] = Vector.empty,
  tool: Option[BuildTool] = None,
  framework: Option[PythonFramework] = None,
  starter: Option[String] = None,
  presets: Vector[String] = Vector.empty
):
  def json: String =
    val out = JsonObject()
    def list(name: String, values: Iterable[String]): Unit =
      val array = JsonArray()
      values.foreach(array.add(_))
      out.add(name, array)
    list("languages", languages.map(_.title).toVector.sorted)
    list("panels", panels.toVector.sorted)
    list("tabs", tabs.toVector.sorted)
    out.addProperty("console", console)
    out.addProperty("mode", mode.title)
    list("kits", kits)
    tool.foreach(value => out.addProperty("tool", value.displayName))
    framework.foreach(value => out.addProperty("framework", value.title))
    starter.foreach(out.addProperty("starter", _))
    list("presets", presets)
    out.toString

  /** The differences in words, first what comes and then what goes. */
  def changes(next: Setup): Vector[SetupChange] =
    def sets(on: String => String, before: Set[String], after: Set[String], order: Vector[String]) =
      order.filter(name => after(name) && !before(name)).map(name => SetupChange(on(name), true)) ++
        order.filter(name => before(name) && !after(name)).map(name => SetupChange(on(name), false))
    val all =
      sets(identity, languages.map(_.title), next.languages.map(_.title), Language.values.toVector.map(_.title)) ++
        sets(name => Setup.panels.toMap.apply(name) + " panel", panels, next.panels, Setup.panels.map(_._1)) ++
        sets(_ + " tab", tabs, next.tabs, Setup.tabs) ++
        sets(
          name => Preset.kits.get(name).fold(name)(_.title + " code pieces"),
          kits.toSet,
          next.kits.toSet,
          Preset.kits.keys.toVector
        ) ++
        Option.when(console != next.console)(SetupChange("Console open at the start", next.console)) ++
        Option.when(mode != next.mode)(SetupChange(next.mode.title + " profile", true)) ++
        next.tool.filterNot(tool.contains).map(value => SetupChange(value.displayName + " in the Build panel", true)) ++
        next.framework.filterNot(framework.contains).map(value =>
          SetupChange(value.title + " as the web framework", true)
        ) ++
        next.starter.filterNot(starter.contains).map(value => SetupChange("New projects start with " + value, true))
    all.sortBy(!_.on)

case class SetupChange(text: String, on: Boolean)

object Setup:
  val panels: Vector[(String, String)] =
    Vector("vcs" -> "Source control", "database" -> "Database", "docker" -> "Docker", "build" -> "Build")
  val tabs: Vector[String] = Vector(
    "Terminal",
    "Output",
    "Debug",
    "Problems",
    "Logs",
    "Metrics",
    "JVM",
    "Services",
    "Tests",
    "Git",
    "Pull requests"
  )

  /** Files, the editor and nothing in the way. */
  val simple: Setup = Setup(
    Language.values.toSet,
    Set("vcs"),
    Set("Terminal", "Output", "Problems", "Services", "Git"),
    console = false,
    PerformanceMode.Balanced
  )

  def read(text: String): Option[Setup] = Try {
    val in = JsonParser.parseString(text).getAsJsonObject
    def list(name: String) = Option(in.getAsJsonArray(name)).toVector.flatMap(_.asScala.map(_.getAsString))
    def one(name: String) = Option(in.get(name)).map(_.getAsString)
    Setup(
      list("languages").flatMap(name => Language.values.find(_.title == name)).toSet,
      list("panels").toSet.intersect(panels.map(_._1).toSet),
      list("tabs").toSet.intersect(tabs.toSet),
      in.get("console").getAsBoolean,
      PerformanceMode.values.find(_.title == in.get("mode").getAsString).get,
      list("kits"),
      one("tool").flatMap(name => BuildTool.values.find(_.displayName == name)),
      one("framework").flatMap(name => PythonFramework.values.find(_.title == name)),
      one("starter"),
      list("presets")
    )
  }.toOption

/** A program that the work needs and aivrelon does not bring. */
case class Need(title: String, site: String, found: () => Boolean)
object Need:
  private def program(title: String, site: String, names: String*) =
    Need(title, site, () => names.exists(PlatformTools.program(_).nonEmpty))
  private def home = Path.of(sys.props("user.home"))
  private def folder(paths: Path*): Boolean = paths.exists(Files.isDirectory(_))
  val python = program("Python", "https://www.python.org/downloads/", "python3", "python")
  val java = program("Java", "https://adoptium.net", "javac")
  val kotlin = program("Kotlin", "https://kotlinlang.org/docs/command-line.html", "kotlinc")
  val scala = program("Scala CLI", "https://scala-cli.virtuslab.org/install", "scala-cli", "scala")
  val gradle = program("Gradle", "https://gradle.org/install/", "gradle")
  val maven = program("Maven", "https://maven.apache.org/install.html", "mvn")
  val android = Need(
    "Android SDK",
    "https://developer.android.com/studio",
    () =>
      sys.env.get("ANDROID_HOME").orElse(sys.env.get("ANDROID_SDK_ROOT")).exists(path =>
        Try(folder(Path.of(path))).getOrElse(false)
      ) ||
        folder(
          home.resolve("Library/Android/sdk"),
          home.resolve("AppData/Local/Android/Sdk"),
          home.resolve("Android/Sdk")
        )
  )
  val node = program("Node.js", NodeProject.site, "node")
  val dotnet = program("The .NET SDK", Dotnet.site, "dotnet")
  val unity = Need(
    "Unity",
    "https://unity.com/download",
    () =>
      folder(
        Path.of("/Applications/Unity"),
        Path.of("/Applications/Unity Hub.app"),
        Path.of("C:/Program Files/Unity"),
        Path.of("C:/Program Files/Unity Hub"),
        home.resolve("Unity")
      )
  )
  val swift = program("Swift", "https://www.swift.org/install/", "swift")
  val xcode = Need("Xcode", "https://developer.apple.com/xcode/", () => folder(Path.of("/Applications/Xcode.app")))
  val cpp = program("A C++ compiler", "https://en.cppreference.com/w/cpp/compiler_support", "clang++", "g++", "cl")
  val cmake = program("CMake", "https://cmake.org/download/", "cmake")
  val arm =
    program("Arm compiler", "https://developer.arm.com/downloads/-/arm-gnu-toolchain-downloads", "arm-none-eabi-g++")
  val go = program("Go", "https://go.dev/dl/", "go")
  val rust = program("Rust", "https://rustup.rs", "cargo")
  val docker = program("Docker", "https://www.docker.com/get-started/", "docker")

/** Ready pieces of code for one kind of work. */
case class Kit(title: String, language: Language, pieces: Vector[Completion])

case class Preset(
  id: String,
  group: String,
  title: String,
  detail: String,
  languages: Set[Language],
  panels: Set[String],
  tabs: Set[String],
  kit: Option[String] = None,
  tool: Option[BuildTool] = None,
  framework: Option[PythonFramework] = None,
  starter: Option[String] = None,
  needs: Vector[Need] = Vector.empty,
  mode: PerformanceMode = PerformanceMode.Balanced
)

object Preset:
  import Language.*
  // Every kind of programming keeps its tests and its debugger: a preset that promised tests put them away
  // (aivrelon-137).
  private val always = Set("Terminal", "Output", "Problems", "Services", "Git", "Pull requests", "Tests", "Debug")
  private val plain = Set[Language](Text, Json)
  private val pages = Set[Language](Html, Css, JavaScript)
  private def make(
    id: String,
    group: String,
    title: String,
    detail: String,
    languages: Set[Language],
    panels: String,
    tabs: String,
    starter: String = "",
    tool: Option[BuildTool] = None,
    framework: Option[PythonFramework] = None
  )(needs: Need*): Preset =
    Preset(
      id,
      group,
      title,
      detail,
      languages ++ plain,
      panels.split(' ').filter(_.nonEmpty).toSet + "vcs",
      always ++ tabs.split(' ').filter(_.nonEmpty),
      Option.when(kits.contains(id))(id),
      tool,
      framework,
      Option(starter).filter(_.nonEmpty),
      needs.toVector
    )

  lazy val kits: Map[String, Kit] = Kits.all

  lazy val all: Vector[Preset] =
    val py = Some(BuildTool.Python); val gradle = Some(BuildTool.Gradle); val maven = Some(BuildTool.Maven)
    val cmake = Some(BuildTool.CMake); val cargo = Some(BuildTool.Cargo); val net = Some(BuildTool.DotNet)
    Vector(
      make(
        "python",
        "Python",
        "Python developer",
        "Programs and libraries with tests",
        Set(Python),
        "build",
        "",
        "Python program",
        py
      )(Need.python),
      make(
        "python-web",
        "Python",
        "Backend",
        "Services for sites and apps: FastAPI, Django, Flask",
        Set[Language](Python) ++ pages,
        "build database docker",
        "Logs",
        "FastAPI service",
        py,
        Some(PythonFramework.FastAPI)
      )(Need.python, Need.docker),
      make(
        "python-data",
        "Python",
        "Data analytics",
        "Tables, charts and questions to a database",
        Set(Python),
        "database",
        "",
        "Data analysis"
      )(Need.python),
      make(
        "python-ml",
        "Python",
        "Machine learning",
        "Models: prepare data, teach, measure",
        Set(Python),
        "docker",
        "Metrics",
        "Machine learning"
      )(Need.python),
      make(
        "python-script",
        "Python",
        "Automation and scripts",
        "Small helpers for files, pages and other programs",
        Set(Python),
        "",
        "Logs",
        "Script"
      )(Need.python),

      make(
        "kotlin-web",
        "Kotlin",
        "Backend",
        "Services with Ktor or Spring",
        Set(Kotlin, Java),
        "build database docker",
        "JVM Logs",
        "Kotlin program",
        gradle
      )(Need.java, Need.gradle, Need.docker),
      make(
        "kotlin-android",
        "Kotlin",
        "Android",
        "Apps with Jetpack Compose",
        Set(Kotlin, Java),
        "build",
        "Logs",
        "",
        gradle
      )(Need.java, Need.android),
      make(
        "kotlin-multi",
        "Kotlin",
        "Shared code for several systems",
        "One library for Android, iPhone and the web",
        Set(Kotlin, Swift, JavaScript),
        "build",
        "",
        "",
        gradle
      )(Need.java, Need.gradle, Need.xcode),

      make(
        "scala",
        "Scala",
        "Scala developer",
        "Programs and libraries with tests",
        Set(Scala, Java),
        "build",
        "JVM",
        "Scala program"
      )(Need.java, Need.scala),
      make(
        "scala-web",
        "Scala",
        "Backend",
        "Services that answer with JSON",
        Set(Scala, Java),
        "build database docker",
        "JVM Logs",
        "Scala web service"
      )(Need.java, Need.scala, Need.docker),

      make(
        "java-web",
        "Java",
        "Backend",
        "Services with Spring",
        Set(Java, Html),
        "build database docker",
        "JVM Logs",
        "",
        maven
      )(Need.java, Need.maven, Need.docker),
      make(
        "java-desktop",
        "Java",
        "Desktop programs",
        "Windows with JavaFX",
        Set(Java, Css),
        "build",
        "JVM",
        "Java program",
        gradle
      )(Need.java, Need.gradle),
      make(
        "java-android",
        "Java",
        "Android",
        "Apps in Java, together with Kotlin",
        Set(Java, Kotlin),
        "build",
        "Logs",
        "",
        gradle
      )(Need.java, Need.android),

      make(
        "web-react",
        "JavaScript and TypeScript",
        "React",
        "Pages and apps in a browser",
        pages + TypeScript,
        "",
        "Tests Debug",
        "React"
      )(Need.node),
      make(
        "web-angular",
        "JavaScript and TypeScript",
        "Angular",
        "Large apps with TypeScript",
        pages + TypeScript,
        "",
        "Tests",
        "Angular"
      )(Need.node),
      make(
        "web-node",
        "JavaScript and TypeScript",
        "Node.js",
        "Servers and command-line programs",
        Set(JavaScript, TypeScript),
        "database docker",
        "Tests Debug Logs",
        "Node.js with Express"
      )(Need.node, Need.docker),
      make(
        "web-full",
        "JavaScript and TypeScript",
        "Full stack",
        "The page and its server together",
        pages + TypeScript,
        "database docker",
        "Tests Debug Logs",
        "Next.js"
      )(Need.node, Need.docker),

      make(
        "net-web",
        "C# and .NET",
        "Web services",
        "ASP.NET Core and Blazor",
        Set[Language](CSharp) ++ pages,
        "database docker",
        "Tests Logs",
        "Web service",
        net
      )(Need.dotnet, Need.docker),
      make(
        "net-desktop",
        "C# and .NET",
        "Programs",
        "Console and desktop programs, libraries",
        Set(CSharp),
        "",
        "Tests",
        "Library with tests",
        net
      )(Need.dotnet),
      make("net-unity", "C# and .NET", "Games with Unity", "Scripts for scenes and objects", Set(CSharp), "", "Logs")(
        Need.unity,
        Need.dotnet
      ),

      make("swift-app", "Swift", "iPhone and Mac apps", "Screens with SwiftUI", Set(Swift), "", "Logs")(Need.xcode),
      make(
        "swift-server",
        "Swift",
        "Server and tools",
        "Swift packages that run in a terminal",
        Set(Swift),
        "docker",
        "Logs",
        "Swift program"
      )(Need.swift, Need.docker),

      make(
        "cpp-system",
        "C++",
        "System programs",
        "Fast programs and libraries",
        Set(Cpp),
        "build",
        "Metrics",
        "C++ program",
        cmake
      )(Need.cpp, Need.cmake),
      make(
        "cpp-game",
        "C++",
        "Games",
        "The game loop, objects and resources",
        Set(Cpp),
        "build",
        "Logs",
        "Game loop",
        cmake
      )(Need.cpp, Need.cmake),
      make("cpp-board", "C++", "Devices", "Programs for boards and controllers", Set(Cpp), "build", "", "", cmake)(
        Need.arm,
        Need.cmake
      ),

      make(
        "go-web",
        "Go",
        "Backend",
        "Services that answer with JSON",
        Set(Go),
        "database docker",
        "Logs",
        "Go web service"
      )(Need.go, Need.docker),
      make(
        "go-devops",
        "Go",
        "Infrastructure and DevOps",
        "Checks, containers and helpers for servers",
        Set(Go, Python),
        "docker",
        "Logs Metrics"
      )(Need.go, Need.docker),
      make(
        "go-cli",
        "Go",
        "Command-line programs",
        "One file that runs everywhere",
        Set(Go),
        "",
        "",
        "Go program"
      )(Need.go),

      make(
        "rust-system",
        "Rust",
        "System programs",
        "Fast and careful with memory",
        Set(Rust, Cpp),
        "build",
        "Metrics",
        "",
        cargo
      )(Need.rust),
      make(
        "rust-web",
        "Rust",
        "Backend",
        "Services with Axum",
        Set(Rust),
        "build database docker",
        "Logs",
        "Rust web service",
        cargo
      )(Need.rust, Need.docker),
      make(
        "rust-cli",
        "Rust",
        "Command-line programs",
        "Tools for a terminal",
        Set(Rust),
        "build",
        "",
        "Rust program",
        cargo
      )(Need.rust),

      make(
        "learn",
        "Without a language",
        "Learning to program",
        "Every language, hints and the console. No databases, no servers",
        Language.values.toSet,
        "build",
        ""
      )(),
      Preset(
        "notes",
        "Without a language",
        "Only notes and texts",
        "A light editor without any tools",
        plain,
        Set.empty,
        Set("Terminal", "Output"),
        mode = PerformanceMode.Notepad
      )
    )

  val groups: Vector[String] = all.map(_.group).distinct
  def find(id: String): Option[Preset] = all.find(_.id == id)

  /** Several presets add up: what one of them needs is there. */
  def setup(chosen: Vector[Preset]): Setup =
    if chosen.isEmpty then Setup.simple
    else
      Setup(
        chosen.flatMap(_.languages).toSet,
        chosen.flatMap(_.panels).toSet,
        chosen.flatMap(_.tabs).toSet,
        console = chosen.exists(_.mode != PerformanceMode.Notepad),
        if chosen.forall(_.mode == PerformanceMode.Notepad) then PerformanceMode.Notepad else PerformanceMode.Balanced,
        chosen.flatMap(_.kit),
        chosen.flatMap(_.tool).headOption,
        chosen.flatMap(_.framework).headOption,
        chosen.flatMap(_.starter).headOption,
        chosen.map(_.id)
      )

  /** What the chosen presets disagree about, said so instead of taken silently from the first one ticked: the build
    * tool, the web framework, the start of new projects.
    */
  def disagreements(chosen: Vector[Preset]): Vector[String] =
    def one[A](what: String, of: Preset => Option[A], name: A => String): Option[String] =
      val named = chosen.flatMap(preset => of(preset).map(value => (value, preset.title)))
      Option.when(named.map(_._1).distinct.size > 1) {
        val each = named.distinctBy(_._1).map((value, title) => s"${name(value)} ($title)").mkString(", ")
        s"$what: $each. ${name(named.head._1)} is used, because it was ticked first."
      }
    Vector(
      one("Build tool", _.tool, (tool: BuildTool) => tool.displayName).map(_ + " An open project uses its own tool."),
      one("Web framework", _.framework, (framework: PythonFramework) => framework.title),
      one("New projects", _.starter, identity[String])
    ).flatten

  def needs(chosen: Vector[Preset]): Vector[Need] = chosen.flatMap(_.needs).distinctBy(_.title)

  /** Pieces of the chosen kits that begin with this word. */
  def pieces(chosen: Vector[String], language: Language, word: String): Vector[Completion] =
    chosen.flatMap(kits.get).filter(kit =>
      kit.language == language || kit.language == JavaScript && language == TypeScript
    ).flatMap(_.pieces).filter(piece =>
      piece.label.startsWith(word.toLowerCase) ||
        CompletionEngine.rank(piece.label, word).contains(CompletionEngine.guess)
    ).distinctBy(_.label)
