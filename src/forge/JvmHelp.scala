package forge

import com.google.gson.{JsonElement, JsonObject}
import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.file.{Files, Path, StandardCopyOption}
import java.security.MessageDigest
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}
import CodeServer.obj

/** Java and Kotlin are understood by two programs that aivrelon downloads for itself when asked: the Java server of
  * Eclipse and the Kotlin server of JetBrains. Each file is pinned by its version and checksum.
  */
object JvmHelp:
  /** `megabytes` is the size of the download. */
  case class Package(title: String, folder: String, url: String, sha256: String, megabytes: Int)

  val javaServer: Package = Package(
    "Java code help (Eclipse JDT Language Server 1.64.0)",
    "java-server",
    "https://download.eclipse.org/jdtls/milestones/1.64.0/jdt-language-server-1.64.0-202612071418.tar.gz",
    "3621cbc4649c676873676bfde8bcf07bf3ed08da19e04bd98ab8aff5debdf6fd",
    51
  )

  private val kotlinBuild = "271.6135.0"
  def kotlin(
    windows: Boolean = PlatformTools.windows,
    mac: Boolean = PlatformTools.mac,
    arm: Boolean = System.getProperty("os.arch") == "aarch64"
  ): Package =
    val (ending, sha) = (mac, windows, arm) match
      case (true, _, true)  => "-aarch64.sit" -> "12292300886d9c796b7fa85aebf9d20ad48817777f5e236c287f0a3bb092cb9e"
      case (true, _, false) => ".sit" -> "cce783ac0fc597393cbe50b5fc932be447ce08416f7e128ab966d55b3bf9cc5f"
      case (_, true, true)  => "-aarch64.win.zip" -> "22b2c3b8dd9138a012c5ffdf252f8d867dd0e08d4e3c9b36f04f2a5a7be13f9b"
      case (_, true, false) => ".win.zip" -> "2f64aa45b87fc5defde63ca67c1bd63eda582a4b2c352f39901201ebc6316e0f"
      case (_, _, true)     => "-aarch64.tar.gz" -> "275753f169c46c596d09caae44858077b625a57e164ddea5273441b7fd783353"
      case (_, _, false)    => ".tar.gz" -> "e0407b58bd94622dad6ceb8752cb146b970fdaa12ee6ea8d34d36a1b1f9fd08d"
    Package(
      s"Kotlin code help (Kotlin Language Server $kotlinBuild by JetBrains, alpha)",
      "kotlin-server",
      s"https://download.jetbrains.com/language-server/kotlin-server/$kotlinBuild/kotlin-server-$kotlinBuild$ending",
      sha,
      371
    )

  def home: Path = Path.of(System.getProperty("user.home"), ".aivrelon")

  /** The program that starts the server, looked for inside of what was unpacked. */
  private def find(folder: Path, test: Path => Boolean): Option[Path] =
    if !Files.isDirectory(folder) then None
    else
      Try(Using.resource(Files.walk(folder, 3))(_.iterator.asScala.find(path =>
        Files.isRegularFile(path) && test(path)
      ))).toOption.flatten
  def javaLauncher(base: Path = home): Option[Path] =
    find(
      base.resolve(javaServer.folder),
      path => path.getFileName.toString.matches("org\\.eclipse\\.equinox\\.launcher_.*\\.jar")
    )
  def kotlinLauncher(base: Path = home): Option[Path] =
    find(
      base.resolve("kotlin-server"),
      path =>
        path.getFileName.toString == (if PlatformTools.windows then "intellij-server.exe" else "intellij-server") &&
          path.getParent.getFileName.toString == "bin"
    )
  def javaInstalled(base: Path = home): Boolean = javaLauncher(base).nonEmpty
  def kotlinInstalled(base: Path = home): Boolean = kotlinLauncher(base).nonEmpty

  private def fetch(url: String, target: Path, progress: Long => Unit): Unit =
    val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
    try
      val response =
        client.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofInputStream())
      if response.statusCode != 200 then throw java.io.IOException(s"The server answered ${response.statusCode}")
      Using.resources(response.body, Files.newOutputStream(target)) { (in, out) =>
        val buffer = new Array[Byte](1 << 16)
        var done = 0L
        var read = in.read(buffer)
        while read >= 0 do
          out.write(buffer, 0, read)
          done += read
          progress(done)
          read = in.read(buffer)
      }
    finally client.close()

  def checksum(file: Path): String =
    val digest = MessageDigest.getInstance("SHA-256")
    Using.resource(Files.newInputStream(file)) { stream =>
      val buffer = new Array[Byte](1 << 16)
      Iterator.continually(stream.read(buffer)).takeWhile(_ >= 0).foreach(digest.update(buffer, 0, _))
    }
    java.util.HexFormat.of().formatHex(digest.digest())

  private def delete(folder: Path): Unit =
    if Files.exists(folder) then
      Using.resource(Files.walk(folder))(_.iterator.asScala.toVector.reverse.foreach(Files.delete))

  private[forge] def replace(fresh: Path, target: Path, aside: Path): Unit =
    val had = Files.exists(target)
    if had then Files.move(target, aside, StandardCopyOption.ATOMIC_MOVE)
    try Files.move(fresh, target, StandardCopyOption.ATOMIC_MOVE)
    catch
      case error: Exception =>
        if had then Files.move(aside, target, StandardCopyOption.ATOMIC_MOVE)
        throw error

  /** Downloads, checks and unpacks beside the old copy, which goes only when the new one is whole. Never on the thread
    * of the window.
    */
  def install(
    wanted: Package,
    say: String => Unit,
    base: Path = home,
    download: (String, Path, Long => Unit) => Unit = fetch
  ): Unit =
    Files.createDirectories(base)
    val work = Files.createTempDirectory(base, "download-")
    try
      val archive = work.resolve("archive")
      var shown = -1L
      say(s"Downloading ${wanted.title}…")
      download(
        wanted.url,
        archive,
        done =>
          if done / (5L << 20) != shown then
            shown = done / (5L << 20)
            say(s"Downloading ${wanted.title}: ${done >> 20} of ${wanted.megabytes} MB")
      )
      if checksum(archive) != wanted.sha256 then
        throw java.io.IOException("The downloaded file is not the one that was published; nothing was installed")
      say(s"Unpacking ${wanted.title}…")
      val unpacked = Files.createDirectory(work.resolve("files"))
      // The tar of macOS and Windows also reads zip files, which the archives for them are.
      val result = ToolRun(Vector("tar", "-xf", archive.toString, "-C", unpacked.toString), work).result()
      if result.exit != 0 then throw java.io.IOException("Cannot unpack: " + result.output.take(300))
      val target = base.resolve(wanted.folder)
      replace(unpacked, target, work.resolve("old"))
      say(s"${wanted.title} is installed")
    finally Problems.ignore("A temporary folder that stays is emptied by the system")(delete(work))

  /** A folder of notes of its own for every project, as both programs want. */
  private def notes(name: String, root: Path, base: Path): Path =
    base.resolve(name).resolve(java.util.HexFormat.of().formatHex(MessageDigest.getInstance(
      "SHA-256"
    ).digest(root.toString.getBytes("UTF-8"))).take(16))

  /** The server needs the newest Java, and the one aivrelon itself runs on always is. */
  private def ownJava: String =
    Path.of(System.getProperty("java.home"), "bin", if PlatformTools.windows then "java.exe" else "java").toString

  /** A build of the project is code that the server runs while it reads the project. */
  def hasBuild(root: Path): Boolean =
    Vector("pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts").exists(name =>
      Files.isRegularFile(root.resolve(name))
    )

  /** The folders where the packages of a project without a build begin, from `package` lines: `src/shop/Cart.java` of
    * package `shop` gives `src`. Without them the server takes every folder for a root and calls each package wrong.
    */
  def sourceRoots(root: Path): Vector[String] =
    val skipped = Set("target", "build", "out", "node_modules")
    val found = scala.collection.mutable.LinkedHashSet.empty[String]
    var left = 2000
    def walk(folder: Path, depth: Int): Unit = if depth < 12 && left > 0 then
      Try(Using.resource(Files.list(folder))(_.iterator.asScala.toVector)).getOrElse(Vector.empty).foreach { path =>
        val name = path.getFileName.toString
        if Files.isDirectory(path) then
          if !name.startsWith(".") && !skipped(name) then walk(path, depth + 1)
        else if name.endsWith(".java") && left > 0 then
          left -= 1
          Try(Using.resource(Files.newInputStream(path))(stream => String(stream.readNBytes(8192), "UTF-8"))).foreach {
            text =>
              val parts = "(?m)^\\s*package\\s+([\\w.]+)\\s*;".r.findFirstMatchIn(
                text
              ).fold(Vector.empty[String])(_.group(1).split('.').toVector)
              val around = root.relativize(path.getParent).iterator.asScala.map(_.toString).toVector.filter(_.nonEmpty)
              if around.endsWith(parts) then found += around.dropRight(parts.size).mkString("/")
          }
      }
    walk(root, 0)
    found.toVector

  /** What the server is told before it reads a project that has no build to say it. */
  def javaOptions(root: Path): JsonObject =
    val roots = if hasBuild(root) then Vector.empty else sourceRoots(root)
    if roots.isEmpty then JsonObject()
    else obj("settings" -> obj("java" -> obj("project" -> obj("sourcePaths" -> roots))))

  def javaCommand(launcher: Path, root: Path, program: String, base: Path = home): Vector[String] =
    val server = launcher.getParent.getParent
    val arm = System.getProperty("os.arch") == "aarch64"
    val config =
      (if PlatformTools.windows then "config_win" else if PlatformTools.mac then "config_mac" else "config_linux") +
        (if arm && !PlatformTools.windows then "_arm" else "")
    Vector(
      program,
      "-Declipse.application=org.eclipse.jdt.ls.core.id1",
      "-Dosgi.bundles.defaultStartLevel=4",
      "-Declipse.product=org.eclipse.jdt.ls.core.product",
      "-Xmx1G",
      "--add-modules=ALL-SYSTEM",
      "--add-opens",
      "java.base/java.util=ALL-UNNAMED",
      "--add-opens",
      "java.base/java.lang=ALL-UNNAMED",
      "-jar",
      launcher.toString,
      "-configuration",
      server.resolve(config).toString,
      "-data",
      notes("java-server-notes", root, base).toString
    )

  def kotlinCommand(launcher: Path, root: Path, base: Path = home): Vector[String] =
    // Nothing about the person or the code is sent anywhere.
    Vector(
      launcher.toString,
      "--stdio",
      "--system-path=" + notes("kotlin-server-notes", root, base),
      "--data-sharing=none"
    )

  /** The Kotlin server reads a Maven project with a Maven that is installed. Without one in the PATH, the one inside
    * IntelliJ IDEA serves, the same way its Kotlin compiler does.
    */
  def mavenEnvironment(
    search: Seq[String] = PlatformTools.search,
    bundled: Path = Path.of("/Applications/IntelliJ IDEA.app/Contents/plugins/maven/lib/maven3")
  ): Map[String, String] =
    val name = if PlatformTools.windows then "mvn.cmd" else "mvn"
    val own = search.exists(folder => Files.isRegularFile(Path.of(folder, name)))
    val folders = if own || !Files.isRegularFile(bundled.resolve("bin").resolve(name)) then search
    else search :+ bundled.resolve("bin").toString
    Map("PATH" -> folders.mkString(java.io.File.pathSeparator)) ++
      (if folders.size > search.size then Map("MAVEN_HOME" -> bundled.toString) else Map.empty)

  /** The Kotlin server says no types and names of parameters unless it is told to. */
  private def kotlinSettings: JsonElement =
    obj("hints" -> obj(
      "parameters" -> true,
      "type" -> obj("variable" -> true, "property" -> true, "function" -> obj("return" -> true, "parameter" -> true))
    ))

  /** The Java server for a project, when it is installed. */
  def javaProgram(root: Path, base: Path = home): Option[HelpProgram] =
    javaLauncher(base).map(launcher =>
      program("Java server", () => javaCommand(launcher, root, ownJava, base), "java", root)
    )

  /** The Kotlin server for a project, when it is installed. */
  def kotlinProgram(root: Path, base: Path = home): Option[HelpProgram] =
    kotlinLauncher(base).map(launcher =>
      program("Kotlin server", () => kotlinCommand(launcher, root, base), "kotlin", root)
    )

  private def program(title: String, command: () => Vector[String], id: String, root: Path): HelpProgram =
    HelpProgram(
      s"$id $root",
      title,
      hasBuild(root),
      () =>
        Try(LanguageServer(
          command(),
          root,
          _ => id,
          if id == "java" then javaOptions(root) else JsonObject(),
          environment = if id == "kotlin" then mavenEnvironment() else Map.empty,
          settings = if id == "kotlin" then Map("jetbrains.kotlin" -> kotlinSettings) else Map.empty
        )).toEither.left.map(error => s"The $title did not start: " + Problems.text(error))
    )
