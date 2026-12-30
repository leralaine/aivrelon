package forge

import java.nio.file.{
  FileVisitResult, Files, LinkOption, Path, SimpleFileVisitor, StandardCopyOption, StandardOpenOption
}
import java.nio.file.attribute.BasicFileAttributes
import scala.util.Try

/** Separate copies of a project, to try something without touching it. They are plain folders: no branch, no worktree
  * and nothing written into the repository of the project.
  */
object Copies:
  def usual: Path = Path.of(sys.props("user.home"), ".aivrelon", "copies")

  private val most = 2L * 1024 * 1024 * 1024

  /** Folders that are never a part of what was written, wherever they stand. */
  private val never =
    Set(".git", ".hg", ".aivrelon", ".scala-build", ".bsp", ".gradle", "node_modules", "__pycache__", ".venv")

  /** Names a build gives its results. Deeper in the sources such a name is an ordinary folder. */
  private val built = Set("target", "build", "out", "dist")
  private val builds = Vector(
    "pom.xml",
    "build.gradle",
    "build.gradle.kts",
    "settings.gradle",
    "settings.gradle.kts",
    "Cargo.toml",
    "package.json",
    "project.scala",
    "build.sbt",
    "CMakeLists.txt",
    "pyproject.toml",
    "setup.py"
  )

  private def leftBehind(root: Path, folder: Path): Boolean =
    val name = folder.getFileName.toString
    never(name) ||
    built(name) && (folder.getParent == root || builds.exists(file => Files.isRegularFile(folder.resolveSibling(file))))

  private val spare = 500L * 1024 * 1024

  /** Battle copies this program still shows: they stay however old they are. */
  private val inUse = java.util.concurrent.ConcurrentHashMap.newKeySet[Path]()

  /** Copies what the project is made of: links, what builds make and what `.gitignore` leaves out stay behind. */
  def make(
    root: Path,
    name: String,
    into: Path = usual,
    limit: Long = most,
    stopped: () => Boolean = () => false
  ): Either[String, Path] =
    var started = Option.empty[Path]
    val result = Try {
      val from = root.toRealPath()
      Files.createDirectories(into)
      require(!into.toRealPath().startsWith(from), "Copies cannot be kept inside the project")
      val target = Files.createTempDirectory(into, name.replaceAll("[^A-Za-z0-9._-]", "-").take(40) + "-")
      started = Some(target)
      if name.startsWith("battle-") then inUse.add(target)
      var size = 0L
      Files.walkFileTree(
        from,
        new SimpleFileVisitor[Path]:
          override def preVisitDirectory(folder: Path, attributes: BasicFileAttributes): FileVisitResult =
            require(!stopped(), "Stopped")
            if folder != from &&
              (leftBehind(from, folder) ||
                Ignore.leftOut(from, from.relativize(folder).toString.replace('\\', '/') + "/"))
            then FileVisitResult.SKIP_SUBTREE
            else
              Files.createDirectories(target.resolve(from.relativize(folder).toString))
              FileVisitResult.CONTINUE
          override def visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult =
            require(!stopped(), "Stopped")
            val inside = from.relativize(file).toString.replace('\\', '/')
            if attributes.isRegularFile && !Ignore.leftOut(from, inside) then
              size += attributes.size
              require(size <= limit, "The project is larger than 2 GiB, so no copy is made")
              require(
                Files.getFileStore(target).getUsableSpace > attributes.size + spare,
                "The disk is almost full, so no copy is made"
              )
              Files.copy(
                file,
                target.resolve(from.relativize(file).toString),
                StandardCopyOption.COPY_ATTRIBUTES,
                LinkOption.NOFOLLOW_LINKS
              )
            FileVisitResult.CONTINUE
      )
      target
    }.toEither.left.map(problem => Problems.text(problem).stripPrefix("requirement failed: "))
    // Half a copy is of no use, and nobody would know where it is.
    if result.isLeft then started.foreach(delete(_, into))
    result

  /** A copy in which a change that was applied, and all applied after it, are taken back. What was written by hand
    * since then stays: only the journal of changes is turned back, not the clock.
    */
  def before(root: Path, change: String, into: Path = usual): Either[String, Path] =
    val made = ChangeSets.made(root)
    val from = made.indexWhere(_.id == change)
    if from < 0 then Left("That change is not in the journal of changes any more")
    else
      make(root, "before-" + change, into).flatMap { copy =>
        val journal = copy.resolve(".aivrelon").resolve("journal")
        Try {
          Files.createDirectories(journal)
          made.drop(from).foreach(one =>
            Files.copy(
              root.resolve(".aivrelon").resolve("journal").resolve(one.id + ".json"),
              journal.resolve(one.id + ".json")
            )
          )
        }.toEither.left.map { problem => delete(copy, into); Problems.text(problem) }.flatMap { _ =>
          made.drop(from).reverse.foldLeft[Either[String, Unit]](Right(()))((done, one) =>
            done.flatMap(_ => ChangeSets.undo(copy, one.id))
          ).map(_ => copy)
            .left.map { problem =>
              delete(copy, into); "The files were changed since, so that state cannot be rebuilt: " + problem
            }
        }
      }

  def list(into: Path = usual): Vector[Path] =
    Try(scala.util.Using.resource(Files.list(into))(found =>
      scala.jdk.CollectionConverters.IteratorHasAsScala(found.iterator).asScala.toVector
    ))
      .getOrElse(Vector.empty).filter(Files.isDirectory(_, LinkOption.NOFOLLOW_LINKS)).sortBy(_.getFileName.toString)

  /** Removes what battles left behind, for instance when the program was closed while their window was open. A day is
    * waited, so that a battle of another window keeps its copies.
    */
  def forgetBattles(into: Path = usual, now: Long = System.currentTimeMillis()): Unit =
    list(into).filter(copy =>
      !inUse.contains(copy) && copy.getFileName.toString.startsWith("battle-") &&
        Try(Files.getLastModifiedTime(copy).toMillis < now - 24L * 60 * 60 * 1000).getOrElse(false)
    )
      .foreach(copy => Try(delete(copy, into)))

  /** Held while a window shows a copy, so that another window or program does not delete it under the person. */
  private def mark(copy: Path): Path = copy.resolveSibling(copy.getFileName.toString + ".open")
  private def channel(at: Path) =
    // A shared lock needs a channel that can read: on one that only writes it fails, and nothing was held.
    java.nio.channels.FileChannel.open(at, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE)
  def hold(folder: Path, into: Path = usual): Option[AutoCloseable] =
    Try(folder.toRealPath()).toOption.filter(copy =>
      Try(copy.getParent == into.toRealPath()).getOrElse(false)
    ).flatMap { copy =>
      Try(channel(mark(copy))).toOption.flatMap { held =>
        // Shared by every window that shows it.
        Try(held.tryLock(0, Long.MaxValue, true)).toOption.flatMap(Option(_)) match
          case Some(_) => Some(held: AutoCloseable)
          case None    =>
            Try(held.close())
            None
      }
    }
  private def shown(copy: Path): Boolean = Files.exists(mark(copy)) && Try {
    scala.util.Using.resource(channel(mark(copy))) { free =>
      val lock = free.tryLock()
      if lock != null then lock.release()
      lock == null
    }
    // Held by this same program.
  }.getOrElse(true)

  /** The copies made from the journal window: nothing removes them but the person. */
  def kept(into: Path = usual, except: Path): Vector[Path] =
    val open = Try(except.toRealPath()).getOrElse(except)
    list(into).filter(copy =>
      (copy.getFileName.toString.startsWith("copy-") || copy.getFileName.toString.startsWith("before-")) &&
        !shown(copy) && Try(copy.toRealPath() != open).getOrElse(false)
    )

  /** Removes a copy, and only a folder that stands among the copies. Links in it are removed, never followed. */
  def delete(copy: Path, into: Path = usual): Unit =
    if copy.toAbsolutePath.normalize.getParent == into.toAbsolutePath.normalize &&
      Files.isDirectory(copy, LinkOption.NOFOLLOW_LINKS)
    then
      Files.walkFileTree(
        copy,
        new SimpleFileVisitor[Path]:
          override def visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult = {
            Files.delete(file); FileVisitResult.CONTINUE
          }
          override def postVisitDirectory(folder: Path, problem: java.io.IOException): FileVisitResult = {
            Files.delete(folder); FileVisitResult.CONTINUE
          }
      )
      Problems.ignore("A mark that stays only keeps an old copy one day longer")(Files.deleteIfExists(mark(copy)))
      inUse.remove(copy)
      ()
