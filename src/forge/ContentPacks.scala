package forge

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** A part of aivrelon's own code that the base does not carry: the libraries it needs, the code of aivrelon that uses
  * them (its glue, in `forge.packs.<name>`) and the version the base fits. It comes as a package of the kind `pack`
  * from the release "plugins", named with its digest in packs.json on main; docs/plugins/packages.md.
  */
final case class ContentPack(
  id: String,
  title: String,
  /** Raised whenever the libraries change: a published package never changes under the same version. */
  version: String,
  description: String,
  /** The names of the libraries, as their jars are named without the version (`kotlin-stdlib` for
    * `kotlin-stdlib-2.5.0.jar`).
    */
  libraries: Vector[String],
  /** Other files of the pack: a resource of the build from the sources, and its name in the pack. */
  extras: Vector[(String, String)],
  /** A class of the libraries: found on the class path, the build carries the pack itself (a build from the sources).
    */
  probe: String,
  /** The package of the glue, with a dot at the end. */
  glue: String,
  /** The object of the glue that the base talks to. */
  entry: String
):
  /** The id of the pack in aivrelon's tool folder. */
  def tool: String = "pack-" + id

  /** Whether a jar of the class path belongs to the pack. */
  def holds(jar: String): Boolean = libraries.exists(ContentPack.named(_, jar))

  /** The name of its package in the release "plugins": id, version and the start of the digest. */
  def packageName(sha256: String): String = s"$tool-$version-${sha256.take(12)}${Packages.extension}"

object ContentPack:
  /** Whether the jar is the library of that name in some version. */
  def named(library: String, jar: String): Boolean =
    jar.endsWith(".jar") && jar.startsWith(library + "-") && jar.lift(library.length + 1).exists(_.isDigit)

object ContentPacks:
  /** The Kotlin compiler reads Kotlin for the checks while typing (`KotlinLazy`); ktfmt, with its own older compiler,
    * lays Kotlin out (`Ktfmt`).
    */
  val kotlin: ContentPack = ContentPack(
    "kotlin",
    "Kotlin code",
    "1.0.0",
    "The Kotlin compiler for the checks while typing, and ktfmt for Reformat Code",
    Vector(
      "kotlin-compiler-embeddable",
      "kotlin-build-tools-api",
      "kotlin-stdlib",
      "kotlin-reflect",
      "kotlin-daemon-embeddable",
      "kotlinx-coroutines-core-jvm",
      // JetBrains' annotations, which only the compiler uses.
      "annotations"
    ),
    Vector("ktfmt/ktfmt.jar.bin" -> "ktfmt.jar"),
    "org.jetbrains.kotlin.psi.KtFile",
    "forge.packs.kotlinpack.",
    "forge.packs.kotlinpack.KotlinGlue$"
  )

  /** google-java-format lays Java out for Reformat Code. */
  val javaFormat: ContentPack = ContentPack(
    "java",
    "Java formatting",
    "1.0.0",
    "google-java-format for Reformat Code of Java",
    Vector(
      "google-java-format",
      "guava",
      "failureaccess",
      "listenablefuture",
      "jspecify",
      "j2objc-annotations",
      "error_prone_annotations",
      "commonmark",
      "commonmark-ext-gfm-tables"
    ),
    Vector.empty,
    "com.google.googlejavaformat.java.Formatter",
    "forge.packs.javapack.",
    "forge.packs.javapack.JavaGlue$"
  )

  val all: Vector[ContentPack] = Vector(kotlin, javaFormat)

  /** Packs use no plugin API; the field of the package is fixed, so a new API does not change their bytes. */
  val api: ApiVersion = ApiVersion(1, 0)

  /** The list of published packs, on main: every version with its package and digest. */
  val catalog = "https://raw.githubusercontent.com/leralaine/aivrelon/main/packs.json"

  /** Resources of the build from the sources that go only into packs. */
  val resources: Vector[String] = all.flatMap(_.extras.map(_._1))

  /** The pack a jar of the class path belongs to, if any. */
  def of(jar: String): Option[ContentPack] = all.find(_.holds(jar))

  /** The entries of the class path of this program: jars and folders. */
  def classPath(text: String = System.getProperty("java.class.path", "")): Vector[Path] =
    text.split(java.io.File.pathSeparator).toVector.filter(_.nonEmpty).map(Path.of(_))

  /** The files of a pack, by their name in the pack: its jars under `lib/` and its extras. Left names what is missing.
    */
  def files(pack: ContentPack, path: Vector[Path]): Either[String, Vector[(String, Path)]] =
    val jars = path.filter(entry => Files.isRegularFile(entry) && pack.holds(entry.getFileName.toString))
    val missing =
      pack.libraries.filterNot(name => jars.exists(jar => ContentPack.named(name, jar.getFileName.toString)))
    val extras = pack.extras.map((resource, name) =>
      (resource, name, path.filter(Files.isDirectory(_)).map(_.resolve(resource)).find(Files.isRegularFile(_)))
    )
    val problems = missing.map(name => s"$name is not on the class path") ++
      extras.collect { case (resource, _, None) => s"$resource is not among the resources" }
    if problems.nonEmpty then Left(s"The ${pack.title} pack cannot be made: " + problems.mkString("; "))
    else
      Right(jars.map(jar => ("lib/" + jar.getFileName.toString) -> jar) ++ extras.collect {
        case (_, name, Some(file)) => name -> file
      })

  /** The package of a pack, made from the jars of the class path: stored, so the same jars always give the same bytes.
    */
  def build(pack: ContentPack, path: Vector[Path] = classPath()): Either[String, Array[Byte]] =
    files(pack, path).flatMap { chosen =>
      Try {
        val stage = Files.createTempDirectory("aivrelon-pack-")
        try
          chosen.foreach { (name, file) =>
            val target = stage.resolve(name)
            Files.createDirectories(target.getParent)
            Files.copy(file, target)
          }
          Packages.write(stage, "pack", pack.id, pack.version, api, Vector.empty, chosen.map(_._1))
        finally PluginRepositories.deleteTree(stage)
      }.toEither.left.map(error => s"The ${pack.title} pack cannot be made: " + Problems.text(error))
    }

  /** How much a pack may unpack into: the Kotlin compiler and ktfmt are larger than any plugin. */
  val limits: PackageLimits = PackageLimits(files = 100, bytes = 400L * 1024 * 1024, archive = 400L * 1024 * 1024)

  /** The entries of the base jar that belong only to packs, given the jars of the class path it was assembled from:
    * everything a pack's jar holds that no other jar of the class path holds too, and the extras.
    */
  def packOnly(path: Vector[Path]): Set[String] =
    def names(jar: Path): Set[String] =
      Using.resource(
        java.util.zip.ZipFile(jar.toFile)
      )(_.entries().asScala.map(_.getName).filterNot(_.endsWith("/")).toSet)
    val jars = path.filter(entry => Files.isRegularFile(entry) && entry.getFileName.toString.endsWith(".jar"))
    val (packs, base) = jars.partition(jar => of(jar.getFileName.toString).nonEmpty)
    val kept = base.flatMap(names).toSet + "META-INF/MANIFEST.MF"
    (packs.flatMap(names).toSet -- kept) ++ resources.toSet
