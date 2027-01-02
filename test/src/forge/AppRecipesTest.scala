package forge

/** The recipes and Build and Restart in the whole window (aivrelon-178), on a project that is a checkout of aivrelon.
  */
class AppRecipesTest extends AppSuite:
  override protected def files: Map[String, String] = Map(
    "project.scala" -> "//> using scala 3\n",
    "src/forge/ForgeIde.scala" -> "final class ForgeIde\n",
    "build.sh" -> "#!/bin/sh\nexit 1\n",
    ".aivrelon/recipes.toml" -> "[build]\ncommand = [\"./build.sh\"]\nfull = true\n"
  )
  private def titles(menu: String) =
    on(ide.menus.find(_._1 == menu).get._2.collect { case item: MenuEntry.Item => item.title })
  private def command(menu: String, title: String): () => Unit =
    on(ide.menus.find(_._1 == menu).get._2.collectFirst {
      case item: MenuEntry.Item if item.title == title => item.action
    }.get)

  // spec: aivrelon-178/AC-7.2
  test("a checkout of aivrelon offers Build and Restart; it asks first and runs nothing before the yes") {
    assert(titles("Tools").contains("Project Recipes…"), titles("Tools").toString)
    assert(titles("Build").contains("Build and Restart aivrelon…"), titles("Build").toString)
    // The recipes are not approved yet: the window of the recipes opens instead of a build.
    val build = command("Build", "Build and Restart aivrelon…")
    on(build())
    assertEquals(on(ide.state.status.get()), "Approve the build recipe of this checkout first")
    waitFor("the recipes window was shown: " + asked)(asked.contains("aivrelon · Project Recipes"))
    on(ide.recipeApprovals.approve(folder, Recipes.read(folder).toOption.flatten.get))
    // Approved: it asks, and the question is not answered here, so nothing is built.
    on(build())
    waitFor("the question was asked")(asked.size >= 2)
    assertEquals(on(ide.taskQueue.now), Vector.empty)
    assert(!on(ide.state.status.get()).startsWith("Building aivrelon"))
  }
