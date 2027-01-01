package forge

import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** Classes and methods of a project. What a file declares is remembered until the file changes. */
/** `most` is how many declarations of one file that is not Java are kept. */
final class SymbolIndex(most: Int = Outline.shown):
  private val known = ConcurrentHashMap[Path, (String, Vector[JavaCode.Symbol])]()

  /** How many files the last call had to parse. */
  @volatile var parsed = 0

  private var restored = Set.empty[Path]

  /** Takes over what an earlier run of the program read, once for a project. */
  def restore(root: Path): Unit = synchronized {
    if !restored(root) then
      restored += root
      ProjectIndex.read(ProjectIndex.file(root, "symbols-" + most)) { in =>
        if in.readInt() == 1 then
          (0 until in.readInt()).foreach { _ =>
            val (at, stamp) = (Path.of(in.readUTF()), in.readUTF())
            val symbols = Vector.fill(in.readInt())(JavaCode.Symbol(
              in.readUTF(),
              in.readUTF(),
              in.readUTF(),
              in.readInt(),
              in.readBoolean()
            ))
            known.putIfAbsent(at, stamp -> symbols)
          }
      }
  }

  /** Writes down what was read from the disk, when something was. */
  def persist(root: Path): Unit = synchronized {
    if parsed > 0 then
      val entries = known.asScala.toVector.filterNot(_._2._1.startsWith("held:"))
      ProjectIndex.write(ProjectIndex.file(root, "symbols-" + most)) { out =>
        out.writeInt(1)
        out.writeInt(entries.size)
        entries.foreach { case (at, (stamp, symbols)) =>
          out.writeUTF(at.toString)
          out.writeUTF(stamp)
          out.writeInt(symbols.size)
          symbols.foreach { symbol =>
            out.writeUTF(symbol.name.take(1000))
            out.writeUTF(symbol.label.take(1000))
            out.writeUTF(symbol.file)
            out.writeInt(symbol.line)
            out.writeBoolean(symbol.isClass)
          }
        }
      }
  }

  /** `text` of a file is what the editor holds, when it holds one; other files are read from the disk when they
    * changed.
    */
  def read(
    files: Vector[(SourceFile, Option[String], Option[Path])],
    peek: SourceFile => String
  ): Vector[JavaCode.Symbol] =
    val asked = files.flatMap { (file, held, path) =>
      path.map { at =>
        val stamp = held.fold(ProjectIndex.stamp(at))(text => "held:" + text.hashCode)
        (file, held, at, stamp)
      }
    }
    val changed = asked.filter((_, _, at, stamp) => Option(known.get(at)).forall(_._1 != stamp))
    // Many files to one run of the compiler, and as many runs at once as there are cores: a run for each file costs
    // more than reading it.
    Threads.parallel(changed.grouped(SymbolIndex.batch).toVector) { group =>
      val read = group.map((file, held, at, stamp) => (file, at, stamp, held.orElse(Try(peek(file)).toOption)))
      def reader(file: SourceFile) = LanguageSupport.of(file.language).refactoring.symbols
      val sources = read.collect { case (file, _, _, Some(text)) => reader(file).map(_ -> file -> text) }.flatten
        .groupMap(_._1._1)((found, text) => Analyzer.Source(found._2.name, found._2.language, text))
      val together = sources.map((reader, files) => reader -> reader.read(files).groupBy(_.file))
      read.foreach { (file, at, stamp, text) =>
        val symbols = text.fold(Vector.empty[JavaCode.Symbol]) { text =>
          reader(file) match
            case None =>
              Outline.of(file.name, text, most).map((name, line) => JavaCode.Symbol(name, name, file.name, line, false))
            // Nothing at all from many files means one of them stopped the compiler: then each is asked by itself.
            case Some(one) if together(one).isEmpty && sources(one).size > 1 =>
              one.read(Vector(Analyzer.Source(file.name, file.language, text)))
            case Some(one) => together(one).getOrElse(file.name, Vector.empty)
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
