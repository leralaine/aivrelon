package forge

import com.google.gson.{GsonBuilder, JsonArray, JsonElement, JsonObject, JsonParser, JsonPrimitive}
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Using

/** Writes the schema and the tables from PluginFormat. Run the tests with AIVRELON_WRITE_DOCS=1 after changing the
  * format.
  */
object PluginDocs:
  import FieldKind.*
  private def json(pairs: (String, Any)*): JsonObject =
    val result = JsonObject()
    pairs.foreach((key, value) => result.add(key, element(value)))
    result
  private def element(value: Any): JsonElement = value match
    case json: JsonElement => json
    case text: String      => JsonPrimitive(text)
    case flag: Boolean     => JsonPrimitive(flag)
    case number: Int       => JsonPrimitive(number)
    case list: Seq[?]      =>
      val array = JsonArray()
      list.foreach(item => array.add(element(item)))
      array

  private def required(keys: String*) = json("required" -> keys)
  private def shape(s: PluginShape, extra: (String, Any)*): JsonObject =
    json((Seq(
      "type" -> "object",
      "additionalProperties" -> false,
      "required" -> s.fields.filter(_.required).map(_.name),
      "properties" -> json(s.fields.map(f => f.name -> field(f))*)
    ) ++ extra)*)
  private def field(f: PluginField): JsonObject =
    val result = f.kind match
      case _ if f.name == "api"              => json("const" -> PluginFormat.api)
      case Text(max, pattern, values, empty) =>
        val base = json("type" -> "string", "maxLength" -> max)
        if !empty then base.addProperty("pattern", pattern.fold("\\S")(p => s"^$p$$"))
        if values.nonEmpty then base.add("enum", element(values))
        base
      case Number             => json("type" -> "number")
      case Flag               => json("type" -> "boolean")
      case Texts(values, max) => json(
          "type" -> "array",
          "maxItems" -> max,
          "items" -> (if values.isEmpty then json("type" -> "string") else json("enum" -> values))
        )
      case Objects(PluginFormat.command, max) =>
        val pairs = Vector("ask", "insert", "run").combinations(2).map(required(_*)).toVector
        json(
          "type" -> "array",
          "maxItems" -> max,
          "items" -> shape(PluginFormat.command, "not" -> json("anyOf" -> pairs))
        )
      case Objects(inner, max) => json("type" -> "array", "maxItems" -> max, "items" -> shape(inner))
      case Single(inner)       => shape(inner)
      case AnyId | Rows        => json()
    result.addProperty("description", f.en)
    result

  def schema: String =
    val does = Vector("commands", "snippets", "themes", "main", "jar").map(required(_))
    val acts = Vector("ask", "insert", "run").map(required(_))
    val root = shape(
      PluginFormat.manifest,
      "dependencies" ->
        json(
          "runtime" -> Seq("main"),
          "events" -> Seq("main"),
          "jar" -> Seq("class"),
          "class" -> Seq("jar"),
          "thread" -> Seq("jar")
        ),
      "not" -> required("main", "jar"),
      "anyOf" -> does,
      "if" -> json("not" -> json("anyOf" -> Vector(required("main"), required("jar")))),
      "then" -> json("properties" -> json("commands" -> json("items" -> json("anyOf" -> acts))))
    )
    val head = json("$schema" -> "http://json-schema.org/draft-07/schema#", "title" -> "aivrelon plugin")
    root.entrySet().asScala.foreach(entry => head.add(entry.getKey, entry.getValue))
    GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(head) + "\n"

  def tables(russian: Boolean): String =
    def say(en: String, ru: String) = if russian then ru else en
    def code(values: Seq[String]) = values.map("`" + _ + "`").mkString(", ")
    def kind(f: PluginField): String = f.kind match
      case Text(_, _, values, _) if values.nonEmpty => say("one of ", "одно из ") + code(values)
      case Text(max, _, _, _) => if max == 4000 then say("text", "текст") else say(s"text up to $max", s"текст до $max")
      case Number             => say("number", "число")
      case Flag               => "`true` / `false`"
      case AnyId              => say("text or number", "текст или число")
      case Texts(values, _)   =>
        if values.isEmpty then say("list of texts", "список текстов") else say("list of ", "список из ") + code(values)
      case Objects(_, max) => say(s"list, up to $max", s"список, до $max")
      case Single(_)       => say("object", "объект")
      case Rows            => say("list", "список")
    def grid(head: Seq[String], rows: Seq[Seq[String]]): String =
      def line(cells: Seq[String]) = cells.map(_.replace("|", "\\|")).mkString("| ", " | ", " |")
      (line(head) +: ("|" + "---|" * head.size) +: rows.map(line)).mkString("\n")
    def fields(s: PluginShape, skip: String = ""): String =
      grid(
        Seq(say("Field", "Поле"), say("Value", "Значение"), say("Required", "Нужно"), say("Meaning", "Что это")),
        s.fields.filterNot(_.name == skip).map(f =>
          Seq(s"`${f.name}`", kind(f), if f.required then say("yes", "да") else "", say(f.en, f.ru))
        )
      )
    def part(title: String, text: String*) = (s"### $title" +: text).mkString("\n\n")
    val placeholders = grid(
      Seq(say("Write", "Напишите"), say("Becomes", "Что встанет")),
      PluginFormat.placeholders.map((name, en, ru) =>
        Seq(s"`$${${if russian then name.replace("Question", "Вопрос") else name}}`", say(en, ru))
      )
    )
    val permissions = grid(
      Seq(say("Permission", "Разрешение"), say("Allows", "Что можно")),
      PluginPermission.values.toVector.map { p =>
        val names = PluginFormat.actions.collect { case (s, Some(`p`)) => s.name }
        val text = p match
          case PluginPermission.ReadFiles =>
            say("text, selection, line and project in events; ", "`text`, `selection`, `line` и `project` в событиях; ")
          case PluginPermission.Full =>
            say("comes with `jar`, do not list it", "приходит вместе с `jar`, писать не нужно")
          case _ => ""
        Seq(s"`${p.key}`", text + (if names.isEmpty then "" else say("actions ", "действия ") + code(names)))
      }
    )
    val events = grid(
      Seq(say("Event", "Событие"), say("When", "Когда"), say("List it in events", "Писать в `events`")),
      PluginFormat.events.map((name, en, ru) =>
        Seq(s"`$name`", say(en, ru), if PluginFormat.passive.contains(name) then say("yes", "да") else "")
      )
    )
    val state = grid(
      Seq(say("Field", "Поле"), say("Meaning", "Что это"), say("Needs files.read", "Нужно `files.read`")),
      PluginFormat.state.map((name, read, en, ru) =>
        Seq(s"`$name`", say(en, ru), if read then say("yes", "да") else "")
      )
    )
    val actions = PluginFormat.actions.map { (s, permission) =>
      s"**`${s.name}`** — ${say(s.en, s.ru)}" +
        permission.fold("")(p => say(s" Needs `${p.key}`.", s" Нужно разрешение `${p.key}`.")) +
        (if s.fields.size > 1 then "\n\n" + fields(s, "do") else "")
    }
    val items = PluginFormat.items.map(s => s"**`${s.name}`** — ${say(s.en, s.ru)}\n\n" + fields(s, "type"))
    Vector(
      part("plugin.json", fields(PluginFormat.manifest)),
      part(
        say("Commands", "Команды: `commands`"),
        say(PluginFormat.command.en, PluginFormat.command.ru),
        fields(PluginFormat.command)
      ),
      part(say("Placeholders", "Подстановки"), placeholders),
      part(
        say("Snippets", "Шаблоны: `snippets`"),
        say(PluginFormat.snippet.en, PluginFormat.snippet.ru),
        fields(PluginFormat.snippet)
      ),
      part(
        say("Themes", "Темы: `themes`"),
        say(PluginFormat.theme.en, PluginFormat.theme.ru),
        fields(PluginFormat.theme)
      ),
      part(say("Permissions", "Разрешения: `permissions`"), permissions),
      part(
        say("Events", "События"),
        say("The script reads them from its input.", "Скрипт читает их из стандартного ввода."),
        events,
        say("Every event also has the state of the editor:", "В каждом событии есть и состояние редактора:"),
        state
      ),
      part(
        say("Actions", "Действия"),
        say("The script prints them. Each has the field `do`.", "Скрипт их печатает. У каждого есть поле `do`."),
        actions.mkString("\n\n")
      ),
      part(
        say("Panel items", "Элементы панели"),
        say("Each has the field `type`.", "У каждого есть поле `type`."),
        items.mkString("\n\n")
      )
    ).mkString("\n\n")

  private val start = "<!-- format:start -->"
  private val end = "<!-- format:end -->"
  def fill(text: String, tables: String): String =
    text.substring(0, text.indexOf(start) + start.length) + "\n" + tables + "\n" + text.substring(text.indexOf(end))

