//> using scala 3
//> using jvm 25
// Puts the OpenTelemetry Java agent into .tools/otel, for the test of the Live Backend Map with a real program. It is
// large and is no part of aivrelon, so it is not kept in Git.
import java.net.URI
import java.nio.file.{Files, Path, StandardCopyOption}
import java.security.MessageDigest

@main def fetchOtel(): Unit =
  val version = "2.34.0"
  val sha256 = "da44154cea128257779c8a782b9651fd7c0c6aa177cd3810f9a867ac8509555d"
  val target = Path.of(".tools", "otel", "opentelemetry-javaagent.jar")
  def sum(file: Path) =
    MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)).map(byte => f"${byte & 0xff}%02x").mkString
  if !Files.isRegularFile(target) || sum(target) != sha256 then
    println(s"Downloading the OpenTelemetry Java agent $version (27 MB) from repo1.maven.org")
    Files.createDirectories(target.getParent)
    val part = Files.createTempFile(target.getParent, "otel", ".part")
    val address =
      s"https://repo1.maven.org/maven2/io/opentelemetry/javaagent/opentelemetry-javaagent/$version/opentelemetry-javaagent-$version.jar"
    scala.util.Using.resource(URI.create(address).toURL.openStream())(Files.copy(
      _,
      part,
      StandardCopyOption.REPLACE_EXISTING
    ))
    if sum(part) != sha256 then
      Files.delete(part)
      sys.error("The checksum of the agent does not match. Nothing was installed.")
    Files.move(part, target, StandardCopyOption.REPLACE_EXISTING)
  println(target)
