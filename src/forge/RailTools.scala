package forge

/** What the buttons of the left rail do, in one line each: the tooltip gives the name and this line, because a name
  * such as Flight Recorder does not say it by itself (aivrelon-169).
  */
private[forge] object RailTools:
  val about: Map[String, String] = Map(
    "Search files" -> "Find a file of the project by its name",
    "Project" -> "Browse the files and folders of the project",
    "Source control" -> "See the changes, commit them and switch branches",
    "Database" -> "Connect to a database and run queries",
    "Docker" -> "See and control the containers and images",
    "Node.js" -> "Run the commands of package.json and manage its packages",
    ".NET" -> "Build, run and test the .NET projects",
    "Build" -> "Build, test and run the project with its build tool",
    "Tasks" -> "See current and recently finished operations",
    "AI assistant" -> "Ask the AI about the code and let it propose changes",
    "Agents and Battle" -> "Compare the solutions of several AI assistants for one task",
    "Flight Recorder" -> "See the history of proposals, changes, checks and commits",
    "Live Backend Map" -> "See the links between services from OpenTelemetry data",
    "Workflows" -> "Build and run a sequence of checks",
    "Settings" -> "Change the look, the languages, the tools and AI",
    "More plugin commands" -> "The other commands of the plugins"
  )

  /** The name, and on the next line what the button does when that is known. */
  def tooltip(name: String): String = about.get(name).fold(name)(name + "\n" + _)
