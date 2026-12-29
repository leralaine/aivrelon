package forge

import java.nio.file.{Files,Path}
import java.util.concurrent.ConcurrentHashMap
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** Classes and methods of a project. What a file declares is remembered until the file changes. */
/** `most` is how many declarations of one file that is not Java are kept. */
final class SymbolIndex(most: Int = Outline.shown):
  private val known = ConcurrentHashMap[Path, (String, Vector[JavaCode.Symbol])]()
  /** How many files the last call had to parse. */
  @volatile var parsed = 0

  /** `text` of a file is what the editor holds, when it holds one; other files are read from the disk when they changed. */
  def read(files: Vector[(SourceFile, Option[String], Option[Path])], peek: SourceFile => String): Vector[JavaCode.Symbol] =
    var count = 0
    val found = files.flatMap { (file, held, path) =>
      path.fold(Vector.empty[JavaCode.Symbol]) { at =>
        val stamp = held.fold(Try(s"${Files.getLastModifiedTime(at).toMillis}:${Files.size(at)}").getOrElse(""))(text => "held:" + text.hashCode)
        Option(known.get(at)).filter(_._1 == stamp).map(_._2).getOrElse {
          count += 1
          val symbols = held.orElse(Try(peek(file)).toOption).fold(Vector.empty)(of(file, _))
          known.put(at, stamp -> symbols)
          symbols
        }
      }
    }
    parsed = count
    val present = files.flatMap(_._3).toSet
    known.keySet.asScala.filterNot(present).toVector.foreach(known.remove)
    found

  private def of(file: SourceFile, text: String): Vector[JavaCode.Symbol] =
    if file.language == Language.Java then JavaCode.symbols(Vector(Analyzer.Source(file.name, file.language, text)))
    else Outline.of(file.name, text, most).map((name, line) => JavaCode.Symbol(name, name, file.name, line, false))
