package forge

import AiSetup.System
import java.nio.file.{Files, Path}

/** The makers' lists as they answered on 01.01.2027, cut down to what is read. */
object SavedLists:
  val sha = "a" * 64
  val adoptium =
    s"""[{"binary":{"architecture":"aarch64","os":"mac","package":{"checksum":"$sha","link":"https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2/OpenJDK25U-jdk_aarch64_mac_hotspot_25.0.5.1_2.tar.gz","name":"OpenJDK25U-jdk_aarch64_mac_hotspot_25.0.5.1_2.tar.gz","size":140000000}},"release_name":"jdk-25.0.5.1+2","version":{"semver":"25.0.5+2"}}]"""
  val nodeIndex =
    """[{"version":"v27.0.0-alpha.0.6.0","lts":false},{"version":"v26.3.0","lts":false},{"version":"v24.12.0","lts":"Krypton"},{"version":"v22.20.0","lts":"Jod"}]"""
  val nodeSums =
    s"""$sha  node-v24.12.0-darwin-arm64.tar.gz
${"b" * 64}  node-v24.12.0-win-x64.zip
${"c" * 64}  node-v24.12.0-linux-x64.tar.gz
"""
  val go =
    s"""[{"version":"go1.27.5","stable":true,"files":[
{"filename":"go1.27.5.src.tar.gz","os":"","arch":"","sha256":"$sha","size":1,"kind":"source"},
{"filename":"go1.27.5.darwin-arm64.pkg","os":"darwin","arch":"arm64","sha256":"$sha","size":1,"kind":"installer"},
{"filename":"go1.27.5.darwin-arm64.tar.gz","os":"darwin","arch":"arm64","sha256":"$sha","size":70000000,"kind":"archive"},
{"filename":"go1.27.5.windows-amd64.zip","os":"windows","arch":"amd64","sha256":"${"d" *
        64}","size":70000000,"kind":"archive"}]}]"""
  val pythonLatest =
    """{"version":1,"tag":"20261215","asset_url_prefix":"https://github.com/astral-sh/python-build-standalone/releases/download/20261215"}"""
  val pythonSums =
    s"""${"1" * 64}  cpython-3.12.16+20261215-aarch64-apple-darwin-install_only.tar.gz
${"2" * 64}  cpython-3.14.4+20261215-aarch64-apple-darwin-install_only.tar.gz
${"3" * 64}  cpython-3.14.4+20261215-aarch64-apple-darwin-install_only_stripped.tar.gz
${"4" * 64}  cpython-3.14.4t+20261215-aarch64-apple-darwin-freethreaded-install_only.tar.gz
${"5" * 64}  cpython-3.14.4+20261215-x86_64-pc-windows-msvc-install_only.tar.gz
"""
  val gradle =
    s"""{"version":"9.9.4","downloadUrl":"https://services.gradle.org/distributions/gradle-9.9.4-bin.zip","checksum":"$sha"}"""
  val mavenMetadata =
    """<metadata><versioning><latest>4.0.0-rc-7</latest><versions><version>3.9.9</version><version>3.9.11</version><version>4.0.0-rc-7</version></versions></versioning></metadata>"""
  val dotnetIndex =
    """{"releases-index":[{"channel-version":"11.0","release-type":"sts","support-phase":"active","releases.json":"https://builds.dotnet.microsoft.com/dotnet/release-metadata/11.0/releases.json"},{"channel-version":"10.0","release-type":"lts","support-phase":"active","releases.json":"https://builds.dotnet.microsoft.com/dotnet/release-metadata/10.0/releases.json"}]}"""
  val dotnetReleases =
    s"""{"latest-sdk":"10.0.405","releases":[{"sdk":{"version":"10.0.405","files":[
{"name":"dotnet-sdk-osx-arm64.pkg","rid":"osx-arm64","url":"https://builds.dotnet.microsoft.com/dotnet/Sdk/10.0.405/dotnet-sdk-10.0.405-osx-arm64.pkg","hash":"${"e" *
        128}"},
{"name":"dotnet-sdk-osx-arm64.tar.gz","rid":"osx-arm64","url":"https://builds.dotnet.microsoft.com/dotnet/Sdk/10.0.405/dotnet-sdk-10.0.405-osx-arm64.tar.gz","hash":"${"F" *
        128}"}]}}]}"""
  val kotlin =
    s"""{"tag_name":"v2.5.0","assets":[
{"name":"kotlin-compiler-2.5.0.spdx.json","size":1,"digest":"sha256:$sha","browser_download_url":"https://github.com/JetBrains/kotlin/releases/download/v2.5.0/kotlin-compiler-2.5.0.spdx.json"},
{"name":"kotlin-compiler-2.5.0.zip","size":91490731,"digest":"sha256:$sha","browser_download_url":"https://github.com/JetBrains/kotlin/releases/download/v2.5.0/kotlin-compiler-2.5.0.zip"}]}"""

