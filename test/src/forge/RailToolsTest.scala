package forge

/** The tooltips of the left rail say what a tool does, not only its name (aivrelon-169). */
class RailToolsTest extends munit.FunSuite:
  test("every built-in button of the rail says what it does") {
    val buttons = Vector(
      "Search files",
      "Project",
      "Source control",
      "Database",
      "Docker",
      "Node.js",
      ".NET",
      "Build",
      "Tasks",
      "AI assistant",
      "Agents and Battle",
      "Flight Recorder",
      "Live Backend Map",
      "Workflows",
      "Settings"
    )
    assertEquals(buttons.filterNot(RailTools.about.contains), Vector.empty)
    assert(buttons.forall(name => RailTools.about(name).nonEmpty && RailTools.about(name) != name))
  }

  test("the tools that are new to most people have the words of the report") {
    assertEquals(
      RailTools.about("Agents and Battle"),
      "Compare the solutions of several AI assistants for one task"
    )
    assertEquals(RailTools.about("Flight Recorder"), "See the history of proposals, changes, checks and commits")
    assertEquals(RailTools.about("Live Backend Map"), "See the links between services from OpenTelemetry data")
    assertEquals(RailTools.about("Workflows"), "Build and run a sequence of checks")
    assertEquals(RailTools.about("Tasks"), "See current and recently finished operations")
  }

  test("the tooltip is the name, then what the tool does; a name it does not know stays alone") {
    assertEquals(
      RailTools.tooltip("Workflows"),
      "Workflows\nBuild and run a sequence of checks"
    )
    assertEquals(RailTools.tooltip("Lint the project"), "Lint the project")
  }
