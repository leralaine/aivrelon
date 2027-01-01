package forge

/** The package manager of a system. */
enum Manager(val title: String, val program: String):
  case Homebrew extends Manager("Homebrew", "brew")
  case Winget extends Manager("winget", "winget")
  case Apt extends Manager("apt", "apt-get")
  case Dnf extends Manager("dnf", "dnf")
  case Pacman extends Manager("pacman", "pacman")

object Manager:
  /** The manager of this system that is there. A Mac always has one: Homebrew is installed first when it is missing. */
  def of(system: AiSetup.System, find: String => Option[String]): Option[Manager] = system match
    case AiSetup.System.Mac     => Some(Homebrew)
    case AiSetup.System.Windows => Option.when(find("winget").nonEmpty)(Winget)
    case AiSetup.System.Linux   => Vector(Apt, Dnf, Pacman).find(manager => find(manager.program).nonEmpty)

/** What sets a tool up once it is there. `ready` says whether it is done already; `commands` are the programs that run,
  * by their names: they are looked for when the step runs, so a tool installed just before is found.
  */
case class SetupStep(
  title: String,
  ready: () => Boolean,
  commands: () => Vector[Vector[String]] = () => Vector.empty,
  /** Work of aivrelon itself, for example a language server with its digest written in aivrelon; it says what it does.
    */
  work: Option[(String, (String => Unit) => Unit)] = None
):
  def words: Vector[String] =
    work.map(_._1).toVector ++ commands().map(command => "Run: " + PluginScript.shown(command))

/** A program a pack needs: how it is found, how it comes into aivrelon's folder, which package of each manager it is,
  * and what sets it up afterwards.
  */
case class Tool(
  id: String,
  need: Need,
  own: Option[OwnRecipe] = None,
  packages: Map[Manager, String] = Map.empty,
  /** Comes with the command line tools of Xcode on a Mac. */
  apple: Boolean = false,
  /** The maker's own installer, one line for a terminal. */
  installer: Option[AiSetup.System => String] = None,
  setup: Vector[SetupStep] = Vector.empty,
  /** What the pack gets from it, in a few words. */
  gives: String = "",
  /** For a pack of aivrelon's own code: the one version that fits. Such a tool always comes into aivrelon's folder. */
  version: Option[String] = None
):
  def title: String = need.title

  /** Found on the computer, or whole in aivrelon's folder (a download whose set-up failed, as rustup-init, is offered
    * again) and, for a pack of aivrelon's code, in the version that fits.
    */
  def found: Boolean = need.found() ||
    ToolFolder.find(id).exists(tool => ToolFolder.whole(tool) && version.forall(_ == tool.version))
  def mine: Option[OwnTool] = ToolFolder.find(id)

  /** Whether the system can bring it: a package of its manager, Xcode's tools or the maker's installer. */
  def bySystem(system: AiSetup.System, find: String => Option[String]): Boolean =
    installer.nonEmpty || (system == AiSetup.System.Mac && apple) ||
      Manager.of(system, find).exists(packages.contains)

