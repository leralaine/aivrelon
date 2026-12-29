package forge

import java.nio.file.Files
import javafx.scene.control.{Label, TextArea}
import javafx.scene.input.{MouseButton, MouseDragEvent}

/** The steps of a workflow changed with the mouse in its window. */
class WorkflowWindowTest extends UiSuite:
  test("a step is added from the palette, and one dragged onto another makes it wait") {
    val root = Files.createTempDirectory("aivrelon-workflow-window").toRealPath()
    val view = on(WorkflowWindow.content(root, _ => true, () => true))
    shown(view)
    val area = on(nodes(view).collectFirst { case found: TextArea if found.isEditable => found }.get)
    on(area.setText("check: problems\n"))
    press(view, "+ tests")
    assertEquals(on(area.getText), "check: problems\ntests: tests\n")
    def step(name: String) = nodes(view).collectFirst { case box: Label if box.getUserData == name => box }.get
    on {
      val (from, to) = (step("check"), step("tests"))
      to.fireEvent(MouseDragEvent(
        MouseDragEvent.MOUSE_DRAG_RELEASED,
        0,
        0,
        0,
        0,
        MouseButton.PRIMARY,
        1,
        false,
        false,
        false,
        false,
        true,
        false,
        false,
        false,
        false,
        null,
        from
      ))
    }
    assertEquals(on(area.getText), "check: problems\ntests: tests after check\n")
  }
