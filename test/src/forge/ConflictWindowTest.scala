package forge

import javafx.scene.control.{Button, TextArea}
import javafx.stage.{Stage, Window}
import scala.jdk.CollectionConverters.*

/** The window of a merge conflict: what ends up in the file. */
class ConflictWindowTest extends UiSuite:
  override protected def keeps(opened: Stage): Boolean = Option(opened.getTitle).exists(_.contains("Conflicts in"))

  private val merged =
    "a\n<<<<<<< HEAD\nours one\n=======\ntheirs one\n>>>>>>> other\nb\n<<<<<<< HEAD\nours two\n=======\ntheirs two\n>>>>>>> other\nc\n"
  private var result = Option.empty[String]

  private def window: Stage =
    Window.getWindows.asScala.collect { case stage: Stage if stage.isShowing && keeps(stage) => stage }.head
  private def areas = nodes(window.getScene.getRoot).collect { case area: TextArea => area }
  private def buttonNamed(text: String) =
    nodes(window.getScene.getRoot).collectFirst { case button: Button if button.getText == text => button }.get
  private def click(texts: String*) = texts.foreach(text => on(buttonNamed(text).fire()))
  private def open(): Unit =
    result = None
    on(ConflictWindow.open(
      ui,
      "file.txt",
      Conflicts.read(merged).getOrElse(fail("no conflicts read")),
      text => result = Some(text)
    ))

  override def afterEach(context: AfterEach): Unit =
    on(Window.getWindows.asScala.toVector.collect { case s: Stage if s ne stage => s }.foreach(_.close()))
    super.afterEach(context)

  private def cannotApply = on(buttonNamed("Apply and mark resolved").isDisabled)

  test("nothing is applied before every difference is decided") {
    open()
    assert(cannotApply)
    click("Take yours")
    assert(cannotApply)
    click("Apply and mark resolved")
    assertEquals(result, None)
    click("Take theirs")
    assert(!cannotApply)
    click("Apply and mark resolved")
    assertEquals(result, Some("a\nours one\nb\ntheirs two\nc\n"))
  }

  test("both sides can be kept, in their order") {
    open()
    click("Take both", "Take both", "Apply and mark resolved")
    assertEquals(result, Some("a\nours one\ntheirs one\nb\nours two\ntheirs two\nc\n"))
  }

  test("all that are left are taken from one side, and a decided one stays") {
    open()
    click("Take theirs", "All left: yours", "Apply and mark resolved")
    assertEquals(result, Some("a\ntheirs one\nb\nours two\nc\n"))
    open()
    click("All left: theirs", "Apply and mark resolved")
    assertEquals(result, Some("a\ntheirs one\nb\ntheirs two\nc\n"))
  }

  test("what is written by hand is what is saved, also after looking at the others") {
    open()
    on(areas(1).setText("by hand\n"))
    click("›", "‹")
    assertEquals(on(areas(1).getText), "by hand\n")
    assertEquals(on(areas(0).getText), "ours one\n")
    assertEquals(on(areas(2).getText), "theirs one\n")
    click("›", "Take yours", "Apply and mark resolved")
    assertEquals(result, Some("a\nby hand\nb\nours two\nc\n"))
  }

  test("closing the window changes nothing") {
    open()
    click("All left: yours")
    on(window.close())
    assertEquals(result, None)
  }
