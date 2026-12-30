package forge

import com.google.gson.JsonParser
import java.net.URI
import java.nio.file.Path
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** Which places of a built script come from which places of the files a person wrote (source map, version 3). Each
  * entry of `lines` is one built line: (column, source, line, column). Everything counts from 0.
  */
final case class SourceMap(sources: Vector[Option[Path]], lines: Vector[Vector[(Int, Int, Int, Int)]]):
  /** The written place of a built one. */
  def original(line: Int, column: Int): Option[(Path, Int)] =
    lines.lift(line).flatMap(found => found.takeWhile(_._1 <= column).lastOption.orElse(found.headOption))
      .flatMap((_, source, at, _) => sources.lift(source).flatten.map(_ -> at))

  /** The first built place of a written line. */
  def generated(file: Path, line: Int): Option[(Int, Int)] =
    lines.iterator.zipWithIndex.flatMap((found, built) =>
      found.collectFirst {
        case (column, source, at, _) if at == line && sources.lift(source).flatten.contains(file) => (built, column)
      }
    ).nextOption()

object SourceMap:
  private val digits = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

  /** Numbers of one segment, written in base 64 with the sign in the lowest bit. */
  private def numbers(segment: String): Vector[Int] =
    val found = Vector.newBuilder[Int]
    var value = 0
    var shift = 0
    segment.foreach { sign =>
      val digit = digits.indexOf(sign)
      require(digit >= 0)
      value += (digit & 31) << shift
      if (digit & 32) != 0 then shift += 5
      else
        found += (if (value & 1) != 0 then -(value >>> 1) else value >>> 1)
        value = 0
        shift = 0
    }
    found.result()

  /** `file` finds the file of the project that a written source means. */
  def parse(json: String, file: String => Option[Path]): Option[SourceMap] = Try {
    val map = JsonParser.parseString(json).getAsJsonObject
    val root = Option(
      map.get("sourceRoot")
    ).filterNot(_.isJsonNull).map(_.getAsString).filter(_.nonEmpty).map(_.stripSuffix("/") + "/").getOrElse("")
    val sources = map.getAsJsonArray("sources").asScala.toVector.map(source =>
      if source.isJsonNull then None else file(root + source.getAsString)
    )
    var source, line, column = 0
    val lines = map.get("mappings").getAsString.split(";", -1).toVector.map { built =>
      var at = 0
      built.split(",").toVector.filter(_.nonEmpty).flatMap { segment =>
        val found = numbers(segment)
        at += found(0)
        Option.when(found.size >= 4) {
          source += found(1)
          line += found(2)
          column += found(3)
          (at, source, line, column)
        }
      }
    }
    SourceMap(sources, lines)
  }.toOption

  /** The file that a source of a map means: next to the map, or, for names that bundlers make up, under the folder. */
  def source(folder: Path, map: URI, name: String, served: String => Option[Path]): Option[Path] =
    def there(path: Path) = Some(path.normalize).filter(java.nio.file.Files.isRegularFile(_))
    Try {
      if name.startsWith("webpack:") then there(folder.resolve(name.replaceFirst("^webpack:/*[^/]*/(\\./)?", "")))
      else
        val address =
          if name.matches("^[a-z][a-z0-9+.-]+:.*") then URI.create(name) else map.resolve(name.replace(" ", "%20"))
        if address.getScheme == "file" then there(Path.of(address)) else served(address.toString)
    }.toOption.flatten