/** The part of JSON Schema that plugin.schema.json uses. */
object MiniSchema:
  def valid(schema: JsonObject, value: JsonElement): Boolean = schema.entrySet().asScala.forall { entry =>
    val rule = entry.getValue
    def all = rule.getAsJsonArray.asScala.map(_.getAsJsonObject)
    def text = Option.when(value.isJsonPrimitive && value.getAsJsonPrimitive.isString)(value.getAsString)
    def obj = Option.when(value.isJsonObject)(value.getAsJsonObject)
    def list = Option.when(value.isJsonArray)(value.getAsJsonArray)
    entry.getKey match
      case "$schema" | "title" | "description" | "then" => true
      case "type"                                       =>
        rule.getAsString match
          case "object"  => value.isJsonObject
          case "array"   => value.isJsonArray
          case "string"  => text.nonEmpty
          case "boolean" => value.isJsonPrimitive && value.getAsJsonPrimitive.isBoolean
          case "number"  => value.isJsonPrimitive && value.getAsJsonPrimitive.isNumber
      case "const"      => value == rule
      case "enum"       => rule.getAsJsonArray.contains(value)
      case "maxLength"  => text.forall(_.length <= rule.getAsInt)
      case "pattern"    => text.forall(rule.getAsString.r.findFirstIn(_).nonEmpty)
      case "maxItems"   => list.forall(_.size <= rule.getAsInt)
      case "items"      => list.forall(_.asScala.forall(valid(rule.getAsJsonObject, _)))
      case "required"   => obj.forall(o => rule.getAsJsonArray.asScala.forall(key => o.has(key.getAsString)))
      case "properties" => obj.forall(o =>
          rule.getAsJsonObject.entrySet().asScala.forall(p =>
            !o.has(p.getKey) || valid(p.getValue.getAsJsonObject, o.get(p.getKey))
          )
        )
      case "additionalProperties" => obj.forall(_.keySet().asScala.forall(schema.getAsJsonObject("properties").has))
      case "dependencies"         => obj.forall(o =>
          rule.getAsJsonObject.entrySet().asScala.forall(d =>
            !o.has(d.getKey) || d.getValue.getAsJsonArray.asScala.forall(key => o.has(key.getAsString))
          )
        )
      case "not"   => !valid(rule.getAsJsonObject, value)
      case "anyOf" => all.exists(valid(_, value))
      case "if"    => !valid(rule.getAsJsonObject, value) || valid(schema.getAsJsonObject("then"), value)
      case other   => throw IllegalArgumentException("The test does not know the rule " + other)
  }

