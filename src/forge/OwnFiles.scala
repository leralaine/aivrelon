package forge

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path, StandardCopyOption}
import scala.util.Try

/** Writing a file of a project by its name in it, never through a link that leads elsewhere. */
object OwnFiles:
  /** The `.gitignore` of `.aivrelon/`: everything aivrelon keeps there stays out of Git, but the project's recipes
    * (`Recipes.file`), which belong to the project (aivrelon-178).
    */
  val ignored = "*\n!recipes.toml\n"

  def write(root: Path, name: String, text: String): Either[String, Path] = Try {
    val top = root.toRealPath()
    val target = top.resolve(name).normalize
    require(target.startsWith(top) && target != top)
    val passed = Iterator.iterate(target)(_.getParent).takeWhile(_ != top)
    require(passed.forall(!Files.isSymbolicLink(_)))
    Files.createDirectories(target.getParent)
    // Written beside and moved over: a link put there meanwhile is replaced, not followed.
    val temp = Files.createTempFile(target.getParent, ".aivrelon-", ".tmp")
    try
      Files.writeString(temp, text, UTF_8)
      if Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) && !PlatformTools.windows then
        Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(target))
      else if !PlatformTools.windows then
        Files.setPosixFilePermissions(temp, java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"))
      Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    finally
      Files.deleteIfExists(temp)
      ()
    target
  }.toEither.left.map(_ => "Not saved: " + name + " leads outside the project or cannot be written")
