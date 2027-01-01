package forge

import com.google.gson.{JsonElement, JsonObject, JsonParser, Strictness}
import com.google.gson.stream.JsonReader
import java.io.StringReader
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import org.w3c.dom.Element
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** The other editor a person comes from. */
enum EditorKind:
  case VsCode, JetBrains

/** An editor whose settings are on this computer. `config` is the folder of its settings: `User` of VS Code, or the
  * folder of one JetBrains IDE and version. `extensions` are where its themes may be.
  */
case class FoundEditor(kind: EditorKind, title: String, config: Path, extensions: Vector[Path] = Vector.empty)

/** What aivrelon can take from another editor. A theme is either one of aivrelon's (Left, by its name) or made from the
  * colours of the other editor.
  */
case class Imported(
  from: String,
  keymap: Option[Keymap] = None,
  /** Keys of one's own over the set, by the title of aivrelon's command. */
  keys: Map[String, String] = Map.empty,
  themeName: Option[String] = None,
  theme: Option[Either[String, ThemeDefinition]] = None,
  fontSize: Option[Int] = None,
  autoComplete: Option[Boolean] = None,
  autoImports: Option[Boolean] = None,
  recent: Vector[Path] = Vector.empty,
  notes: Vector[String] = Vector.empty
):
  /** What would come, one line for each part, for the window. */
  def lines: Vector[(ImportPart, String)] =
    Vector(
      keymap.map(set =>
        ImportPart.Keys ->
          (s"Keys: the ${set.title} set" +
            (if keys.isEmpty then ""
             else
               s" and ${keys.size} of your own (${keys.keys.toVector.sorted.take(3).mkString(", ")}${
                   if keys.size > 3 then ", …" else ""
                 })"))
      ),
      theme.map(chosen =>
        ImportPart.Theme ->
          (themeName.fold("Theme")("Theme " + _) + chosen.fold(
            own => s" (aivrelon's $own, the nearest)",
            made => s" (its colours, ${made.base})"
          ))
      ),
      Option.when(fontSize.nonEmpty || autoComplete.nonEmpty || autoImports.nonEmpty)(
        ImportPart.Settings ->
          ("Settings: " + Vector(
            fontSize.map(size => s"text size $size"),
            autoComplete.map(on => if on then "completion while typing" else "no completion while typing"),
            autoImports.map(on => if on then "imports added by themselves" else "no imports added by themselves")
          ).flatten.mkString(", "))
      ),
      Option.when(recent.nonEmpty)(
        ImportPart.Recent -> s"Recent projects: ${recent.size} (${recent.take(3).map(_.getFileName).mkString(", ")}${
            if recent.size > 3 then ", …" else ""
          })"
      )
    ).flatten

enum ImportPart:
  case Keys, Theme, Settings, Recent

/** Finds VS Code (and its kin: Insiders, VSCodium, Cursor) and the JetBrains IDEs on this computer and reads what a
  * person would miss in aivrelon: the set of keys, the theme, the text size and two habits of the editor, and the
  * recent projects. It only reads their files.
  */
