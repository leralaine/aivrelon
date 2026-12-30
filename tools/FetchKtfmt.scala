//> using scala 3
//> using jvm 25
// Puts ktfmt with its own Kotlin compiler into the resources before a build. It is large, so it is not kept in Git.
import java.net.URI
import java.nio.file.{Files, Path, StandardCopyOption}
import java.security.MessageDigest

@main def fetchKtfmt(): Unit =
  val version = "0.64"
  val sha256 = "5b3d5286fd2defcc7dc8e28c21ddf156cc6b2d8682bdcd929ce4333e7a6201f2"
  val target = Path.of("resources", "ktfmt", "ktfmt.jar.bin")
  def sum(file: Path) =
    MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)).map(byte => f"${byte & 0xff}%02x").mkString
  if !Files.isRegularFile(target) || sum(target) != sha256 then
    println(s"Downloading ktfmt $version (68 MB) from repo1.maven.org")
    Files.createDirectories(target.getParent)
    val part = Files.createTempFile(target.getParent, "ktfmt", ".part")
    val address = s"https://repo1.maven.org/maven2/com/facebook/ktfmt/$version/ktfmt-$version-with-dependencies.jar"
    scala.util.Using.resource(URI.create(address).toURL.openStream())(Files.copy(
      _,
      part,
      StandardCopyOption.REPLACE_EXISTING
    ))
    if sum(part) != sha256 then
      Files.delete(part)
      sys.error("The checksum of ktfmt does not match. Nothing was installed.")
    Files.move(part, target, StandardCopyOption.REPLACE_EXISTING)
