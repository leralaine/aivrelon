package forge

import java.util.prefs.Preferences

/** One setting of the program: its key in the preferences, its type and its value before anybody changes it. A key that
  * was renamed keeps its old name in `formerly`, so that what people chose before is not lost.
  */
final case class Setting[A](key: String, default: A, formerly: Option[String] = None)(using codec: Setting.Codec[A]):
  def apply(where: Preferences): A =
    if where.get(key, null) != null then codec.read(where, key, default)
    else formerly.filter(where.get(_, null) != null).fold(default)(old => codec.read(where, old, default))
  def update(where: Preferences, value: A): Unit = codec.write(where, key, value)

  /** Back to the default: the key goes, and so does its old name. */
  def remove(where: Preferences): Unit =
    where.remove(key)
    formerly.foreach(where.remove)

object Setting:
  /** How a value is kept: the preferences of Java know text, yes or no and numbers. */
  trait Codec[A]:
    def read(where: Preferences, key: String, default: A): A
    def write(where: Preferences, key: String, value: A): Unit
  given Codec[String] with
    def read(where: Preferences, key: String, default: String): String = where.get(key, default)
    def write(where: Preferences, key: String, value: String): Unit = where.put(key, value)
  given Codec[Boolean] with
    def read(where: Preferences, key: String, default: Boolean): Boolean = where.getBoolean(key, default)
    def write(where: Preferences, key: String, value: Boolean): Unit = where.putBoolean(key, value)
  given Codec[Int] with
    def read(where: Preferences, key: String, default: Int): Int = where.getInt(key, default)
    def write(where: Preferences, key: String, value: Int): Unit = where.putInt(key, value)

/** Every setting with a fixed key, in one place: a rename or a move between versions happens here. Settings whose key
  * is made of a name (a language, a program, an action) are the functions at the end.
  */
object Settings:
  /** Where the window keeps its settings; a test names its own node in `aivrelon.prefs`, so that it never touches those
    * of the person. `--cli` reads the same place.
    */
  def root: Preferences =
    sys.props.get(
      "aivrelon.prefs"
    ).fold(Preferences.userNodeForPackage(classOf[ForgeIde]))(Preferences.userRoot().node(_))

  val accent: Setting[String] = Setting("accent", "Violet")
  val ai: Setting[Boolean] = Setting("ai", true)
  val aiCode: Setting[Boolean] = Setting("ai.code", true)
  val aiDatabase: Setting[Boolean] = Setting("ai.database", true)
  val aiDebug: Setting[Boolean] = Setting("ai.debug", true)
  val aiTerminal: Setting[Boolean] = Setting("ai.terminal", true)
  val analyzeRun: Setting[Boolean] = Setting("analyze.run", false)
  val assistantHidden: Setting[Boolean] = Setting("assistantHidden", false)
  val codeColours: Setting[String] = Setting("codeColours", "")
  val codexAdapter: Setting[Boolean] = Setting("codexAdapter", false)
  val completeAuto: Setting[Boolean] = Setting("complete.auto", true)
  val customTheme: Setting[String] = Setting("customTheme", "")
  val database: Setting[Boolean] = Setting("database", true)
  val docker: Setting[Boolean] = Setting("docker", true)
  val fontSize: Setting[String] = Setting("fontSize", "13")
  val glass: Setting[Int] = Setting("glass", 75)
  val hungPlugin: Setting[String] = Setting("hungPlugin", null)
  val iconDepth: Setting[Int] = Setting("icon.depth", 0)
  val iconKept: Setting[Boolean] = Setting("icon.kept", false)
  val iconTheme: Setting[Boolean] = Setting("icon.theme", true)

  /** The left rail shows the names of its buttons next to their icons (aivrelon-169). */
  val railNames: Setting[Boolean] = Setting("rail.names", false)
  val iconVivid: Setting[Int] = Setting("icon.vivid", 100)
  val importsAuto: Setting[Boolean] = Setting("imports.auto", true)
  val importsFold: Setting[Boolean] = Setting("imports.fold", true)
  val importsStar: Setting[Int] = Setting("imports.star", StarLimits.usual)
  val importsStarStatic: Setting[Int] = Setting("imports.star.static", StarLimits.usual)
  val keysSet: Setting[String] = Setting("keys.set", "")

  /** Keys of one's own over the set, as `Keymap.ownText` writes them. */
  val keysOwn: Setting[String] = Setting("keys.own", "")
  val lineHints: Setting[Boolean] = Setting("lineHints", true)

  /** The packs chosen last, by id; "-" is the editor alone. */
  val packs: Setting[String] = Setting("packs", "")

  /** "yes" once the packs were offered to one who set aivrelon up before it came in packs. */
  val packsOffered: Setting[String] = Setting("packs.offered", "no")
  val performance: Setting[String] = Setting("performance", PerformanceMode.Balanced.title)
  val provider: Setting[String] = Setting("provider", "Codex")
  val setup: Setting[String] = Setting("setup", "")
  val setupAsked: Setting[String] = Setting("setup.asked", "yes")
  val setupBefore: Setting[String] = Setting("setup.before", "")

  /** Whether AI was on before packs changed it ("yes" or "no"); Undo in My Setup puts it back. */
  val aiBefore: Setting[String] = Setting("setup.before.ai", "")
  val strength: Setting[Int] = Setting("strength", 100)
  val theme: Setting[String] = Setting("theme", "System")
  val updateChannel: Setting[String] = Setting("update.channel", "")
  val updateCheck: Setting[Boolean] = Setting("update.check", true)
  val updateDismissed: Setting[String] = Setting("update.dismissed", "")

  /** The design of aivrelon; before 1.6 it was called Luma. */
  val aivrelonDesign: Setting[Boolean] = Setting("aivrelonDesign", false, formerly = Some("lumaDesign"))

  def language(title: String): Setting[Boolean] = Setting("lang." + title, true)
  def aiPath(program: String): Setting[String] = Setting("ai.path." + program, "")
  def aiModel(program: String): Setting[String] = Setting("ai.model." + program, "")
  def onSave(action: String): Setting[String] = Setting("onSave." + action, "")

  /** How dark a theme was made, when it differs from the theme as it comes. */
  def darkness(theme: String, original: Int): Setting[Int] =
    Setting(("darkness." + theme).take(Preferences.MAX_KEY_LENGTH), original)

  /** The file that runs a project, chosen once. */
  def main(root: java.nio.file.Path): Setting[String] =
    Setting("main." + Integer.toHexString(root.toString.hashCode), "")

  /** All fixed keys; none may be used twice. */
  lazy val keys: Vector[String] = Vector(
    "accent",
    "aivrelonDesign",
    "ai",
    "ai.code",
    "ai.database",
    "ai.debug",
    "ai.terminal",
    "analyze.run",
    "assistantHidden",
    "codeColours",
    "codexAdapter",
    "complete.auto",
    "customTheme",
    "database",
    "docker",
    "fontSize",
    "glass",
    "hungPlugin",
    "icon.depth",
    "icon.kept",
    "icon.theme",
    "icon.vivid",
    "imports.auto",
    "imports.fold",
    "imports.star",
    "imports.star.static",
    "keys.own",
    "keys.set",
    "lineHints",
    "packs",
    "packs.offered",
    "performance",
    "provider",
    "setup",
    "setup.asked",
    "setup.before",
    "setup.before.ai",
    "strength",
    "theme",
    "update.channel",
    "update.check",
    "update.dismissed"
  )
