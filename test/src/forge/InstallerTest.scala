package forge

class InstallerTest extends munit.FunSuite:
  import AiSetup.System
  private val all: String => Option[String] = name => Some("/bin/" + name)
  private val none: String => Option[String] = _ => None
  private def only(program: String): String => Option[String] =
    name => Option.when(name == program)("/usr/bin/" + name)
  test("each system installs the ticked programs with its own package manager") {
    assertEquals(
      Installer.commands(Vector("Go", "Java", "Swift"), System.Mac, all),
      Vector("xcode-select --install", "'/bin/brew' install go", "'/bin/brew' install --cask temurin")
    )
    assertEquals(
      Installer.commands(Vector("Go", "Maven"), System.Windows, all),
      Vector("winget install -e --id GoLang.Go")
    )
    assertEquals(
      Installer.commands(Vector("Node.js", "Go", "Scala CLI"), System.Linux, only("pacman")),
      Vector("sudo pacman -S --needed nodejs npm go")
    )
  }
  test("Linux takes apt, then dnf, then pacman: the first that is there") {
    assertEquals(
      Installer.commands(Vector("Python", "Git"), System.Linux, all),
      Vector("sudo apt-get update", "sudo apt-get install python3 python3-venv python3-pip git")
    )
    assertEquals(
      Installer.commands(Vector("Java", "The .NET SDK"), System.Linux, only("dnf")),
      Vector("sudo dnf install java-25-openjdk-devel dotnet-sdk-10.0")
    )
  }
  test("on a Mac Git comes with the tools of Xcode; the AI programs with their makers' installers") {
    assertEquals(
      Installer.commands(Vector("Git", "Node.js", "Claude Code"), System.Mac, all),
      Vector("xcode-select --install", "'/bin/brew' install node", AiSetup.install(CliKind.Claude, System.Mac))
    )
    assertEquals(Installer.commands(Vector("Git"), System.Windows, all), Vector("winget install -e --id Git.Git"))
  }
  test("without Homebrew it comes first; without a manager of Linux or winget nothing is promised") {
    assert(Installer.commands(Vector("Go"), System.Mac, none).head.contains("Homebrew/install"))
    assert(!Installer.can("Go", System.Linux, none) && !Installer.can("Go", System.Windows, none))
    assert(!Installer.can("Xcode", System.Mac, all))
  }
  test("every program a language needs can be found in the lists or is left to its site") {
    val missing = Ecosystem.all.values.flatMap(_.needs).map(_.title).toSet.filterNot(Installer.can(_, System.Mac, all))
    assertEquals(missing, Set.empty[String])
  }
