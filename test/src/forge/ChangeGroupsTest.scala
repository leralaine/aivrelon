package forge

import java.nio.file.{Files, Path}

/** Changes by meaning (roadmap F7): a proposal split into groups that are accepted, rejected or remarked apart. */
class ChangeGroupsTest extends munit.FunSuite:
  private val search =
    """object Search:
      |  def find(query: String): Vector[String] =
      |    Vector(query)
      |
      |  // results
      |  def count(found: Vector[String]): Int =
      |    found.size
      |
      |  def top(found: Vector[String]): String =
      |    found.head
      |""".stripMargin
  private def withSynonyms(text: String) =
    text.replace("    Vector(query)\n", "    Vector(query) ++ Synonyms.of(query)\n")
  private def withTop(text: String) = text.replace("    found.head\n", "    found.headOption.getOrElse(\"nothing\")\n")
  private val view = "object View:\n  def show(text: String): String = text\n"
  private val shownView = view + "  def shown(found: Vector[String]): String = found.mkString(\", \")\n"
  private val synonyms = "object Synonyms:\n  def of(word: String): Vector[String] = Vector.empty\n"

  private def project(): Path =
    val root = Files.createTempDirectory("aivrelon-groups").toRealPath()
    Map(
      "src/Search.scala" -> search,
      "src/View.scala" -> view,
      "test/SearchTest.scala" -> "class SearchTest:\n  Search.find(\"x\")\n",
      "test/ViewTest.scala" -> "class ViewTest:\n  View.show(\"x\")\n",
      "notes.txt" -> "notes\n"
    ).foreach { (name, text) =>
      Files.createDirectories(root.resolve(name).getParent)
      Files.writeString(root.resolve(name), text)
    }
    root

  private def read(root: Path, name: String) = Files.readString(root.resolve(name))

  private val named = Vector(
    ChangeGroups.Named(
      "Search by synonyms",
      "words of the same meaning are found too",
      Vector("src/Synonyms.scala" -> None, "src/Search.scala" -> Some((1, 5))),
      Vector.empty
    ),
    ChangeGroups.Named(
      "Showing the result",
      "",
      Vector("src/View.scala" -> None, "src/Search.scala" -> Some((8, 12))),
      Vector.empty
    )
  )
  private def wanted(base: String = search) = Vector(
    "src/Search.scala" -> Some(withTop(withSynonyms(base))),
    "src/View.scala" -> Some(shownView),
    "src/Synonyms.scala" -> Some(synonyms)
  )
  private def id(split: ChangeGroups.Split, title: String) = split.groups.find(_.title == title).get.id

  // spec: aivrelon-179/AC-7.1.1 spec: aivrelon-179/AC-7.3.1
  test("two groups, one accepted: the file of the other is unchanged, the checks and the commit see only the first") {
    assume(PlatformTools.program("git").nonEmpty)
    val root = project()
    val git = VersionControl(root, Vcs.Git)
    git.init()
    Vector(
      "user.name" -> "Test",
      "user.email" -> "test@example.invalid",
      "commit.gpgsign" -> "false",
      "core.autocrlf" -> "false"
    ).foreach((key, value) => git.invoke("config", key, value))
    git.invoke("add", "--all")
    git.invoke("commit", "-q", "-m", "start")
    // Staged by the person, and a hand edit of the same file far from the hunks: neither is accepted, so neither goes in.
    Files.writeString(root.resolve("notes.txt"), "staged notes\n")
    git.invoke("add", "notes.txt")
    val edited = search.replace("found.size", "found.length")
    Files.writeString(root.resolve("src/Search.scala"), edited)
    git.invoke("add", "src/Search.scala")
    val split = ChangeGroups.propose(root, "Synonyms", wanted(edited), named).toOption.get
    assertEquals(split.groups.map(_.title), Vector("Search by synonyms", "Showing the result"))
    assertEquals(split.files(id(split, "Search by synonyms")), Vector("src/Search.scala", "src/Synonyms.scala"))
    assertEquals(split.groups.flatMap(_.needs), Vector.empty)
    val decided =
      ChangeGroups.decide(root, split.id, Set(id(split, "Search by synonyms")), Set.empty, shown = Some(split))
    val accepted = decided.toOption.get.accepted.get
    assertEquals(read(root, "src/Search.scala"), withSynonyms(edited))
    assertEquals(read(root, "src/Synonyms.scala"), synonyms)
    assertEquals(read(root, "src/View.scala"), view)
    assertEquals(accepted.files.sorted, Vector("src/Search.scala", "src/Synonyms.scala"))
    val files = Vector(
      "src/Search.scala",
      "src/View.scala",
      "src/Synonyms.scala",
      "test/SearchTest.scala",
      "test/ViewTest.scala"
    )
    assertEquals(
      ChangeGroups.checks(accepted, files, file => read(root, file)).files,
      Some(Vector("test/SearchTest.scala"))
    )
    val left = decided.toOption.get.left.get
    assertEquals(left.groups.map(_.title), Vector("Showing the result"))
    val commit = ChangeGroups.commit(root, accepted, "Search by synonyms").toOption.get
    assertEquals(git.invoke("rev-parse", "HEAD").trim, commit.id)
    assertEquals(commit.staged, Vector.empty)
    assertEquals(git.invoke("show", "HEAD:src/Search.scala"), withSynonyms(search))
    assertEquals(git.invoke("show", "HEAD:src/Synonyms.scala"), synonyms)
    assertEquals(git.invoke("show", "HEAD:notes.txt"), "notes\n")
    assertEquals(git.invoke("show", "HEAD:src/View.scala"), view)
    // What was staged stays staged, moved onto the commit: it does not take the accepted lines back.
    assertEquals(git.invoke("diff", "--cached", "--name-only").trim, "notes.txt\nsrc/Search.scala")
    assertEquals(git.invoke("show", ":src/Search.scala"), withSynonyms(edited))
    assertEquals(read(root, "src/Search.scala"), withSynonyms(edited))
    // The other group is still there, moved over the accepted one, and can be accepted later.
    assert(ChangeGroups.decide(root, left.id, Set(left.groups.head.id), Set.empty).isRight)
    assertEquals(read(root, "src/Search.scala"), withTop(withSynonyms(edited)))
    assertEquals(read(root, "src/View.scala"), shownView)
    assertEquals(ChangeSets.proposals(root), Vector.empty)
    // Each accept is one entry of the journal: the last one is taken back alone.
    assertEquals(ChangeSets.undo(root, ChangeSets.made(root).last.id), Right(()))
    assertEquals(read(root, "src/Search.scala"), withSynonyms(edited))
  }

  // spec: aivrelon-179/AC-7.1.1 spec: aivrelon-179/AC-7.1.2
  test("dependencies are told before a partial accept, named or found by the names a group brings") {
    val root = project()
    val split = ChangeGroups.propose(
      root,
      "Synonyms",
      Vector(
        "src/Synonyms.scala" -> Some(synonyms),
        "test/SynonymsTest.scala" -> Some("class SynonymsTest:\n  Synonyms.of(\"x\")\n")
      )
    ).toOption.get
    assertEquals(split.groups.map(_.title), Vector("Code in src", "Tests"))
    val tests = id(split, "Tests")
    val code = id(split, "Code in src")
    assertEquals(split.group(tests).get.needs, Vector(ChangeGroups.Need(code, "uses Synonyms, of")))
    assertEquals(split.missing(Set(tests)).map((one, other, _) => one.id -> other.id), Vector(tests -> code))
    val refused = ChangeGroups.decide(root, split.id, Set(tests), Set.empty)
    assertEquals(refused, Left("\"Tests\" needs \"Code in src\" (uses Synonyms, of)"))
    assert(!Files.exists(root.resolve("test/SynonymsTest.scala")))
    assertEquals(ChangeGroups.decide(root, split.id, Set(tests), Set(code)).left.map(_.contains("needs")), Left(true))
    assert(ChangeGroups.decide(root, split.id, Set(tests), Set.empty, despite = true).isRight)
    assert(Files.exists(root.resolve("test/SynonymsTest.scala")))
    // What the assistant names is shown the same way.
    val asked = ChangeGroups.propose(
      root,
      "Show",
      wanted(),
      named.map(one =>
        if one.title == "Showing the result" then one.copy(needs = Vector("search by synonyms")) else one
      )
    ).toOption.get
    assertEquals(
      asked.group(id(asked, "Showing the result")).get.needs,
      Vector(ChangeGroups.Need(id(asked, "Search by synonyms"), "named by the assistant"))
    )
  }

  // spec: aivrelon-179/AC-7.2.1
  test("a hand edit during a proposal keeps its text, and the part that touches it is prepared again") {
    val root = project()
    // The assistant read the file; then the person changed the line it changes too, and saved.
    val handEdited = search.replace("    Vector(query)\n", "    Vector(query.trim)\n")
    Files.writeString(root.resolve("src/Search.scala"), handEdited)
    val split = ChangeGroups.propose(root, "Synonyms", wanted(), named, Map("src/Search.scala" -> Some(search)))
      .toOption.get
    val synonymsGroup = split.group(id(split, "Search by synonyms")).get
    assert(synonymsGroup.conflict.exists(_.contains("src/Search.scala was edited by hand near line 3")), synonymsGroup)
    assert(synonymsGroup.stale.nonEmpty)
    assertEquals(split.group(id(split, "Showing the result")).get.conflict, None)
    assertEquals(read(root, "src/Search.scala"), handEdited)
    assertEquals(
      ChangeGroups.decide(root, split.id, Set(synonymsGroup.id), Set.empty).left.map(_.startsWith(
        "\"Search by synonyms\" must be prepared again, or rejected: src/Search.scala was edited by hand near line 3"
      )),
      Left(true)
    )
    val after = ChangeGroups.decide(root, split.id, Set(id(split, "Showing the result")), Set.empty).toOption.get
    assertEquals(read(root, "src/Search.scala"), withTop(handEdited))
    // Prepared again by the assistant, against the file as it is now.
    var asked = ""
    val played = new AiProvider:
      def name = "Played"
      def capabilities = AiProvider.Capabilities(false, Vector.empty)
      def ask(text: String): AiRequest =
        asked = text
        val answer = com.google.gson.JsonObject()
        answer.addProperty("title", "Synonyms again")
        val changes = com.google.gson.JsonArray()
        Vector(
          "src/Search.scala" ->
            withTop(handEdited).replace("Vector(query.trim)", "Vector(query.trim) ++ Synonyms.of(query)"),
          "src/Synonyms.scala" -> synonyms
        ).foreach { (file, content) =>
          val one = com.google.gson.JsonObject()
          one.addProperty("file", file)
          one.addProperty("content", content)
          changes.add(one)
        }
        answer.add("changes", changes)
        new AiRequest:
          val result =
            java.util.concurrent.CompletableFuture.completedFuture(CliResult(0, answer.toString, "", false, false))
          def cancel(): Unit = ()
    val redone = ChangeGroups.prepareAgain(root, after.left.get.id, synonymsGroup.id, played).toOption.get
    assert(asked.contains("Vector(query.trim)") && asked.contains("edited by hand near line 3"), asked)
    assertEquals(redone.group(synonymsGroup.id).get.conflict, None)
    assert(ChangeGroups.decide(root, redone.id, Set(synonymsGroup.id), Set.empty).isRight)
    assertEquals(
      read(root, "src/Search.scala"),
      withTop(handEdited).replace("Vector(query.trim)", "Vector(query.trim) ++ Synonyms.of(query)")
    )
  }

  // spec: aivrelon-179/AC-7.2.2
  test("a hand edit after the proposal was saved is a conflict too, and hunks apart from it move over it") {
    val root = project()
    val split = ChangeGroups.propose(root, "Synonyms", wanted(), named).toOption.get
    val handEdited =
      search.replace("    found.head\n", "    found.last\n").replace("object Search:\n", "// mine\nobject Search:\n")
    Files.writeString(root.resolve("src/Search.scala"), handEdited)
    val now = ChangeGroups.refresh(root, split.id).toOption.get
    assert(now.group(id(now, "Showing the result")).get.conflict.nonEmpty)
    assertEquals(now.group(id(now, "Search by synonyms")).get.conflict, None)
    assert(ChangeGroups.decide(root, now.id, Set(id(now, "Search by synonyms")), Set.empty).isRight)
    assertEquals(read(root, "src/Search.scala"), withSynonyms(handEdited))
    // The view the person looked at before the edit is not the proposal any more.
    val again = ChangeGroups.propose(root, "Top", Vector("src/View.scala" -> Some(shownView))).toOption.get
    Files.writeString(root.resolve("src/View.scala"), "object View\n")
    assertEquals(
      ChangeGroups.decide(root, again.id, Set(again.groups.head.id), Set.empty, shown = Some(again)),
      Left("The proposal changed after it was shown. Look at it again")
    )
    assertEquals(read(root, "src/View.scala"), "object View\n")
  }

  // spec: aivrelon-179/AC-7.1.1
  test("a remark on a line goes with the question to prepare the group again; rejected groups go") {
    val root = project()
    val split = ChangeGroups.propose(root, "Synonyms", wanted(), named).toOption.get
    val group = id(split, "Search by synonyms")
    val lines = ChangeGroups.shown(split, group)
    val added = lines.find(line => line.mark == '+' && line.file == "src/Search.scala").get
    assertEquals(added.number -> added.text, Some(3) -> "    Vector(query) ++ Synonyms.of(query)")
    val remarked =
      ChangeGroups.remark(root, split.id, group, "src/Search.scala", 3, "keep the order of words").toOption.get
    assertEquals(
      remarked.group(group).get.remarks,
      Vector(ChangeGroups.Remark(
        "src/Search.scala",
        3,
        "    Vector(query) ++ Synonyms.of(query)",
        "keep the order of words"
      ))
    )
    assert(remarked.group(group).get.again)
    val prompt = ChangeGroups.againPrompt(root, remarked, group)
    assert(
      prompt.contains("src/Search.scala:3: \"    Vector(query) ++ Synonyms.of(query)\": keep the order of words"),
      prompt
    )
    assert(ChangeGroups.remark(root, split.id, group, "src/Search.scala", 99, "x").isLeft)
    val left = ChangeGroups.decide(root, split.id, Set.empty, Set(id(split, "Showing the result"))).toOption.get
    assertEquals(left.left.map(_.groups.map(_.title)), Some(Vector("Search by synonyms")))
    assertEquals(read(root, "src/View.scala"), view)
    assertEquals(ChangeGroups.decide(root, split.id, Set.empty, Set(group)).toOption.get.left, None)
    assertEquals(ChangeSets.proposals(root), Vector.empty)
    assertEquals(read(root, "src/Search.scala"), search)
  }

  test("a proposal written without groups gets them by the kind of its files; the groups of an answer are read") {
    val root = project()
    val plain =
      ChangeSets.propose(root, "Plain", Vector("src/View.scala" -> Some(shownView), "README.md" -> Some("x\n")))
        .toOption.get
    val split = ChangeGroups.refresh(root, plain.id).toOption.get
    assertEquals(split.groups.map(_.title), Vector("Code in src", "Documents"))
    assert(ChangeGroups.decide(root, plain.id, Set(id(split, "Documents")), Set.empty).isRight)
    assertEquals(read(root, "README.md"), "x\n")
    assertEquals(read(root, "src/View.scala"), view)
    val answer = com.google.gson.JsonParser.parseString(
      """{"title": "t", "changes": [], "groups": [{"title": "Search", "why": "w", "files": ["a.scala", "b.scala:10-40", "c.scala:7"], "needs": ["Show"]}, {"files": []}]}"""
    ).getAsJsonObject
    assertEquals(
      ChangeGroups.named(answer),
      Vector(ChangeGroups.Named(
        "Search",
        "w",
        Vector("a.scala" -> None, "b.scala" -> Some((10, 40)), "c.scala" -> Some((7, 7))),
        Vector("Show")
      ))
    )
  }

  // spec: aivrelon-179/AC-7.2.1
  test("an edit saved while the group is prepared again stays: the answer is put against the texts it was shown") {
    val root = project()
    val split = ChangeGroups.propose(root, "Synonyms", wanted(), named).toOption.get
    val group = id(split, "Search by synonyms")
    def answer(search: String) =
      val made = com.google.gson.JsonObject()
      made.addProperty("title", "again")
      val changes = com.google.gson.JsonArray()
      val one = com.google.gson.JsonObject()
      one.addProperty("file", "src/Search.scala")
      one.addProperty("content", search)
      changes.add(one)
      made.add("changes", changes)
      made.toString
    // Apart from the answer's lines: the edit moves under it and stays.
    val seen = ChangeGroups.snapshot(root, split, group)
    val apart = search.replace("  // results\n", "  // results, by hand\n")
    Files.writeString(root.resolve("src/Search.scala"), apart)
    val moved = ChangeGroups.again(root, split.id, group, answer(withSynonyms(search)), seen).toOption.get
    assertEquals(moved.group(group).get.conflict, None)
    // On the answer's line: the group stays in conflict, and accepting it is refused.
    val seenAgain = ChangeGroups.snapshot(root, moved, group)
    val onIt = apart.replace("    Vector(query)\n", "    Vector(query.trim)\n")
    Files.writeString(root.resolve("src/Search.scala"), onIt)
    val kept = ChangeGroups.again(root, split.id, group, answer(withSynonyms(apart)), seenAgain).toOption.get
    assert(kept.group(group).get.conflict.exists(_.contains("edited by hand near line 3")), kept)
    assert(ChangeGroups.decide(root, split.id, Set(group), Set.empty).isLeft)
    assertEquals(read(root, "src/Search.scala"), onIt)
  }

  // spec: aivrelon-179/AC-7.1.1
  test("rejecting what an undecided group needs marks that group, so it is never accepted without a word") {
    val root = project()
    val split = ChangeGroups.propose(
      root,
      "Synonyms",
      Vector(
        "src/Synonyms.scala" -> Some(synonyms),
        "test/SynonymsTest.scala" -> Some("class SynonymsTest:\n  Synonyms.of(\"x\")\n")
      )
    ).toOption.get
    val left = ChangeGroups.decide(root, split.id, Set.empty, Set(id(split, "Code in src"))).toOption.get.left.get
    val tests = left.group(id(split, "Tests")).get
    assert(tests.conflict.exists(_.contains("it needs \"Code in src\", which was rejected")), tests)
    assert(ChangeGroups.decide(root, split.id, Set(tests.id), Set.empty).left.exists(_.contains("which was rejected")))
    assert(!Files.exists(root.resolve("test/SynonymsTest.scala")))
  }

  // spec: aivrelon-179/AC-7.3.1
  test("the commit of an accepted set reads Git's text in the form of the working tree") {
    assume(PlatformTools.program("git").nonEmpty)
    val root = Files.createTempDirectory("aivrelon-groups-crlf").toRealPath()
    val git = VersionControl(root, Vcs.Git)
    git.init()
    Vector("user.name" -> "Test", "user.email" -> "test@example.invalid", "commit.gpgsign" -> "false")
      .foreach((key, value) => git.invoke("config", key, value))
    Files.writeString(root.resolve(".gitattributes"), "*.txt text eol=crlf\n")
    Files.writeString(root.resolve("a.txt"), "one\r\ntwo\r\nthree\r\n")
    git.invoke("add", "--all")
    git.invoke("commit", "-q", "-m", "start")
    val split = ChangeGroups.propose(root, "Two", Vector("a.txt" -> Some("one\nTWO\nthree\n"))).toOption.get
    val accepted =
      ChangeGroups.decide(root, split.id, split.groups.map(_.id).toSet, Set.empty).toOption.get.accepted.get
    assertEquals(read(root, "a.txt"), "one\r\nTWO\r\nthree\r\n")
    // Git busy with the index: nothing is committed, HEAD stays.
    val start = git.invoke("rev-parse", "HEAD").trim
    Files.writeString(root.resolve(".git/index.lock"), "")
    assertEquals(ChangeGroups.commit(root, accepted, "Two").left.map(_.contains("index.lock")), Left(true))
    assertEquals(git.invoke("rev-parse", "HEAD").trim, start)
    Files.delete(root.resolve(".git/index.lock"))
    assert(ChangeGroups.commit(root, accepted, "Two").isRight)
    assertEquals(git.invoke("cat-file", "blob", "HEAD:a.txt"), "one\nTWO\nthree\n")
    assertEquals(git.invoke("status", "--porcelain").trim, "")
  }