class PluginDocsTest extends munit.FunSuite:
  override val munitTimeout = scala.concurrent.duration.Duration(60, "s")
  private val kit = Path.of("plugin-kit")
  private val docs = Path.of("docs", "plugins")
  private def text(path: Path) = Files.readString(path).replace("\r\n", "\n")
  private val python = PluginScript.programs("main.py").flatMap(PlatformTools.locate).headOption
  private lazy val schema = JsonParser.parseString(PluginDocs.schema).getAsJsonObject
  private def full(): JsonObject = JsonParser.parseString(
    """{"$schema":"./plugin.schema.json","id":"demo","name":"Demo","version":"1.0.0","api":1,
    "description":"D","author":"A","main":"main.py","runtime":["python3"],"events":["saved"],"permissions":["run"],"icon":"i.png","source":{"repository":"https://github.com/a/aivrelon-plugin-demo","ref":"v1.0.0","build":"none","platforms":["mac"]},
    "commands":[{"id":"a","title":"A","show":["toolbar"],"shortcut":"Shortcut+Shift+E","ask":"Hi"}],
    "snippets":[{"name":"s","languages":["Java"],"text":"$A$","fields":[{"name":"A","value":"a"}],"description":"S"}],
    "themes":[{"id":"t","name":"T","base":"dark","background":"#101010","panel":"#202020","text":"#ffffff","muted":"#cccccc","accent":"#ffffff","codeBackground":"#000000",
      "codeText":"#ffffff","keyword":"#ff0000","string":"#00ff00","number":"#0000ff","comment":"#888888","type":"#ffff00","call":"#00ffff"}]}"""
  ).getAsJsonObject
  private def both(json: JsonObject): (Boolean, Boolean) =
    (PluginManifest.parse(json.toString).isRight, MiniSchema.valid(schema, json))

  test("The schema and the tables are up to date") {
    val made = Vector(
      kit.resolve("plugin.schema.json") -> PluginDocs.schema,
      kit.resolve("AGENTS.md") -> PluginDocs.fill(text(kit.resolve("AGENTS.md")), PluginDocs.tables(false)),
      docs.resolve("reference.md") -> PluginDocs.fill(text(docs.resolve("reference.md")), PluginDocs.tables(false))
    )
    if System.getenv("AIVRELON_WRITE_DOCS") == "1" then
      made.foreach((path, content) => Files.writeString(path, content))
    made.foreach((path, content) =>
      assert(text(path) == content, s"$path is old. Run the tests with AIVRELON_WRITE_DOCS=1.")
    )
  }

  test("The schema and the program agree about every field") {
    assertEquals(both(full()), (true, true))
    var tried = 0

    /** Breaks one field at a time. `find` gives the object to break in a fresh copy. */
    def walk(shape: PluginShape, find: JsonObject => JsonObject): Unit =
      def refused(what: String)(change: JsonObject => Unit): Unit =
        val json = full()
        change(find(json))
        tried += 1
        assertEquals(both(json), (false, false), s"${shape.name}: $what")
      refused("unknown field")(_.addProperty("surprise", 1))
      // jar, class and thread cannot stand beside main, they have a test of their own.
      shape.fields.filterNot(f => Set("jar", "class", "thread").contains(f.name)).foreach { field =>
        assert(find(full()).has(field.name) || Set("insert", "run").contains(field.name), field.name)
        if field.required then refused("without " + field.name)(_.remove(field.name))
        if find(full()).has(field.name) then
          refused("wrong type of " + field.name)(_.add(field.name, JsonObject()))
          field.kind match
            case FieldKind.Text(max, pattern, values, empty) =>
              if !empty then refused("empty " + field.name)(_.addProperty(field.name, ""))
              if pattern.nonEmpty || values.nonEmpty then refused("bad " + field.name)(_.addProperty(field.name, "?!"))
              else
                refused("long " + field.name)(_.addProperty(field.name, "x" * (max + 1)))
                if field.name != "shortcut" then
                  val json = full()
                  // A name that only fits exactly must pass in both.
                  find(json).addProperty(
                    field.name,
                    (if field.name == "main" then ".py" else "x").reverse.padTo(max, 'x').reverse
                  )
                  assertEquals(both(json), (true, true), "longest " + field.name)
            case FieldKind.Texts(values, _) if values.nonEmpty =>
              refused("unknown item in " + field.name)(o =>
                val list = JsonArray()
                list.add("?!")
                o.add(field.name, list)
              )
            case FieldKind.Objects(inner, _) =>
              walk(inner, json => find(json).getAsJsonArray(field.name).get(0).getAsJsonObject)
            case FieldKind.Single(inner) => walk(inner, json => find(json).getAsJsonObject(field.name))
            case _                       => ()
      }
    walk(PluginFormat.manifest, identity)
    assert(tried > 60, tried.toString)
  }

  test("The schema and the program agree about rules between fields") {
    val head = """"id":"d","name":"D","version":"1.0.0","api":1"""
    Vector(
      "" -> false,
      """"commands":[{"id":"a","title":"A"}]""" -> false,
      """"commands":[{"id":"a","title":"A"}],"main":"a.py"""" -> true,
      """"commands":[{"id":"a","title":"A","ask":"x","insert":"y"}]""" -> false,
      """"commands":[{"id":"a","title":"A","insert":"y","run":["z"]}],"main":"a.py"""" -> false,
      """"events":["saved"],"commands":[{"id":"a","title":"A","insert":"y"}]""" -> false,
      """"runtime":["x"],"commands":[{"id":"a","title":"A","insert":"y"}]""" -> false,
      """"main":"a.py","jar":"a.jar","class":"A"""" -> false,
      """"jar":"src/a.jar","class":"A"""" -> false,
      """"jar":"../a.jar","class":"A"""" -> false,
      """"jar":"lib/../../a.jar","class":"A"""" -> false,
      """"jar":"lib/a.jar","class":"A"""" -> true,
      """"jar":"..tools.jar","class":"A"""" -> true,
      """"jar":"a?b.jar","class":"A"""" -> false,
      """"jar":"lib/a|b.jar","class":"A"""" -> false,
      """"jar":"*.jar","class":"A"""" -> false,
      """"jar":"a.jar"""" -> false,
      """"class":"A","main":"a.py"""" -> false,
      """"jar":"a.jar","class":"A"""" -> true,
      """"jar":"a.jar","class":"A","commands":[{"id":"a","title":"A"}]""" -> true,
      """"jar":"a.jar","class":"A","thread":"background"""" -> true,
      """"jar":"a.jar","class":"A","thread":"window"""" -> true,
      """"jar":"a.jar","class":"A","thread":"other"""" -> false,
      """"main":"a.py","thread":"background"""" -> false
    ).foreach { (more, good) =>
      val json = JsonParser.parseString("{" + head + (if more.isEmpty then "" else "," + more) + "}").getAsJsonObject
      assertEquals(both(json), (good, good), more)
    }
  }

  test("Panel items match their description") {
    def problems(item: JsonObject) =
      val panel = JsonParser.parseString("""{"do":"panel","title":"T","items":[]}""").getAsJsonObject
      panel.getAsJsonArray("items").add(item)
      PluginPanel.parse(panel).left.getOrElse(Vector.empty)
    val samples = Vector(
      """{"type":"text","text":"a","style":"code"}""",
      """{"type":"button","id":"a","text":"A","primary":true}""",
      """{"type":"field","id":"a","label":"A","value":"x"}""",
      """{"type":"list","id":"a","rows":[{"id":"1","text":"x"}]}""",
      """{"type":"table","columns":["a"],"rows":[["x"]]}""",
      """{"type":"switch","id":"a","label":"A","on":true}""",
      """{"type":"slider","id":"a","label":"A","min":1,"max":5,"value":2}"""
    ).map(JsonParser.parseString(_).getAsJsonObject)
    assertEquals(samples.map(_.get("type").getAsString), PluginFormat.items.map(_.name))
    samples.zip(PluginFormat.items).foreach { (sample, shape) =>
      assertEquals(sample.keySet().asScala.toSet, shape.keys.toSet)
      assertEquals(problems(sample), Vector.empty)
      val odd = sample.deepCopy()
      odd.addProperty("surprise", 1)
      assert(problems(odd).nonEmpty, shape.name)
    }
  }

  test("The starter plugin and the examples pass the schema and the check") {
    val examples = Using.resource(Files.list(Path.of(
      "examples",
      "plugins"
    )))(_.iterator().asScala.toVector).filter(Files.isDirectory(_)).sorted
    (kit +: examples).foreach { dir =>
      assert(MiniSchema.valid(schema, JsonParser.parseString(text(dir.resolve("plugin.json")))), dir.toString)
      val ready = PluginManifest.read(
        dir
      ).toOption.flatMap(_.main).forall(PluginScript.programs(_).exists(PlatformTools.locate(_).nonEmpty))
      if ready then
        val report = PluginCheck(dir)
        assert(report.ok && report.lines.last == "OK", s"$dir\n$report")
        assert(!report.toString.contains("Note:"), s"$dir\n$report")
    }
  }

  private def folder(files: (String, String)*)(check: Path => Unit): Unit =
    val dir = Files.createTempDirectory("aivrelon-check-").toRealPath()
    try
      files.foreach { (name, content) =>
        Files.createDirectories(dir.resolve(name).getParent)
        Files.writeString(dir.resolve(name), content)
      }
      check(dir)
    finally
      Iterator.continually(
        scala.util.Try(Using.resource(Files.walk(dir))(_.iterator().asScala.toVector.reverse).foreach(Files.delete))
      )
        .take(20).tapEach(done => if done.isFailure then Thread.sleep(100)).find(_.isSuccess)
  private def blocks(path: Path, language: String): Vector[String] =
    s"(?s)```$language\n(.*?)```".r.findAllMatchIn(text(path)).map(_.group(1)).toVector

  test("Every example in the guide and in the rules works as written") {
    val guides = Vector(
      docs.resolve("1-first-plugin.md"),
      docs.resolve("3-script.md"),
      docs.resolve("4-full-access.md"),
      kit.resolve("AGENTS.md")
    )
    val found = guides.flatMap(guide => blocks(guide, "json").map(guide -> _))
    assert(found.size >= 5)
    assertEquals(blocks(docs.resolve("1-first-plugin.md"), "json").head, text(kit.resolve("plugin.json")))
    found.foreach { (guide, block) =>
      val json = JsonParser.parseString(block).getAsJsonObject
      // Short examples show one command only.
      val whole = if json.has("api") then json.toString
      else s"""{"id":"d","name":"D","version":"1.0.0","api":1,"commands":[$json]}"""
      assertEquals(PluginManifest.parse(whole).left.getOrElse(Vector.empty), Vector.empty, guide.toString)
    }
    assume(python.nonEmpty, "Python is not installed")
    val script = blocks(docs.resolve("3-script.md"), "python").head
    folder("plugin.json" -> blocks(docs.resolve("3-script.md"), "json").head, "main.py" -> script)(dir =>
      assert(PluginCheck(dir).ok, PluginCheck(dir).toString)
    )
    val rules =
      """{"id":"d","name":"D","version":"1.0.0","api":1,"main":"main.py","permissions":["files.read"],"commands":[{"id":"a","title":"A"}]}"""
    folder("plugin.json" -> rules, "main.py" -> blocks(kit.resolve("AGENTS.md"), "python").head)(dir =>
      assert(PluginCheck(dir).ok, PluginCheck(dir).toString)
    )
  }

  test("Full access is described completely, and its examples compile") {
    val methods = classOf[aivrelon.plugin.PluginContext].getMethods.map(_.getName).distinct.sorted
    Vector(kit.resolve("AGENTS.md"), docs.resolve("4-full-access.md")).foreach { guide =>
      methods.foreach(name => assert(text(guide).contains(name + "("), s"$guide does not mention $name"))
      val java = blocks(guide, "java").find(_.contains("implements Plugin")).get
      val name = "class (\\w+)".r.findFirstMatchIn(java).get.group(1)
      val manifest = blocks(guide, "json").find(_.contains("\"jar\""))
        .getOrElse(s"""{"id":"d","name":"D","version":"1.0.0","api":1,"jar":"plugin.jar","class":"example.$name"}""")
      folder("plugin.json" -> manifest, s"src/example/$name.java" -> java)(dir =>
        assert(PluginCheck(dir).ok, PluginCheck(dir).toString)
      )
    }
  }

  test("The check names what is wrong") {
    assume(python.nonEmpty, "Python is not installed")
    def plugin(more: String) = s"""{"id":"d","name":"D","version":"1.0.0","api":1,"main":"main.py"$more}"""
    val loop =
      "import json, sys\nfor line in sys.stdin:\n    e = json.loads(line)\n    BODY\n    print('{\"do\":\"done\"}', flush=True)\n"
    def report(more: String, body: String): PluginCheck.Report =
      var result = Option.empty[PluginCheck.Report]
      folder("plugin.json" -> plugin(more), "main.py" -> loop.replace("BODY", body))(dir =>
        result = Some(PluginCheck(dir, scala.concurrent.duration.Duration(3, "s")))
      )
      result.get
    val button = """print(json.dumps({"do":"panel","title":"P","items":[{"type":"button","id":"b","text":"B"}]}))"""
    val broken = report("", s"$button if e['event'] != 'panel' else e['nothing']")
    assert(!broken.ok && broken.toString.contains("panel b") && broken.toString.contains("KeyError"), broken.toString)
    val refused = report("", """print('{"do":"edit","selection":"x"}')""")
    assert(!refused.ok && refused.toString.contains("Add \"files.write\""), refused.toString)
    val typo = report("", """print('{"do":"message","txt":"x"}')""")
    assert(!typo.ok && typo.toString.contains("Did you mean \"text\"?"), typo.toString)
    val spare = report(""","permissions":["run"]""", "pass")
    assert(
      spare.ok && spare.toString.contains("not used in this check") && spare.toString.contains("run"),
      spare.toString
    )
    // Every item of the longest panel is pressed, not only the first ones.
    val many =
      "if e['event'] == 'panel':\n        assert e['control'] != 'b199', 'the last button'\n    else: " +
        "print(json.dumps({'do':'panel','title':'P','items':[{'type':'button','id':'b%d' % n,'text':'B'} for n in range(200)]}))"
    val last = report("", many)
    assert(!last.ok && last.toString.contains("the last button"), last.toString)
    // Only ordinary variables reach a script that is checked: its report may go to an AI.
    assert(!Vector(
      "GITHUB_TOKEN",
      "DB_PASS",
      "DATABASE_URL",
      "GITHUB_KEY",
      "SSH_AUTH_SOCK",
      "LC_API_KEY",
      "PROCESSOR_TOKEN",
      "PROGRAMFILES_KEY"
    ).exists(PluginScript.ordinary))
    assert(Vector("PATH", "Path", "HOME", "LANG", "LC_ALL", "TMPDIR", "SystemRoot").forall(PluginScript.ordinary))
    val named = report("", "import os; print('names ' + ' '.join(os.environ))")
    val got =
      named.toString.linesIterator.filter(_.contains("names ")).flatMap(_.split("names ").last.split(" ")).toVector
    assert(named.ok && got.contains("PATH") && got.forall(PluginScript.ordinary), named.toString)
    val rows = report(
      "",
      "print(json.dumps({'do':'panel','title':'P','items':[{'type':'list','id':'r','rows':[{'id':'1','text':'a'},{'id':'2','text':'b'}]}]}))"
    )
    assert(rows.toString.contains("only the first of the 2 rows"), rows.toString)
    // A check that hangs ends when the window that wanted it closes.
    folder("plugin.json" -> plugin(""), "main.py" -> "import time\nprint('started', flush=True)\ntime.sleep(600)\n") {
      dir =>
        val began = System.nanoTime()
        val stop = PluginCheck.Stop()
        val check = java.util.concurrent.CompletableFuture.supplyAsync(() =>
          PluginCheck(dir, scala.concurrent.duration.Duration(120, "s"), stop = stop)
        )
        Thread.sleep(700)
        stop()
        check.get(20, java.util.concurrent.TimeUnit.SECONDS)
        assert(System.nanoTime() - began < 25e9.toLong)
        assert(!ProcessHandle.current().descendants().anyMatch(p =>
          p.info().commandLine().map(_.contains(dir.toString)).orElse(false)
        ))
    }
    // A stop before the start: nothing of the plugin runs.
    folder("plugin.json" -> plugin(""), "main.py" -> "open('ran', 'w').close()\n") { dir =>
      val stop = PluginCheck.Stop()
      stop()
      assert(!PluginCheck(dir, stop = stop).ok)
      assert(!Files.exists(dir.resolve("ran")))
      // Neither does a program that the user did not see.
      val other = PluginCheck(dir, agreed = Some(Vector("python3", "other.py")))
      assert(!other.ok && other.toString.contains("Nothing was started"), other.toString)
      assert(!Files.exists(dir.resolve("ran")))
    }
    // A script that fails is told about and does not run a second time: it may have done something already.
    folder("plugin.json" -> plugin(""), "main.py" -> "open('runs', 'a').write('x')\nraise SystemExit(3)\n") { dir =>
      assert(!PluginCheck(dir).ok)
      assertEquals(text(dir.resolve("runs")), "x")
    }
    // A child that has left its parent ends with the check too.
    if !PlatformTools.windows then
      val away =
        "import subprocess, sys, time\n" +
          "subprocess.Popen(['sh', '-c', 'sleep 611 & sleep 0.5'], start_new_session=True)\ntime.sleep(1.5)\n"
      folder("plugin.json" -> plugin(""), "main.py" -> away) { dir =>
        assert(!PluginCheck(dir).ok)
        def left = ProcessHandle.allProcesses().iterator().asScala.filter(
          _.info().commandLine().map(_.endsWith("sleep 611")).orElse(false)
        ).map(found =>
          s"${found.pid} of ${found.parent().map(_.pid).orElse(0L)}, alive ${found.isAlive}, ${found.info()}"
        ).toVector
        Waiting.until(scala.concurrent.duration.Duration(3, "s"), 50)(left.isEmpty)
        assertEquals(left, Vector.empty)
      }
    val silent = report("", "sys.stdin.read()")
    assert(!silent.ok && silent.toString.contains("done"), silent.toString)
    folder("plugin.json" -> plugin(""), "main.py" -> loop.replace("BODY", "pass")) { dir =>
      val file = dir.resolve("report.txt")
      assertEquals(PluginCheck.main(Seq(dir.toString, file.toString)), 0)
      assert(text(file).endsWith("OK\n"))
      assertEquals(PluginCheck.main(Seq(dir.resolve("missing").toString)), 1)
    }
  }
