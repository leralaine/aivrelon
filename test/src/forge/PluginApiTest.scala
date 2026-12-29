package forge

import java.nio.file.{Files, Path}
import javax.tools.ToolProvider
import scala.jdk.CollectionConverters.*
import scala.util.Using

/** The plugin API is public: the examples with full access still compile against it, and its version is written down.
  */
class PluginApiTest extends munit.FunSuite:
  private def javaFiles(folder: Path): Vector[Path] =
    if !Files.isDirectory(folder) then Vector.empty
    else Using.resource(Files.walk(folder))(_.iterator().asScala.filter(_.toString.endsWith(".java")).toVector.sorted)

  test("every example with full access compiles against the plugin API of this version") {
    val examples = Using.resource(Files.list(Path.of("examples", "plugins")))(_.iterator().asScala.toVector.sorted)
      .filter(dir => PluginManifest.read(dir).exists(_.level == PluginLevel.FullAccess))
    assert(examples.size >= 3, examples)
    examples.foreach { dir =>
      val classes = Files.createTempDirectory("aivrelon-plugin-api-")
      try
        val sources = javaFiles(dir.resolve("src")).map(_.toString)
        assert(sources.nonEmpty, dir)
        val options = Vector(
          "-d",
          classes.toString,
          "-classpath",
          System.getProperty("java.class.path"),
          "-proc:none",
          "-encoding",
          "UTF-8",
          "-Xlint:deprecation",
          "-Werror"
        )
        val errors = java.io.ByteArrayOutputStream()
        val code = ToolProvider.getSystemJavaCompiler.run(
          null,
          null,
          errors,
          (options ++ sources)*
        )
        assertEquals(code, 0, s"$dir does not compile against the plugin API ${aivrelon.plugin.Api.version} $errors")
      finally
        Using.resource(Files.walk(classes))(_.iterator().asScala.toVector.reverse).foreach(Files.deleteIfExists(_))
    }
  }

  test("the version of the API is the one plugins name, and its changes are listed") {
    assertEquals(PluginManifest.api, aivrelon.plugin.Api.major)
    val changes = Files.readString(Path.of("docs", "plugins", "api-changes.md"))
    assert(
      changes.contains(s"## ${aivrelon.plugin.Api.major}.${aivrelon.plugin.Api.minor} "),
      "docs/plugins/api-changes.md has no section for this version"
    )
    assert(Files.readString(Path.of("plugin-kit", "plugin.schema.json")).contains("\"api\""))
  }
