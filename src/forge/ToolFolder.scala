package forge

import com.google.gson.{JsonArray, JsonObject, JsonParser}
import java.nio.file.{Files, LinkOption, Path}
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** A tool in aivrelon's own folder: where it came from and what it gives to the programs aivrelon starts. `bins` and
  * `home` are inside the tool's folder; `environment` names variables whose value is a folder inside it too.
  */
case class OwnTool(
  id: String,
  title: String,
  version: String,
  url: String,
  digest: String,
  bins: Vector[String],
  home: Option[String] = None,
  environment: Map[String, String] = Map.empty
)

/** aivrelon's own folder for tools: `~/.aivrelon/tools`, one folder for each tool with its record `tool.json`. Nothing
  * there needs administrator rights, and a tool goes with its folder.
  */
object ToolFolder:
  val recordName = "tool.json"

  /** Tests give their own folder; otherwise it follows the home folder, which the window's tests change. */
  @volatile private var chosen: Option[Path] = None
  def root: Path = chosen.getOrElse(JvmHelp.home.resolve("tools"))
  private[forge] def using[A](folder: Path)(work: => A): A =
    val before = chosen
    chosen = Some(folder)
    refresh()
    try work
    finally
      chosen = before
      refresh()

  /** What is installed, read once for a folder and again after every change. */
  @volatile private var known: (Path, Vector[(Path, OwnTool)]) = (Path.of(""), Vector.empty)

  def installed: Vector[OwnTool] = all.map(_._2)
  def find(id: String): Option[OwnTool] = installed.find(_.id == id)
  def folder(id: String): Path = root.resolve(id)

  private def all: Vector[(Path, OwnTool)] =
    val (read, tools) = known
    if read == root then tools
    else
      refresh()
      known._2

  /** Reads the folder again: after an install or a removal, and when a test changes it. */
  def refresh(): Unit =
    val at = root
    known = at -> Try(Using.resource(Files.list(at))(_.iterator.asScala.toVector)).getOrElse(Vector.empty)
      .filter(Files.isDirectory(_, LinkOption.NOFOLLOW_LINKS)).sortBy(_.getFileName.toString)
      .flatMap(folder => readRecord(folder).map(folder -> _))

  /** The `bin` folders of every tool, for the PATH of the programs aivrelon starts. */
  def bins: Vector[String] = all.flatMap((folder, tool) => tool.bins.map(folder.resolve(_).normalize.toString))

  /** Variables the tools need (JAVA_HOME of a JDK, the homes of rustup), as whole paths. */
  def environment: Map[String, String] = all.flatMap { (folder, tool) =>
    tool.environment.map((key, value) => key -> folder.resolve(value).normalize.toString) ++
      tool.home.filter(_ => tool.id == "java").map(home => "JAVA_HOME" -> folder.resolve(home).normalize.toString)
  }.toMap

  /** Whether the folders the record names are there: the commands after unpacking make some of them. */
  def whole(tool: OwnTool): Boolean =
    val base = folder(tool.id)
    (tool.bins ++ tool.home).forall(path => Files.isDirectory(base.resolve(path)))

  def writeRecord(folder: Path, tool: OwnTool): Unit =
    val json = JsonObject()
    json.addProperty("id", tool.id)
    json.addProperty("title", tool.title)
    json.addProperty("version", tool.version)
    json.addProperty("url", tool.url)
    json.addProperty("digest", tool.digest)
    val bins = JsonArray()
    tool.bins.foreach(bins.add)
    json.add("bins", bins)
    tool.home.foreach(json.addProperty("home", _))
    val environment = JsonObject()
    tool.environment.toVector.sorted.foreach((key, value) => environment.addProperty(key, value))
    json.add("environment", environment)
    Files.writeString(folder.resolve(recordName), json.toString)

  /** A record that names a path outside its folder is not believed. */
  def readRecord(folder: Path): Option[OwnTool] =
    Try(JsonParser.parseString(Files.readString(folder.resolve(recordName))).getAsJsonObject).toOption.flatMap { json =>
      def text(key: String) = Option(json.get(key)).filter(_.isJsonPrimitive).map(_.getAsString)
      def inside(path: String) =
        !path.contains("..") && !Path.of(path).isAbsolute && folder.resolve(path).normalize.startsWith(folder)
      val bins = Option(json.get("bins")).filter(_.isJsonArray).toVector.flatMap(_.getAsJsonArray.asScala.map(
        _.getAsString
      ))
      val environment = Option(json.get("environment")).filter(_.isJsonObject).toVector.flatMap(
        _.getAsJsonObject.entrySet.asScala.map(entry => entry.getKey -> entry.getValue.getAsString)
      ).toMap
      for
        id <- text("id")
        title <- text("title")
        version <- text("version")
        if id == folder.getFileName.toString && bins.forall(inside) && environment.values.forall(inside) &&
          text("home").forall(inside)
      yield OwnTool(
        id,
        title,
        version,
        text("url").getOrElse(""),
        text("digest").getOrElse(""),
        bins,
        text("home"),
        environment
      )
    }

  /** Takes a tool away with its folder. Only a folder with a record is removed. */
  def remove(id: String): Either[String, Unit] =
    val target = folder(id)
    if readRecord(target).isEmpty then Left(s"$id is not in aivrelon's folder.")
    else
      PackLoader.release(id)
      Try(PluginRepositories.deleteTree(target)).toEither.left.map(error =>
        s"$id could not be removed: ${Problems.text(error)}"
      ).flatMap { _ =>
        refresh()
        // Files in use stay where the system does not let them go (Windows); saying "removed" would not be true.
        Either.cond(!Files.exists(target), (), s"$id could not be removed wholly: close what uses it and try again.")
      }
