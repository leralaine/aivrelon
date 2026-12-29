package forge

import java.nio.file.Files
import java.util.zip.{ZipEntry, ZipOutputStream}

class SpringSettingsTest extends munit.FunSuite:
  private val json = """{"properties":[
    {"name":"server.port","type":"java.lang.Integer","description":"Server HTTP port. More words.","defaultValue":8080},
    {"name":"spring.datasource.url","type":"java.lang.String"},
    {"name":"spring.jpa.open-in-view","type":"java.lang.Boolean","defaultValue":true},
    {"name":"spring.jpa.hibernate.ddl-auto","type":"java.lang.String"},
    {"name":"old.name","deprecation":{}}],
    "hints":[{"name":"spring.jpa.hibernate.ddl-auto","values":[{"value":"none"},{"value":"update"}]}]}"""
  private val settings = SpringSettings.read(json)
  private def at(file: String, text: String) =
    val caret = text.indexOf('|')
    SpringSettings.complete(settings, file, text.replace("|", ""), caret).map((from, words) =>
      (text.substring(from, caret), words.map(_.insert))
    )

  test("reads the description of the settings") {
    assertEquals(settings.map(_.name).size, 4)
    assertEquals(
      settings.head,
      SpringSettings.Setting("server.port", "Integer", "Server HTTP port. More words.", "8080")
    )
    assert(SpringSettings.isFile("src/main/resources/application-test.yml"))
    assert(!SpringSettings.isFile("src/main/resources/messages.properties"))
  }

  test("properties: names, then values") {
    assertEquals(at("application.properties", "a=1\nspring.data|").map(_._1), Some("spring.data"))
    assert(at("application.properties", "serv|").exists(_._2.contains("server.port=")))
    assertEquals(at("application.properties", "spring.jpa.open-in-view=|"), Some("" -> Vector("true", "false")))
    assertEquals(
      at("application.properties", "spring.jpa.hibernate.ddl-auto = up|"),
      Some("up" -> Vector("none", "update"))
    )
    assertEquals(at("application.properties", "# serv|"), None)
  }

  test("yaml: a step at a time, by the indent") {
    assertEquals(at("application.yml", "se|"), Some("se" -> Vector("server:", "spring:")))
    assertEquals(
      at("application.yml", "server:\n  port: 1\nspring:\n  jpa:\n    |"),
      Some("" -> Vector("hibernate:", "open-in-view: "))
    )
    assertEquals(
      at("application.yml", "spring:\n  jpa:\n    hibernate:\n      ddl-auto: |"),
      Some("" -> Vector("none", "update"))
    )
    assertEquals(at("application.yml", "spring.jpa.|"), Some("" -> Vector("hibernate:", "open-in-view: ")))
  }

  test("finds the jars of the version the project names") {
    val home = Files.createTempDirectory("aivrelon-home-")
    val root = Files.createTempDirectory("aivrelon-spring-")
    def jar(version: String, name: String): Unit =
      val folder =
        Files.createDirectories(home.resolve(s".m2/repository/org/springframework/boot/spring-boot/$version"))
      val zip = ZipOutputStream(Files.newOutputStream(folder.resolve(s"spring-boot-$version.jar")))
      zip.putNextEntry(ZipEntry("META-INF/spring-configuration-metadata.json"))
      zip.write(s"""{"properties":[{"name":"$name"}]}""".getBytes)
      zip.close()
    jar("3.5.7", "of.the.project")
    jar("3.10.1", "of.the.newest")
    assertEquals(SpringSettings.of(root, home), Vector.empty)
    Files.writeString(
      root.resolve("pom.xml"),
      "<parent><artifactId>spring-boot-starter-parent</artifactId>\n <version>3.5.7</version></parent>"
    )
    assertEquals(SpringSettings.of(root, home).map(_.name), Vector("of.the.project"))
    Files.writeString(root.resolve("pom.xml"), "<artifactId>x</artifactId> org.springframework.boot")
    assertEquals(SpringSettings.of(root, home).map(_.name), Vector("of.the.newest"))
    Files.delete(root.resolve("pom.xml"))
    Files.writeString(
      root.resolve("build.gradle.kts"),
      "plugins { id(\"org.springframework.boot\") version \"3.5.7\" }"
    )
    assertEquals(SpringSettings.version(root), Some("3.5.7"))
  }
