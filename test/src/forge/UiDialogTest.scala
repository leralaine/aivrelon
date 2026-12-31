package forge

import javafx.scene.Scene
import javafx.scene.control.{ButtonType, DialogPane, Label, ScrollPane}

class UiDialogTest extends UiSuite:
  private def pane(lines: Int): DialogPane =
    val made = DialogPane()
    val text = Label((1 to lines).map("line " + _).mkString("\n"))
    text.setWrapText(true)
    made.setContent(text)
    made.setPrefWidth(400)
    made.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE)
    made.getButtonTypes.setAll(ButtonType.CANCEL, ButtonType.OK)
    Scene(made)
    made

  test("a dialog with a long text scrolls and keeps its buttons on the screen") {
    on {
      val long = pane(200)
      Ui.hold(long, 300)
      assert(long.getContent.isInstanceOf[ScrollPane])
      assertEquals(long.prefHeight(400), 300.0)
      long.resize(400, 300)
      long.layout()
      val button = long.lookupButton(ButtonType.OK)
      val place = long.sceneToLocal(button.localToScene(button.getBoundsInLocal))
      assert(place.getMaxY <= 300, place)
      val short = pane(2)
      Ui.hold(short, 300)
      assert(short.getContent.isInstanceOf[Label], "a short one stays as it is")
    }
  }
