package forge

/** Getting the programs a kind of work needs. The person ticks them, reads the commands and watches them run in a
  * terminal. Everything comes from the package manager of the system, with its own checks of what it downloads.
  */
object Installer:
  import AiSetup.System

  private val brew = Map(
    "Python" -> "python@3.15",
    "Java" -> "--cask temurin",
    "Kotlin" -> "kotlin",
    "Scala CLI" -> "Virtuslab/scala-cli/scala-cli",
    "Gradle" -> "gradle",
    "Maven" -> "maven",
    "Android SDK" -> "--cask android-studio",
    "Node.js" -> "node",
    "The .NET SDK" -> "--cask dotnet-sdk",
    "Unity" -> "--cask unity-hub",
    "CMake" -> "cmake",
    "Arm compiler" -> "--cask gcc-arm-embedded",
    "Go" -> "go",
    "Rust" -> "rust",
    "Docker" -> "--cask docker-desktop"
  )

  /** Swift and the C++ compiler of Apple come with the command line tools of Xcode. */
  private val apple = Set("Swift", "A C++ compiler")
  private val winget = Map(
    "Python" -> "Python.Python.3.15",
    "Java" -> "EclipseAdoptium.Temurin.25.JDK",
    "Scala CLI" -> "VirtusLab.ScalaCLI",
    "Android SDK" -> "Google.AndroidStudio",
    "Node.js" -> "OpenJS.NodeJS.LTS",
    "The .NET SDK" -> "Microsoft.DotNet.SDK.10",
    "Unity" -> "Unity.UnityHub",
    "CMake" -> "Kitware.CMake",
    "Arm compiler" -> "Arm.GnuArmEmbeddedToolchain",
    "Go" -> "GoLang.Go",
    "Rust" -> "Rustlang.Rustup",
    "Docker" -> "Docker.DockerDesktop"
  )
  private val pacman = Map(
    "Python" -> "python",
    "Java" -> "jdk-openjdk",
    "Kotlin" -> "kotlin",
    "Gradle" -> "gradle",
    "Maven" -> "maven",
    "Node.js" -> "nodejs npm",
    "The .NET SDK" -> "dotnet-sdk",
    "A C++ compiler" -> "clang",
    "CMake" -> "cmake",
    "Arm compiler" -> "arm-none-eabi-gcc",
    "Go" -> "go",
    "Rust" -> "rust",
    "Docker" -> "docker"
  )

  /** Whether one button can bring this program here. Linux needs pacman, Windows needs winget. */
  def can(title: String, system: System, find: String => Option[String]): Boolean = system match
    case System.Mac     => brew.contains(title) || apple(title)
    case System.Windows => winget.contains(title) && find("winget").nonEmpty
    case System.Linux   => pacman.contains(title) && find("pacman").nonEmpty

  /** The lines that run in the terminal. */
  def commands(titles: Vector[String], system: System, find: String => Option[String]): Vector[String] =
    val wanted = titles.distinct.filter(can(_, system, find))
    system match
      case System.Mac =>
        val formulas = wanted.filter(brew.contains)
        val manager = find("brew")
        val first = Option.when(formulas.nonEmpty && manager.isEmpty)(Vector(
          "/bin/bash -c \"$(curl -fsSL https://raw.githubusercontent.com/Homebrew/install/HEAD/install.sh)\"",
          "eval \"$(/opt/homebrew/bin/brew shellenv 2>/dev/null || /usr/local/bin/brew shellenv)\""
        )).getOrElse(Vector.empty)
        val name = manager.fold("brew")(at => "'" + at + "'")
        Vector.from(Option.when(wanted.exists(apple))("xcode-select --install")) ++ first ++
          formulas.map(title => name + " install " + brew(title))
      // winget asks by itself before it takes the terms of a program.
      case System.Windows => wanted.map(title => "winget install -e --id " + winget(title))
      case System.Linux   =>
        Option.when(wanted.nonEmpty)("sudo pacman -S --needed " + wanted.map(pacman).mkString(" ")).toVector
