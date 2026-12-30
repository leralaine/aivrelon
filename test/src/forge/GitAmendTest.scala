package forge

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Using

class GitAmendTest extends munit.FunSuite:
  test("Amend keeps one commit, with the old words or new ones") {
    val root = Files.createTempDirectory("aivrelon-amend").toRealPath()
    try
      val git = VersionControl(root, Vcs.Git)
      git.init()
      git.invoke("config", "user.name", "Test")
      git.invoke("config", "user.email", "test@example.invalid")
      git.invoke("config", "commit.gpgsign", "false")
      git.invoke("config", "core.hooksPath", root.resolve("empty").toString)
      val file = root.resolve("a.txt")
      Files.writeString(file, "one\n")
      git.stageAll()
      git.commit("First words")
      Files.writeString(file, "two\n")
      git.stageAll()
      git.amend("")
      assertEquals(git.invoke("log", "--pretty=%s").trim, "First words")
      git.amend("Better words")
      assertEquals(git.invoke("log", "--pretty=%s").trim, "Better words")
      assertEquals(git.invoke("show", "HEAD:a.txt").trim, "two")
    finally
      Using.resource(Files.walk(root))(_.iterator.asScala.toVector.reverse.foreach { (p: Path) =>
        p.toFile.setWritable(true); Files.deleteIfExists(p)
      })
  }
