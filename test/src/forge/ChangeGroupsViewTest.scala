package forge

import javafx.scene.control.{Label, ListView}
import java.nio.file.Files
import scala.jdk.CollectionConverters.*

/** The view of a proposal by groups, as the Proposals window and the AI screen place it. */
class ChangeGroupsViewTest extends UiSuite:
  // spec: aivrelon-179/AC-7.1.1
  test("a group is accepted after its dependencies were shown, another remarked on a line and rejected") {
    val root = Files.createTempDirectory("aivrelon-groups-view").toRealPath()
    Files.createDirectories(root.resolve("src"))
    Files.writeString(root.resolve("src/View.scala"), "object View\n")
    val split = ChangeGroups.propose(
      root,
      "Synonyms",
      Vector(
        "src/Synonyms.scala" -> Some("object Synonyms:\n  def of(word: String) = Vector(word)\n"),
        "test/SynonymsTest.scala" -> Some("class SynonymsTest:\n  Synonyms.of(\"x\")\n")
      )
    ).toOption.get
    var confirmed = Vector.empty[String]
    var agree = false
    var changed = 0
    val view = on(ChangeGroupsView(
      root,
      ChangeGroupsView.Hooks(
        changed = () => changed += 1,
        confirm = words =>
          confirmed :+= words
          agree
        ,
        ask = (_, _) => Some("name it better")
      )
    ))
    shown(view.node)
    on(view.show(Some(split.id)))
    def list[A](name: String) = on(nodes(view.node).collectFirst {
      case found: ListView[?] if found.getAccessibleText == name => found.asInstanceOf[ListView[A]]
    }.get)
    val groups = list[ChangeGroups.Group]("Groups of the proposal")
    assertEquals(on(groups.getItems.asScala.toVector.map(_.title)), Vector("Code in src", "Tests"))
    on(groups.getSelectionModel.select(1))
    press(view.node, "Accept")
    val told = on(nodes(view.node).collect { case label: Label if label.isVisible => label.getText })
    assert(told.exists(_.contains("Before accepting: \"Tests\" needs \"Code in src\" (uses Synonyms, of)")), told)
    press(view.node, "Apply Decisions")
    assert(confirmed.head.contains("needs \"Code in src\""), confirmed)
    assert(!Files.exists(root.resolve("test/SynonymsTest.scala")))
    agree = true
    press(view.node, "Apply Decisions")
    assert(Files.exists(root.resolve("test/SynonymsTest.scala")))
    assertEquals(changed, 1)
    assertEquals(on(view.accepted.map(_.files)), Some(Vector("test/SynonymsTest.scala")))
    assert(on(nodes(view.node).exists {
      case button: javafx.scene.control.Button => button.getText == "Commit Accepted..." && button.isVisible
      case _                                   => false
    }))
    // The group left: remarked on its added line, then rejected.
    assertEquals(on(groups.getItems.asScala.toVector.map(_.title)), Vector("Code in src"))
    val lines = list[ChangeGroups.Line]("Changes of the group")
    on(lines.getSelectionModel.select(lines.getItems.asScala.indexWhere(_.mark == '+')))
    press(view.node, "Remark on Line…")
    assertEquals(
      on(view.current.get.groups.head.remarks.map(remark => remark.line -> remark.text)),
      Vector(1 -> "name it better")
    )
    press(view.node, "Reject")
    press(view.node, "Apply Decisions")
    assertEquals(on(view.current), None)
    assertEquals(ChangeSets.proposals(root), Vector.empty)
    assert(!Files.exists(root.resolve("src/Synonyms.scala")))
  }
