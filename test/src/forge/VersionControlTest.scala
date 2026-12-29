package forge

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Using

class VersionControlTest extends munit.FunSuite:
  // Git for Windows checks files out with CRLF
  private def text(p: Path): String = Files.readString(p).replace("\r\n", "\n")
  def sandbox(body: Path => Unit): Unit =
    val root = Files.createTempDirectory("aivrelon-vcs").toRealPath()
    try body(root)
    finally Using.resource(Files.walk(root))(_.iterator.asScala.toVector.reverse.foreach { p =>
        p.toFile.setWritable(true); Files.deleteIfExists(p)
      })

  test("GitHub links and private credentials") {
    assertEquals(VersionControl.source("owner/example"), "https://github.com/owner/example.git")
    assertEquals(VersionControl.github("git@github.com:owner/example.git"), Some("https://github.com/owner/example"))
    intercept[IllegalArgumentException](VersionControl.source("https://token@github.com/private/repo"))
    assert(!VersionControl.redact("https://token@host/").contains("token"))
    intercept[IllegalArgumentException](VersionControl.source("--upload-pack"))
  }

  test("local Git round trip with staging, remote tracking and fast forward") {
    sandbox { root =>
      val base = VersionControl(root, Vcs.Git)
      base.invoke("init", "--bare", "-b", "main", "central.git")
      val a = VersionControl(Files.createDirectory(root.resolve("first")), Vcs.Git)
      a.init()
      a.invoke("config", "user.name", "Test")
      a.invoke("config", "user.email", "test@example.invalid")
      a.invoke("config", "commit.gpgsign", "false")
      a.invoke("config", "core.hooksPath", root.resolve("empty").toString)
      val file = a.root.resolve("file [1].txt")
      Files.writeString(file, "hello\n")
      def toggle(): Unit =
        val s = a.snapshot()
        a.stage(s.changes.head, s.hasHead)
      assertEquals(a.diff(a.snapshot().changes.head), "hello\n")
      toggle()
      toggle()
      assertEquals(a.snapshot().changes.head.code, "?")
      toggle()
      a.commit("first")
      a.connect("origin", root.resolve("central.git").toString)
      a.push("origin", "main")
      val b = VersionControl(base.cloneInto(a.remoteUrl("origin"), "second"), Vcs.Git)
      a.create("feature/test")
      Files.writeString(file, "world\n")
      assert(a.diff(a.snapshot().changes.head).contains("+world"))
      toggle()
      toggle()
      toggle()
      a.commit("second")
      a.push("origin", "feature/test")
      b.fetch("origin")
      b.switchTo("origin/feature/test", true)
      Files.writeString(file, "next\n")
      toggle()
      a.commit("third")
      a.push("origin", "feature/test")
      b.pull("origin", "feature/test")
      b.switchTo("main")
      b.integrate("feature/test")
      assertEquals(text(b.root.resolve(file.getFileName)), "next\n")
      assert(b.showRevision(b.snapshot().history.head.takeWhile(_ != ' ')).contains("+next"))
    }
  }

  private def repo(root: Path): VersionControl =
    val vc = VersionControl(root, Vcs.Git)
    vc.init()
    List(
      "user.name" -> "Test",
      "user.email" -> "test@example.invalid",
      "commit.gpgsign" -> "false",
      "core.hooksPath" -> root.resolve("no-hooks").toString
    ).foreach((k, v) => vc.invoke("config", k, v))
    vc

  test("diverged branches merge, conflicts pause and can be finished or aborted") {
    sandbox { root =>
      val vc = repo(root)
      val file = root.resolve("a.txt")
      Files.writeString(file, "one\n")
      vc.stageAll()
      vc.commit("base")
      vc.create("feature")
      Files.writeString(file, "feature\n")
      vc.stageAll()
      vc.commit("feature")
      vc.switchTo("main")
      Files.writeString(file, "main\n")
      vc.stageAll()
      vc.commit("main")
      intercept[IllegalStateException](vc.integrate("feature"))
      assert(vc.snapshot().merging)
      assertEquals(vc.snapshot().conflicts.map(_.path), Vector("a.txt"))
      vc.abortMerge()
      assertEquals(text(file), "main\n")
      intercept[IllegalStateException](vc.integrate("feature"))
      Files.writeString(file, "both\n")
      vc.stage(vc.snapshot().conflicts.head, true)
      vc.commit("merged")
      assert(!vc.snapshot().merging)
      vc.deleteBranch("feature")
      assertEquals(vc.snapshot().local, Vector("main"))
    }
  }

  test("stash sets changes aside; a cherry-pick with a conflict is undone") {
    sandbox { root =>
      val vc = repo(root)
      val file = root.resolve("a.txt")
      Files.writeString(file, "one\n")
      vc.stageAll()
      vc.commit("base")
      intercept[IllegalStateException](vc.stash())
      Files.writeString(file, "changed\n")
      Files.writeString(root.resolve("new.txt"), "new\n")
      vc.stash()
      assertEquals(text(file), "one\n")
      assert(!Files.exists(root.resolve("new.txt")))
      vc.unstash()
      assertEquals(text(file), "changed\n")
      assert(Files.exists(root.resolve("new.txt")))
      vc.stageAll()
      vc.commit("mine")
      vc.create("feature")
      Files.writeString(root.resolve("extra.txt"), "extra\n")
      vc.stageAll()
      vc.commit("extra")
      Files.writeString(file, "feature\n")
      vc.stageAll()
      vc.commit("conflicting")
      vc.switchTo("main")
      vc.cherryPick("feature~1")
      assert(Files.exists(root.resolve("extra.txt")))
      Files.writeString(file, "main\n")
      vc.stageAll()
      vc.commit("main")
      val failed = intercept[IllegalStateException](vc.cherryPick("feature"))
      assert(failed.getMessage.contains("undone"), failed.getMessage)
      assertEquals(text(file), "main\n")
      assert(vc.snapshot().changes.isEmpty)
    }
  }

  test("discard, stage all, subfolder projects and ahead counts") {
    sandbox { root =>
      val vc = repo(Files.createDirectory(root.resolve("work")))
      VersionControl(root, Vcs.Git).invoke("init", "--bare", "-b", "main", "central.git")
      val inner = Files.createDirectory(vc.root.resolve("inner"))
      val file = inner.resolve("a.txt")
      Files.writeString(file, "one\n")
      vc.stageAll()
      vc.unstageAll(false)
      assertEquals(vc.snapshot().changes.map(_.code), Vector("?"))
      vc.stageAll()
      vc.commit("base")
      Files.writeString(file, "two\n")
      vc.discard(vc.snapshot().changes.head)
      assertEquals(text(file), "one\n")
      Files.writeString(inner.resolve("new.txt"), "x")
      intercept[IllegalArgumentException](vc.discard(vc.snapshot().changes.head))
      assertEquals(VersionControl.locate(inner).map(_._1), Some(vc.root))
      vc.connect("origin", root.resolve("central.git").toString)
      vc.push("origin", "main")
      vc.stageAll()
      vc.commit("second")
      val s = vc.snapshot()
      assertEquals((s.ahead, s.behind, s.upstream, s.remote), (1, 0, Some("origin/main"), Some("origin")))
    }
  }

  test("Mercurial tracking, history and clone".tag(munit.Tag("hg"))) {
    assume(PlatformTools.locate("hg").isDefined)
    sandbox { root =>
      val a = VersionControl(Files.createDirectory(root.resolve("a")), Vcs.Mercurial)
      a.init()
      Files.writeString(a.root.resolve("hello.txt"), "hello")
      a.stage(a.snapshot().changes.head, false)
      a.invoke("commit", "-u", "Tester", "-m", "first")
      val b = VersionControl(VersionControl(root, Vcs.Mercurial).cloneInto(a.root.toString, "b"), Vcs.Mercurial)
      assert(b.snapshot().remotes.contains("default"))
      assert(b.snapshot().history.head.contains("first"))
      b.create("feature")
      assertEquals(b.snapshot().branch, "feature")
    }
  }
