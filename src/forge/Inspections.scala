package forge

import java.util.prefs.Preferences

/** The rules of the analyzer by name, and what a project wants of each. Errors of a compiler are not rules. */
object Inspections:
  enum Level(val title: String):
    case Warning extends Level("Warning")
    case Hint extends Level("Hint")
    case Off extends Level("Off")

  /** `message` recognises what the rule says. A `bug` rule is also asked about before the program runs. */
  final case class Rule(
    id: String,
    title: String,
    example: String,
    message: scala.util.matching.Regex,
    bug: Boolean = true
  )

  val rules: Vector[Rule] = Vector(
    Rule("null", "Call on a value that is null", "String name = null; name.length();", "is null here".r),
    Rule(
      "unused-import",
      "Unused import",
      "import java.util.List;  // and no List below",
      "The import of .* is never used".r,
      bug = false
    ),
    Rule(
      "unused-variable",
      "Unused variable",
      "int total = 0;  // never read",
      "The variable .* is never used".r,
      bug = false
    ),
    Rule(
      "unused-method",
      "Unused method",
      "private void helper() {}  // never called",
      "The method .* is never used".r,
      bug = false
    ),
    Rule("unclosed", "Resource that is never closed", "var in = new FileReader(path);", "is opened and never closed".r),
    Rule(
      "growing-collection",
      "Static collection that only grows",
      "static final List<User> seen = new ArrayList<>();",
      "only grows".r
    ),
    Rule(
      "threads",
      "Threads that are never stopped",
      "var pool = Executors.newFixedThreadPool(4);",
      "are never stopped".r
    ),
    Rule(
      "thread-local",
      "ThreadLocal that is never removed",
      "context.set(user);  // without remove()",
      "is set and never removed".r
    ),
    Rule(
      "transactional",
      "@Transactional that does nothing",
      "@Transactional private void save() {}",
      "@Transactional".r
    ),
    Rule("string-equals", "Strings compared with ==", "if (name == \"admin\")", "Strings are compared".r),
    Rule("lazy", "Lazy loading of Hibernate", "return order.getItems().size();  // outside a transaction", "(?i)lazy".r)
  )

  def of(found: Diagnostic): Option[Rule] =
    Option.when(found.source == "analyzer")(found.message).flatMap(message =>
      rules.find(_.message.findFirstIn(message).nonEmpty)
    )

  /** What one project chose, kept beside the settings of aivrelon and not in the project. */
  final class Profile(preferences: Preferences):
    def level(id: String): Level = Level.values.find(_.title == preferences.get(id, "")).getOrElse(Level.Warning)
    def set(id: String, level: Level): Unit =
      if level == Level.Warning then preferences.remove(id) else preferences.put(id, level.title)
      preferences.flush()

    /** Without the rules that are off, and with hints marked. */
    def apply(found: Vector[Diagnostic]): Vector[Diagnostic] =
      found.flatMap { item =>
        of(item).map(rule => level(rule.id)) match
          case Some(Level.Off)  => None
          case Some(Level.Hint) => Some(item.copy(message = "Hint: " + item.message))
          case _                => Some(item)
      }

  /** Whether this is worth a question before the program starts. */
  def stopsRun(found: Diagnostic): Boolean = !found.message.startsWith("Hint: ") && of(found).forall(_.bug)
