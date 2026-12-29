package forge

class InstallerTest extends munit.FunSuite:
  import AiSetup.System
  private val all: String => Option[String] = name => Some("/bin/" + name)
  private val none: String => Option[String] = _ => None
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
      Installer.commands(Vector("Node.js", "Go", "Scala CLI"), System.Linux, all),
      Vector("sudo pacman -S --needed nodejs npm go")
    )
  }
  test("without Homebrew it comes first; without pacman or winget nothing is promised") {
    assert(Installer.commands(Vector("Go"), System.Mac, none).head.contains("Homebrew/install"))
    assert(!Installer.can("Go", System.Linux, none) && !Installer.can("Go", System.Windows, none))
    assert(!Installer.can("Xcode", System.Mac, all))
  }
  test("every program a language needs can be found in the lists or is left to its site") {
    val missing = Ecosystem.all.values.flatMap(_.needs).map(_.title).toSet.filterNot(Installer.can(_, System.Mac, all))
    assertEquals(missing, Set.empty[String])
  }
