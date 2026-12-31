package forge

import java.io.ByteArrayOutputStream
import java.nio.file.{Files, Path}
import java.util.zip.{ZipEntry, ZipOutputStream}
import javafx.scene.paint.Color
import scala.jdk.CollectionConverters.*
import scala.util.Using

class JetBrainsImportTest extends munit.FunSuite:
  private val dir = FunFixture[Path](
    _ => Files.createTempDirectory("aivrelon-jb-").toRealPath(),
    dir =>
      Using.resource(Files.walk(dir))(_.iterator().asScala.toVector.reverse).foreach(Files.delete)
  )
  private def zip(entries: (String, Array[Byte] | String)*): Array[Byte] =
    val out = ByteArrayOutputStream()
    Using.resource(ZipOutputStream(out))(zip =>
      entries.foreach { (name, content) =>
        zip.putNextEntry(ZipEntry(name))
        zip.write(content match { case text: String => text.getBytes("UTF-8"); case bytes: Array[Byte] => bytes })
        zip.closeEntry()
      }
    )
    out.toByteArray
  private val plugin =
    """<idea-plugin><id>org.example.night</id><name>Night Shop</name><version>2.1-beta</version><vendor email="a@example.com">Example</vendor>
    <extensions defaultExtensionNs="com.intellij"><themeProvider id="x" path="/themes/Night.theme.json"/><defaultLiveTemplates file="/liveTemplates/Shop.xml"/>
      <localInspection language="JAVA" shortName="A"/><localInspection language="JAVA" shortName="B"/><toolWindow id="Shop"/><intentionAction><className>x</className></intentionAction>
      <platform.lsp.serverSupportProvider implementation="x"/></extensions>
    <actions><group id="g"><action id="a" class="A"/><action id="b" class="B"/></group><action id="c" class="C"/></actions></idea-plugin>"""
  private val theme =
    """{"name":"Night Shop","dark":true,"editorScheme":"/themes/Night.xml","colors":{"deep":"#101820","blue":"deepBlue","deepBlue":"#4f9dff"},
    "ui":{"*":{"background":"deep","foreground":"#d0d8e0","infoForeground":"#223344"},"ToolWindow.background":"#182430","Button":{"default":{"startBackground":"blue"}},
      "Tree":{"background":{"os.default":"#112233","os.windows":"#ff0000"}},"Popup.borderColor":"#ffffff22"}}"""
  private val scheme =
    """<scheme name="Night" version="142" parent_scheme="Darcula"><colors><option name="CARET_ROW_COLOR" value="1a2a"/></colors><attributes>
    <option name="TEXT"><value><option name="FOREGROUND" value="d0d8e0"/><option name="BACKGROUND" value="b1118"/></value></option>
    <option name="DEFAULT_KEYWORD"><value><option name="FOREGROUND" value="ff7ab2"/></value></option>
    <option name="DEFAULT_STRING"><value><option name="FOREGROUND" value="ffd479"/></value></option>
    <option name="DEFAULT_NUMBER" baseAttributes="DEFAULT_KEYWORD"/></attributes></scheme>"""
  private val templates =
    """<templateSet group="Shop">
    <template name="fori" value="for (int $I$ = $FROM$; $I$ &lt; $TO$; $I$++) {&#10;  $END$&#10;}" description="Loop with an index"><variable name="FROM" expression="" defaultValue="&quot;0&quot;" alwaysStopAt="true"/>
      <variable name="I" expression="suggestIndexName()" defaultValue="" alwaysStopAt="true"/><variable name="TO" expression="" defaultValue="" alwaysStopAt="true"/><context><option name="JAVA_CODE" value="true"/><option name="KOTLIN" value="false"/></context></template>
    <template name="price" value="$$5 $CUR$" description=""><variable name="CUR" expression="&quot;EUR&quot;" defaultValue="" alwaysStopAt="false"/><context><option name="OTHER" value="true"/></context></template>
    <template name="clog" value="console.log($SELECTION$)" description="Log"><context><option name="JAVA_SCRIPT" value="true"/></context></template></templateSet>"""
  private def full: Array[Byte] = zip(
    "night/lib/night.jar" -> zip(
      "META-INF/plugin.xml" -> plugin,
      "themes/Night.theme.json" -> theme,
      "themes/Night.xml" -> scheme,
      "liveTemplates/Shop.xml" -> templates,
      "org/A.class" -> "x"
    ),
    "night/LICENSE" -> "****\nMIT License\n\nCopyright"
  )
  private def manifest(report: PortReport): PluginManifest =
    PluginManifest.parse(report.manifest.get).fold(problems => fail(problems.mkString("\n")), identity)

  dir.test("A plugin is read, reported and installed") { dir =>
    val file = Files.write(dir.resolve("night.zip"), full)
    assert(JetBrainsImport.recognizes(file))
    val report = JetBrainsImport.read(file)
    assertEquals(
      (report.name, report.version, report.vendor, report.licence, report.paid),
      ("Night Shop", "2.1.0", "Example", Some("MIT License"), false)
    )
    def count(what: String) = report.parts.find(_.what.startsWith(what)).map(part => part.level -> part.count)
    assertEquals(count("theme"), Some(PortLevel.Ready -> 1))
    assertEquals(count("snippet"), Some(PortLevel.Ready -> 3))
    assertEquals(count("action"), Some(PortLevel.WithAi -> 3))
    assertEquals(count("tool window"), Some(PortLevel.WithAi -> 1))
    assertEquals(count("code check"), Some(PortLevel.No -> 2))
    assertEquals(count("language server"), Some(PortLevel.No -> 1))
    val made = Files.createDirectory(dir.resolve("made"))
    JetBrainsImport.make(report, made)
    val prefs = java.util.prefs.Preferences.userRoot().node("aivrelon-test-" + java.util.UUID.randomUUID())
    try
      val prepared = PluginStore(dir.resolve("installed"), prefs).prepare(made)
      assertEquals(prepared.manifest.id, "night-shop-jb")
      assertEquals(prepared.manifest.level, PluginLevel.Simple)
      assertEquals(prepared.manifest.permissions, Set.empty[PluginPermission])
    finally prefs.removeNode()
  }
  dir.test("A theme keeps its colours, follows names, and stays readable") { dir =>
    val t = manifest(JetBrainsImport.read(Files.write(dir.resolve("night.zip"), full))).themes.head
    assertEquals(
      (t.base, t.background, t.panel, t.text, t.accent, t.codeBackground),
      ("dark", "#101820", "#182430", "#d0d8e0", "#4f9dff", "#0b1118")
    )
    assertEquals(
      t.code.toVector.sorted,
      Vector(
        "call" -> "#a9b7c6",
        "codeText" -> "#d0d8e0",
        "comment" -> "#808080",
        "keyword" -> "#ff7ab2",
        "number" -> "#ff7ab2",
        "string" -> "#ffd479",
        "type" -> "#a9b7c6"
      )
    )
    assert(Theme.contrast(Color.web(t.muted), Color.web(t.background)) >= 3, t.muted)
    val tokens = Theme.Tokens(Theme.custom(t), t.accent, .75, 1)
    assert(tokens.variables.contains("-forge-syn-keyword: rgba(255,122,178"), tokens.variables)
    // Lighter and darker than it was made, the code still can be read.
    for d <- 0 to 100 by 5 do
      val p = Shade(Theme.custom(t), d)
      val now = Theme.Tokens(p, t.accent, .75, 1)
      assert(Theme.contrast(now.codeText, now.code) >= 4.5, s"$d")
  }
  test("Colours in all the ways IntelliJ writes them") {
    assertEquals(
      Vector("ff8000", "80ff", "0", "abc", "11223344", "112233cc", "zz", "").map(JetBrainsThemes.hex),
      Vector(Some("#ff8000"), Some("#0080ff"), Some("#000000"), Some("#aabbcc"), None, Some("#112233"), None, None)
    )
  }
  dir.test("A colour scheme alone becomes a theme that fits it") { dir =>
    val report = JetBrainsImport.read(Files.writeString(dir.resolve("Night.icls"), scheme))
    val t = manifest(report).themes.head
    assertEquals((t.name, t.base, t.codeBackground, t.accent), ("Night", "dark", "#0b1118", "#ff7ab2"))
  }
  dir.test("A theme finds its scheme by name, and a scheme its parent") { dir =>
    val child =
      """<scheme name="Night Soft" parent_scheme="Night"><attributes><option name="DEFAULT_STRING"><value><option name="FOREGROUND" value="aabbcc"/></value></option></attributes></scheme>"""
    val file = Files.write(
      dir.resolve("soft.jar"),
      zip(
        "Night.theme.json" -> theme.replace("/themes/Night.xml", "Night Soft"),
        "a/Night.xml" -> scheme,
        "a/Soft.xml" -> child
      )
    )
    val themes = manifest(JetBrainsImport.read(file)).themes
    assertEquals(
      themes.map(t => (t.name, t.codeBackground, t.code("keyword"), t.code("string"))),
      Vector(("Night Shop", "#0b1118", "#ff7ab2", "#aabbcc"), ("Night", "#0b1118", "#ff7ab2", "#ffd479"))
    )
  }
  dir.test("Templates become snippets with fields") { dir =>
    val snippets = manifest(JetBrainsImport.read(Files.writeString(dir.resolve("Shop.xml"), templates))).snippets
    val Vector(clog, fori, price) = snippets.sortBy(_.name): @unchecked
    assertEquals(fori.languages, Vector(Language.Java))
    assertEquals(fori.fields, Vector(SnippetField("FROM", "0"), SnippetField("I", ""), SnippetField("TO", "")))
    assertEquals(fori.description, "Loop with an index")
    assertEquals((price.text, price.fields, price.languages.size), ("$5 EUR", Vector.empty, Language.values.length))
    assertEquals((clog.text, clog.languages), ("console.log()", Vector(Language.JavaScript)))
  }
  dir.test("External tools become commands, unless they need something unknown") { dir =>
    def tool(name: String, parameters: String) =
      s"""<tool name="$name"><exec><option name="COMMAND" value="git"/><option name="PARAMETERS" value="$parameters"/></exec></tool>"""
    val file = Files.writeString(
      dir.resolve("External Tools.xml"),
      s"""<toolSet name="x">${tool("Blame it", "blame -- &quot;$FilePath$&quot;")}${tool(
          "Odd",
          "$Prompt$"
        )}</toolSet>"""
    )
    val commands = manifest(JetBrainsImport.read(file)).commands
    assertEquals(
      commands.map(c => (c.id, c.title, c.action)),
      Vector(("blame-it", "Blame it", PluginAction.Run(Vector("git", "blame", "--", "${file}"))))
    )
  }
  dir.test("Our own plugins, hostile files and rubbish are told apart") { dir =>
    val own = Files.write(dir.resolve("own.zip"), zip("plugin.json" -> "{}"))
    assert(!JetBrainsImport.recognizes(own))
    val evil = """<!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]><scheme name="&e;"><attributes/></scheme>"""
    val report = JetBrainsImport.read(Files.writeString(dir.resolve("evil.xml"), evil))
    assert(report.manifest.isEmpty && !report.text.contains("root:"))
    assert(JetBrainsImport.read(Files.write(dir.resolve("broken.jar"), Array[Byte](1, 2, 3))).manifest.isEmpty)
    val paid = JetBrainsImport.read(Files.write(
      dir.resolve("paid.jar"),
      zip("META-INF/plugin.xml" -> plugin.replace(
        "<vendor",
        """<product-descriptor code="X" release-date="20260101" release-version="1"/><vendor"""
      ))
    ))
    assert(paid.paid && paid.text.contains("paid plugin"))
  }
  dir.test("The sources of a plugin are read like the plugin") { dir =>
    val resources = Files.createDirectories(dir.resolve("src/main/resources/META-INF"))
    Files.writeString(resources.resolve("plugin.xml"), plugin)
    Files.createDirectories(dir.resolve("src/main/resources/themes"))
    Files.writeString(dir.resolve("src/main/resources/themes/Night.theme.json"), theme)
    Files.writeString(dir.resolve("LICENSE"), "Apache License")
    assert(JetBrainsImport.recognizes(dir))
    val report = JetBrainsImport.read(dir)
    assertEquals((report.name, report.licence, manifest(report).themes.size), ("Night Shop", Some("Apache License"), 1))
    assert(report.text.contains("Licence: Apache License (the first line of LICENSE)"), report.text)
    // Neither a hidden folder nor a link says what the licence is.
    Files.move(
      dir.resolve("LICENSE"),
      Files.createDirectories(dir.resolve("src/main/resources/.private")).resolve("LICENSE")
    )
    if !PlatformTools.windows then
      val secret = Files.writeString(Files.createTempFile("aivrelon-", ".txt"), "Secret line")
      Files.createSymbolicLink(dir.resolve("LICENSE"), secret)
    assertEquals(JetBrainsImport.read(dir).licence, None)
    // Nor does the one of a library that lies inside.
    val other = Files.writeString(Files.createDirectories(dir.resolve("lib")).resolve("LICENSE"), "MIT License")
    assertEquals(JetBrainsImport.read(dir).licence, None)
    // Nor the one of another module, whose resources come along.
    assertEquals(JetBrainsImport.read(dir, beside = Vector("LICENSE" -> other)).licence, None)
  }
  dir.test("Another plugin inside the folder stays out of what comes over") { dir =>
    def write(name: String, text: String) =
      Files.createDirectories(dir.resolve(name).getParent)
      Files.writeString(dir.resolve(name), text)
    write("META-INF/plugin.xml", plugin)
    write("themes/Night.theme.json", theme)
    write("other/META-INF/plugin.xml", plugin.replace("Night Shop", "Other"))
    write("other/themes/Foreign.theme.json", theme.replace("Night", "Foreign"))
    write("more/themes/Module.theme.json", theme.replace("Night", "Module"))
    def names(report: PortReport) = manifest(report).themes.map(_.name).mkString(" ")
    val all = names(JetBrainsImport.read(dir))
    assert(!all.contains("Foreign") && all.contains("Module"), all)
    val own = names(JetBrainsImport.read(dir, !_.startsWith("more/")))
    assert(!own.contains("Module"), own)
    // The resources of a module outside of the folder come too, and never replace those of the plugin.
    write("aside/Aside.theme.json", theme.replace("Night", "Aside"))
    val aside =
      Vector("themes/Aside.theme.json", "themes/Night.theme.json").map(_ -> dir.resolve("aside/Aside.theme.json"))
    val more = names(JetBrainsImport.read(dir, name => !name.startsWith("more/") && !name.startsWith("aside/"), aside))
    assertEquals(more, "Aside Shop " + own)
  }

  // Filling in

  private val loop =
    SnippetText("for $I$ < $TO$; $I$++ {\n  $END$\n}", Vector(SnippetField("TO", "10"), SnippetField("I", "i")), "    ")
  test("A snippet is laid out with its first values and the indent of its line") {
    assertEquals(loop.text, "for i < 10; i++ {\n      \n    }")
    assertEquals(
      loop.places.map(p => (p.name, loop.text.substring(p.start, p.end))),
      Vector("I" -> "i", "TO" -> "10", "I" -> "i")
    )
    assertEquals(loop.text.substring(0, loop.end).linesIterator.toVector.last, "      ")
    assertEquals(SnippetText("$$1 $OTHER$ $A$", Vector(SnippetField("A", "x"))).text, "$1 $OTHER$ x")
  }
  test("Tab walks through the fields, and equal names are filled in together") {
    val text = StringBuilder("ab" + loop.text)
    val session = SnippetSession(2, loop, Vector("TO", "I"))
    def field = session.current.map(p => p.name -> text.substring(p.start, p.end))
    def typed(value: String): Unit =
      val place = session.current.get
      assert(session.changed(place.start, place.length, value.length))
      text.replace(place.start, place.end, value)
    def leave(): Boolean =
      val place = session.current.get
      val value = text.substring(place.start, place.end)
      session.mirrors.foreach { mirror =>
        text.replace(mirror.start, mirror.end, value)
        session.mirrored(mirror, value.length)
      }
      session.move(true)
    assertEquals(field, Some("TO" -> "10"))
    typed("size")
    assert(leave())
    assertEquals(field, Some("I" -> "i"))
    typed("index")
    assert(!leave())
    assertEquals(text.toString, "abfor index < size; index++ {\n      \n    }")
    assertEquals(text.toString.substring(0, session.finish).linesIterator.toVector.last, "      ")
    assert(session.current.isEmpty)
    assert(!SnippetSession(0, loop, Vector("TO", "I")).changed(0, 0, 1))
  }
