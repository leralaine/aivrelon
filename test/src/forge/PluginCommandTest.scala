package forge

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Using

class PluginCommandTest extends munit.FunSuite:
  private val root = Path.of("work", "shop").toAbsolutePath
  private val context = PluginContext(
    "val a = 1",
    Some("src/Main.java"),
    Some(root.resolve("src/Main.java")),
    saved = true,
    editable = true,
    "Java",
    Some(root),
    aiOn = true,
    aiReadsCode = true
  )
  private def manifest(body: String, id: String = "demo"): PluginManifest =
    PluginManifest.parse(s"""{"id":"$id","name":"Plugin $id","version":"1.0.0","api":1,$body}""").fold(
      p => fail(p.mkString("\n")),
      identity
    )
  private def installed(manifest: PluginManifest, state: PluginState = PluginState.On) =
    InstalledPlugin(manifest.id, root.resolve(manifest.id), Some(manifest), state)
  private def command(id: String, shortcut: String, show: String = "search") =
    s"""{"id":"$id","title":"Title $id","show":["$show"],"shortcut":"$shortcut","insert":"x"}"""

  test("Placeholders are filled once, so text from a file is never a placeholder") {
    val action = PluginAction.Insert("${selection}|${fileName}|${language}|${input: Name }|$1\\")
    val tricky = context.copy(selection = "${project} $0 \\")
    assertEquals(
      PluginCall.fill(action, tricky, Map("Name" -> "${file}")),
      PluginCall.Insert("${project} $0 \\|Main.java|Java|${file}|$1\\")
    )
  }
  test("Programs get full paths, the AI gets paths inside the project") {
    val run = PluginAction.Run(Vector("git", "log", "${file}", "${project}"))
    assertEquals(
      PluginCall.fill(run, context, Map.empty),
      PluginCall.Run(Vector("git", "log", root.resolve("src/Main.java").toString, root.toString), root)
    )
    val PluginCall.Ask(text) =
      PluginCall.fill(PluginAction.Ask("${file} in ${project}"), context, Map.empty): @unchecked
    assertEquals(text, "src/Main.java in shop")
  }
  test("One value stays one argument") {
    val PluginCall.Run(parts, _) = PluginCall.fill(
      PluginAction.Run(Vector("echo", "${selection}")),
      context.copy(selection = "a; rm -rf \"b\" && c"),
      Map.empty
    ): @unchecked
    assertEquals(parts, Vector("echo", "a; rm -rf \"b\" && c"))
  }
  test("Questions are asked once and in order") {
    assertEquals(
      PluginCall.questions(PluginAction.Run(Vector("a", "${input:Two words}", "${input:Name}${input:Two words}"))),
      Vector("Two words", "Name")
    )
  }
  test("A command that cannot run explains what to do") {
    def why(action: PluginAction, now: PluginContext) = PluginCall.blocked(action, now).getOrElse("")
    val ask = PluginAction.Ask("Explain ${selection}")
    assertEquals(why(ask, context), "")
    assert(why(ask, context.copy(aiOn = false)).contains("AI Assistant"))
    assert(why(ask, context.copy(aiReadsCode = false)).contains("code access"))
    assertEquals(why(PluginAction.Ask("Tell a joke"), context.copy(aiReadsCode = false, selection = "")), "")
    assert(why(ask, context.copy(selection = " ")).contains("select some code"))
    assertEquals(why(PluginAction.Insert("<b>${selection}</b>"), context.copy(selection = "")), "")
    assert(why(PluginAction.Insert("x"), context.copy(editable = false)).contains("open a file"))
    val run = PluginAction.Run(Vector("git", "${file}"))
    assert(why(run, context.copy(saved = false)).contains("save the file"))
    assert(why(run, context.copy(path = None)).contains("open a project"))
    assert(why(PluginAction.Run(Vector("ls", "${project}")), context.copy(project = None)).contains("open a project"))
  }
  test("Only switched-on plugins add something") {
    val plugin = manifest(s""""commands":[${command(
        "a",
        "Shortcut+Shift+1"
      )}],"snippets":[{"name":"Hello","languages":["Java"],"text":"hi"}]""")
    val on = ActivePlugins.from(Vector(installed(plugin)))
    assertEquals(on.find("plugin TITLE").map(_.title), Vector("Title a"))
    assertEquals(on.find(" "), Vector.empty)
    assertEquals(on.in("toolbar"), Vector.empty)
    assertEquals(on.completions(Language.Java, "hel").map(_.insert), Vector("hi"))
    assertEquals(on.completions(Language.Python, "hel"), Vector.empty)
    Vector(PluginState.Off, PluginState.NeedsApproval).foreach(state =>
      assertEquals(ActivePlugins.from(Vector(installed(plugin, state))), ActivePlugins.none)
    )
  }
  test("Busy shortcuts are left out and named, however they are written") {
    val native = if PlatformTools.mac then "Meta" else "Ctrl"
    val found = ActivePlugins.from(Vector(
      installed(manifest(
        s""""commands":[${command("a", "Shortcut+Shift+E")},${command("b", "Shortcut+S")}]""",
        "first"
      )),
      installed(manifest(s""""commands":[${command("c", s"Shift+$native+e")}]""", "second"))
    ))
    assertEquals(found.commands.map(_.keys.isDefined), Vector(true, false, false))
    assert(found.conflicts("first").head.contains("aivrelon already uses it"))
    assert(found.conflicts("second").head.contains("Plugin first already uses it"))
  }
  test("A shortcut may not take letters away from typing") {
    assert(!PluginShortcut.valid("Shift+E"))
    assert(!PluginShortcut.valid("E"))
    assert(PluginShortcut.valid("Shift+F5"))
    assert(PluginShortcut.valid("Alt+E"))
    val problems = PluginManifest.parse(
      """{"id":"d","name":"D","version":"1.0.0","api":1,"commands":[{"id":"a","title":"A","shortcut":"Shift+E","insert":"x"}]}"""
    )
    assert(problems.left.exists(_.exists(_.field == "commands[0].shortcut")))
  }
  test("The examples are valid and cover every ability") {
    val folders = Using.resource(Files.list(Path.of(
      "examples",
      "plugins"
    )))(_.iterator().asScala.toVector).filter(Files.isDirectory(_)).sorted
    val plugins = folders.map(dir => PluginManifest.read(dir).fold(p => fail(s"$dir\n" + p.mkString("\n")), identity))
    assertEquals(plugins.map(_.id), folders.map(_.getFileName.toString))
    assertEquals(
      plugins.map(_.id),
      Vector(
        "everyday-kit",
        "explain-simply",
        "focus-mode",
        "markdown-view",
        "tidy-text",
        "todo-list",
        "vulnerabilities"
      )
    )
    assertEquals(
      plugins.map(_.level),
      Vector(
        PluginLevel.Simple,
        PluginLevel.Simple,
        PluginLevel.FullAccess,
        PluginLevel.FullAccess,
        PluginLevel.Script,
        PluginLevel.Script,
        PluginLevel.FullAccess
      )
    )
    assertEquals(plugins.flatMap(_.commands).map(_.action.ordinal).toSet, Set(0, 1, 2, 3))
    assertEquals(plugins.flatMap(_.commands).flatMap(_.show).toSet, PluginManifest.places.toSet)
    assert(plugins.exists(_.snippets.nonEmpty) && plugins.exists(_.themes.nonEmpty))
    assertEquals(ActivePlugins.from(plugins.map(installed(_))).conflicts, Map.empty[String, Vector[String]])
  }
