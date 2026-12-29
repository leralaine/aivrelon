package forge

import java.nio.file.{Files, Path}
import scala.util.Try

/** A shell on a pseudo-terminal. The program `aivrelon-pty` beside aivrelon holds the terminal. */
final class Shell private (process: Process):
  private val input = java.io.DataOutputStream(process.getOutputStream)
  private def frame(kind: Char, data: Array[Byte]): Unit = synchronized {
    Try {
      input.writeByte(kind)
      input.writeInt(data.length)
      input.write(data)
      input.flush()
    }
  }
  def send(text: String): Unit =
    text.getBytes("UTF-8").grouped(1 << 16).foreach(frame('d', _))
  def resize(rows: Int, columns: Int): Unit =
    frame('s', Array((rows >> 8).toByte, rows.toByte, (columns >> 8).toByte, columns.toByte))
  def alive: Boolean = process.isAlive
  def close(): Unit =
    Problems.ignore("The input of a shell that ended is closed with it")(input.close())
    if !Try(process.waitFor(1, java.util.concurrent.TimeUnit.SECONDS)).getOrElse(false) then process.destroyForcibly()

object Shell:
  /** Beside the program itself, or built in .tools for a run from the sources. */
  def helper: Option[Path] =
    val beside = Try(
      Path.of(getClass.getProtectionDomain.getCodeSource.getLocation.toURI).getParent.resolve("aivrelon-pty")
    ).toOption
    (beside.toVector ++ Vector(
      sys.env.get("AIVRELON_HOME"),
      Option(System.getProperty("user.dir"))
    ).flatten.map(Path.of(_, ".tools", "aivrelon-pty")))
      .find(path => Files.isRegularFile(path) && Files.isExecutable(path))

  def usual: String = sys.env.get("SHELL").filter(path => Files.isExecutable(Path.of(path))).getOrElse(
    Vector("/bin/zsh", "/bin/bash", "/bin/sh").find(path => Files.isExecutable(Path.of(path))).getOrElse("sh")
  )

  /** `output` and `ended` are called on a thread of their own. */
  def start(
    command: Vector[String],
    folder: Path,
    rows: Int,
    columns: Int,
    output: (Array[Byte], Int) => Unit,
    ended: Int => Unit,
    program: Path
  ): Shell =
    val builder = Processes.builder((Vector(program.toString, rows.toString, columns.toString) ++ command)*)
    builder.directory(folder.toFile)
    builder.redirectErrorStream(true)
    val environment = builder.environment()
    environment.put("TERM", "xterm-256color")
    environment.put("COLORTERM", "truecolor")
    environment.put("TERM_PROGRAM", "aivrelon")
    // A program started from the Dock has no language, and then the shell cannot read letters outside of English.
    if Vector("LC_ALL", "LC_CTYPE", "LANG").forall(name => environment.getOrDefault(name, "").isEmpty) then
      environment.put("LANG", "en_US.UTF-8")
    val process = builder.start()
    val reader = Thread(
      () =>
        val bytes = new Array[Byte](1 << 14)
        Try {
          val stream = process.getInputStream
          var read = stream.read(bytes)
          while read >= 0 do
            output(bytes.clone(), read)
            read = stream.read(bytes)
        }
        ended(Try(process.waitFor()).getOrElse(-1))
      ,
      "terminal"
    )
    reader.setDaemon(true)
    reader.start()
    new Shell(process)