class ToolchainTest extends munit.FunSuite:
  import SavedLists.*
  private val macArm = Platform(System.Mac, arm = true)
  private val windows = Platform(System.Windows, arm = false)

  test("each maker's list gives the file for this system and processor with the maker's digest") {
    val jdk = ToolRecipes.jdk(adoptium).toOption.get
    assert(jdk.url.endsWith("_mac_hotspot_25.0.5.1_2.tar.gz"))
    assertEquals((jdk.digest, jdk.kind, jdk.version), (Digest.sha256(sha), Some(Archives.Kind.TarGz), "25.0.5+2"))
    assert(ToolRecipes.jdkList(macArm).contains("architecture=aarch64") &&
      ToolRecipes.jdkList(windows).contains("os=windows"))

    assertEquals(ToolRecipes.nodeVersion(nodeIndex), Right("v24.12.0"))
    assertEquals(
      ToolRecipes.node("v24.12.0", nodeSums, windows).map(_.url),
      Right("https://nodejs.org/dist/v24.12.0/node-v24.12.0-win-x64.zip")
    )
    assert(ToolRecipes.node(
      "v24.12.0",
      nodeSums,
      Platform(System.Linux, arm = true)
    ).left.exists(_.contains("linux-arm64")))

    val go = ToolRecipes.go(SavedLists.go, macArm).toOption.get
    assertEquals((go.url, go.version), ("https://go.dev/dl/go1.27.5.darwin-arm64.tar.gz", "1.27.5"))
    assertEquals(ToolRecipes.go(SavedLists.go, windows).map(_.digest.hex), Right("d" * 64))

    val prefix = ToolRecipes.pythonPrefix(pythonLatest).toOption.get
    val python = ToolRecipes.python(prefix, pythonSums, macArm).toOption.get
    assertEquals(python.version, "3.14.4")
    assert(python.url.endsWith("/cpython-3.14.4%2B20261215-aarch64-apple-darwin-install_only.tar.gz"))
    assertEquals(python.digest.hex, "2" * 64)
    assert(ToolRecipes.python(prefix, pythonSums, Platform(System.Linux, arm = false)).isLeft)

    assertEquals(ToolRecipes.gradle(gradle).map(_.version), Right("9.9.4"))
    assertEquals(ToolRecipes.mavenVersion(mavenMetadata), Right("3.9.11"))
    assertEquals(
      ToolRecipes.maven("3.9.11", "f" * 128 + "  apache-maven-3.9.11-bin.zip").map(_.digest.algorithm),
      Right("SHA-512")
    )

    assertEquals(
      ToolRecipes.dotnetChannel(dotnetIndex),
      Right("https://builds.dotnet.microsoft.com/dotnet/release-metadata/10.0/releases.json")
    )
    val dotnet = ToolRecipes.dotnet(dotnetReleases, macArm).toOption.get
    assert(dotnet.url.endsWith("osx-arm64.tar.gz"))
    assertEquals(dotnet.digest, Digest.sha512("f" * 128))

    val kotlin =
      ToolRecipes.github(SavedLists.kotlin, "JetBrains/kotlin", "kotlin-compiler-[\\d.]+\\.zip".r).toOption.get
    assertEquals((kotlin.version, kotlin.kind, kotlin.size), ("2.5.0", Some(Archives.Kind.Zip), Some(91490731L)))
    assertEquals(ToolRecipes.rust(sha + " *./rustup-init", macArm).map(_.kind), Right(None))
  }

  test("a list that names something else, a digest of the wrong length or plain http is refused") {
    assert(ToolRecipes.jdk("[]").isLeft && ToolRecipes.jdk("not json").isLeft)
    assert(ToolRecipes.gradle(gradle.replace(sha, "abc")).left.exists(_.contains("digest")))
    assert(ToolRecipes.gradle(gradle.replace("https://services.gradle.org", "https://elsewhere.example")).isLeft)
    assert(ToolRecipes.github(
      kotlin.replace("https://github.com/JetBrains", "https://github.com/someone"),
      "JetBrains/kotlin",
      "kotlin-compiler-[\\d.]+\\.zip".r
    ).isLeft)
    assert(ToolRecipes.pythonPrefix("""{"asset_url_prefix":"https://example.com/x"}""").isLeft)
    intercept[java.io.IOException](ToolNetwork.web.text("http://example.com/list"))
  }

  test("every tool a preset or a language needs is a tool of the packs, with the same title") {
    val titles = (Preset.all.flatMap(_.needs) ++ Ecosystem.all.values.flatMap(_.needs)).map(_.title).distinct
    assertEquals(titles.filter(Toolchain.byTitle(_).isEmpty), Vector.empty)
    assertEquals(Toolchain.all.map(_.id).distinct.size, Toolchain.all.size)
    // Each tool with a recipe of aivrelon's folder can also come from a manager somewhere, or its maker says why not.
    // The packs of aivrelon's own code come only from aivrelon.
    assert(Toolchain.all.filter(tool => tool.own.nonEmpty && tool.version.isEmpty).forall(_.packages.nonEmpty))
  }

  test("the plan says every address, digest and command before anything happens") {
    val folder = Files.createTempDirectory("aivrelon-plan")
    try
      ToolFolder.using(folder) {
        val tool = Tool(
          "gradle",
          Need("Gradle test", "https://gradle.org", () => false),
          Some(ToolRecipes.gradleRecipe),
          setup = Vector(SetupStep("Warm up", () => false, () => Vector(Vector("gradle", "--version"))))
        )
        val network = SavedNetwork(Map(ToolRecipes.gradleList -> gradle))
        val plan = ToolPlan.make(Vector(tool), Where.Own, macArm, network, _ => None)
        val text = plan.text(folder)
        assert(text.contains("https://services.gradle.org/distributions/gradle-9.9.4-bin.zip"), text)
        assert(text.contains("SHA-256 " + sha) && text.contains("published by services.gradle.org"), text)
        assert(text.contains("Unpack into " + folder.resolve("gradle")), text)
        assert(text.contains("Warm up: run gradle --version"), text)
        assertEquals(plan.problems, Vector.empty)

        // Through the manager: Homebrew in a terminal; the set-up waits for Check again.
        val system = ToolPlan.make(
          Vector(tool.copy(packages = Map(Manager.Homebrew -> "gradle"))),
          Where.System,
          macArm,
          network,
          name => Option.when(name == "brew")("/opt/homebrew/bin/brew")
        )
        assertEquals(system.terminal, Vector("'/opt/homebrew/bin/brew' install gradle"))
        assertEquals(system.later, Vector("Warm up"))
        assert(system.text(folder).contains("press Check again"))

        // Neither here nor there: its site is named.
        val nowhere =
          ToolPlan.make(Vector(tool.copy(own = None)), Where.Own, Platform(System.Linux, false), network, _ => None)
        assert(nowhere.problems.head.contains("https://gradle.org"), nowhere.problems)
        assertEquals(network.downloads, Vector.empty)
      }
    finally PluginRepositories.deleteTree(folder)
  }

  test("a tool that is there is not installed again; only what is not set up yet runs") {
    val found = Tool(
      "here",
      Need("Here", "", () => true),
      Some(ToolRecipes.gradleRecipe),
      setup = Vector(
        SetupStep("done", () => true, () => Vector(Vector("x"))),
        SetupStep("todo", () => false, () => Vector(Vector("y")))
      )
    )
    val plan = ToolPlan.make(Vector(found, found), Where.Own, macArm, SavedNetwork(Map.empty), _ => None)
    assertEquals(plan.steps.map(_.words(Path.of("/t"))), Vector("todo: run y"))
  }

/** Answers from memory and counts what was downloaded. */
final class SavedNetwork(texts: Map[String, String], files: Map[String, Array[Byte]] = Map.empty) extends ToolNetwork:
  var downloads = Vector.empty[String]
  def text(url: String): String = texts.getOrElse(url, throw java.io.IOException(s"$url answered 404"))
  def download(url: String, file: Path, limit: Long, progress: Long => Unit): Unit =
    downloads :+= url
    val bytes = files.getOrElse(url, throw java.io.IOException(s"$url answered 404"))
    if bytes.length > limit then throw java.io.IOException("too large")
    Files.write(file, bytes)
    progress(bytes.length.toLong)
