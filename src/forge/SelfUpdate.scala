package forge

import java.nio.file.{Files, Path, Paths}
import scala.util.Try

/** Puts a downloaded disk image in the place of the running program, on a Mac. A small script does it: it waits until
  * every window of this copy is closed, so nothing is changed under a program that runs.
  */
object SelfUpdate:
  /** The .app this program was started from, when it can be replaced. */
  def bundle(launcher: Option[String], mac: Boolean): Option[Path] = launcher.filter(_ => mac).flatMap { started =>
    Try(Paths.get(started).getParent.getParent.getParent).toOption.filter(app =>
      app != null && app.toString.endsWith(".app") && app.getParent != null && Files.isWritable(app.getParent) &&
        // A disk image, or the read-only copy that macOS runs a fresh download from.
        !app.startsWith("/Volumes") && !app.toString.contains("/AppTranslocation/")
    )
  }

  /** `$1` the program, `$2` the disk image, `$3` a file that asks to start the program again. */
  val script: String =
    """
    app="$1"; image="$2"; again="$3"
    folder=$(dirname "$image")
    running() { ps -axo command= | awk -v start="$app/Contents/MacOS/" 'index($0, start) == 1 { found = 1 } END { exit !found }'; }
    while running; do sleep 1; done
    mkdir "$folder/lock" 2>/dev/null || exit 0
    new="$(dirname "$app")/.aivrelon-new.app"
    old="$(dirname "$app")/.aivrelon-old.app"
    mount="$folder/mount"
    result=1
    mkdir -p "$mount"
    if hdiutil attach -quiet -nobrowse -readonly -mountpoint "$mount" "$image"; then
      rm -rf "$new" "$old"
      if ditto "$mount/aivrelon.app" "$new" && codesign --verify --deep --strict "$new" && mv "$app" "$old"; then
        if mv "$new" "$app"; then rm -rf "$old"; rm -f "$image"; result=0; else mv "$old" "$app"; fi
      fi
      rm -rf "$new"
      hdiutil detach -quiet "$mount"
    fi
    rmdir "$mount" "$folder/lock" 2>/dev/null
    if [ -e "$again" ]; then rm -f "$again"; open "$app"; fi
    exit $result
  """

  /** The command that waits and installs. */
  def command(app: Path, image: Path, again: Path): Seq[String] =
    Seq("/bin/sh", "-c", script, "aivrelon-update", app.toString, image.toString, again.toString)

  /** It outlives this program. What it says is kept beside the image. */
  def waitAndInstall(app: Path, image: Path, again: Path): Process =
    Processes.builder(command(app, image, again)*)
      .redirectErrorStream(true)
      .redirectOutput(image.resolveSibling("install.log").toFile)
      .start()

  /** Where the downloaded image waits. Cleared before each download, so old versions do not pile up. */
  def folder(home: Path): Path = home.resolve("Library/Caches/aivrelon/updates")

  /** Removes everything but what `keep` names. */
  def clear(folder: Path, keep: Set[String]): Unit = if Files.isDirectory(folder) then
    scala.util.Using.resource(Files.list(folder))(_.forEach(file => {
      if !keep(file.getFileName.toString) then
        Problems.ignore("An old version that stays is removed at the next update")(Files.delete(file));
      ()
    }))
