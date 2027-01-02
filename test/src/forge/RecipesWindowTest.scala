package forge

import java.nio.file.{Files, Path}
import java.util.prefs.Preferences
import javafx.scene.control.{Button, Hyperlink, TextArea, TextField}
import javafx.scene.layout.VBox

/** Tools → Project Recipes (aivrelon-178): proposals confirmed, a changed file asked again, a run with its end and log.
  */
class RecipesWindowTest extends UiSuite:
  private def button(view: VBox, title: String) =
    on(nodes(view).collectFirst { case found: Button if found.getText == Ui.shown(title) => found })

  // spec: aivrelon-178/AC-4.1
  // spec: aivrelon-178/AC-3.1
  // spec: aivrelon-178/AC-5.1
  // spec: aivrelon-178/AC-2.2
  test("proposals are saved as recipes; a changed file is approved before it runs; a run shows its end and its log") {
    assume(!PlatformTools.windows, "the recipe is a shell script")
    val root = Files.createTempDirectory("aivrelon-recipes-window").toRealPath()
    Files.createDirectories(root.resolve("scripts"))
    Files.writeString(root.resolve("scripts/check.sh"), "#!/bin/sh\necho checked one\necho checked two\n")
    root.resolve("scripts/check.sh").toFile.setExecutable(true)
    Files.writeString(root.resolve("AGENTS.md"), "Check with `scripts/check.sh`.\n")
    val approvals =
      Recipes.Approvals(Preferences.userRoot().node("aivrelon-test-recipes-window-" + java.util.UUID.randomUUID()))
    var questions = Vector.empty[RecipesWindow.Question]
    var opened = Vector.empty[Path]
    val queue = TaskQueue()
    def open() = shown(RecipesWindow.content(
      root,
      approvals,
      question => { questions :+= question; true },
      path => opened :+= path,
      Some(queue),
      () => RunScope.Sandbox.Missing("none in this test"),
      root.resolveSibling(root.getFileName.toString + "-logs"),
      root.resolveSibling(root.getFileName.toString + "-locks")
    ))
    val first = open()
    assert(on(nodes(first).exists {
      case field: TextField => field.getAccessibleText == "Check command" && field.getText == "scripts/check.sh"
      case _                => false
    }))
    assert(!Files.exists(root.resolve(Recipes.file)))
    press(first, "Save as recipes")
    assert(Files.isRegularFile(root.resolve(Recipes.file)))
    assert(approvals.approved(root, Recipes.read(root).toOption.flatten.get))
    assert(button(first, "Run Check").exists(!_.isDisabled))

    // Changed outside: shown whole, and nothing runs before it is approved.
    Files.writeString(root.resolve(Recipes.file), "[check]\ncommand = [\"scripts/check.sh\", \"--again\"]\n")
    val second = open()
    assert(button(second, "Run Check").exists(_.isDisabled))
    assert(on(nodes(second).exists {
      case area: TextArea => area.getAccessibleText == "Recipes file" && area.getText.contains("--again")
      case _              => false
    }))
    // The check approved elsewhere (Allow tests in the pipeline) may run; the others wait for the file's approval.
    Files.writeString(
      root.resolve(Recipes.file),
      "[check]\ncommand = [\"scripts/check.sh\", \"--again\"]\n\n[build]\ncommand = [\"scripts/check.sh\", \"--build\"]\n"
    )
    approvals.approve(root, Recipes.read(root).toOption.flatten.get.get(Recipes.Step.Check).get)
    val partly = open()
    assert(button(partly, "Run Check").exists(!_.isDisabled))
    assert(button(partly, "Run Build").exists(_.isDisabled))
    press(partly, "Approve these recipes")
    assert(button(partly, "Run Build").exists(!_.isDisabled))
    Files.writeString(root.resolve(Recipes.file), "[check]\ncommand = [\"scripts/check.sh\", \"--again\"]\n")
    val second2 = open()
    assert(button(second2, "Run Check").exists(!_.isDisabled))

    press(second2, "Run Check")
    waitFor("the run ended")(nodes(second2).exists {
      case link: Hyperlink => link.isVisible
      case _               => false
    })
    // Without a sandbox it was said before the run, once.
    assertEquals(questions.map(_.headline), Vector("Run without a sandbox?"))
    assert(questions.head.words.contains("Sandbox: none (none in this test)"), questions.head.words)
    val output = on(nodes(second2).collectFirst {
      case area: TextArea if area.getAccessibleText == "Recipe output" => area.getText
    }.get)
    assertEquals(output, "checked one\nchecked two")
    assertEquals(queue.now.map(_.state), Vector(TaskQueue.State.Done))
    on(nodes(second2).collectFirst { case link: Hyperlink => link }.get.fire())
    assertEquals(opened.size, 1)
    assert(Files.readString(opened.head).contains("checked two"))
    press(second2, "Run Check")
    waitFor("the second run ended")(queue.now.size == 2 && queue.now.forall(_.state != TaskQueue.State.Running))
    assertEquals(questions.size, 1)
  }

  test("a project without recipes or commands in its documents says how to write them") {
    val root = Files.createTempDirectory("aivrelon-recipes-window-empty").toRealPath()
    val approvals = Recipes.Approvals(Preferences.userRoot().node("aivrelon-test-recipes-empty-" +
      java.util.UUID.randomUUID()))
    val view = shown(RecipesWindow.content(root, approvals, _ => false, _ => ()))
    assert(on(nodes(view).exists {
      case label: javafx.scene.control.Label => label.getText.contains("name no commands")
      case _                                 => false
    }))
  }
