package forge

/** The windows of proposals and of the passport open on a real project. */
class ProposalPassportWindowTest extends AppSuite:
  override protected def files = Map(
    "src/shop/Shop.java" -> "package shop;\n\n// spec: pay/AC-1.1\npublic class Shop {}\n",
    "specs/pay/requirements.md" -> "## R-1 Pay\n- AC-1.1 Money is taken once\n")

  test("the tools open their windows") {
    ChangeSets.propose(folder, "Rename", Vector("src/shop/Shop.java" -> Some("package shop;\n\npublic class Store {}\n"))).toOption.get
    for (title, window) <- Vector("Proposed Changes…" -> "Proposed Changes", "Feature Passport…" -> "Feature Passport") do
      val entry = on(ide.usualMenus.flatMap(_._2)).collectFirst { case MenuEntry.Item(`title`, _, _, _, action) => action }.get
      on(entry())
      waitFor(title + " opens")(asked.exists(_.contains(window)))
  }
