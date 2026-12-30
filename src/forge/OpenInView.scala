package forge

/** spring.jpa.open-in-view keeps the database open during a web request. Spring Boot has it on unless the settings say
  * false.
  */
object OpenInView:
  private val off = """(?m)^\s*(?:spring\.jpa\.)?open-in-view\s*[=:]\s*false\b""".r

  /** application.properties, application.yml and the files of profiles. */
  def isSettings(name: String): Boolean = name.split('/').last.matches("application[\\w-]*\\.(properties|ya?ml)")

  /** True when a settings file is there and none of them turns it off. */
  def on(files: Vector[Analyzer.Source]): Boolean =
    val settings = files.filter(file => isSettings(file.name))
    settings.nonEmpty && !settings.exists(file => off.findFirstIn(file.text).nonEmpty)
