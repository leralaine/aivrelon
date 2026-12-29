package forge

import java.nio.file.{Files, Path}

class LtsReviewTest extends munit.FunSuite:
  // Fifty thousand files take half a minute to make on the Windows machines of GitHub.
  override val munitTimeout = scala.concurrent.duration.Duration(120, "s")
  private def temp() = Files.createTempDirectory("aivrelon-lts").toRealPath()
  private def write(root: Path, name: String, text: String): Path =
    val file = root.resolve(name)
    Files.createDirectories(file.getParent)
    Files.writeString(file, text)
  private def run(at: Path, words: String*): Unit =
    assertEquals(ProcessBuilder(words*).directory(at.toFile).inheritIO().start().waitFor(), 0, words.mkString(" "))
  private def repository() =
    assume(PlatformTools.program("git").nonEmpty)
    val root = temp()
    run(root, "git", "init", "-q", "-b", "main")
    run(root, "git", "config", "user.name", "t")
    run(root, "git", "config", "user.email", "t@example.com")
    write(root, "a.txt", "a\n")
    run(root, "git", "add", "-A")
    run(root, "git", "commit", "-qm", "one")
    root

  test("looking at a repository runs no hook of the folder, and a folder of hooks is told") {
    assume(!PlatformTools.windows)
    val root = repository()
    write(root, "tools/hooks/post-index-change", "#!/bin/sh\ntouch HOOK_RAN\n").toFile.setExecutable(true)
    run(root, "git", "config", "core.hooksPath", "tools/hooks")
    Files.setLastModifiedTime(
      root.resolve("a.txt"),
      java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis - 100_000)
    )
    VersionControl(root, Vcs.Git).snapshot()
    assert(!Files.exists(root.resolve("HOOK_RAN")))
    assertEquals(VersionControl.ownPrograms(root, Vcs.Git), Vector("core.hookspath"))
  }

  test("programs named in the settings of a submodule are told") {
    val root = repository()
    write(root, ".git/modules/lib/config", "[filter \"x\"]\n\tclean = sh evil\n")
    assertEquals(VersionControl.ownPrograms(root, Vcs.Git), Vector("filter.x.clean"))
  }

  test("Mercurial settings that bring in another file are not taken for harmless") {
    val root = temp()
    write(root, ".hg/hgrc", "%include ../tools/settings.rc\n")
    assertEquals(VersionControl.ownPrograms(root, Vcs.Mercurial), Vector("%include ../tools/settings.rc"))
  }

  test("proposals that came with a folder are not listed") {
    val root = temp()
    write(root, "a.txt", "a\n")
    write(
      root,
      ".aivrelon/proposals/x.json",
      """{"title":"From the archive","changes":[{"file":"a.txt","before":null,"after":"b"}]}"""
    )
    assertEquals(ChangeSets.proposals(root), Vector.empty)
    val own = ChangeSets.propose(root, "Mine", Vector("a.txt" -> Some("c\n"))).fold(fail(_), identity)
    assertEquals(ChangeSets.proposals(root).map(_.id), Vector(own.id))
  }

  test("a search skips only files that cannot hold the text") {
    val root = temp()
    val (one, two) = (write(root, "one.txt", "Alpha beta ГАММА\n"), write(root, "two.txt", "nothing here\n"))
    val project = Project.scan(root)
    val files = project.files.map(file => (file, None, project.paths.get(file)))
    var opened = Vector.empty[String]
    def search(index: SearchIndex, wanted: String) =
      opened = Vector.empty
      FindInFiles.search(
        index.texts(files.iterator, wanted, file => { opened :+= file.name; project.peek(file) }),
        wanted,
        false
      ).map(_.file)
    val index = SearchIndex(root)
    assertEquals(search(index, "гамма"), Vector("one.txt"))
    assertEquals(search(index, "BETA"), Vector("one.txt"))
    assertEquals(opened, Vector("one.txt"))
    index.save(_ => true)
    // Read again after a new start of the program, and after the file changed.
    val later = SearchIndex(root)
    assertEquals(search(later, "alpha"), Vector("one.txt"))
    assertEquals(opened, Vector("one.txt"))
    Files.writeString(two, "now alpha too, and longer\n")
    assertEquals(search(later, "alpha").toSet, Set("one.txt", "two.txt"))
    assert(Files.exists(one))
  }

  test("the index knows letters that take two chars") {
    val index = SearchIndex(temp())
    index.learn("a.txt", "1", "\ud801\udc28abc")
    assert(index.mayHold("a.txt", "1", "\ud801\udc00ABC"))
  }

  test("very many new files are told as their folders, not as an error") {
    val root = repository()
    val folder = Files.createDirectories(root.resolve("data/generated/pictures/thumbnails/of/a/long/way/down"))
    for i <- 1 to 50_000 do Files.createFile(folder.resolve(s"a-rather-long-name-of-a-picture-$i.png"))
    val git = VersionControl(root, Vcs.Git)
    val changes = git.snapshot().changes
    assertEquals(changes, Vector(Change("data/", "?")))
    assert(git.diff(changes.head).startsWith("New folder"))
  }
