package forge

import java.nio.file.{Files, Path}
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

class SelfUpdateTest extends munit.FunSuite:
  private def run(command: String*): Int =
    val process = ProcessBuilder(command*).inheritIO().start()
    assert(process.waitFor(2, TimeUnit.MINUTES), command.mkString(" "))
    process.exitValue

  /** A very small signed program that says its version. */
  private def program(folder: Path, version: String): Path =
    val app = folder.resolve("aivrelon.app")
    val start = app.resolve("Contents/MacOS/aivrelon")
    Files.createDirectories(start.getParent)
    Files.writeString(start, s"#!/bin/sh\necho $version\n")
    Files.setPosixFilePermissions(start, PosixFilePermissions.fromString("rwxr-xr-x"))
    Files.writeString(
      app.resolve("Contents/Info.plist"),
      """<?xml version="1.0" encoding="UTF-8"?><plist version="1.0"><dict><key>CFBundleExecutable</key><string>aivrelon</string>""" +
        """<key>CFBundleIdentifier</key><string>test.aivrelon.update</string><key>CFBundlePackageType</key><string>APPL</string></dict></plist>"""
    )
    assertEquals(run("codesign", "--force", "--sign", "-", app.toString), 0)
    app

  private def version(app: Path) = Files.readString(app.resolve("Contents/MacOS/aivrelon")).linesIterator.toVector.last

  private def image(folder: Path, source: Path): Path =
    val made = folder.resolve("aivrelon-mac.dmg")
    assertEquals(
      run(
        "hdiutil",
        "create",
        "-quiet",
        "-volname",
        "aivrelon",
        "-srcfolder",
        source.getParent.toString,
        "-fs",
        "HFS+",
        made.toString
      ),
      0
    )
    made

  private def install(app: Path, image: Path) =
    run(SelfUpdate.command(app, image, image.resolveSibling("restart"))*)

  private def names(folder: Path) =
    scala.util.Using.resource(Files.list(folder))(files =>
      files.toArray.map(_.asInstanceOf[Path].getFileName.toString).toSet
    )

  test("the new version takes the place of the old one, and nothing is left over") {
    assume(PlatformTools.mac)
    val installed = Files.createTempDirectory("installed").toRealPath()
    val downloads = Files.createTempDirectory("updates").toRealPath()
    val app = program(installed, "1")
    val made = image(downloads, program(Files.createTempDirectory("new"), "2"))
    assertEquals(install(app, made), 0)
    assertEquals(version(app), "echo 2")
    assertEquals(names(installed), Set("aivrelon.app"))
    assertEquals(names(downloads), Set.empty[String])
  }

  test("a damaged program is not installed") {
    assume(PlatformTools.mac)
    val installed = Files.createTempDirectory("installed").toRealPath()
    val downloads = Files.createTempDirectory("updates").toRealPath()
    val app = program(installed, "1")
    val damaged = program(Files.createTempDirectory("new"), "2")
    Files.writeString(damaged.resolve("Contents/MacOS/aivrelon"), "#!/bin/sh\necho changed\n")
    assertEquals(install(app, image(downloads, damaged)), 1)
    assertEquals(version(app), "echo 1")
    assertEquals(names(installed), Set("aivrelon.app"))
  }

  test("only a program that can be replaced is updated by itself") {
    val folder = Files.createTempDirectory("apps").toRealPath()
    val launcher = folder.resolve("aivrelon.app/Contents/MacOS/aivrelon").toString
    assertEquals(SelfUpdate.bundle(Some(launcher), mac = true), Some(folder.resolve("aivrelon.app")))
    assertEquals(SelfUpdate.bundle(Some(launcher), mac = false), None)
    assertEquals(SelfUpdate.bundle(None, mac = true), None)
    assertEquals(SelfUpdate.bundle(Some("/Volumes/aivrelon/aivrelon.app/Contents/MacOS/aivrelon"), mac = true), None)
  }
