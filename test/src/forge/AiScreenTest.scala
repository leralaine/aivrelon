package forge

import java.nio.file.{Files, Path}
import javafx.scene.Node
import javafx.scene.control.{Button, Label, ListView, TabPane, TextArea}
import scala.jdk.CollectionConverters.*
import Pipeline.{Outcome, Progress, Stage}

/** The AI screen with a stand-in AI on a real Git working copy: the readiness scenario of the AI-mode ideas
  * (aivrelon-174).
  */
class AiScreenTest extends UiSuite:
  private def git(folder: Path, args: String*): String = VersionControl(folder, Vcs.Git).invoke(args*)

  /** Explore makes the working copy and asks one question; propose writes the requirements; the first apply fails its
    * check, the one after a remark passes and commits.
    */
  private final class Played extends AiScreen.Hands:
    @volatile var done = Vector.empty[Stage]
    @volatile var opened = Vector.empty[(Path, String, Option[Int])]
    @volatile var asked = Vector.empty[String]
    val copy: Path = Files.createTempDirectory("aivrelon-ai-screen-copy").toRealPath()
    def work(stopped: () => Boolean) = new Pipeline.Work:
      def perform(stage: Stage, progress: Progress): Outcome =
        done :+= stage
        val run = progress.now
        stage match
          case Stage.Explore =>
            if run.copy.isEmpty then
              git(copy, "init", "-b", "main")
              git(copy, "config", "user.name", "Test")
              git(copy, "config", "user.email", "test@example.invalid")
              git(copy, "config", "commit.gpgsign", "false")
              Files.createDirectories(copy.resolve("src"))
              Files.writeString(copy.resolve("src/app.txt"), "one\n")
              git(copy, "add", "--all")
              git(copy, "commit", "-m", "start")
              git(copy, "checkout", "-q", "-b", run.branch)
              progress.keep(_.copy(copy = Some(copy), base = "main"))
            if run.decisions.isEmpty then
              progress.keep(Pipeline.ask(
                _,
                stage,
                Vector(Pipeline.Asked(
                  "What is shown on a match?",
                  "behaviour",
                  Vector("Only the matches", "The whole section"),
                  Vector("fewer settings on the screen", "every setting of a matching section")
                ))
              ))
            Outcome(None, "Explored")
          case Stage.Propose =>
            val file = run.folder + "/requirements.md"
            Files.createDirectories(copy.resolve(run.folder))
            Files.writeString(
              copy.resolve(file),
              "# Search\n\n## R-1 Show the matches\n\n- AC-1.1 only matching settings stay\n"
            )
            Outcome(None, "Requirements written", Vector(file))
          case Stage.Apply =>
            val open = run.step(Stage.Apply).open
            progress.keep(Pipeline.answered(_, stage, open.map(_.id -> ("fixed", true)).toMap))
            val files = Vector("src/app.txt", run.folder + "/requirements.md")
            if open.isEmpty then
              Files.writeString(copy.resolve("src/app.txt"), "two\n")
              Outcome(Some("The tests did not pass: 0 of 1 passed"), "", files)
            else
              Files.writeString(copy.resolve("src/app.txt"), "three\n")
              git(copy, "add", "--all")
              git(copy, "commit", "-m", run.branch + ": search")
              val sha = git(copy, "rev-parse", "HEAD").trim
              progress.keep(_.copy(draft = sha))
              Outcome(None, s"the checks passed (1 of 1 passed), committed ${sha.take(7)}", files, waits = true)
          case Stage.Archive => Outcome(None, "put away")
    def confirm(question: PipelineWindow.Question) =
      asked :+= question.headline
      true
    def openInIde(copy: Path, file: String, line: Option[Int]) = opened :+= ((copy, file, line))
    def openCopy(copy: Path) = ()

  private def labels(view: Node) = nodes(view).collect { case label: Label if label.getText != null => label }
  private def said(view: Node, start: String) = labels(view).exists(l => l.getText.startsWith(start) && l.isVisible)
  private def area(view: Node, name: String) =
    nodes(view).collectFirst { case found: TextArea if found.getAccessibleText == name => found }.get
  private def list(view: Node, name: String) =
    nodes(view).collectFirst { case found: ListView[?] if found.getAccessibleText == name => found }.get
  private def tab(view: Node, name: String): Unit = on {
    val pane = nodes(view).collectFirst { case found: TabPane => found }.get
    pane.getSelectionModel.select(pane.getTabs.asScala.find(_.getText == name).get)
  }
  private def stage(view: Node, name: String) =
    nodes(view).collectFirst {
      case box: javafx.scene.layout.VBox if box.getUserData == Stage.valueOf(name) => box.getAccessibleText
    }
      .getOrElse("")

  test("the readiness scenario: a task, a question, requirements, changes, a failing check, a fix, a commit") {
    val root = Files.createTempDirectory("aivrelon-ai-screen").toRealPath()
    val hands = Played()
    val screen = on(AiScreen.Screen(root, hands))
    val view = shown(screen.node)
    assert(on(said(view, "Start with New task")))
    press(view, "New task")
    on(area(view, "New task").setText("Add search to the settings"))
    press(view, "Start")
    waitFor("explore asks")(said(view, "Explore waits for your answers to its questions"))
    assertEquals(on(stage(view, "Explore")), "Stage Explore, Needs your decision")
    assert(on(said(view, "Add search to the settings")), "the title")
    assert(on(said(view, AiScreen.process.take(20))))
    assert(on(said(view, "Question 1 (behaviour): What is shown on a match?")))
    assert(on(said(view, "fewer settings on the screen")), "what an answer changes")
    assert(on(nodes(view).collectFirst { case b: Button if b.getText == "Approve" => b.isDisabled }.contains(true)))

    press(view, "Only the matches")
    waitFor("propose waits")(said(view, "Propose waits for you: read the requirements"))
    assertEquals(on(stage(view, "Explore")), "Stage Explore, Done")
    tab(view, "Requirements")
    waitFor("the requirements are read")(area(view, "Requirements").getText.contains("1 requirements, 1 criteria"))
    val requirements = on(area(view, "Requirements").getText)
    assert(requirements.contains("## R-1 Show the matches"), requirements)
    assert(requirements.contains("1. What is shown on a match?\n   Decided: Only the matches"), requirements)

    press(view, "Accept requirements")
    waitFor("apply fails its check")(said(view, "Apply failed: The tests did not pass: 0 of 1 passed"))
    assertEquals(on(stage(view, "Apply")), "Stage Apply, Failed")
    tab(view, "Changes")
    waitFor("the changes are listed")(list(view, "Changed files").getItems.size == 2)
    val files = on(list(view, "Changed files").getItems.asScala.toVector.map(_.asInstanceOf[TaskChanges.Change]))
    val branch = Pipeline.Store(root).runs.head.branch
    assertEquals(
      files.map(one => (one.file, one.kind, one.task)).toSet,
      Set(
        ("src/app.txt", TaskChanges.Kind.Changed, true),
        (s"specs/$branch/requirements.md", TaskChanges.Kind.Added, true)
      )
    )
    on(list(view, "Changed files").getSelectionModel.select(files.indexWhere(_.file == "src/app.txt")))
    waitFor("the diff is shown")(nodes(view).exists {
      case code: org.fxmisc.richtext.CodeArea => code.getAccessibleText == "Changes" && code.getText.contains("+two")
      case _                                  => false
    })
    press(view, "Open in IDE")
    assertEquals(hands.opened, Vector((hands.copy, "src/app.txt", Some(1))))
    tab(view, "Checks")
    waitFor("the criteria are read")(area(view, "Criteria").getText.contains("AC-1.1 only matching settings stay"))
    assert(on(said(view, "Tests are not allowed, so no check runs. Apply (Failed): The tests did not pass")))

    on(area(view, "Message").setText("Say three"))
    press(view, "Ask the AI to fix")
    waitFor("apply passes after the fix")(said(view, "Apply waits for you: the checks passed"))
    assert(on(said(view, "You")))
    assert(on(nodes(view).exists {
      case bubble: javafx.scene.layout.VBox => bubble.getAccessibleText == "You: Remark on apply: Say three"
      case _                                => false
    }))
    tab(view, "Preview")
    waitFor("the preview says what is unknown")(said(view, "aivrelon has no preview of the running app"))
    assert(on(labels(view).exists(_.getText.contains("is unknown"))))

    press(view, "Finish without publishing...")
    waitFor("the task is finished")(list(view, "Finished tasks").getItems.size == 1)
    assertEquals(hands.asked, Vector("Finish without publishing?"))
    // Answering the question passed explore without asking the AI again.
    assertEquals(hands.done, Vector(Stage.Explore, Stage.Propose, Stage.Apply, Stage.Apply, Stage.Archive))
    val kept = Pipeline.Store(root).archived.head
    assert(kept.local && kept.decisions.map(_.answer) == Vector("Only the matches"))
    on(screen.close())
  }

  test("a task saved before comes back, and the tabs say what is not known yet") {
    val root = Files.createTempDirectory("aivrelon-ai-screen").toRealPath()
    Pipeline.Store(root).save(Pipeline.local("Add search to the settings"))
    val screen = on(AiScreen.Screen(root, Played()))
    val view = shown(screen.node)
    waitFor("the task is shown")(said(view, "Add search to the settings"))
    assertEquals(on(stage(view, "Explore")), "Stage Explore, Not started")
    assert(on(nodes(view).collectFirst { case b: Button if b.getText == "Go on" => b.isDisabled }.contains(false)))
    tab(view, "Requirements")
    waitFor("no working copy yet")(area(view, "Requirements").getText.startsWith("No working copy yet"))
    tab(view, "Changes")
    waitFor("no changes")(said(view, "No working copy yet: explore makes it."))
    tab(view, "Checks")
    waitFor("nothing ran")(area(view, "Criteria").getText.startsWith("Unknown: there is no working copy"))
    assert(on(said(view, "Tests are not allowed, so no check runs. Apply has not run")))
    on(screen.close())
  }

  test("a message and a setting go onto what another view saved, and a full dialog still shows the new turn") {
    val root = Files.createTempDirectory("aivrelon-ai-screen").toRealPath()
    val store = Pipeline.Store(root)
    val started = Pipeline.local("Add search to the settings")
    val full = (1 until ChatHistory.most).foldLeft(started)((run, n) =>
      Pipeline.talk(run, ChatTurn.Role.Agent, "turn " + n)
    )
    store.save(full)
    val screen = on(AiScreen.Screen(root, Played()))
    val view = shown(screen.node)
    waitFor("the task is shown")(said(view, "Add search to the settings"))
    // The pipeline window writes a message meanwhile: this screen still shows the run without it.
    store.save(Pipeline.message(full, "From the window"))

    on(area(view, "Message").setText("From the screen"))
    press(view, "Send")
    def bubble(text: String) = nodes(view).exists {
      case one: javafx.scene.layout.VBox => one.getAccessibleText == text
      case _                             => false
    }
    waitFor("both messages are saved")(store.find(started.id).exists(_.chat.map(_.text).takeRight(2) ==
      Vector("From the window", "From the screen")))
    assertEquals(store.find(started.id).get.chat.size, ChatHistory.most)
    waitFor("the dialog shows the new turn")(bubble("You: From the screen") && bubble("You: From the window"))

    store.save(Pipeline.message(store.find(started.id).get, "Again from the window"))
    on(nodes(view).collectFirst {
      case box: javafx.scene.control.CheckBox if box.getText.startsWith("Allow tests") => box
    }.get.fire())
    waitFor("the setting is saved onto the latest run")(store.find(started.id).exists(run =>
      run.allowTests && run.chat.last.text == "Again from the window"
    ))
    on(screen.close())
  }

  private def levelBox(view: Node, name: String) =
    nodes(view).collectFirst {
      case box: javafx.scene.control.ComboBox[?] if box.getAccessibleText == name =>
        box.asInstanceOf[javafx.scene.control.ComboBox[Pipeline.Control]]
    }.get

  test("a new task takes the project's level and shows its stages; step by step, explore waits before it starts") {
    val root = Files.createTempDirectory("aivrelon-ai-screen").toRealPath()
    val levels = Pipeline.Levels.held(Pipeline.Control.StepByStep)
    val hands = Played()
    val screen = on(AiScreen.Screen(root, hands, levels))
    val view = shown(screen.node)
    press(view, "New task")
    assertEquals(on(levelBox(view, "Level of control").getValue), Pipeline.Control.StepByStep)
    def plan = on(labels(view).find(_.getAccessibleText == "Stages of the level").get.getText)
    assert(plan.contains("Explore: waits for you before it starts and after its work"), plan)
    on(levelBox(view, "Level of control").setValue(Pipeline.Control.Fast))
    assert(plan.startsWith("Fast: a short look at the project"), plan)
    assert(plan.contains("Propose: goes on by itself; a question becomes an assumption you can change"), plan)
    on(levelBox(view, "Level of control").setValue(Pipeline.Control.StepByStep))
    on(area(view, "New task").setText("Add search to the settings"))
    press(view, "Start")
    waitFor("explore waits to start")(said(view, "Explore waits for your approval to start"))
    assertEquals(hands.done, Vector.empty)
    assertEquals(on(levelBox(view, "Level of the task").getValue), Pipeline.Control.StepByStep)
    press(view, "Start explore")
    waitFor("explore asks")(said(view, "Explore waits for your answers to its questions"))
    assertEquals(hands.done, Vector(Stage.Explore))
    on(screen.close())
  }

  test("one question at a time: the others wait in a list, and Fast shows its assumptions") {
    val root = Files.createTempDirectory("aivrelon-ai-screen").toRealPath()
    val store = Pipeline.Store(root)
    val asked = Pipeline.ask(
      Pipeline.local("Add search to the settings"),
      Stage.Explore,
      Vector(
        Pipeline.Asked(
          "Which screen?",
          "behaviour",
          Vector("Settings", "Everywhere"),
          Vector("one screen", ""),
          "Settings"
        ),
        Pipeline.Asked("Index the plugins too?", "cost", Vector("Yes", "No"))
      )
    )
    store.save(asked)
    val screen = on(AiScreen.Screen(root, Played()))
    val view = shown(screen.node)
    waitFor("the first question is shown")(said(view, "Question 1 (behaviour): Which screen?"))
    def buttons = on(nodes(view).collect { case b: Button => b.getText }.toVector)
    assert(buttons.contains("Settings (default)") && !buttons.contains("Yes"), buttons.toString)
    assert(on(labels(view).exists(label =>
      label.getAccessibleText == "Waiting questions" &&
        label.getText.contains("Question 2 (cost): Index the plugins too?")
    )))
    press(view, "Settings (default)")
    waitFor("the second question comes")(said(view, "Question 2 (cost): Index the plugins too?"))
    waitFor("the answer is saved")(store.find(asked.id).exists(_.decisions.map(_.answer) == Vector("Settings", "")))
    on(screen.close())

    val fast = Files.createTempDirectory("aivrelon-ai-screen").toRealPath()
    Pipeline.Store(fast).save(Pipeline.ask(
      Pipeline.local("Add search to the settings", level = Pipeline.Control.Fast),
      Stage.Explore,
      Vector(Pipeline.Asked("Which screen?", "behaviour", Vector("Settings", "Everywhere"), default = "Everywhere"))
    ))
    val second = on(AiScreen.Screen(fast, Played()))
    val shownFast = shown(second.node)
    waitFor("the assumption is shown")(said(shownFast, "Assumed 1 (behaviour): Which screen? — Everywhere"))
    tab(shownFast, "Requirements")
    waitFor("the requirements say it is assumed")(area(
      shownFast,
      "Requirements"
    ).getText.contains("Assumed: Everywhere"))
    on(second.close())
  }

  test("Go on with a task another view moved on shows it as it is; coming back lists tasks made elsewhere") {
    val root = Files.createTempDirectory("aivrelon-ai-screen").toRealPath()
    val store = Pipeline.Store(root)
    val first = Pipeline.local("Add search to the settings")
    store.save(first)
    val hands = Played()
    val screen = on(AiScreen.Screen(root, hands))
    val view = shown(screen.node)
    waitFor("the task is shown")(said(view, "Add search to the settings"))
    // The Issue to Pull Request window writes to the same task meanwhile.
    store.save(Pipeline.message(first, "From the window"))
    press(view, "Go on")
    assert(on(said(view, "The task changed in another window")))
    assertEquals(hands.done, Vector.empty)
    assert(on(nodes(view).exists {
      case one: javafx.scene.layout.VBox => one.getAccessibleText == "You: From the window"
      case _                             => false
    }))
    // A task made elsewhere (by /task, say) is listed once the person comes back to AI mode.
    val other = Pipeline.local("Count to three", branch = "task-count", now = first.created + 1000)
    store.save(other)
    on(screen.refresh())
    waitFor("the new task is listed")(list(view, "Active tasks").getItems.asScala.exists {
      case run: Pipeline.Run => run.id == other.id
      case _                 => false
    })
    assert(on(said(view, "Add search to the settings")), "the task on screen stays")
    on(screen.close())
  }

  test("a remark refused because another view moved the task stays in the message field") {
    val root = Files.createTempDirectory("aivrelon-ai-screen").toRealPath()
    val store = Pipeline.Store(root)
    val untrusted = Pipeline.trust(Pipeline.local("Add search to the settings"), Stage.Explore, false)
    val waiting = Pipeline.finished(untrusted, Stage.Explore, None, "Explored", Vector.empty)
    store.save(waiting)
    val screen = on(AiScreen.Screen(root, Played()))
    val view = shown(screen.node)
    waitFor("explore waits")(said(view, "Explore waits for you"))
    store.save(Pipeline.message(waiting, "From the window"))
    on(area(view, "Message").setText("Look at the plugins too"))
    press(view, "Ask the AI to fix")
    assert(on(said(view, "The task changed in another window")))
    assertEquals(on(area(view, "Message").getText), "Look at the plugins too")
    assertEquals(store.find(waiting.id).get.step(Stage.Explore).remarks, Vector.empty)
    on(screen.close())
  }
