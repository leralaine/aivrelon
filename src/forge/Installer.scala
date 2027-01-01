package forge

/** Getting programs through the package manager of the system. The person reads the commands and watches them run in a
  * terminal, because a manager may ask for a password. Everything comes from the manager, with its own checks of what it
  * downloads. The packages of each tool are in `Toolchain`.
  */
object Installer:
  import AiSetup.System

  /** Whether one button can bring this program here. Linux needs apt, dnf or pacman, Windows needs winget. */
  def can(title: String, system: System, find: String => Option[String]): Boolean =
    Toolchain.byTitle(title).exists(_.bySystem(system, find))

  /** The lines that run in the terminal for the programs of these titles. */
  def commands(titles: Vector[String], system: System, find: String => Option[String]): Vector[String] =
    commandsFor(titles.distinct.flatMap(Toolchain.byTitle), system, find)

  def commandsFor(tools: Vector[Tool], system: System, find: String => Option[String]): Vector[String] =
    val wanted = tools.distinctBy(_.id).filter(_.bySystem(system, find))
    val own = wanted.flatMap(tool => tool.installer.map(_(system)))
    val manager = Manager.of(system, find)
    // On a Mac the command line tools of Xcode bring Git, Swift and the C++ compiler of Apple.
    val fromApple = wanted.filter(tool => system == System.Mac && tool.apple && tool.installer.isEmpty)
    val packaged = wanted.filter(tool => tool.installer.isEmpty && !fromApple.contains(tool))
      .flatMap(tool => manager.flatMap(tool.packages.get))
    val byManager: Vector[String] = system match
      case System.Mac =>
        val brew = find("brew")
        val first = Option.when(packaged.nonEmpty && brew.isEmpty)(Vector(
          "/bin/bash -c \"$(curl -fsSL https://raw.githubusercontent.com/Homebrew/install/HEAD/install.sh)\"",
          "eval \"$(/opt/homebrew/bin/brew shellenv 2>/dev/null || /usr/local/bin/brew shellenv)\""
        )).getOrElse(Vector.empty)
        val name = brew.fold("brew")(at => "'" + at + "'")
        Vector.from(Option.when(fromApple.nonEmpty)("xcode-select --install")) ++ first ++
          packaged.map(name + " install " + _)
      // winget asks by itself before it takes the terms of a program.
      case System.Windows => packaged.map("winget install -e --id " + _)
      case System.Linux   =>
        if packaged.isEmpty then Vector.empty
        else
          manager match
            case Some(Manager.Apt)    => Vector("sudo apt-get update", "sudo apt-get install " + packaged.mkString(" "))
            case Some(Manager.Dnf)    => Vector("sudo dnf install " + packaged.mkString(" "))
            case Some(Manager.Pacman) => Vector("sudo pacman -S --needed " + packaged.mkString(" "))
            case _                    => Vector.empty
    byManager ++ own
