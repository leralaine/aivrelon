package forge

/** The Build panel takes the tool of the project, and Debug finds main as Run does (aivrelon-137). */
class AppBuildTest extends AppSuite:
  override protected def files = Map(
    "pom.xml" -> "<project><modelVersion>4.0.0</modelVersion></project>\n",
    "src/shop/Main.java" ->
      "package shop;\n\npublic class Main {\n    public static void main(String[] args) {\n        System.out.println(\"hi\");\n    }\n}\n",
    "src/shop/Other.java" -> "package shop;\n\npublic class Other {\n    int one() { return 1; }\n}\n"
  )

  test("a Maven project shows Maven, whatever the setup's tool, and a tool chosen by hand stays") {
    on(ide.state.tool.set(Some(BuildTool.Python)))
    assertEquals(on(ide.buildToolCombo.getValue), BuildTool.Maven)
    assert(on(ide.projectPathInput.getTooltip.getText).endsWith(folder.getFileName.toString))
    on(ide.buildToolCombo.setValue(BuildTool.Gradle))
    on(ide.state.tool.set(Some(BuildTool.Cargo)))
    assertEquals(on(ide.buildToolCombo.getValue), BuildTool.Gradle, "the person's choice is kept")
    on(ide.chosenTools = Map.empty)
    on(ide.showProjectTool())
    assertEquals(on(ide.buildToolCombo.getValue), BuildTool.Maven)
  }

  test("Debug with a file without main open starts the main of the project") {
    open("src/shop/Other.java")
    on(ide.debuggers.start())
    waitFor("the debugger runs the project's main", 120)(
      ide.debugger.active || ide.state.status.get.contains("Main")
    )
    assert(!on(ide.state.status.get).contains("Open the file that has main"))
    on(ide.debugger.stop())
  }
