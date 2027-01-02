package forge

import java.nio.file.Path
import javafx.scene.control.{CheckBox, Hyperlink, TextArea, TextField}
import javafx.scene.layout.{Priority, VBox}
import scala.util.{Failure, Success}

import Recipes.{Book, Recipe}

/** Tools → Project Recipes…: the project's own commands (aivrelon-178). Without a recipes file it proposes the commands
  * that AGENTS.md or README name, for the person to confirm. A file the person has not approved is shown whole and
  * nothing of it runs. An approved recipe runs beside the window, in the Tasks panel, where it can be stopped; the end
  * of its output is shown with a link to the whole log.
  */
object RecipesWindow:
  /** What the window asks: a headline, the words, the button that says yes, and whether it is a risk. */
  case class Question(headline: String, words: String, action: String, danger: Boolean)

  def content(
    root: Path,
    approvals: Recipes.Approvals,
    confirm: Question => Boolean,
    openLog: Path => Unit,
    queue: Option[TaskQueue] = None,
    sandbox: () => RunScope.Sandbox = () => RunScope.current,
    logs: Path = Recipes.logs,
    locks: Path = Recipes.logs.resolveSibling("locks")
  ): VBox = View(root, approvals, confirm, openLog, queue, sandbox, logs, locks).whole

  private final class View(
    root: Path,
    approvals: Recipes.Approvals,
    confirm: Question => Boolean,
    openLog: Path => Unit,
    queue: Option[TaskQueue],
    sandbox: () => RunScope.Sandbox,
    logs: Path,
    locks: Path
  ):
    val whole = VBox(10)
    whole.setPadding(javafx.geometry.Insets(12))
    val note = Ui.label("", "muted wrap")
    val body = VBox(8)
    val output = TextArea()
    output.setEditable(false)
    output.setPrefRowCount(12)
    output.getStyleClass.add("code-output")
    output.setAccessibleText("Recipe output")
    VBox.setVgrow(output, Priority.ALWAYS)
    val log = Hyperlink("Open the whole log")
    log.setVisible(false)
    log.setManaged(false)
    var lastLog = Option.empty[Path]
    log.setOnAction(_ => lastLog.foreach(openLog))
    var running = Option.empty[Recipes.Stopper]
    val stop = Ui.button("Stop")(running.foreach(_.stop()))
    stop.setDisable(true)
    // A run without a sandbox is said once per window, before the first such run.
    var warned = false
    whole.getChildren.addAll(
      Ui.label("Project Recipes", "window-title"),
      Ui.label(
        s"The project's own commands, from ${Recipes.file} (kept in Git). Each is a list of words, never a line " +
          "for a shell.",
        "muted wrap"
      ),
      body,
      Ui.row(stop, log),
      output,
      note
    )

    def say(text: String): Unit = note.setText(Ui.shown(text))

    def refresh(): Unit =
      body.getChildren.clear()
      Recipes.read(root) match
        case Left(problem)     => body.getChildren.add(Ui.label("The recipes cannot be read: " + problem, "wrap"))
        case Right(None)       => proposals()
        case Right(Some(book)) => recipes(book)

    /** No file yet: what the documents name, to confirm. Nothing of it runs before it is saved. */
    def proposals(): Unit =
      val found = Recipes.propose(root)
      if found.isEmpty then
        body.getChildren.add(Ui.label(
          "The project has no recipes, and AGENTS.md or README name no commands for them. Write " +
            s"${Recipes.file} by hand (docs/recipes.md of aivrelon describes it).",
          "wrap"
        ))
      else
        body.getChildren.add(Ui.label(
          "The project has no recipes yet. These commands were found in AGENTS.md or README; nothing runs until " +
            "you save them:",
          "wrap"
        ))
        val rows = found.map { recipe =>
          val chosen = CheckBox(recipe.step.title)
          chosen.setSelected(true)
          chosen.setPrefWidth(150)
          val words = TextField(recipe.command.map(word => if word.contains(' ') then s"\"$word\"" else word)
            .mkString(" "))
          words.setAccessibleText(recipe.step.title + " command")
          Ui.grow(words)
          body.getChildren.add(Ui.row(chosen, words))
          (recipe, chosen, words)
        }
        body.getChildren.add(Ui.button("Save as recipes", "primary-button") {
          val kept = rows.collect {
            case (recipe, chosen, words) if chosen.isSelected =>
              scala.util.Try(CommandLine.arguments(words.getText).toVector).toOption.map(all =>
                recipe.copy(command =
                  all
                )
              )
          }.flatten
          if kept.isEmpty then say("Choose at least one recipe")
          else
            Recipes.save(root, kept) match
              case Left(problem) => say(problem)
              case Right(book)   =>
                // The person wrote these words here: saving them is approving them.
                approvals.approve(root, book)
                say(s"Saved ${Recipes.file}; commit it so that the project keeps its recipes")
                refresh()
        })

    def recipes(book: Book): Unit =
      val approved = approvals.approved(root, book)
      if !approved then
        val text = TextArea(book.text)
        text.setEditable(false)
        text.setPrefRowCount(8)
        text.getStyleClass.add("code-output")
        text.setAccessibleText("Recipes file")
        body.getChildren.addAll(
          Ui.label(
            "These recipes are new or changed since you approved them. A command in a file is not run before you " +
              "approve it:",
            "wrap"
          ),
          text,
          Ui.button("Approve these recipes", "primary-button") {
            approvals.approve(root, book)
            say("Approved; a change of the file is asked about again")
            refresh()
          }
        )
      // A recipe approved elsewhere (the check, by allowing tests in the pipeline) may run while the others wait.
      book.recipes.foreach(recipe => body.getChildren.add(row(recipe, approvals.approved(root, recipe))))

    def row(recipe: Recipe, approved: Boolean) =
      val title = TextField()
      title.setPromptText("Title of the task")
      title.setAccessibleText("Title of the task")
      title.setPrefColumnCount(18)
      val marks = Vector(
        Option.when(recipe.isFull)("one full check at a time"),
        Option.when(recipe.network)("network"),
        Option.when(Recipes.asks(recipe).nonEmpty)("asks: " + Recipes.asks(recipe).map(_.title).mkString(", "))
      ).flatten
      val words = Ui.label(
        recipe.words(Recipes.onWindows).mkString(" ") +
          (if marks.isEmpty then "" else marks.mkString("  (", "; ", ")")),
        "muted wrap"
      )
      Ui.grow(words)
      val go = Ui.button(s"Run ${recipe.step.title}")(start(recipe, title.getText.trim))
      go.setDisable(!approved)
      val parts = Vector(Ui.label(recipe.step.title, "field-label"), words) ++
        Option.when(recipe.command.contains("{title}"))(title).toVector :+ go
      val made = Ui.row(parts*)
      made.setUserData(recipe.step)
      made

    /** What is asked before a run: the things asked for apart, and the lack of a sandbox. */
    def agreed(recipe: Recipe, words: Vector[String]): Boolean =
      val asks = Recipes.asks(recipe)
      val found = sandbox()
      val scope = Recipes.scope(recipe, root, words)
      (asks.isEmpty || confirm(Question(
        s"${recipe.step.title}: ${asks.map(_.title).mkString(" and ")}",
        s"${words.mkString(" ")}\n\nThis recipe means ${asks.map(_.title).mkString(" and ")}, which is asked for " +
          "every time.\n\n" + RunScope.describe(scope, found).mkString("\n"),
        "Run",
        danger = true
      ))) &&
      (found.available || warned || {
        warned = confirm(Question(
          "Run without a sandbox?",
          RunScope.describe(scope, found).mkString("\n") + "\n\nThe recipe can write outside the project and reach " +
            "the network. You may go on without a sandbox.",
          "Run without a sandbox",
          danger = true
        ))
        warned
      })

    def start(recipe: Recipe, title: String): Unit =
      val words = Recipes.command(recipe, Map("title" -> Vector(title)))
      if running.nonEmpty then say("A recipe runs already; stop it or wait for it")
      else if recipe.command.contains("{title}") && title.isEmpty then say("Type the title of the task first")
      else if agreed(recipe, words) then
        val stopper = Recipes.Stopper()
        running = Some(stopper)
        stop.setDisable(false)
        output.clear()
        say(s"${recipe.step.title} runs: ${words.mkString(" ")}")
        InBackground(Recipes.run(
          recipe,
          root,
          Map("title" -> Vector(title)),
          sandbox(),
          queue,
          stopper,
          logs,
          locks,
          said => Threads.ui(say(s"${recipe.step.title} $said"))
        )) { done =>
          running = None
          stop.setDisable(true)
          done match
            case Success(result) =>
              output.setText(result.tail)
              lastLog = Some(result.named.getOrElse(result.log))
              log.setVisible(true)
              log.setManaged(true)
              say(result.words.capitalize)
            case Failure(problem) => say(InBackground.message(problem))
        }

    refresh()
