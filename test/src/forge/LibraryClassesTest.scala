package forge

import java.nio.file.{Files, Path}
import java.util.zip.{ZipEntry, ZipOutputStream}
import scala.util.Using

class LibraryClassesTest extends munit.FunSuite:
  private val folder = FunFixture[Path](
    _ => Files.createTempDirectory("libraries"),
    root => Using.resource(Files.walk(root))(_.sorted(java.util.Comparator.reverseOrder()).forEach(Files.delete))
  )

  private def write(file: Path, text: String): Unit =
    Files.createDirectories(file.getParent)
    Files.writeString(file, text)
    ()
  private def jar(file: Path, entries: String*): Unit =
    Files.createDirectories(file.getParent)
    Using.resource(ZipOutputStream(Files.newOutputStream(file))) { zip =>
      entries.foreach { entry => zip.putNextEntry(ZipEntry(entry)); zip.closeEntry() }
    }

  folder.test("Classes come from declared libraries and from what they need, not from test ones") { root =>
    val project = root.resolve("project")
    val repository = root.resolve("home/.m2/repository")
    write(
      project.resolve("pom.xml"),
      "<project><properties><v>2.0</v></properties><dependencies><dependency><groupId>org.lib</groupId><artifactId>lib</artifactId><version>${v}</version></dependency></dependencies></project>"
    )
    jar(
      repository.resolve("org/lib/lib/2.0/lib-2.0.jar"),
      "org/lib/Lists.class",
      "org/lib/Lists$Inner.class",
      "org/lib/internal/Hidden.class",
      "META-INF/versions/9/org/lib/Other.class",
      "module-info.class"
    )
    write(
      repository.resolve("org/lib/lib/2.0/lib-2.0.pom"),
      "<project><dependencies><dependency><groupId>org.more</groupId><artifactId>more</artifactId></dependency>" +
        "<dependency><groupId>org.check</groupId><artifactId>check</artifactId><version>1</version><scope>test</scope></dependency></dependencies></project>"
    )
    jar(repository.resolve("org/more/more/9.0/more-9.0.jar"), "org/more/Old.class")
    jar(repository.resolve("org/more/more/10.0/more-10.0.jar"), "org/more/New.class")
    jar(repository.resolve("org/check/check/1/check-1.jar"), "org/check/Check.class")
    assertEquals(LibraryClasses.of(project, root.resolve("home")), Set("org.lib.Lists", "org.more.New"))
  }

  folder.test("Gradle libraries and jars in the lib folder are found") { root =>
    val project = root.resolve("project")
    write(project.resolve("build.gradle.kts"), "dependencies { implementation(\"com.acme:tools:1.5\") }")
    jar(
      root.resolve("home/.gradle/caches/modules-2/files-2.1/com.acme/tools/1.5/abc/tools-1.5.jar"),
      "com/acme/Tool.class"
    )
    jar(project.resolve("lib/own.jar"), "own/Thing.class")
    assertEquals(LibraryClasses.of(project, root.resolve("home")), Set("com.acme.Tool", "own.Thing"))
  }

  test("Every package of a name is offered, the usual one first") {
    val java = ClassIndex.standard(Language.Java) ++ ClassIndex.Found(Set("com.google.common.collect.Lists"), Set.empty)
    val found = java.matching("Li", 40).map(_._2)
    assert(
      found.indexOf("java.util.List") >= 0 && found.indexOf("java.util.List") < found.indexOf("java.awt.List"),
      found
    )
    assert(found.contains("com.google.common.collect.Lists"), found)
  }
