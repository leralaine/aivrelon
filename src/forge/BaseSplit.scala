package forge

import java.nio.file.{Files, Path}
import java.util.zip.{ZipEntry, ZipFile, ZipOutputStream}
import scala.jdk.CollectionConverters.*
import scala.util.Using

/** Makes the base of aivrelon out of the whole jar the build assembles: what only the packs' libraries hold, and their
  * resources, is left out (`ContentPacks.packOnly`). The glue stays: a pack brings only the libraries, and its glue is
  * loaded from the base (`GlueLoader`). The build scripts run it after `scala-cli package --assembly`.
  */
object BaseSplit:
  /** Copies `assembly` into `base` without `left` and the folders they leave empty, in the same order. Returns how many
    * entries were left out.
    */
  def split(assembly: Path, base: Path, left: Set[String]): Int =
    var skipped = 0
    Using.resources(ZipFile(assembly.toFile), ZipOutputStream(Files.newOutputStream(base))) { (zip, out) =>
      val entries = zip.entries().asScala.toVector
      val folders = entries.filterNot(entry => entry.isDirectory || left(entry.getName)).flatMap(entry =>
        entry.getName.split('/').inits.drop(1).filter(_.nonEmpty).map(_.mkString("", "/", "/"))
      ).toSet
      entries.foreach { entry =>
        if left(entry.getName) || entry.isDirectory && !folders(entry.getName) then skipped += 1
        else
          val copy = ZipEntry(entry.getName)
          copy.setTime(entry.getTime)
          out.putNextEntry(copy)
          if !entry.isDirectory then Using.resource(zip.getInputStream(entry))(_.transferTo(out))
          out.closeEntry()
      }
    }
    skipped

  /** `--split-base <assembly> <base> <class path>`: the class path is the one the assembly was made from, as
    * `scala-cli compile --print-class-path` prints it; `@file` reads it from that file.
    */
  def main(args: Seq[String]): Int = args match
    case Seq(assembly, base, path) =>
      val text = if path.startsWith("@") then Files.readString(Path.of(path.drop(1))).trim else path
      val entries = ContentPacks.classPath(text)
      val missing = ContentPacks.all.flatMap(pack => ContentPacks.files(pack, entries).left.toOption)
      if missing.nonEmpty then
        missing.foreach(System.err.println)
        1
      else
        val left = ContentPacks.packOnly(entries)
        val skipped = split(Path.of(assembly), Path.of(base), left)
        val megabytes = (bytes: Long) => s"${bytes >> 20} MB"
        println(
          s"Base: ${megabytes(Files.size(Path.of(base)))} of ${megabytes(Files.size(Path.of(assembly)))}, " +
            s"$skipped entries left to the packs (${ContentPacks.all.map(_.title).mkString(", ")})"
        )
        0
    case _ =>
      System.err.println("Usage: --split-base <assembly> <base> <class path>")
      2