object Toolchain:
  import Manager.*
  private def everywhere(name: String): Map[Manager, String] =
    Map(Homebrew -> name, Apt -> name, Dnf -> name, Pacman -> name)

  val git: Tool = Tool(
    "git",
    Need("Git", "https://git-scm.com/downloads", () => PlatformTools.program("git").nonEmpty),
    packages = everywhere("git") + (Winget -> "Git.Git"),
    apple = true,
    gives = "versions, branches and pull requests"
  )

  /** aivrelon's environment: the checks while typing (Ruff, basedpyright) and pytest for projects without their own
    * environment. The debugger of aivrelon needs only Python itself.
    */
  val pythonEnvironment: SetupStep = SetupStep(
    "aivrelon's Python environment with pip, Ruff, basedpyright and pytest (" + PythonHelp.home + ")",
    () => PythonHelp.installed && PythonHelp.tool("pytest").nonEmpty,
    () =>
      PythonHelp.install.map(command =>
        if command.contains("install") then command :+ "pytest" else command
      )
  )
  val python: Tool = Tool(
    "python",
    Need.python,
    Some(ToolRecipes.pythonRecipe),
    Map(
      Homebrew -> "python@3.15",
      Winget -> "Python.Python.3.15",
      Apt -> "python3 python3-venv python3-pip",
      Dnf -> "python3 python3-pip",
      Pacman -> "python"
    ),
    setup = Vector(pythonEnvironment),
    gives = "the interpreter, a virtual environment, pip, the debugger, tests and checks"
  )

  private def server(language: Language, wanted: => JvmHelp.Package): SetupStep =
    SetupStep(
      wanted.title,
      () => if language == Language.Java then JvmHelp.javaInstalled() else JvmHelp.kotlinInstalled(),
      work = Some(
        s"Download ${wanted.url}\n  SHA-256 ${wanted.sha256} (written in aivrelon), ${wanted.megabytes} MB, into ${JvmHelp.home.resolve(wanted.folder)}" ->
          (say => JvmHelp.install(wanted, say))
      )
    )
  val java: Tool = Tool(
    "java",
    Need.java,
    Some(ToolRecipes.jdkRecipe),
    Map(
      Homebrew -> "--cask temurin",
      Winget -> "EclipseAdoptium.Temurin.25.JDK",
      Apt -> "openjdk-25-jdk",
      Dnf -> "java-25-openjdk-devel",
      Pacman -> "jdk-openjdk"
    ),
    setup = Vector(server(Language.Java, JvmHelp.javaServer)),
    gives = "JDK 25 and the Java language server"
  )
  val maven: Tool = Tool(
    "maven",
    Need.maven,
    Some(ToolRecipes.mavenRecipe),
    Map(Homebrew -> "maven", Apt -> "maven", Dnf -> "maven", Pacman -> "maven"),
    gives = "builds and tests of Maven projects"
  )
  val gradle: Tool = Tool(
    "gradle",
    Need.gradle,
    Some(ToolRecipes.gradleRecipe),
    Map(Homebrew -> "gradle", Pacman -> "gradle"),
    gives = "builds and tests of Gradle projects"
  )
  val kotlin: Tool = Tool(
    "kotlin",
    Need.kotlin,
    Some(ToolRecipes.kotlinRecipe),
    Map(Homebrew -> "kotlin", Pacman -> "kotlin"),
    setup = Vector(server(Language.Kotlin, JvmHelp.kotlin())),
    gives = "the Kotlin compiler and the Kotlin language server"
  )
  val scala: Tool = Tool(
    "scala-cli",
    Need.scala,
    Some(ToolRecipes.scalaRecipe),
    Map(Homebrew -> "Virtuslab/scala-cli/scala-cli", Winget -> "VirtusLab.ScalaCLI"),
    gives = "Scala CLI: runs, tests, the worksheet and the checks of the compiler"
  )
  val typescript: SetupStep = SetupStep(
    "TypeScript for the code help of JavaScript and TypeScript",
    () => TypeScript.shared().nonEmpty,
    () => Vector(Vector("npm", "install", "--global", "typescript"))
  )
  val node: Tool = Tool(
    "node",
    Need.node,
    Some(ToolRecipes.nodeRecipe),
    Map(
      Homebrew -> "node",
      Winget -> "OpenJS.NodeJS.LTS",
      Apt -> "nodejs npm",
      Dnf -> "nodejs npm",
      Pacman -> "nodejs npm"
    ),
    setup = Vector(typescript),
    gives = "Node.js with npm, and TypeScript"
  )
  val dotnet: Tool = Tool(
    "dotnet",
    Need.dotnet,
    Some(ToolRecipes.dotnetRecipe),
    Map(
      Homebrew -> "--cask dotnet-sdk",
      Winget -> "Microsoft.DotNet.SDK.10",
      Apt -> "dotnet-sdk-10.0",
      Dnf -> "dotnet-sdk-10.0",
      Pacman -> "dotnet-sdk"
    ),
    setup = Vector(SetupStep(
      "The C# language server of Microsoft (" + Dotnet.serverPackage + ")",
      () => Dotnet.server.nonEmpty,
      () => Vector(Dotnet.installServer)
    )),
    gives = "the .NET SDK and the C# language server"
  )
  val go: Tool = Tool(
    "go",
    Need.go,
    Some(ToolRecipes.goRecipe),
    Map(Homebrew -> "go", Winget -> "GoLang.Go", Apt -> "golang-go", Dnf -> "golang", Pacman -> "go"),
    gives = "the Go compiler, its tests and modules"
  )
  val rust: Tool = Tool(
    "rust",
    Need.rust,
    Some(ToolRecipes.rustRecipe),
    Map(Homebrew -> "rust", Winget -> "Rustlang.Rustup", Apt -> "rustc cargo", Dnf -> "rust cargo", Pacman -> "rust"),
    gives = "rustup, the stable compiler and cargo"
  )
  val cpp: Tool = Tool(
    "cpp",
    Need.cpp,
    packages = Map(Apt -> "g++", Dnf -> "gcc-c++", Pacman -> "clang"),
    apple = true,
    gives = "a C and C++ compiler"
  )
  val cmake: Tool = Tool(
    "cmake",
    Need.cmake,
    Some(ToolRecipes.cmakeRecipe),
    everywhere("cmake") + (Winget -> "Kitware.CMake"),
    gives = "CMake builds"
  )
  val swift: Tool = Tool("swift", Need.swift, apple = true, gives = "the Swift compiler and packages")
  val xcode: Tool = Tool("xcode", Need.xcode, gives = "apps for iPhone and Mac")
  val android: Tool = Tool(
    "android",
    Need.android,
    packages = Map(Homebrew -> "--cask android-studio", Winget -> "Google.AndroidStudio"),
    gives = "the Android SDK"
  )
  val docker: Tool = Tool(
    "docker",
    Need.docker,
    packages = Map(
      Homebrew -> "--cask docker-desktop",
      Winget -> "Docker.DockerDesktop",
      Apt -> "docker.io",
      Dnf -> "moby-engine",
      Pacman -> "docker"
    ),
    gives = "containers in the Docker panel"
  )
  val arm: Tool = Tool(
    "arm",
    Need.arm,
    packages = Map(
      Homebrew -> "--cask gcc-arm-embedded",
      Winget -> "Arm.GnuArmEmbeddedToolchain",
      Apt -> "gcc-arm-none-eabi",
      Pacman -> "arm-none-eabi-gcc"
    )
  )
  val unity: Tool =
    Tool("unity", Need.unity, packages = Map(Homebrew -> "--cask unity-hub", Winget -> "Unity.UnityHub"))
  private def ai(kind: CliKind, title: String, site: String): Tool = Tool(
    kind.executableName,
    Need(title, site, () => PlatformTools.program(kind.executableName).nonEmpty),
    installer = Some(system => AiSetup.install(kind, system)),
    gives = "the assistant, MCP and the issue-to-PR pipeline"
  )
  val claude: Tool = ai(CliKind.Claude, "Claude Code", "https://claude.com/claude-code")
  val codex: Tool = ai(CliKind.ChatGPT, "Codex", "https://developers.openai.com/codex/cli")

  /** A pack of aivrelon's own code ([[ContentPacks]]): from aivrelon's catalog, never from a system manager. */
  def content(pack: ContentPack): Tool = Tool(
    pack.tool,
    Need(pack.title, "https://github.com/leralaine/aivrelon/releases/tag/plugins", () => PackLoader.carries(pack)),
    Some(ToolRecipes.contentRecipe(pack)),
    gives = pack.description,
    version = Some(pack.version)
  )
  val kotlinCode: Tool = content(ContentPacks.kotlin)
  val javaFormat: Tool = content(ContentPacks.javaFormat)

  val all: Vector[Tool] = Vector(
    git,
    python,
    java,
    maven,
    gradle,
    kotlin,
    scala,
    node,
    dotnet,
    go,
    rust,
    cpp,
    cmake,
    swift,
    xcode,
    android,
    docker,
    arm,
    unity,
    claude,
    codex,
    kotlinCode,
    javaFormat
  )
  def byTitle(title: String): Option[Tool] = all.find(_.title == title)
