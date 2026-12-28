package forge

import javafx.scene.control.ScrollPane
import javafx.scene.layout.VBox

class AppOutlineTest extends AppSuite:
  private val many = (1 to 80).map(n => s"  int method$n() { return $n; }\n").mkString("class Big {\n", "", "}\n")
  override protected def files = Map("Big.java" -> many)

  test("a long outline scrolls under the tree and does not cover it") {
    open("Big.java")
    waitFor("the outline is read")(ide.outlined.size > 80)
    Thread.sleep(700)
    val (height, treeEnds, outlineStarts) = on {
      val box = ide.outlineToggle.getParent.asInstanceOf[VBox]
      box.applyCss()
      box.layout()
      val scroll = box.getChildren.get(box.getChildren.size - 1).asInstanceOf[ScrollPane]
      (scroll.getHeight, ide.fileTree.getBoundsInParent.getMaxY, ide.outlineToggle.getBoundsInParent.getMinY)
    }
    assert(height <= 221, s"the outline is $height high")
    assert(treeEnds <= outlineStarts + 0.5, s"the tree ends at $treeEnds, the outline starts at $outlineStarts")
  }
