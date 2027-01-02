package forge

import scala.jdk.CollectionConverters.*

/** The windows of proposals and of the passport open on a real project. */
class ProposalPassportWindowTest extends AppSuite:
  override protected def files = Map(
    "src/shop/Shop.java" -> "package shop;\n\n// spec: pay/AC-1.1\npublic class Shop {}\n",
    "specs/pay/requirements.md" -> "## R-1 Pay\n- AC-1.1 Money is taken once\n",
    ".kiro/specs/pay/requirements.md" ->
      "# Requirements\n\n### Requirement 1: Pay\n\n#### Acceptance Criteria\n\n1. WHEN paid THEN the system SHALL take money once\n"
  )

  test("the tools open their windows") {
    ChangeSets.propose(
      folder,
      "Rename",
      Vector("src/shop/Shop.java" -> Some("package shop;\n\npublic class Store {}\n"))
    ).toOption.get
    for (title, window) <- Vector("Proposed Changes…" -> "Proposed Changes", "Feature Passport…" -> "Feature Passport")
    do
      val entry = on(ide.usualMenus.flatMap(_._2)).collectFirst { case MenuEntry.Item(`title`, _, _, _, action) =>
        action
      }.get
      // The window is kept, looked for by its name and closed here: nothing depends on who else watches windows.
      def opened = javafx.stage.Window.getWindows.asScala.toVector.collect {
        case found: javafx.stage.Stage if Option(found.getTitle).exists(_.contains(window)) => found
      }
      on(entry())
      waitFor(title + " opens")(opened.nonEmpty || asked.exists(_.contains(window)))
      on(opened.foreach(_.hide()))
  }

  test("a criterion of Kiro opens its document, though .kiro is not in the project's index") {
    on(ide.showNamed(".kiro/specs/pay/requirements.md", 7))
    waitFor("the Kiro document is open")(ide.currentFile.name == ".kiro/specs/pay/requirements.md")
  }

  override protected def keeps(opened: javafx.stage.Stage): Boolean = true
