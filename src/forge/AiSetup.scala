package forge

import java.nio.file.{Files, Path}
import java.nio.file.attribute.PosixFilePermissions
import scala.util.Try

/** Getting a program of an AI onto this computer and signing in to it. Both happen in a terminal the person sees. */
object AiSetup:
  enum System:
    case Mac, Windows, Linux
  def here: System =
    if PlatformTools.mac then System.Mac else if PlatformTools.windows then System.Windows else System.Linux

  /** The command of the maker of the program. */
  def install(kind: CliKind, system: System = here): String =
    val windows = system == System.Windows
    kind match
      case CliKind.Claude =>
        if windows then
          "powershell -NoProfile -Command \"irm https://claude.ai/install.ps1 | iex\""
        else "curl -fsSL https://claude.ai/install.sh | bash"
      // For Windows Codex is a package of Node.js.
      case CliKind.ChatGPT =>
        if windows then "npm install -g @openai/codex" else "curl -fsSL https://chatgpt.com/codex/install.sh | sh"
      case CliKind.Kimi =>
        if windows then
          "powershell -NoProfile -Command \"irm https://code.kimi.com/kimi-code/install.ps1 | iex\""
        else "curl -fsSL https://code.kimi.com/kimi-code/install.sh | bash"

  private def signInWords(kind: CliKind): Seq[String] = kind match
    case CliKind.Claude  => Seq("auth", "login")
    case CliKind.ChatGPT => Seq("login")
    case CliKind.Kimi    => Seq("login")

  def signIn(kind: CliKind, executable: String, system: System = here): String =
    val program =
      if system == System.Windows then "\"" + executable + "\"" else "'" + executable.replace("'", "'\\''") + "'"
    // A .cmd file of npm ends the script it is started from unless it is called.
    (if system == System.Windows then "call " else "") + (program +: signInWords(kind)).mkString(" ")

  /** A command that ends with 0 when somebody is signed in. Kimi has none. */
  def status(kind: CliKind, executable: String): Option[Seq[String]] = kind match
    case CliKind.Claude  => Some(Seq(executable, "auth", "status"))
    case CliKind.ChatGPT => Some(Seq(executable, "login", "status"))
    case CliKind.Kimi    => None

  /** Whether an answer of a program says that nobody is signed in. */
  def asksToSignIn(output: String): Boolean =
    "(?i)not (logged|signed) in|please (run )?.{0,20}(login|log in|sign in)|unauthorized|\\b401\\b|authentication|invalid api key|/login".r.findFirstIn(
      output
    ).nonEmpty

  /** The script and the command that shows it in a terminal of the system. */
  def terminal(
    command: String,
    system: System,
    find: String => Option[String],
    folder: Path,
    done: String = "Done. Close this window and press Check again in aivrelon."
  ): Either[String, (Path, Vector[String])] =
    system match
      case System.Windows =>
        val script = Files.createTempFile(folder, "aivrelon-ai-", ".cmd")
        Files.writeString(script, s"@echo off\r\n$command\r\necho.\r\necho $done\r\n")
        Right(script -> Vector("cmd", "/c", "start", "aivrelon", "cmd", "/k", script.toString))
      case _ =>
        val script = Files.createTempFile(folder, "aivrelon-ai-", if system == System.Mac then ".command" else ".sh")
        val wait = if system == System.Linux then "read -r _\n" else ""
        Files.writeString(script, s"#!/bin/bash -l\n$command\necho\necho '$done'\n$wait")
        Problems.ignore("A disk without Unix rights runs the script anyway")(Files.setPosixFilePermissions(
          script,
          PosixFilePermissions.fromString("rwx------")
        ))
        if system == System.Mac then Right(script -> Vector("/usr/bin/open", script.toString))
        else
          Vector(
            "x-terminal-emulator" -> "-e",
            "konsole" -> "-e",
            "gnome-terminal" -> "--",
            "xfce4-terminal" -> "-x",
            "kitty" -> "",
            "foot" -> "",
            "alacritty" -> "-e",
            "xterm" -> "-e"
          )
            .iterator.flatMap((name, flag) =>
              find(name).map(at => Vector(at) ++ Option(flag).filter(_.nonEmpty) :+ script.toString)
            ).nextOption()
            .map(script -> _).toRight("No terminal program was found. Run this yourself: " + command)

  def openTerminal(
    command: String,
    done: String = "Done. Close this window and press Check again in aivrelon."
  ): Either[String, Unit] =
    Try(terminal(
      command,
      here,
      PlatformTools.program,
      Path.of(java.lang.System.getProperty("java.io.tmpdir")),
      done
    )).toEither.left.map(_.getMessage).flatten.flatMap { (_, start) =>
      Try(Processes.builder(start*).start()).toEither.left.map(_.getMessage).map(_ => ())
    }

  /** Sign-in of Claude that is billed by use through an API key of the Console, not by a subscription. */
  def signInByUse(executable: String, system: System = here): String = signIn(CliKind.Claude, executable, system) +
    " --console"
