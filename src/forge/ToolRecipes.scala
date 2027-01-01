package forge

import com.google.gson.{JsonElement, JsonObject, JsonParser}
import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.file.{Files, Path, StandardOpenOption}
import java.time.Duration
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** The system and the processor a download is for. */
case class Platform(system: AiSetup.System, arm: Boolean):
  def words: String =
    val name = system match
      case AiSetup.System.Mac     => "macOS"
      case AiSetup.System.Windows => "Windows"
      case AiSetup.System.Linux   => "Linux"
    name + (if arm then " on Arm" else " on x64")
  def windows: Boolean = system == AiSetup.System.Windows
  def mac: Boolean = system == AiSetup.System.Mac

object Platform:
  def here: Platform =
    val arch = System.getProperty("os.arch").toLowerCase(java.util.Locale.ROOT)
    Platform(AiSetup.here, arch == "aarch64" || arch == "arm64")

/** A digest its maker publishes for a file. */
case class Digest(algorithm: String, hex: String):
  def words: String = s"$algorithm $hex"

  def matches(file: Path): Boolean =
    val digest = java.security.MessageDigest.getInstance(algorithm)
    Using.resource(Files.newInputStream(file)) { in =>
      val buffer = new Array[Byte](1 << 16)
      Iterator.continually(in.read(buffer)).takeWhile(_ >= 0).foreach(digest.update(buffer, 0, _))
    }
    java.util.HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(hex.trim)

object Digest:
  def sha256(hex: String): Digest = Digest("SHA-256", hex)
  def sha512(hex: String): Digest = Digest("SHA-512", hex)

/** One file of a maker for this computer. `kind` None is a program in one file, as rustup-init. */
case class Download(
  url: String,
  digest: Digest,
  kind: Option[Archives.Kind],
  version: String,
  size: Option[Long] = None,
  /** The name of the program that a single file or a gzip becomes. */
  program: String = "program"
)

/** What tools need from the network. Tests give their own, so no test downloads anything. */
trait ToolNetwork:
  /** The text at `url`: a list of versions, a file of digests. */
  def text(url: String): String

  /** Downloads `url` into `file`; more than `limit` bytes is a failure. `progress` hears the bytes so far. */
  def download(url: String, file: Path, limit: Long, progress: Long => Unit): Unit

object ToolNetwork:
  /** Only HTTPS: a digest read over plain HTTP proves nothing. */
  val web: ToolNetwork = new ToolNetwork:
    private def client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
      .connectTimeout(Duration.ofSeconds(20)).build()
    private def request(url: String) =
      if !url.startsWith("https://") then throw java.io.IOException("Only https addresses are used: " + url)
      HttpRequest.newBuilder(URI.create(url)).header("User-Agent", "aivrelon")
        .header("Accept", if url.startsWith("https://api.github.com/") then "application/vnd.github+json" else "*/*")
        .timeout(Duration.ofMinutes(30)).GET().build()
    def text(url: String): String =
      Using.resource(client) { http =>
        val response = http.send(request(url), HttpResponse.BodyHandlers.ofInputStream())
        if response.statusCode != 200 then throw java.io.IOException(s"$url answered ${response.statusCode}")
        Using.resource(response.body)(in =>
          String(in.readNBytes(8 * 1024 * 1024), java.nio.charset.StandardCharsets.UTF_8)
        )
      }
    def download(url: String, file: Path, limit: Long, progress: Long => Unit): Unit =
      Using.resource(client) { http =>
        val response = http.send(request(url), HttpResponse.BodyHandlers.ofInputStream())
        if response.statusCode != 200 then throw java.io.IOException(s"$url answered ${response.statusCode}")
        Using.resources(response.body, Files.newOutputStream(file, StandardOpenOption.CREATE_NEW)) { (in, out) =>
          val buffer = new Array[Byte](1 << 16)
          var done = 0L
          var read = in.read(buffer)
          while read >= 0 do
            done += read
            if done > limit then throw java.io.IOException(s"$url is larger than ${limit >> 20} MB")
            out.write(buffer, 0, read)
            progress(done)
            read = in.read(buffer)
        }
      }

