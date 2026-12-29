package forge

import java.nio.file.Path
import scala.concurrent.duration.*

/** A Scala file read line by line by the REPL, which says what every definition and expression gives. */
object Worksheet:
  def command(scalaCli: String): Vector[String] =
    Vector(scalaCli, "--power", "repl", "--server=false", "--jvm", "system")

  /** Without the greeting and the prompts of the REPL. */
  def clean(output: String): String =
    output.replaceAll("\u001b\\[[0-9;?]*[A-Za-z]", "").linesIterator
      .filterNot(line => line.startsWith("Welcome to Scala") || line.startsWith("Type in expressions"))
      .map(_.replaceFirst("^(scala> ?)+", "")).mkString("\n").trim

  /** Waits for the REPL, so it is called beside the window. */
  def run(file: Path, folder: Path, scalaCli: String = ScalaHome.name): Either[String, String] =
    PlatformTools.program(scalaCli).toRight("Scala CLI was not found on this computer.").flatMap { tool =>
      scala.util.Try {
        val result =
          CliRunner.start(command(tool), folder, 3.minutes, input = Some(":load " + file + "\n")).result.get()
        if result.timedOut then Left("The worksheet took more than 3 minutes and was stopped.")
        else if result.exitCode != 0 then Left(result.combinedOutput)
        else Right(clean(result.stdout))
      }.toEither.left.map(InBackground.message).flatten
    }
