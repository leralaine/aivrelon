package forge

import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import java.util.prefs.Preferences
import scala.collection.mutable
import scala.util.Try
import scala.jdk.CollectionConverters.*

final class ProjectHistory(prefs: Preferences):
  def entries: Vector[Path] = Vector.tabulate(10)(i => prefs.get("recent." + i, ""))
    .filter(_.nonEmpty).flatMap(raw => Try(Path.of(raw)).toOption).distinct
  private def save(paths: Vector[Path]): Unit =
    (0 until 10).foreach { i =>
      val key = "recent." + i
      if i < paths.size then prefs.put(key, paths(i).toString) else prefs.remove(key)
    }
    prefs.flush()
  def touch(dir: Path): Unit =
    if Files.isDirectory(dir) then save((dir.toRealPath() +: entries).distinct.take(10))
  def forget(path: Path): Unit = save(entries.filterNot(_ == path))
  def clear(): Unit = save(Vector.empty)

final class Project(
  val root: Path,
  val files: Vector[SourceFile],
  known: Map[SourceFile, Path],
  val truncated: Boolean,
  val others: Vector[String] = Vector.empty
):
  private val saved = mutable.Map.empty[SourceFile, String]
  private var all = known

  /** Hears what a file had, just before a save replaces it. */
  var remember: (Path, String) => Unit = (_, _) => ()

  /** `files` are the code of the project. `paths` also has every other file that was opened. */
  def paths: Map[SourceFile, Path] = all

  /** Any file of the project, also one that is not code: hidden, a setting, a built one. */
  def at(path: Path): Either[String, SourceFile] =
    all.collectFirst { case (file, found) if found == path => file }.map(Right(_)).getOrElse {
      if !path.startsWith(root) || !Files.isRegularFile(path) || Try(path.toRealPath() != path).getOrElse(true) then
        Left("This is a link or not a file of the project.")
      else
        val name = root.relativize(path).toString.replace(java.io.File.separatorChar, '/')
        val extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase
        val file = SourceFile(name, Language.of(extension).getOrElse(Language.Text), "")
        all += file -> path
        Right(file)
    }
  private def checked(file: SourceFile, most: Long): Path =
    val path = paths(file)
    require(path.toRealPath() == path && path.startsWith(root) && Files.isRegularFile(path), "File moved or replaced")
    require(Files.size(path) <= most, s"File exceeds ${most / (1024 * 1024)} MiB")
    path
  def load(file: SourceFile): Unit =
    if !saved.contains(file) then
      val content = Files.readString(checked(file, Project.largestOpened))
      require(!content.contains(0.toChar), "Binary file")
      saved(file) = content
      file.code = Project.shown(content)

  /** The text on disk, without opening the file. */
  def peek(file: SourceFile): String =
    val content = Files.readString(checked(file, Project.largestScanned))
    require(!content.contains(0.toChar), "Binary file")
    Project.shown(content)

  /** What the editor showed of the saved text, so that asking about every tab at every key does not build it again. */
  private val asShown = scala.collection.concurrent.TrieMap.empty[SourceFile, (String, String)]
  private def shownSaved(file: SourceFile): Option[String] = saved.get(file).map { content =>
    asShown.get(file).filter(_._1 eq content).map(_._2).getOrElse {
      val shown = Project.shown(content)
      asShown(file) = content -> shown
      shown
    }
  }
  def dirty(file: SourceFile): Boolean =
    shownSaved(file).exists(_ != file.code)
  def modified: Vector[SourceFile] = saved.keysIterator.filter(dirty).toVector

  /** What the file had when it was read or saved last, as the editor shows it. */
  def original(file: SourceFile): Option[String] = shownSaved(file)

  /** Fails when the file was changed on disk since it was read. */
  def unchanged(file: SourceFile): Unit =
    saved.get(file).foreach(known =>
      require(
        Files.readString(checked(file, Project.largestOpened)) == known,
        "File changed outside aivrelon: " + file.name
      )
    )

  /** The text the editor holds, also an empty one; None when the file is not loaded. */
  def loaded(file: SourceFile): Option[String] = Option.when(saved.contains(file))(file.code)
  def save(file: SourceFile): Unit =
    if dirty(file) then
      val path = checked(file, Project.largestOpened)
      val original = saved(file)
      require(Files.readString(path) == original, "File changed outside aivrelon. Copy your edits before reopening.")
      saved(file) = write(path, original, file.code)

  /** Changes a file the editor does not hold, only if it still has the text `before`. May run beside the window. */
  def rewrite(file: SourceFile, before: String, after: String): Unit =
    val path = checked(file, Project.largestOpened)
    val original = Files.readString(path)
    require(Project.shown(original) == before, "File changed in the meantime")
    write(path, original, after)

  /** Replaces the file in one step and returns what it has now. */
  private def write(path: Path, original: String, code: String): String =
    // .editorconfig says how lines end; without it they stay as the file had them.
    val ending = EditorConfig.of(path).endOfLine.getOrElse(if original.contains("\r\n") then "\r\n"
    else if original.contains('\r') then "\r" else "\n")
    val updated = (if original.startsWith(Project.mark) then Project.mark else "") +
      (if ending == "\n" then code else code.replace("\n", ending))
    remember(path, original)
    val temp = Files.createTempFile(path.getParent, ".aivrelon-", ".tmp")
    try
      if !PlatformTools.windows then Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(path))
      Files.writeString(temp, updated)
      Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
      updated
    finally Files.deleteIfExists(temp)
  def release(file: SourceFile): Unit =
    saved.remove(file)
    file.code = ""