/** How a tool comes into aivrelon's folder: the maker's list of versions, the file for this computer and where its
  * programs are once unpacked. A `*` in `bins` and `home` stands for the one folder an archive usually starts with.
  */
case class OwnRecipe(
  maker: String,
  /** The address of the maker's list, shown before anything is read from it. */
  list: String,
  resolve: (ToolNetwork, Platform) => Either[String, Download],
  bins: Platform => Vector[String],
  home: Platform => Option[String] = _ => None,
  environment: Map[String, String] = Map.empty,
  /** Commands that run after unpacking, with the folder of the tool. */
  after: (Path, Platform) => Vector[Vector[String]] = (_, _) => Vector.empty
)

/** The makers' lists of versions and files. Each answer is read as the maker writes it today; anything else is an error
  * that names the list, never a guess.
  */
object ToolRecipes:
  private def json(text: String): JsonElement = JsonParser.parseString(text)
  private def obj(element: JsonElement): JsonObject = element.getAsJsonObject
  private def list(element: JsonElement): Vector[JsonElement] = element.getAsJsonArray.asScala.toVector
  private def str(json: JsonObject, key: String): Option[String] =
    Option(json.get(key)).filter(_.isJsonPrimitive).map(_.getAsString)
  private def num(json: JsonObject, key: String): Option[Long] =
    Option(json.get(key)).filter(value => value.isJsonPrimitive && value.getAsJsonPrimitive.isNumber).map(_.getAsLong)
  private def read[A](what: String)(work: => Option[A]): Either[String, A] =
    Try(work).toOption.flatten.toRight(s"The list of $what does not name a file for this computer.")
  private def fetched[A](network: ToolNetwork, url: String)(work: String => Either[String, A]): Either[String, A] =
    Try(network.text(url)).toEither.left.map(error => s"$url cannot be read: ${Problems.text(error)}").flatMap(work)
  private val hexLength = Map("SHA-256" -> 64, "SHA-512" -> 128)
  private def valid(digest: Digest): Boolean =
    hexLength.get(digest.algorithm).contains(digest.hex.length) && digest.hex.forall(Character.digit(_, 16) >= 0)

  /** The lines of a `SHASUMS` file: digest, spaces, an optional `*` and the name. */
  def sums(text: String): Map[String, String] =
    text.linesIterator.flatMap(_.trim.split("\\s+", 2) match
      case Array(hex, name) => Some(name.stripPrefix("*").stripPrefix("./") -> hex.toLowerCase)
      case _                => None).toMap

  private def checked(download: Download): Either[String, Download] =
    Either.cond(valid(download.digest), download, s"The digest for ${download.url} is not valid.")

  // Eclipse Temurin from Adoptium.
  def jdkList(platform: Platform): String =
    val os = platform.system match
      case AiSetup.System.Mac     => "mac"
      case AiSetup.System.Windows => "windows"
      case AiSetup.System.Linux   => "linux"
    s"https://api.adoptium.net/v3/assets/latest/25/hotspot?architecture=${if platform.arm then "aarch64" else "x64"}" +
      s"&image_type=jdk&os=$os&vendor=eclipse"
  def jdk(text: String): Either[String, Download] = read("Adoptium") {
    list(json(text)).headOption.map(obj).flatMap { asset =>
      val file = obj(obj(asset.get("binary")).get("package"))
      for
        url <- str(file, "link")
        sha <- str(file, "checksum")
        kind <- Archives.Kind.of(url)
        version <-
          Option(asset.get("version")).map(obj).flatMap(str(_, "semver")).orElse(str(obj(asset), "release_name"))
      yield Download(url, Digest.sha256(sha), Some(kind), version, num(file, "size"))
    }
  }.flatMap(checked)
  val jdkRecipe: OwnRecipe = OwnRecipe(
    "Adoptium (Eclipse Temurin)",
    "https://api.adoptium.net",
    (network, platform) => fetched(network, jdkList(platform))(jdk),
    platform => Vector(if platform.mac then "*/Contents/Home/bin" else "*/bin"),
    platform => Some(if platform.mac then "*/Contents/Home" else "*")
  )

  // Node.js: the newest LTS of nodejs.org, its digest from SHASUMS256.txt.
  val nodeList = "https://nodejs.org/dist/index.json"
  def nodeFile(version: String, platform: Platform): String =
    val arch = if platform.arm then "arm64" else "x64"
    platform.system match
      case AiSetup.System.Mac     => s"node-$version-darwin-$arch.tar.gz"
      case AiSetup.System.Windows => s"node-$version-win-$arch.zip"
      case AiSetup.System.Linux   => s"node-$version-linux-$arch.tar.gz"
  def nodeVersion(text: String): Either[String, String] = read("nodejs.org") {
    list(json(text)).map(obj).find(entry =>
      Option(entry.get("lts")).exists(value => value.isJsonPrimitive && value.getAsJsonPrimitive.isString)
    ).flatMap(str(_, "version"))
  }
  def node(version: String, sums: String, platform: Platform): Either[String, Download] =
    val name = nodeFile(version, platform)
    ToolRecipes.sums(sums).get(name).toRight(s"SHASUMS256.txt of Node.js $version does not name $name.").map(hex =>
      Download(
        s"https://nodejs.org/dist/$version/$name",
        Digest.sha256(hex),
        Archives.Kind.of(name),
        version.stripPrefix("v")
      )
    ).flatMap(checked)
  val nodeRecipe: OwnRecipe = OwnRecipe(
    "nodejs.org",
    nodeList,
    (network, platform) =>
      fetched(network, nodeList)(nodeVersion).flatMap(version =>
        fetched(network, s"https://nodejs.org/dist/$version/SHASUMS256.txt")(node(version, _, platform))
      ),
    platform => Vector(if platform.windows then "*" else "*/bin")
  )

  // Go from go.dev: the newest stable version.
  val goList = "https://go.dev/dl/?mode=json"
  def go(text: String, platform: Platform): Either[String, Download] = read("go.dev") {
    val os = platform.system match
      case AiSetup.System.Mac     => "darwin"
      case AiSetup.System.Windows => "windows"
      case AiSetup.System.Linux   => "linux"
    list(json(text)).map(obj).find(entry => Option(entry.get("stable")).exists(_.getAsBoolean)).flatMap { release =>
      list(release.get("files")).map(obj).find(file =>
        str(file, "os").contains(os) && str(file, "arch").contains(if platform.arm then "arm64" else "amd64") &&
          str(file, "kind").contains("archive")
      ).flatMap(file =>
        for
          name <- str(file, "filename")
          sha <- str(file, "sha256")
          kind <- Archives.Kind.of(name)
        yield Download(
          s"https://go.dev/dl/$name",
          Digest.sha256(sha),
          Some(kind),
          str(release, "version").getOrElse(name).stripPrefix("go"),
          num(file, "size")
        )
      )
    }
  }.flatMap(checked)
  val goRecipe: OwnRecipe =
    OwnRecipe("go.dev", goList, (network, platform) => fetched(network, goList)(go(_, platform)), _ => Vector("go/bin"))

  // Python from python-build-standalone: the newest CPython 3 that installs as it is.
  val pythonList =
    "https://raw.githubusercontent.com/astral-sh/python-build-standalone/latest-release/latest-release.json"
  def pythonPrefix(text: String): Either[String, String] = read("python-build-standalone")(str(
    obj(json(text)),
    "asset_url_prefix"
  ).filter(_.startsWith("https://github.com/astral-sh/python-build-standalone/releases/download/")))
  def python(prefix: String, sums: String, platform: Platform): Either[String, Download] =
    val target = platform.system match
      case AiSetup.System.Mac     => if platform.arm then "aarch64-apple-darwin" else "x86_64-apple-darwin"
      case AiSetup.System.Windows => if platform.arm then "aarch64-pc-windows-msvc" else "x86_64-pc-windows-msvc"
      case AiSetup.System.Linux   => if platform.arm then "aarch64-unknown-linux-gnu" else "x86_64-unknown-linux-gnu"
    val pattern =
      ("cpython-(3\\.(\\d+)\\.(\\d+))\\+\\d+-" + java.util.regex.Pattern.quote(target) + "-install_only\\.tar\\.gz").r
    ToolRecipes.sums(sums).toVector.flatMap((name, hex) =>
      name match
        case pattern(version, minor, patch) => Some((minor.toInt, patch.toInt, version, name, hex))
        case _                              => None
    ).sortBy(found => (-found._1, -found._2)).headOption
      .toRight(s"SHA256SUMS of python-build-standalone names no CPython for ${platform.words}.")
      .map((_, _, version, name, hex) =>
        Download(prefix + "/" + name.replace("+", "%2B"), Digest.sha256(hex), Some(Archives.Kind.TarGz), version)
      ).flatMap(checked)
  val pythonRecipe: OwnRecipe = OwnRecipe(
    "python-build-standalone (Astral)",
    pythonList,
    (network, platform) =>
      fetched(network, pythonList)(pythonPrefix).flatMap(prefix =>
        fetched(network, prefix + "/SHA256SUMS")(python(prefix, _, platform))
      ),
    platform => Vector(if platform.windows then "python" else "python/bin")
  )

  // Gradle: the current version of services.gradle.org, with its digest.
  val gradleList = "https://services.gradle.org/versions/current"
  def gradle(text: String): Either[String, Download] = read("services.gradle.org") {
    val json = obj(ToolRecipes.json(text))
    for
      url <- str(json, "downloadUrl").filter(_.startsWith("https://services.gradle.org/distributions/"))
      sha <- str(json, "checksum")
      version <- str(json, "version")
    yield Download(url, Digest.sha256(sha), Some(Archives.Kind.Zip), version)
  }.flatMap(checked)
  val gradleRecipe: OwnRecipe = OwnRecipe(
    "services.gradle.org",
    gradleList,
    (network, _) => fetched(network, gradleList)(gradle),
    _ => Vector("*/bin")
  )

  // Maven from Maven Central: the newest version without a suffix, its SHA-512 beside it.
  val mavenList = "https://repo1.maven.org/maven2/org/apache/maven/apache-maven/maven-metadata.xml"
  def mavenVersion(text: String): Either[String, String] = read("Maven Central") {
    "<version>(\\d+\\.\\d+\\.\\d+)</version>".r.findAllMatchIn(text).map(_.group(1)).toVector
      .sortBy(_.split('.').map(_.toInt).toSeq)(using Ordering.Implicits.seqOrdering[Seq, Int]).lastOption
  }
  def mavenUrl(version: String): String =
    s"https://repo1.maven.org/maven2/org/apache/maven/apache-maven/$version/apache-maven-$version-bin.zip"
  def maven(version: String, sha512: String): Either[String, Download] =
    checked(Download(
      mavenUrl(version),
      Digest.sha512(sha512.trim.split("\\s+").head.toLowerCase),
      Some(Archives.Kind.Zip),
      version
    ))
  val mavenRecipe: OwnRecipe = OwnRecipe(
    "Maven Central",
    mavenList,
    (network, _) =>
      fetched(network, mavenList)(mavenVersion).flatMap(version =>
        fetched(network, mavenUrl(version) + ".sha512")(maven(version, _))
      ),
    _ => Vector("*/bin")
  )

  // .NET: the newest SDK of the newest long-term channel, its SHA-512 in the same list.
  val dotnetList = "https://builds.dotnet.microsoft.com/dotnet/release-metadata/releases-index.json"
  def dotnetChannel(text: String): Either[String, String] = read("builds.dotnet.microsoft.com") {
    list(obj(json(text)).get("releases-index")).map(obj).find(channel =>
      str(channel, "release-type").contains("lts") && str(channel, "support-phase").contains("active")
    ).flatMap(str(_, "releases.json")).filter(_.startsWith("https://"))
  }
  def dotnet(text: String, platform: Platform): Either[String, Download] = read("the .NET releases") {
    val rid =
      (platform.system match
        case AiSetup.System.Mac     => "osx"
        case AiSetup.System.Windows => "win"
        case AiSetup.System.Linux   => "linux"
      ) + (if platform.arm then "-arm64" else "-x64")
    val all = obj(json(text))
    val sdk = str(all, "latest-sdk")
    list(all.get("releases")).map(obj).flatMap(release =>
      Option(release.get("sdk")).map(obj).filter(one => str(one, "version") == sdk).toVector
    ).headOption.flatMap(one =>
      list(one.get("files")).map(obj).find(file =>
        str(file, "rid").contains(rid) &&
          str(file, "name").exists(name => name.endsWith(".tar.gz") || name.endsWith(".zip"))
      ).flatMap(file =>
        for
          url <- str(file, "url")
          hash <- str(file, "hash")
          kind <- Archives.Kind.of(url)
        yield Download(url, Digest.sha512(hash.toLowerCase), Some(kind), sdk.getOrElse(""))
      )
    )
  }.flatMap(checked)
  val dotnetRecipe: OwnRecipe = OwnRecipe(
    "Microsoft (.NET)",
    dotnetList,
    (network, platform) =>
      fetched(network, dotnetList)(dotnetChannel).flatMap(channel => fetched(network, channel)(dotnet(_, platform))),
    _ => Vector("."),
    environment = Map("DOTNET_ROOT" -> ".")
  )

  // Rust: rustup-init from static.rust-lang.org, which then brings the stable toolchain into the tool's folder.
  def rustTarget(platform: Platform): String = platform.system match
    case AiSetup.System.Mac     => if platform.arm then "aarch64-apple-darwin" else "x86_64-apple-darwin"
    case AiSetup.System.Windows => if platform.arm then "aarch64-pc-windows-msvc" else "x86_64-pc-windows-msvc"
    case AiSetup.System.Linux   => if platform.arm then "aarch64-unknown-linux-gnu" else "x86_64-unknown-linux-gnu"
  def rustInit(platform: Platform): String =
    s"https://static.rust-lang.org/rustup/dist/${rustTarget(platform)}/rustup-init${
        if platform.windows then ".exe" else ""
      }"
  def rust(text: String, platform: Platform): Either[String, Download] =
    val hex = text.trim.split("\\s+").headOption.getOrElse("").toLowerCase
    checked(Download(
      rustInit(platform),
      Digest.sha256(hex),
      None,
      "stable",
      program = if platform.windows then "rustup-init.exe" else "rustup-init"
    ))
  val rustRecipe: OwnRecipe = OwnRecipe(
    "rust-lang.org (rustup)",
    "https://static.rust-lang.org/rustup/dist/",
    (network, platform) => fetched(network, rustInit(platform) + ".sha256")(rust(_, platform)),
    _ => Vector("cargo/bin"),
    environment = Map("CARGO_HOME" -> "cargo", "RUSTUP_HOME" -> "rustup"),
    after = (folder, platform) =>
      Vector(Vector(
        folder.resolve(if platform.windows then "rustup-init.exe" else "rustup-init").toString,
        "-y",
        "--no-modify-path",
        "--profile",
        "minimal",
        "--default-toolchain",
        "stable"
      ))
  )

  // Releases on GitHub: the asset for this computer with the digest GitHub keeps for it.
  def githubList(repository: String): String = s"https://api.github.com/repos/$repository/releases/latest"
  def github(text: String, repository: String, name: scala.util.matching.Regex): Either[String, Download] =
    read(s"the releases of $repository") {
      val release = obj(json(text))
      list(release.get("assets")).map(obj).find(asset => str(asset, "name").exists(name.matches)).flatMap(asset =>
        for
          file <- str(asset, "name")
          url <- str(
            asset,
            "browser_download_url"
          ).filter(_.startsWith(s"https://github.com/$repository/releases/download/"))
          digest <- str(asset, "digest").filter(_.startsWith("sha256:")).map(_.stripPrefix("sha256:"))
        yield Download(
          url,
          Digest.sha256(digest),
          Archives.Kind.of(file),
          str(release, "tag_name").getOrElse("").stripPrefix("v"),
          num(asset, "size")
        )
      )
    }.flatMap(checked)
  private def githubRecipe(
    maker: String,
    repository: String,
    name: Platform => scala.util.matching.Regex,
    bins: Platform => Vector[String],
    program: String = "program"
  ) =
    OwnRecipe(
      maker,
      githubList(repository),
      (network, platform) =>
        fetched(network, githubList(repository))(github(_, repository, name(platform)).map(_.copy(program = program))),
      bins
    )
  val kotlinRecipe: OwnRecipe =
    githubRecipe(
      "JetBrains (GitHub releases)",
      "JetBrains/kotlin",
      _ => "kotlin-compiler-[\\d.]+\\.zip".r,
      _ => Vector("kotlinc/bin")
    )
  val scalaRecipe: OwnRecipe = githubRecipe(
    "VirtusLab (GitHub releases)",
    "VirtusLab/scala-cli",
    platform =>
      (platform.system, platform.arm) match
        case (AiSetup.System.Mac, true)    => "scala-cli-aarch64-apple-darwin\\.gz".r
        case (AiSetup.System.Mac, false)   => "scala-cli-x86_64-apple-darwin\\.gz".r
        case (AiSetup.System.Windows, _)   => "scala-cli-x86_64-pc-win32\\.zip".r
        case (AiSetup.System.Linux, true)  => "scala-cli-aarch64-pc-linux\\.gz".r
        case (AiSetup.System.Linux, false) => "scala-cli-x86_64-pc-linux\\.gz".r,
    _ => Vector("."),
    program = "scala-cli"
  )
  val cmakeRecipe: OwnRecipe = githubRecipe(
    "Kitware (GitHub releases)",
    "Kitware/CMake",
    platform =>
      (platform.system, platform.arm) match
        case (AiSetup.System.Mac, _)        => "cmake-[\\d.]+-macos-universal\\.tar\\.gz".r
        case (AiSetup.System.Windows, true) => "cmake-[\\d.]+-windows-arm64\\.zip".r
        case (AiSetup.System.Windows, _)    => "cmake-[\\d.]+-windows-x86_64\\.zip".r
        case (AiSetup.System.Linux, true)   => "cmake-[\\d.]+-linux-aarch64\\.tar\\.gz".r
        case (AiSetup.System.Linux, false)  => "cmake-[\\d.]+-linux-x86_64\\.tar\\.gz".r,
    platform => Vector(if platform.mac then "*/CMake.app/Contents/bin" else "*/bin")
  )

  /** A pack of aivrelon's own code, in the version this aivrelon fits, as packs.json names it. */
  def content(text: String, pack: ContentPack): Either[String, Download] =
    Try {
      list(json(text)).map(obj).find(entry =>
        str(entry, "kind").contains("pack") && str(entry, "id").contains(pack.id) &&
          str(entry, "version").contains(pack.version)
      ).map { entry =>
        val published = obj(entry.get("package"))
        val url = str(published, "url").getOrElse("")
        PluginCatalog.packageUrlProblem(url).toLeft(()).flatMap(_ =>
          str(published, "sha256").toRight(s"packs.json names no SHA-256 for $url.").map(sha =>
            Download(url, Digest.sha256(sha), Some(Archives.Kind.Package), pack.version, num(published, "size"))
          )
        )
      }.getOrElse(Left(
        s"packs.json has no ${pack.title} pack ${pack.version} yet: it is published when this version of aivrelon reaches main."
      ))
    }.toEither.left.map(_ => "packs.json cannot be read.").flatten.flatMap(checked)

  def contentRecipe(pack: ContentPack): OwnRecipe = OwnRecipe(
    "aivrelon (the release \"plugins\" of leralaine/aivrelon)",
    ContentPacks.catalog,
    (network, _) => fetched(network, ContentPacks.catalog)(content(_, pack)),
    _ => Vector.empty
  )

  /** A path with `*` for one folder, found inside `root`: the first folder in alphabetical order. */
  def locate(root: Path, pattern: String): Option[String] =
    pattern.split('/').filter(_.nonEmpty).foldLeft(Option(root)) { (at, part) =>
      at.flatMap(folder =>
        if part == "." then Some(folder)
        else if part == "*" then
          Try(Using.resource(Files.list(folder))(_.iterator.asScala.toVector)).getOrElse(Vector.empty)
            .filter(path => Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS))
            .sortBy(_.getFileName.toString).headOption
        else Some(folder.resolve(part)).filter(Files.isDirectory(_))
      )
    }.map(found => root.relativize(found).toString.replace('\\', '/')).map(path => if path.isEmpty then "." else path)
