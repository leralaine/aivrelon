package forge

import java.nio.file.{Files, Path, Paths}
import scala.util.Try

enum InstallResource(val title: String, val id: String):
  case Jdk25 extends InstallResource("JDK 25 (Temurin)", "jdk-25")
  case Jdk21 extends InstallResource("JDK 21 (Temurin)", "jdk-21")
  case GoSdk extends InstallResource("Go 1.27", "go-1.27")
  case KotlinSdk extends InstallResource("Kotlin 2.5 compiler", "kotlin-2.5")
  case PythonSdk extends InstallResource("Python 3.15 via uv", "python-3.15")
  case RustSdk extends InstallResource("Rust stable via rustup", "rust-stable")
  case XcodeTools extends InstallResource("Swift / C++ Xcode toolchain", "xcode-tools")

  override def toString: String = title

object DownloadService:
  private val coordinate = "^[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+$".r

  def validCoordinate(value: String): Boolean =
    value != null && coordinate.matches(value.trim)

  def prepareTarget(target: Path): Either[String, Path] =
    if target == null then Left("Choose an installation directory")
    else
      val normalized = target.toAbsolutePath.normalize()
      if normalized.getParent == null then Left("Choose a dedicated directory, not a filesystem root")
      else Try(Files.createDirectories(normalized)).toEither.left.map(_.getMessage).map(_ => normalized)

  def resourceDirectory(resource: InstallResource, target: Path): Path =
    target.toAbsolutePath.normalize().resolve(resource.id).normalize()

  def libraryCommand(scalaCli: Path, value: String): Either[String, Seq[String]] =
    if !validCoordinate(value) then Left("Use Maven coordinates: group:artifact:version")
    else
      Right(Seq(
        scalaCli.toString,
        "--power",
        "run",
        "--dep",
        value.trim,
        "-e",
        "println(\"Dependency ready\")",
        "--jvm",
        "system",
        "--server=false"
      ))

  def steps(resource: InstallResource, target: Path, scalaCli: Path): Either[String, Vector[Seq[String]]] =
    val directory = resourceDirectory(resource, target)
    val archive = target.resolve(resource.id + ".archive")
    def download(url: String): Seq[String] = Seq("curl", "-fL", url, "-o", archive.toString)
    def unpackTar: Seq[String] = Seq("tar", "-xzf", archive.toString, "-C", directory.toString, "--strip-components=1")
    resource match
      case InstallResource.Jdk25 => Right(Vector(
          download("https://api.adoptium.net/v3/binary/latest/25/ga/mac/aarch64/jdk/hotspot/normal/eclipse"),
          unpackTar
        ))
      case InstallResource.Jdk21 => Right(Vector(
          download("https://api.adoptium.net/v3/binary/latest/21/ga/mac/aarch64/jdk/hotspot/normal/eclipse"),
          unpackTar
        ))
      case InstallResource.GoSdk => Right(Vector(
          download("https://go.dev/dl/go1.27.5.darwin-arm64.tar.gz"),
          unpackTar
        ))
      case InstallResource.KotlinSdk => Right(Vector(
          download("https://github.com/JetBrains/kotlin/releases/download/v2.5.0/kotlin-compiler-2.5.0.zip"),
          Seq("unzip", "-q", archive.toString, "-d", directory.toString)
        ))
      case InstallResource.PythonSdk =>
        locateExecutable("uv") match
          case None     => Left("uv is required for managed Python installation: https://docs.astral.sh/uv/")
          case Some(uv) => Right(Vector(Seq(uv, "python", "install", "3.15", "--install-dir", directory.toString)))
      case InstallResource.RustSdk => Right(Vector(
          download("https://sh.rustup.rs"),
          Seq("chmod", "+x", archive.toString),
          Seq(archive.toString, "-y", "--no-modify-path", "--profile", "minimal", "--default-toolchain", "stable")
        ))
      case InstallResource.XcodeTools => Right(Vector(Seq("xcode-select", "--install")))

  def environment(resource: InstallResource, target: Path): Map[String, String] = resource match
    case InstallResource.RustSdk =>
      val directory = resourceDirectory(resource, target)
      Map(
        "RUSTUP_HOME" -> directory.resolve("rustup").toString,
        "CARGO_HOME" -> directory.resolve("cargo").toString
      )
    case _ => Map.empty

  def libraryEnvironment(target: Path): Map[String, String] =
    Map("COURSIER_CACHE" -> target.toAbsolutePath.normalize().resolve("maven-cache").toString)

  def xcodeToolchainInstalled: Boolean =
    Files.isExecutable(Paths.get("/usr/bin/swiftc")) ||
      Files.isDirectory(Paths.get("/Library/Developer/CommandLineTools"))

  def locateExecutable(name: String): Option[String] =
    (Option(System.getenv("PATH")).getOrElse("").split(java.io.File.pathSeparator).toSeq.filter(_.nonEmpty).map(dir =>
      Paths.get(dir, name)
    ) ++
      Seq(Paths.get("/opt/homebrew/bin", name), Paths.get(sys.props("user.home"), ".local", "bin", name)))
      .find(Files.isExecutable(_)).map(_.toString)