object Project:
  /** Windows programs like to begin a file with it. It is kept but never shown. */
  private val mark = "\ufeff"
  private def shown(content: String): String = content.stripPrefix(mark).replace("\r\n", "\n").replace('\r', '\n')
  private val ignored =
    Set("node_modules", "target", "build", "out", "dist", "__pycache__", "vendor", "Pods", "DerivedData")

  /** Caches and downloaded tools in hidden folders: they can hold many thousands of files that are not the project. */
  private val caches = Set(
    ".git",
    ".venv",
    ".tools",
    ".gradle",
    ".scala-build",
    ".bsp",
    ".metals",
    ".bloop",
    ".mypy_cache",
    ".pytest_cache",
    ".ruff_cache",
    ".tox",
    ".next",
    ".angular",
    ".cache"
  )

  /** Search and the analyzer read files up to this size. */
  val largestScanned: Long = 1024 * 1024

  /** The editor opens files up to this size; above `plainFrom` characters it shows them as plain text. */
  val largestOpened: Long = 8 * 1024 * 1024
  val plainFrom = 1_000_000
  val mostFiles = 20_000
  private val text = Set(
    "md",
    "txt",
    "xml",
    "yml",
    "yaml",
    "properties",
    "toml",
    "scala",
    "sbt",
    "gradle",
    "sql",
    "sh",
    "conf",
    "ini",
    "csv",
    "rb",
    "php",
    "c",
    "csproj",
    "fsproj",
    "vbproj",
    "sln",
    "slnx",
    "props",
    "targets",
    "config",
    "resx",
    "fs",
    "vb",
    "xaml",
    "axaml",
    "dart",
    "proto",
    "graphql",
    "lock",
    "http",
    "rest"
  )

  /** Extensions of languages that plugins added. */
  @volatile var added = Set.empty[String]
  private def language(name: String): Option[Language] =
    val ext = name.split("\\.").last.toLowerCase
    Language.of(ext).orElse {
      if text.contains(ext) || added(ext) || Set("Dockerfile", "Makefile", "LICENSE", "README").contains(name) then
        Some(Language.Text)
      else None
    }

  /** Makes an empty file and returns its path inside the project. Nothing outside the project and nothing that exists
    * is touched.
    */
  def create(root: Path, name: String): Either[String, String] =
    val parts = name.trim.split("/", -1).toVector
    if parts.exists(part =>
        part.isBlank || part.startsWith(".") || part.endsWith(".") ||
          part.exists(char => char < ' ' || "\\:*?\"<>|".contains(char))
      )
    then
      Left("Use a simple name, for example src/Main.java.")
    else
      val target = parts.foldLeft(root)(_.resolve(_))
      val existing = Iterator.iterate(target.getParent)(_.getParent).find(Files.exists(_)).get
      if !existing.toRealPath().startsWith(root.toRealPath()) then Left("This folder is outside the project.")
      else if Files.exists(target, LinkOption.NOFOLLOW_LINKS) then Left(s"\"$name\" exists already.")
      else
        Try {
          Files.createDirectories(target.getParent)
          Files.createFile(target)
          parts.mkString("/")
        }.toEither.left.map(error => "The file cannot be created: " + error.getMessage)

  /** Only beside a .NET project are these folders surely made by a build. */
  private def dotnet(folder: Path): Boolean = Try(scala.util.Using.resource(Files.newDirectoryStream(
    folder,
    "*.{csproj,fsproj,vbproj}"
  ))(_.iterator.hasNext)).getOrElse(false)
  def scan(folder: Path): Project =
    val root = folder.toRealPath()
    require(Files.isDirectory(root) && Files.isReadable(root), "Cannot open directory")
    val found = mutable.ArrayBuffer.empty[(SourceFile, Path)]
    val others = mutable.ArrayBuffer.empty[String]
    var truncated = false
    // The rules that hold in each folder on the way down.
    val rules = mutable.Map.empty[Path, Ignore]
    def inProject(path: Path) = root.relativize(path).toString.replace(java.io.File.separatorChar, '/')
    Files.walkFileTree(
      root,
      new SimpleFileVisitor[Path] {
        override def preVisitDirectory(path: Path, attrs: BasicFileAttributes): FileVisitResult =
          val n = path.getFileName
          // What programs make is seen in the tree, and left out of search and analysis.
          val above = if path == root then Ignore.none else rules.getOrElse(path.getParent, Ignore.none)
          if path != root &&
            (caches(n.toString) || ignored(n.toString) || Set("bin", "obj")(n.toString) && dotnet(path.getParent) ||
              above(inProject(path), folder = true))
          then FileVisitResult.SKIP_SUBTREE
          else
            rules(path) = above.with_(path, if path == root then "" else inProject(path))
            FileVisitResult.CONTINUE
        override def visitFileFailed(path: Path, e: java.io.IOException): FileVisitResult =
          if path == root then throw e
          FileVisitResult.CONTINUE
        override def visitFile(path: Path, attrs: BasicFileAttributes): FileVisitResult =
          val name = path.getFileName.toString
          val inside = inProject(path)
          if attrs.isRegularFile && !rules.getOrElse(path.getParent, Ignore.none)(inside, folder = false) then
            language(name).filterNot(_ => inside.startsWith(".") || inside.contains("/.")) match
              case Some(l) => found += ((SourceFile(inside, l, ""), path))
              case None    => if others.size < mostFiles then others += inside
          if found.size >= mostFiles then
            truncated = true
            FileVisitResult.TERMINATE
          else FileVisitResult.CONTINUE
      }
    )
    new Project(root, found.iterator.map(_._1).toVector.sortBy(_.name), found.toMap, truncated, others.toVector.sorted)

  /** Everything inside a folder, the way it is on disk: folders first, then files, hidden ones too. */
  def list(folder: Path): Vector[(Path, Boolean)] =
    Try(
      scala.util.Using.resource(Files.newDirectoryStream(folder))(_.iterator.asScala.take(10000).toVector)
    ).getOrElse(Vector.empty)
      .map(path => path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
      .sortBy((path, isFolder) => (!isFolder, path.getFileName.toString.toLowerCase))