object EditorImport:
  /** The folders of a computer: tests give their own. */
  case class Places(system: AiSetup.System, home: Path, appData: Option[Path], localAppData: Option[Path]):
    /** Where programs keep their settings. */
    def settings: Path = system match
      case AiSetup.System.Mac     => home.resolve("Library/Application Support")
      case AiSetup.System.Windows => appData.getOrElse(home.resolve("AppData/Roaming"))
      case AiSetup.System.Linux   => home.resolve(".config")

  object Places:
    def here: Places = Places(
      Platform.here.system,
      Path.of(System.getProperty("user.home")),
      sys.env.get("APPDATA").map(Path.of(_)),
      sys.env.get("LOCALAPPDATA").map(Path.of(_))
    )

  /** VS Code and its kin: the folder of its settings, its title, its own extensions and where the app keeps its themes.
    */
  private case class Code(
    folder: String,
    title: String,
    extensions: String,
    mac: String,
    linux: Vector[String],
    windows: String
  )
  private val codes = Vector(
    Code(
      "Code",
      "Visual Studio Code",
      ".vscode/extensions",
      "/Applications/Visual Studio Code.app",
      Vector("/usr/share/code", "/opt/visual-studio-code", "/snap/code/current/usr/share/code"),
      "Programs/Microsoft VS Code"
    ),
    Code(
      "Code - Insiders",
      "VS Code Insiders",
      ".vscode-insiders/extensions",
      "/Applications/Visual Studio Code - Insiders.app",
      Vector("/usr/share/code-insiders"),
      "Programs/Microsoft VS Code Insiders"
    ),
    Code(
      "VSCodium",
      "VSCodium",
      ".vscode-oss/extensions",
      "/Applications/VSCodium.app",
      Vector("/usr/share/codium", "/opt/vscodium-bin"),
      "Programs/VSCodium"
    ),
    Code("Cursor", "Cursor", ".cursor/extensions", "/Applications/Cursor.app", Vector("/opt/cursor"), "Programs/cursor")
  )

  /** The names of JetBrains IDEs by the start of the folder of their settings. */
  private val products = Vector(
    "IntelliJIdea" -> "IntelliJ IDEA Ultimate",
    "IdeaIC" -> "IntelliJ IDEA Community",
    "IntelliJIdeaCE" -> "IntelliJ IDEA Community",
    "PyCharmCE" -> "PyCharm Community",
    "PyCharm" -> "PyCharm",
    "WebStorm" -> "WebStorm",
    "GoLand" -> "GoLand",
    "Rider" -> "Rider",
    "CLion" -> "CLion",
    "PhpStorm" -> "PhpStorm",
    "RubyMine" -> "RubyMine",
    "DataGrip" -> "DataGrip",
    "RustRover" -> "RustRover",
    "AndroidStudio" -> "Android Studio"
  )
  private val versioned = "([A-Za-z]+)(\\d{4}\\.\\d+)".r

  private def folders(path: Path): Vector[Path] =
    if !Files.isDirectory(path) then Vector.empty
    else Using.resource(Files.list(path))(_.iterator().asScala.toVector).filter(Files.isDirectory(_)).sortBy(_.toString)

  /** Every editor found, VS Code and its kin first, then the newest version of each JetBrains IDE. */
  def found(places: Places = Places.here): Vector[FoundEditor] =
    val code = codes.flatMap { code =>
      val user = places.settings.resolve(code.folder).resolve("User")
      Option.when(Files.isDirectory(user)) {
        val app: Vector[Path] = places.system match
          case AiSetup.System.Mac     => Vector(Path.of(code.mac, "Contents/Resources/app/extensions"))
          case AiSetup.System.Linux   => code.linux.map(Path.of(_, "resources/app/extensions"))
          case AiSetup.System.Windows =>
            places.localAppData.toVector.map(_.resolve(code.windows).resolve("resources/app/extensions"))
        FoundEditor(EditorKind.VsCode, code.title, user, places.home.resolve(code.extensions) +: app)
      }
    }
    val jetbrains = (folders(places.settings.resolve("JetBrains")) ++ folders(places.settings.resolve("Google")))
      .flatMap(folder =>
        folder.getFileName.toString match
          case versioned(product, version) =>
            products.find(_._1 == product).filter(_ => Files.isDirectory(folder.resolve("options"))).map((_, title) =>
              (title, version, folder)
            )
          case _ => None
      ).groupBy(_._1).values.map(_.maxBy((_, version, _) => version.split('.').map(_.toInt).toVector)(using
        scala.math.Ordering.Implicits.seqOrdering
      )).toVector.sortBy(_._1).map((title, version, folder) =>
        FoundEditor(EditorKind.JetBrains, s"$title $version", folder)
      )
    code ++ jetbrains

  def read(editor: FoundEditor, places: Places = Places.here): Imported = editor.kind match
    case EditorKind.VsCode    => vscode(editor, places)
    case EditorKind.JetBrains => jetbrains(editor, places)

  // VS Code

  /** JSON with comments and commas before a closing bracket, as VS Code writes its settings. */
  private[forge] def jsonc(text: String): Option[JsonElement] =
    val out = StringBuilder()
    var at = 0
    var inString = false
    while at < text.length do
      val char = text(at)
      if inString then
        out += char
        if char == '\\' && at + 1 < text.length then
          out += text(at + 1)
          at += 1
        else if char == '"' then inString = false
        at += 1
      else if char == '"' then
        inString = true
        out += char
        at += 1
      else if text.startsWith("//", at) then
        while at < text.length && text(at) != '\n' do at += 1
      else if text.startsWith("/*", at) then
        val end = text.indexOf("*/", at + 2)
        at = if end < 0 then text.length else end + 2
      else
        out += char
        at += 1
    val clean = ",(\\s*[}\\]])".r.replaceAllIn(out.toString, "$1")
    Try {
      val reader = JsonReader(StringReader(clean))
      reader.setStrictness(Strictness.LENIENT)
      JsonParser.parseReader(reader)
    }.toOption.filterNot(_.isJsonNull)

  private def obj(element: JsonElement): Option[JsonObject] =
    Option(element).filter(_.isJsonObject).map(_.getAsJsonObject)
  private def str(json: JsonObject, key: String): Option[String] =
    Option(json.get(key)).filter(value => value.isJsonPrimitive && value.getAsJsonPrimitive.isString).map(_.getAsString)
  private def number(json: JsonObject, key: String): Option[Double] =
    Option(json.get(key)).filter(value => value.isJsonPrimitive && value.getAsJsonPrimitive.isNumber).map(_.getAsDouble)
  private def readText(file: Path): Option[String] =
    Option.when(Files.isRegularFile(file) && Files.size(file) < (8L << 20))(Try(Files.readString(file, UTF_8)).toOption)
      .flatten

  private def size(value: Double): Option[Int] = Option.when(value >= 6 && value <= 72)(math.round(value).toInt)

  private def vscode(editor: FoundEditor, places: Places): Imported =
    val notes = Vector.newBuilder[String]
    val settings = readText(editor.config.resolve("settings.json")).flatMap(jsonc).flatMap(obj).getOrElse(JsonObject())
    val name = str(settings, "workbench.colorTheme").getOrElse("Default Dark Modern")
    val theme = vscodeTheme(name, editor.extensions, notes)
    val quick = Option(settings.get("editor.quickSuggestions"))
    val completion = quick.flatMap { value =>
      if value.isJsonPrimitive && value.getAsJsonPrimitive.isBoolean then Some(value.getAsBoolean)
      else
        obj(value).map(_.entrySet.asScala.map(_.getValue)).filter(_.nonEmpty).map(values =>
          values.exists(value => value.isJsonPrimitive && (value.getAsString == "on" || value.getAsString == "true"))
        )
    }
    val bindings = readText(editor.config.resolve("keybindings.json")).flatMap(jsonc).filter(_.isJsonArray).toVector
      .flatMap(_.getAsJsonArray.asScala.flatMap(obj))
    val keys = bindings.flatMap(binding =>
      for
        command <- str(binding, "command")
        title <- vscodeCommands.get(command)
        pressed <- str(binding, "key").flatMap(vscodeKeys(_, places.system == AiSetup.System.Mac))
      yield title -> pressed
    ).toMap
    Imported(
      editor.title,
      keymap = Some(Keymap.VSCode),
      keys = keys,
      themeName = Some(name),
      theme = Some(theme),
      fontSize = number(settings, "editor.fontSize").flatMap(size),
      autoComplete = completion,
      recent = vscodeRecent(editor.config, places),
      notes = notes.result()
    )

  /** A theme of VS Code by its name: found among the extensions of the person and those the app brings. */
  private def vscodeTheme(
    name: String,
    extensions: Vector[Path],
    notes: mutable.Growable[String]
  ): Either[String, ThemeDefinition] =
    val contributed = extensions.flatMap(folders).flatMap { folder =>
      val manifest = readText(folder.resolve("package.json")).flatMap(jsonc).flatMap(obj)
      val words = readText(folder.resolve("package.nls.json")).flatMap(jsonc).flatMap(obj)
      def said(text: String) =
        if text.startsWith("%") && text.endsWith("%") then
          words.flatMap(str(_, text.drop(1).dropRight(1))).getOrElse(text)
        else text
      manifest.flatMap(json => obj(json.get("contributes"))).flatMap(json => Option(json.get("themes"))).filter(
        _.isJsonArray
      ).toVector.flatMap(_.getAsJsonArray.asScala.flatMap(obj)).flatMap(theme =>
        for path <- str(theme, "path")
        yield (
          Vector(str(theme, "label").map(said), str(theme, "id")).flatten,
          str(theme, "uiTheme"),
          folder.resolve(path)
        )
      )
    }
    contributed.find((names, _, _) => names.contains(name)) match
      case None =>
        val own = if name.toLowerCase.contains("light") then "Light" else "Graphite"
        notes += s"The theme $name was not found among the extensions: aivrelon's $own is the nearest."
        Left(own)
      case Some((_, ui, file)) =>
        val (colours, tokens) = vscodeColours(file, 0)
        val background = colours.get("editor.background")
        val isDark = ui match
          case Some("vs")       => false
          case Some("hc-light") => false
          case Some(_)          => true
          case None             => background.forall(c => Theme.luminance(javafx.scene.paint.Color.web(c)) < .4)
        def first(keys: String*) = keys.flatMap(colours.get).headOption
        val window = Map(
          "background" -> first("sideBar.background", "editor.background"),
          "panel" -> first("panel.background", "sideBar.background", "editor.background"),
          "text" -> first("foreground", "editor.foreground"),
          "muted" -> first("descriptionForeground", "editorLineNumber.foreground", "disabledForeground"),
          "accent" -> first("focusBorder", "button.background", "textLink.foreground")
        ).collect { case (key, Some(value)) => key -> value }
        def scoped(scopes: String*) = scopes.flatMap(scope => tokens.findLast(_._1(scope)).map(_._2)).headOption
        val code = Map(
          "background" -> background,
          "codeText" -> first("editor.foreground", "foreground"),
          "keyword" -> scoped("keyword.control", "keyword", "storage.type", "storage"),
          "string" -> scoped("string", "string.quoted"),
          "number" -> scoped("constant.numeric", "constant"),
          "comment" -> scoped("comment", "punctuation.definition.comment"),
          "type" -> scoped("entity.name.type", "entity.name.class", "support.type", "support.class", "storage.type"),
          "call" -> scoped("entity.name.function", "support.function", "meta.function-call")
        ).collect { case (key, Some(value)) => key -> value }
        val said = mutable.LinkedHashSet.empty[String]
        val made = JetBrainsThemes.fromColours(name, isDark, window, code, said)
        notes ++= said
        ThemeContract.validate(made).left.map { reason =>
          notes += s"The colours of $name cannot be used ($reason): aivrelon's theme is the nearest."
          if isDark then "Graphite" else "Light"
        }

  /** Colours and the foregrounds of scopes of a theme file, after the themes it includes. */
  private def vscodeColours(file: Path, depth: Int): (Map[String, String], Vector[(Set[String], String)]) =
    readText(file).flatMap(jsonc).flatMap(obj).fold((Map.empty, Vector.empty)) { json =>
      val parent = str(json, "include").filter(_ => depth < 6).map(include =>
        vscodeColours(file.resolveSibling(include).normalize, depth + 1)
      ).getOrElse((Map.empty, Vector.empty))
      val colours = obj(json.get("colors")).toVector.flatMap(_.entrySet.asScala.flatMap(entry =>
        Option(entry.getValue).filter(_.isJsonPrimitive).flatMap(value => colour(value.getAsString)).map(entry.getKey ->
          _)
      )).toMap
      val tokens = Option(json.get("tokenColors")).filter(_.isJsonArray).toVector.flatMap(
        _.getAsJsonArray.asScala.flatMap(obj)
      ).flatMap { rule =>
        val scopes = Option(rule.get("scope")).toVector.flatMap(scope =>
          if scope.isJsonArray then scope.getAsJsonArray.asScala.map(_.getAsString).toVector
          else scope.getAsString.split(',').toVector
        ).map(_.trim).filter(_.nonEmpty).toSet
        obj(rule.get("settings")).flatMap(str(
          _,
          "foreground"
        )).flatMap(colour).filter(_ => scopes.nonEmpty).map(scopes -> _)
      }
      (parent._1 ++ colours, parent._2 ++ tokens)
    }

  /** `#rgb`, `#rgba`, `#rrggbb` or `#rrggbbaa` as `#rrggbb`; the transparency is left out. */
  private[forge] def colour(text: String): Option[String] =
    val hex = text.trim.stripPrefix("#").toLowerCase
    if !text.trim.startsWith("#") || !hex.forall(c => c.isDigit || ('a' to 'f').contains(c)) then None
    else
      hex.length match
        case 3 | 4 => Some("#" + hex.take(3).flatMap(c => s"$c$c"))
        case 6 | 8 => Some("#" + hex.take(6))
        case _     => None

  private def vscodeRecent(user: Path, places: Places): Vector[Path] = existing(recentFolders(user))

  /** The recent folders of VS Code, whether they are still there or not: from its state database, or from the file
    * older versions kept. Files, workspaces and remote folders are left out.
    */
  private[forge] def recentFolders(user: Path): Vector[Path] =
    val storage = user.resolve("globalStorage")
    val fromState = Try(SqliteRead.rows(storage.resolve("state.vscdb"), "ItemTable")).toOption.toVector.flatten
      .collectFirst {
        case Vector(key: String, value, _*) if key == "history.recentlyOpenedPathsList" => SqliteRead.text(value)
      }.flatten.flatMap(jsonc).flatMap(obj)
    val fromFile = readText(storage.resolve("storage.json")).flatMap(jsonc).flatMap(obj).flatMap(json =>
      obj(json.get("openedPathsList"))
    )
    val entries = fromState.orElse(fromFile).toVector.flatMap(json =>
      Vector("entries", "workspaces3").flatMap(key => Option(json.get(key)).filter(_.isJsonArray))
        .flatMap(_.getAsJsonArray.asScala)
    )
    val uris = entries.flatMap(entry =>
      if entry.isJsonPrimitive then Some(entry.getAsString) else obj(entry).flatMap(str(_, "folderUri"))
    )
    uris.flatMap(uri =>
      Try(URI.create(uri)).toOption.filter(_.getScheme == "file").flatMap(uri =>
        Try(Path.of(uri)).toOption
      )
    )

  private def existing(paths: Vector[Path]): Vector[Path] = paths.filter(Files.isDirectory(_)).distinct.take(10)

  /** Commands of VS Code by their id, as aivrelon's commands by their title. Keys for other commands stay in VS Code.
    */
  val vscodeCommands: Map[String, String] = Map(
    "workbench.action.files.newUntitledFile" -> "New File…",
    "workbench.action.files.openFolder" -> "Open Project…",
    "workbench.action.files.save" -> "Save",
    "workbench.action.files.saveAll" -> "Save All",
    "workbench.action.openSettings" -> "Settings…",
    "actions.find" -> "Find…",
    "editor.action.nextMatchFindAction" -> "Find Next",
    "editor.action.previousMatchFindAction" -> "Find Previous",
    "editor.action.startFindReplaceAction" -> "Replace…",
    "workbench.action.findInFiles" -> "Find in Files…",
    "editor.action.addSelectionToNextFindMatch" -> "Add Next Occurrence",
    "editor.action.insertCursorAbove" -> "Add Cursor Above",
    "editor.action.insertCursorBelow" -> "Add Cursor Below",
    "editor.action.copyLinesDownAction" -> "Duplicate Line",
    "editor.action.deleteLines" -> "Delete Line",
    "editor.action.moveLinesUpAction" -> "Move Line Up",
    "editor.action.moveLinesDownAction" -> "Move Line Down",
    "workbench.view.explorer" -> "Project",
    "workbench.view.scm" -> "Source Control",
    "workbench.action.terminal.toggleTerminal" -> "Console",
    "workbench.action.splitEditor" -> "Split Editor",
    "editor.action.fontZoomIn" -> "Larger Text",
    "workbench.action.zoomIn" -> "Larger Text",
    "editor.action.fontZoomOut" -> "Smaller Text",
    "workbench.action.zoomOut" -> "Smaller Text",
    "workbench.action.zoomReset" -> "Normal Text Size",
    "workbench.action.toggleFullScreen" -> "Full Screen",
    "workbench.action.quickOpen" -> "Search Files and Commands…",
    "workbench.action.gotoLine" -> "Go to Line…",
    "editor.action.revealDefinition" -> "Go to Definition",
    "editor.action.goToReferences" -> "Find Uses",
    "editor.action.showHover" -> "About This Name",
    "workbench.action.nextEditor" -> "Next File",
    "workbench.action.previousEditor" -> "Previous File",
    "editor.action.marker.nextInFiles" -> "Next Problem",
    "workbench.action.openRecent" -> "Recent Files…",
    "editor.action.quickFix" -> "Quick Fix",
    "editor.action.formatDocument" -> "Reformat Code",
    "editor.action.commentLine" -> "Comment Lines",
    "editor.action.organizeImports" -> "Organize Imports",
    "editor.action.rename" -> "Rename…",
    "workbench.action.tasks.build" -> "Build Project",
    "workbench.action.debug.run" -> "Run",
    "workbench.action.debug.start" -> "Debug",
    "workbench.action.debug.stepOver" -> "Step Over",
    "workbench.action.debug.stepInto" -> "Step Into",
    "workbench.action.debug.stepOut" -> "Step Out",
    "editor.debug.action.toggleBreakpoint" -> "Toggle Breakpoint",
    "editor.debug.action.conditionalBreakpoint" -> "Breakpoint Condition…"
  )

  /** The same for the actions of the JetBrains IDEs. */
  val jetbrainsActions: Map[String, String] = Map(
    "OpenFile" -> "Open Project…",
    "SaveAll" -> "Save All",
    "ShowSettings" -> "Settings…",
    "Find" -> "Find…",
    "FindNext" -> "Find Next",
    "FindPrevious" -> "Find Previous",
    "Replace" -> "Replace…",
    "FindInPath" -> "Find in Files…",
    "SelectNextOccurrence" -> "Add Next Occurrence",
    "EditorCloneCaretAbove" -> "Add Cursor Above",
    "EditorCloneCaretBelow" -> "Add Cursor Below",
    "EditorDuplicate" -> "Duplicate Line",
    "EditorDeleteLine" -> "Delete Line",
    "MoveLineUp" -> "Move Line Up",
    "MoveLineDown" -> "Move Line Down",
    "ActivateProjectToolWindow" -> "Project",
    "ActivateCommitToolWindow" -> "Source Control",
    "ActivateVersionControlToolWindow" -> "Source Control",
    "ActivateTerminalToolWindow" -> "Console",
    "SplitVertically" -> "Split Editor",
    "EditorIncreaseFontSize" -> "Larger Text",
    "EditorDecreaseFontSize" -> "Smaller Text",
    "EditorResetFontSize" -> "Normal Text Size",
    "ToggleFullScreen" -> "Full Screen",
    "SearchEverywhere" -> "Search Files and Commands…",
    "GotoLine" -> "Go to Line…",
    "GotoDeclaration" -> "Go to Definition",
    "FindUsages" -> "Find Uses",
    "GotoRelated" -> "Go to Related File",
    "QuickJavaDoc" -> "About This Name",
    "NextTab" -> "Next File",
    "PreviousTab" -> "Previous File",
    "GotoNextError" -> "Next Problem",
    "RecentFiles" -> "Recent Files…",
    "ToggleBookmark" -> "Toggle Bookmark",
    "ShowBookmarks" -> "Bookmarks…",
    "ShowIntentionActions" -> "Quick Fix",
    "ReformatCode" -> "Reformat Code",
    "CommentByLineComment" -> "Comment Lines",
    "OptimizeImports" -> "Organize Imports",
    "RenameElement" -> "Rename…",
    "CompileDirty" -> "Build Project",
    "Run" -> "Run",
    "Debug" -> "Debug",
    "StepOver" -> "Step Over",
    "StepInto" -> "Step Into",
    "StepOut" -> "Step Out",
    "ToggleLineBreakpoint" -> "Toggle Breakpoint"
  )

  /** Names of keys as the two editors write them, as JavaFX names them. */
  private val keyNames = Map(
    "enter" -> "Enter",
    "escape" -> "Esc",
    "backspace" -> "Backspace",
    "back_space" -> "Backspace",
    "delete" -> "Delete",
    "tab" -> "Tab",
    "space" -> "Space",
    "up" -> "Up",
    "down" -> "Down",
    "left" -> "Left",
    "right" -> "Right",
    "home" -> "Home",
    "end" -> "End",
    "pageup" -> "Page Up",
    "page_up" -> "Page Up",
    "pagedown" -> "Page Down",
    "page_down" -> "Page Down",
    "insert" -> "Insert",
    "[" -> "Open Bracket",
    "open_bracket" -> "Open Bracket",
    "]" -> "Close Bracket",
    "close_bracket" -> "Close Bracket",
    "/" -> "Slash",
    "slash" -> "Slash",
    "\\" -> "Back Slash",
    "back_slash" -> "Back Slash",
    "," -> "Comma",
    "comma" -> "Comma",
    "." -> "Period",
    "period" -> "Period",
    "=" -> "Equals",
    "equals" -> "Equals",
    "-" -> "Minus",
    "minus" -> "Minus",
    ";" -> "Semicolon",
    "semicolon" -> "Semicolon",
    "`" -> "Back Quote",
    "back_quote" -> "Back Quote",
    "'" -> "Quote",
    "quote" -> "Quote"
  )

  /** Keys as aivrelon's menus write them: the command key of a Mac and Ctrl elsewhere are `Shortcut`. */
  private def keys(modifiers: Vector[String], key: String, mac: Boolean): Option[String] =
    val named = keyNames.get(key.toLowerCase).orElse(
      Option.when(key.matches("(?i)[a-z0-9]|f([1-9]|1[0-9]|2[0-4])"))(key.toUpperCase)
    )
    val mods = modifiers.map(_.toLowerCase).flatMap {
      case "cmd" | "meta" if mac      => Some("Shortcut")
      case "ctrl" | "control" if !mac => Some("Shortcut")
      case "ctrl" | "control"         => Some("Ctrl")
      case "cmd" | "meta" | "win"     => Some("Meta")
      case "alt" | "option"           => Some("Alt")
      case "shift"                    => Some("Shift")
      case _                          => None
    }
    named.filter(_ => mods.size == modifiers.size).map(name =>
      (Vector("Ctrl", "Shortcut", "Meta", "Shift", "Alt").filter(mods.contains) :+ name).mkString("+")
    ).filter(text => Try(javafx.scene.input.KeyCombination.valueOf(text)).isSuccess)

  /** A key of keybindings.json (`cmd+shift+r`); one press only, not a chord of two. */
  private[forge] def vscodeKeys(text: String, mac: Boolean): Option[String] =
    Option(text.trim.toLowerCase).filter(key => key.nonEmpty && !key.contains(' ')).flatMap { key =>
      val parts = key.split('+').toVector
      keys(parts.dropRight(1), parts.last, mac)
    }

  /** A keystroke of a JetBrains keymap (`shift meta L`). */
  private[forge] def jetbrainsKeys(text: String, mac: Boolean): Option[String] =
    val parts = text.trim.split("\\s+").toVector.filter(_.nonEmpty)
    Option.when(parts.nonEmpty)(parts).flatMap(parts => keys(parts.dropRight(1), parts.last, mac))

  // JetBrains

  private def xml(file: Path): Option[Element] =
    Option.when(Files.isRegularFile(file) && Files.size(file) < (8L << 20))(file).flatMap(file =>
      JetBrainsImport.document(Files.readAllBytes(file))
    )
  private def elements(root: Element, tag: String): Vector[Element] =
    val found = root.getElementsByTagName(tag)
    (0 until found.getLength).map(found.item(_).asInstanceOf[Element]).toVector
  private def option(root: Element, name: String): Option[String] =
    elements(root, "option").find(_.getAttribute("name") == name).map(_.getAttribute("value")).filter(_.nonEmpty)

  /** The names of the schemes built into every JetBrains IDE, dark first. */
  private val darkSchemes = Set("darcula", "dark", "high contrast", "islands dark", "darcula contrast")
  private val lightSchemes = Set("default", "light", "intellij light", "classic light", "islands light")

  private def jetbrains(editor: FoundEditor, places: Places): Imported =
    val options = editor.config.resolve("options")
    val notes = Vector.newBuilder[String]
    val everyOption = (if Files.isDirectory(options) then
                         Using.resource(Files.walk(options, 2))(_.iterator().asScala.toVector)
                       else Vector.empty)
      .filter(_.toString.endsWith(".xml")).sortBy(_.toString)
    def named(file: String) = everyOption.filter(_.getFileName.toString == file).flatMap(xml)
    val active = named("keymap.xml").flatMap(elements(_, "active_keymap")).map(_.getAttribute("name")).headOption
    val custom = active.flatMap(name =>
      folders(editor.config).find(_.getFileName.toString == "keymaps").toVector.flatMap(folder =>
        Using.resource(Files.list(folder))(_.iterator().asScala.toVector)
      ).flatMap(xml).find(_.getAttribute("name") == name)
    )
    val mac = places.system == AiSetup.System.Mac
    val ownKeys = custom.toVector.flatMap(elements(_, "action")).flatMap(action =>
      for
        title <- jetbrainsActions.get(action.getAttribute("id"))
        shortcut <- elements(action, "keyboard-shortcut").find(_.getAttribute("second-keystroke").isEmpty)
        pressed <- jetbrainsKeys(shortcut.getAttribute("first-keystroke"), mac)
      yield title -> pressed
    ).toMap
    val keysName = (active.toVector ++ custom.map(_.getAttribute("parent"))).mkString(" ").toLowerCase
    val keymap = if keysName.contains("vscode") || keysName.contains("vs code") then Keymap.VSCode else Keymap.IntelliJ
    val font = named("editor-font.xml").flatMap(root => option(root, "FONT_SIZE_2D").orElse(option(root, "FONT_SIZE")))
      .headOption.flatMap(_.toDoubleOption).flatMap(size)
    val insight = named("editor.xml") ++ named("codeInsightSettings.xml")
    def flag(name: String) = insight.flatMap(option(_, name)).headOption.flatMap(_.toBooleanOption)
    val scheme = named("colors.scheme.xml").flatMap(elements(_, "global_color_scheme")).map(_.getAttribute("name"))
      .headOption.map(_.stripPrefix("_@user_"))
    val lafDark = named("laf.xml").flatMap(elements(_, "laf")).headOption.map { laf =>
      val said = (laf.getAttribute("themeId") + " " + laf.getAttribute("class-name")).toLowerCase
      said.contains("dark") || said.contains("darcula")
    }
    val theme = scheme.map(name => jetbrainsTheme(editor.config, name, editor.title, notes)).orElse(
      lafDark.map(dark => Left(if dark then "Graphite" else "Light"))
    )
    Imported(
      editor.title,
      keymap = Some(keymap),
      keys = ownKeys,
      themeName = scheme.orElse(lafDark.map(dark => if dark then "Dark" else "Light")),
      theme = theme,
      fontSize = font,
      autoComplete = flag("AUTO_POPUP_COMPLETION_LOOKUP"),
      autoImports = flag("ADD_UNAMBIGIOUS_IMPORTS_ON_THE_FLY"),
      recent = jetbrainsRecent(named("recentProjects.xml"), places),
      notes = notes.result()
    )

  private def jetbrainsTheme(
    config: Path,
    name: String,
    title: String,
    notes: mutable.Growable[String]
  ): Either[String, ThemeDefinition] =
    val files = folders(config).find(_.getFileName.toString == "colors").toVector.flatMap(folder =>
      Using.resource(Files.list(folder))(_.iterator().asScala.toVector)
    ).filter(_.getFileName.toString.toLowerCase.endsWith(".icls")).sortBy(_.toString)
    val mine = files.find(file => xml(file).exists(_.getAttribute("name").equalsIgnoreCase(name)))
    mine match
      case Some(file) =>
        val (themes, said) = JetBrainsThemes.convert(Map(file.getFileName.toString -> Files.readAllBytes(file)))
        notes ++= said
        themes.headOption.toRight(if darkSchemes(name.toLowerCase) then "Graphite" else "Light")
      case None =>
        val own = if lightSchemes(name.toLowerCase) then "Light" else "Graphite"
        notes += s"$name is built into $title: aivrelon's $own is the nearest."
        Left(own)

  /** The recent projects of a JetBrains IDE, the last opened first. `$USER_HOME$` stands for the home folder. */
  private def jetbrainsRecent(files: Vector[Element], places: Places): Vector[Path] =
    def path(text: String) = Try(Path.of(text.replace("$USER_HOME$", places.home.toString))).toOption
    val entries = files.flatMap(root =>
      elements(root, "option").filter(_.getAttribute("name") == "additionalInfo").flatMap(elements(_, "entry")).map {
        entry =>
          val time = option(entry, "activationTimestamp").flatMap(_.toLongOption).getOrElse(0L)
          entry.getAttribute("key") -> time
      }
    )
    val older = files.flatMap(root =>
      elements(root, "option").filter(_.getAttribute("name") == "recentPaths").flatMap(elements(_, "option")).map(
        _.getAttribute("value")
      )
    )
    existing((entries.sortBy(-_._2).map(_._1) ++ older).filter(_.nonEmpty).flatMap(path))
