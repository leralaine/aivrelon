package forge

import java.nio.file.{Files, Path}
import com.google.gson.JsonParser
import scala.concurrent.duration.*
import scala.util.Try

final case class DockerContainer(name: String, image: String, state: String, status: String, ports: String):
  def running: Boolean = state == "running"

/** The Docker of this computer, asked through its own program. */
object Docker:
  val composeFiles = Vector("compose.yaml", "compose.yml", "docker-compose.yaml", "docker-compose.yml")
  def compose(root: Path): Option[String] = composeFiles.find(name => Files.isRegularFile(root.resolve(name)))

  /** One line of `docker ps --format {{json .}}` for each container. */
  def read(text: String): Vector[DockerContainer] = text.linesIterator.flatMap { line =>
    Try {
      val item = JsonParser.parseString(line).getAsJsonObject
      def value(key: String) = Option(item.get(key)).filterNot(_.isJsonNull).fold("")(_.getAsString)
      DockerContainer(value("Names"), value("Image"), value("State"), value("Status"), value("Ports"))
    }.toOption.filter(_.name.nonEmpty)
  }.toVector

  /** Waits for docker, so it is called beside the window. */
  def run(
    arguments: Seq[String],
    folder: Path = Path.of(sys.props("user.home")),
    patience: FiniteDuration = 20.seconds,
    program: Option[String] = PlatformTools.program("docker")
  ): Either[String, String] =
    program.toRight("Docker is not installed on this computer.").flatMap { docker =>
      Try {
        val result = CliRunner.start(docker +: arguments, folder, patience).result.get()
        if result.timedOut then Left("Docker did not answer in time.")
        else if result.exitCode != 0 then Left(result.combinedOutput)
        else Right(result.combinedOutput)
      }.toEither.left.map(InBackground.message).flatten
    }

  def containers(): Either[String, Vector[DockerContainer]] =
    run(Vector("ps", "--all", "--no-trunc", "--format", "{{json .}}")).map(read)
