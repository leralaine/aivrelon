package forge

import java.net.URLClassLoader
import java.nio.file.{Files, Path}
import java.util.concurrent.ConcurrentHashMap
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** What the Kotlin pack gives the base: the checks of Kotlin while typing. */
trait KotlinPackCode:
  /** As [[Analyzer]] wants it: None when the files hold no entity or cannot be read. */
  def find(files: Vector[Analyzer.Source], openInView: Boolean): Option[Vector[Diagnostic]]

/** What the Java formatting pack gives the base: the layout of google-java-format. */
trait JavaPackCode:
  /** Left names the mistake in the code. */
  def layout(code: String): Either[String, String]

/** Loads the glue of a pack (the classes of `forge.packs.<name>`) from the bytes the base jar carries, beside the
  * libraries of the pack; everything else comes from the base. So the glue sees the pack's libraries, and the base sees
  * the glue only through the traits above.
  */
final class GlueLoader(jars: Vector[Path], parent: ClassLoader, glue: String)
    extends URLClassLoader(jars.map(_.toUri.toURL).toArray, parent):
  override protected def loadClass(name: String, resolve: Boolean): Class[?] =
    if !name.startsWith(glue) then super.loadClass(name, resolve)
    else
      getClassLoadingLock(name).synchronized {
        val kind = Option(findLoadedClass(name)).getOrElse {
          val file = name.replace('.', '/') + ".class"
          val bytes =
            Option(parent.getResourceAsStream(file)).map(in => Using.resource(in)(_.readAllBytes())).getOrElse(
              throw ClassNotFoundException(name)
            )
          defineClass(name, bytes, 0, bytes.length)
        }
        if resolve then resolveClass(kind)
        kind
      }

/** The code of the packs, where it is: on the class path of a build from the sources, in aivrelon's tool folder when
  * the pack is installed in the version this base fits, or nowhere.
  */
object PackLoader:
  private val base = getClass.getClassLoader

  /** By pack: the key (where the code is), the glue's object and the loader to close. */
  private val loaded = ConcurrentHashMap[String, (String, Option[AnyRef], Option[GlueLoader])]()
  private val carried = ConcurrentHashMap[String, java.lang.Boolean]()

  def kotlin: Option[KotlinPackCode] = service(ContentPacks.kotlin, classOf[KotlinPackCode])
  def javaFormat: Option[JavaPackCode] = service(ContentPacks.javaFormat, classOf[JavaPackCode])

  /** Whether the build carries the pack itself, as a build from the sources and the tests do. */
  def carries(pack: ContentPack): Boolean =
    carried.computeIfAbsent(pack.id, _ => Try(Class.forName(pack.probe, false, base)).isSuccess)

  /** The folder of the pack in aivrelon's tool folder, when the version this base fits is there. */
  def installed(pack: ContentPack): Option[Path] =
    ToolFolder.find(pack.tool).filter(_.version == pack.version).map(_ => ToolFolder.folder(pack.tool))

  /** Whether the pack's code can run here. */
  def ready(pack: ContentPack): Boolean = carries(pack) || installed(pack).nonEmpty

  /** A file of the installed pack, such as ktfmt's jar. */
  def file(pack: ContentPack, name: String): Option[Path] =
    installed(pack).map(_.resolve(name)).filter(Files.isRegularFile(_))

  /** What to say where a pack's code is missing. */
  def missing(pack: ContentPack): String = s"This needs the ${pack.title} pack: choose it in File → Packs…"

  /** The jars of an installed pack. */
  def jars(folder: Path): Vector[Path] =
    val lib = folder.resolve("lib")
    if !Files.isDirectory(lib) then Vector.empty
    else
      Using.resource(Files.list(lib))(_.iterator().asScala.toVector).filter(_.getFileName.toString.endsWith(".jar"))
        .sortBy(_.getFileName.toString)

  /** Lets go of the files of the tool `id` in aivrelon's folder, before they are removed or replaced: Windows does not
    * delete a jar that a class loader keeps open. The pack's code loads again from the new files when it is next used.
    */
  def release(id: String): Unit =
    ContentPacks.all.filter(_.tool == id).foreach { pack =>
      loaded.synchronized(Option(loaded.remove(pack.id))).flatMap(_._3).foreach(close)
      if pack == ContentPacks.kotlin then Ktfmt.release()
    }

  private def close(loader: java.net.URLClassLoader): Unit =
    Problems.ignore("A pack's jars are let go of; a file left open stays")(loader.close())

  /** The glue's object, made by `loader`. */
  def entry(pack: ContentPack, loader: ClassLoader): AnyRef =
    loader.loadClass(pack.entry).getField("MODULE$").get(null)

  private def service[T](pack: ContentPack, kind: Class[T]): Option[T] =
    val key = if carries(pack) then "class path" else installed(pack).fold("")(_.toString)
    if key.isEmpty then None
    else
      val made = loaded.synchronized {
        val known = Option(loaded.get(pack.id)).filter(_._1 == key)
        known.map(_._2).getOrElse {
          // Another folder than before: the pack was put in again; the old loader lets go of its jars.
          Option(loaded.remove(pack.id)).flatMap(_._3).foreach(close)
          val own = Option.when(key != "class path")(GlueLoader(jars(Path.of(key)), base, pack.glue))
          val fresh = Try(entry(pack, own.getOrElse(base)))
          fresh.failed.foreach(error => Problems.noteOnce("The " + pack.title + " pack", error))
          if fresh.isFailure then own.foreach(close)
          loaded.put(pack.id, (key, fresh.toOption, own.filter(_ => fresh.isSuccess)))
          fresh.toOption
        }
      }
      made.collect { case code if kind.isInstance(code) => kind.cast(code) }
