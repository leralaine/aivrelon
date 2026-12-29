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
    val asked = files.flatMap { (file, held, path) =>
      path.map { at =>
        val stamp = held.fold(Try(s"${Files.getLastModifiedTime(at).toMillis}:${Files.size(at)}").getOrElse(""))(text => "held:" + text.hashCode)
        (file, held, at, stamp)
      }
    }
    val changed = asked.filter((_, _, at, stamp) => Option(known.get(at)).forall(_._1 != stamp))
    // Many files to one run of the compiler, and as many runs at once as there are cores: a run for each file costs
    // more than reading it.
    changed.grouped(SymbolIndex.batch).toVector.asJava.parallelStream().forEach { group =>
      val read = group.map((file, held, at, stamp) => (file, at, stamp, held.orElse(Try(peek(file)).toOption)))
      val java = read.collect { case (file, _, _, Some(text)) if file.language == Language.Java => Analyzer.Source(file.name, file.language, text) }
      val together = JavaCode.symbols(java).groupBy(_.file)
      // Nothing at all from many files means one of them stopped the compiler: then each is asked by itself.
      val alone = together.isEmpty && java.size > 1
      read.foreach { (file, at, stamp, text) =>
        val symbols = text.fold(Vector.empty[JavaCode.Symbol]) { text =>
          if file.language != Language.Java then Outline.of(file.name, text, most).map((name, line) => JavaCode.Symbol(name, name, file.name, line, false))
          else if alone then JavaCode.symbols(Vector(Analyzer.Source(file.name, file.language, text)))
          else together.getOrElse(file.name, Vector.empty)
        }
        known.put(at, stamp -> symbols)
      }
    }
    parsed = changed.size
    val present = asked.map(_._3).toSet
    known.keySet.asScala.filterNot(present).toVector.foreach(known.remove)
    asked.flatMap((_, _, at, _) => Option(known.get(at)).fold(Vector.empty)(_._2))

object SymbolIndex:
  private val batch = 200
