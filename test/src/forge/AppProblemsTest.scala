package forge

import scala.jdk.CollectionConverters.*

/** The Problems tab says who looked, fixes what is chosen, and shows what a failed build said (aivrelon-137). */
class AppProblemsTest extends AppSuite:
  private val broken =
    "package shop;\n\npublic class Customer {\n    private String name;\n\n    public Customer(String name) {\n        this.name = name;\n        public void greet() { System.out.println(name); }\n    }\n}\n"
  private val good = "package shop;\n\npublic class Good {\n    public int one() {\n        return 1;\n    }\n}\n"
  private val pay = "package shop;\n\npublic class Pay {\n    public int a = 1\n    public int b = 2\n}\n"
  override protected def files = Map(
    "src/shop/Customer.java" -> broken,
    "src/shop/Good.java" -> good,
    "src/shop/Pay.java" -> pay
  )

  /** Read on the window's thread: inside `waitFor` as it is, elsewhere through `on`. */
  private def listed = ide.problemsList.getItems.asScala.toVector
  private def rows = on(listed)
  private def mark(line: Int) =
    ide.imports.graphic(line).asInstanceOf[javafx.scene.layout.HBox].getChildren.get(0)
      .asInstanceOf[javafx.scene.control.Label]

  test("a Java file without its code help shows javac's errors and says what is checked") {
    open("src/shop/Customer.java")
    waitFor("javac's errors are listed")(listed.exists(_.source == "javac"))
    assertEquals(rows.find(_.source == "javac").map(_.line), Some(8))
    assert(!rows.exists(_.message.startsWith("Unclosed bracket")), rows)
    assert(on(ide.checkerNotice.isVisible))
    assert(
      on(ide.checkerWords.getText).startsWith("Java: only syntax is checked (javac)"),
      on(ide.checkerWords.getText)
    )
    waitFor("the line has its mark")(mark(7).getText == "●")
    assert(on(mark(7).getTooltip.getText).nonEmpty)
    assertEquals(on(mark(4).getText), "")
  }

  test("the menus offer the checks and code helps that the languages have (aivrelon-151)") {
    def titles(menu: String) =
      on(ide.menus.find(_._1 == menu).get._2.collect { case item: MenuEntry.Item => item.title })
    val code = titles("Code")
    assert(code.containsSlice(Vector("Analyze Code", "Check Scala Project", "Inspections…")), code)
    assert(code.contains("Install Python Checks"), code)
    val tools = titles("Tools")
    assert(tools.containsSlice(Vector("Install Java Code Help…", "Install Kotlin Code Help…")), tools)
  }

  test("an error is underlined at its column, not only its line coloured") {
    open("src/shop/Customer.java")
    waitFor("the error is underlined")(ide.problemUnderlines.exists(_._3 == "error-underline"))
    val (from, _, _) = on(ide.problemUnderlines.find(_._3 == "error-underline").get)
    assertEquals(
      on(ide.codeArea.offsetToPosition(from, org.fxmisc.richtext.model.TwoDimensional.Bias.Forward).getMajor),
      7
    )
    waitFor("the editor draws it")(ide.codeArea.getStyleAtPosition(from + 1).contains("error-underline"))
  }

  test("an empty list says who looked, and Quick Fix is off") {
    open("src/shop/Good.java")
    waitFor("the list is empty")(listed.isEmpty && ide.plainChecker == "javac")
    assertEquals(on(ide.problemsEmpty.getText), "No problems found by javac")
    assert(on(ide.problemsFix.isDisabled))
    on(ide.helpLater += Language.Java)
    on(ide.showProblems())
    assert(!on(ide.checkerNotice.isVisible), "Not now hides the line")
    on(ide.helpLater -= Language.Java)
  }

  test("Quick Fix fixes the selected row, not the first one") {
    open("src/shop/Pay.java")
    waitFor("both lines are listed")(listed.count(_.fixedCode.nonEmpty) == 2)
    on(ide.problemsList.getSelectionModel.select(listed.find(_.line == 5).get))
    assertEquals(on(ide.problemsFix.getText), "Fix line 5")
    assert(!on(ide.problemsFix.isDisabled))
    on(ide.problemsFix.fire())
    val text = on(ide.codeArea.getText)
    assert(text.contains("public int b = 2;"), text)
    assert(text.contains("public int a = 1\n"), text)
  }

  test("a failed build fills Problems and the status, and a good one clears them") {
    open("src/shop/Good.java")
    waitFor("the list is empty")(listed.isEmpty)
    val file = folder.resolve("src/shop/Customer.java").toString
    on(ide.buildEnded("Run shop", 1, s"[INFO] Building\n[ERROR] $file:[8,9] illegal start of expression\n", "Services"))
    val built = rows.filter(_.source == "Maven")
    assertEquals(built.map(item => (item.file, item.line, item.column)), Vector((Some("src/shop/Customer.java"), 8, 9)))
    assertEquals(on(ide.state.status.get), "Build failed: 1 error")
    on(ide.problemsList.getSelectionModel.select(built.head))
    assertEquals(on(ide.problemsFix.getText), "No fix for line 8", "a row without a fix says so")
    assert(on(ide.problemsFix.isDisabled))
    on(ide.buildEnded("Run shop", 1, "Something went wrong\n", "Services"))
    assertEquals(on(ide.state.status.get), "Run shop failed, the output is in Services")
    on(ide.buildEnded("Run shop", 0, "", "Services"))
    assert(!rows.exists(_.source == "Maven"), rows)
    val elsewhere = Some(Some(java.nio.file.Path.of("/another/project").toAbsolutePath))
    on(ide.buildEnded(
      "Maven Build",
      1,
      s"[ERROR] $file:[8,9] illegal start of expression\n",
      "Output",
      from = elsewhere
    ))
    assert(!rows.exists(_.source == "Maven"), "a build of another project leaves these Problems")
    val here = on(ide.openRoot)
    on(ide.buildEnded("Maven Build", 1, s"[ERROR] $file:[8,9] x\n", "Output", from = Some(here)))
    assert(rows.exists(_.source == "Maven"), "a build of this project fills them")
    on(ide.buildEnded("Run shop", 0, "", "Services"))
  }
