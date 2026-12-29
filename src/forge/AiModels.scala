package forge

import com.google.gson.{JsonObject, JsonParser}
import scala.concurrent.duration.*
import scala.util.Try

/** A model as Claude Code names it: `value` is what `--model` takes. */
case class AiModel(value: String, title: String, about: String)

object AiModels:
  /** What may be given to `--model`: nothing that could be read as another switch. */
  def valid(name: String): Boolean = name.matches("[A-Za-z0-9][A-Za-z0-9._:\\[\\]-]{0,99}")

  /** The names Claude Code knows for its usual models, besides the one it chooses itself. */
  val usual: Vector[String] = Vector("opus", "sonnet")

  /** The question of the control protocol of Claude Code that is answered with its models. No model is asked. */
  private val question = """{"type":"control_request","request_id":"models","request":{"subtype":"initialize"}}""" +
    "\n"

  def command(executable: String): Seq[String] = Seq(
    executable,
    "--print",
    "--input-format",
    "stream-json",
    "--output-format",
    "stream-json",
    "--verbose",
    "--permission-mode",
    "default",
    "--strict-mcp-config",
    "--tools",
    ""
  )

  def read(output: String): Vector[AiModel] =
    import scala.jdk.CollectionConverters.*
    output.linesIterator.flatMap(line => Try(JsonParser.parseString(line).getAsJsonObject).toOption)
      .flatMap(one =>
        Try(
          one.getAsJsonObject("response").getAsJsonObject("response").getAsJsonArray("models")
        ).toOption.flatMap(Option(_))
      )
      .flatMap(_.asScala.flatMap(model => Try(of(model.getAsJsonObject)).toOption)).toVector.filter(model =>
        valid(model.value)
      )

  private def of(one: JsonObject): AiModel =
    def text(name: String) = Option(one.get(name)).filterNot(_.isJsonNull).fold("")(_.getAsString)
    val value = text("value")
    val about = text("description")
    // The description begins with the name and the version, as in "Sonnet 5 · …".
    val title = if value == "default" then "As set in Claude Code"
    else about.split(" · ").headOption.filter(_.nonEmpty).getOrElse(text("displayName"))
    AiModel(value, title, about)

  /** Asks the program; it has to be run off the thread of the window. */
  def ask(executable: String): Vector[AiModel] =
    val folder = java.nio.file.Files.createTempDirectory("aivrelon-models-")
    try
      val result = CliRunner.start(command(executable), folder, 60.seconds, input = Some(question)).result.get()
      val found = read(result.stdout)
      if found.isEmpty then
        throw java.io.IOException("Claude did not tell its models. " + result.combinedOutput.takeRight(400))
      found
    finally
      Problems.ignore("A folder of a removed model stays until it is empty")(java.nio.file.Files.deleteIfExists(folder))
      ()
