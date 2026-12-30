package forge

import java.nio.file.Files

/** The tool of a project comes from its own files (aivrelon-137). */
class ProjectToolTest extends munit.FunSuite:
  test("each project file names its tool, and a folder without one names none") {
    val cases = Vector(
      "pom.xml" -> BuildTool.Maven,
      "build.gradle" -> BuildTool.Gradle,
      "build.gradle.kts" -> BuildTool.Gradle,
      "pyproject.toml" -> BuildTool.Python,
      "requirements.txt" -> BuildTool.Python,
      "Cargo.toml" -> BuildTool.Cargo,
      "CMakeLists.txt" -> BuildTool.CMake,
      "Shop.csproj" -> BuildTool.DotNet,
      "project.scala" -> BuildTool.ScalaCli
    )
    cases.foreach { (name, tool) =>
      val folder = Files.createTempDirectory("aivrelon-tool")
      Files.writeString(folder.resolve(name), "")
      assertEquals(BuildService.of(folder), Some(tool), name)
    }
    assertEquals(BuildService.of(Files.createTempDirectory("aivrelon-tool")), None)
  }
