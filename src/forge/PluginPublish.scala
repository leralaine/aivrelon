package forge

import com.google.gson.{GsonBuilder, JsonArray, JsonObject}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** Publishing the catalog: every example of examples/plugins becomes a package, and catalog.json is written from their
  * plugin.json files. The packs of aivrelon's own code are made from the jars of the class path and listed in
  * packs.json. scripts/catalog.sh runs it; `PluginPublishTest` fails when catalog.json is not what it writes, so the
  * file is never edited by hand and never behind the examples.
  */
object PluginPublish:
  /** One example ready to publish: its package, the name of the package and its catalog entry. */
  case class Published(manifest: PluginManifest, api: ApiVersion, name: String, bytes: Array[Byte]):
    lazy val sha256: String = Packages.sha256(bytes)
    def url: String = PluginCatalog.packages + name

  val examples = "examples/plugins"

  /** What every entry also names for aivrelon before packages, which needs a repository and a ref. Git never makes a
    * ref that ends in ".lock", while the old check of a ref accepts it: such a version lists the plugins, and Install
    * fails at once with "GitHub answered 404" instead of the whole catalog failing to read.
    */
  val oldRepository = "https://github.com/leralaine/aivrelon"
  val oldRef = "newer-aivrelon-needed.lock"

  /** A published package never changes under the same version: a plugin whose files changed needs a new version, or the
    * copies already installed would never be offered the change.
    */
  def unchangedVersions(before: String, after: String): Vector[String] =
    def packages(text: String): Map[(String, String), String] =
      PluginCatalog.parse(text).toOption.toVector.flatMap(_.entries).flatMap(entry =>
        (entry.version, entry.source) match
          case (Some(version), CatalogOrigin.Package(_, sha, _)) => Some((entry.id, version) -> sha)
          case _                                                 => None
      ).toMap
    val old = packages(before)
    packages(after).toVector.sorted.collect {
      case ((id, version), sha) if old.get((id, version)).exists(_ != sha) =>
        s"$id changed, but its version is still $version: raise \"version\" in $examples/$id/plugin.json."
    }

  /** Languages of snippets that came with API 1.2. */
  private val newer12 =
    Set(
      Language.JavaScript,
      Language.TypeScript,
      Language.Html,
      Language.Css,
      Language.Json,
      Language.CSharp,
      Language.Scala
    )

  /** `$NAME$` in the text of a snippet: a field, since API 1.1. */
  private val fieldPattern = "\\$[A-Za-z_][A-Za-z0-9_]*\\$".r

  /** The oldest plugin API with everything the plugin uses, as far as plugin.json and the Java sources show. */
  def neededApi(manifest: PluginManifest, dir: Path): ApiVersion =
    val code = PluginBuild.sources(dir).map(file => Try(Files.readString(file)).getOrElse("")).mkString("\n")
    val minor =
      if manifest.background || manifest.jar.nonEmpty && code.contains(".ui(") then 6
      else if manifest.jar.nonEmpty && (code.contains("saveAll(") || code.contains("filesChanged(")) then 4
      else if manifest.source.nonEmpty then 3
      else if manifest.snippets.exists(_.languages.exists(newer12)) then 2
      else if manifest.snippets.exists(snippet =>
          snippet.fields.nonEmpty || fieldPattern.findFirstIn(snippet.text).nonEmpty
        )
      then 1
      else 0
    ApiVersion(PluginManifest.api, minor)

  /** The files of a folder that go into its package, with whether each is a program: (path with `/`, executable). */
  type Lister = Path => Vector[(String, Boolean)]

  /** What Git tracks in the folder, with Git's own executable bit, so every checkout on every system packs the same: a
    * file the author has lying around (a built jar, a cache, a secret) is never published.
    */
  def tracked(root: Path): Lister = folder =>
    val base = root.toAbsolutePath.normalize
    val relative = base.relativize(folder.toAbsolutePath.normalize).toString.replace('\\', '/')
    val said = PluginRepositories.git(Seq("git", "-C", base.toString, "ls-files", "-s", "-z", "--", relative))
    said.split('\u0000').toVector.filter(_.nonEmpty).flatMap { line =>
      // "<mode> <object> <stage>\t<path>"
      line.split('\t') match
        case Array(meta, path) if path.startsWith(relative + "/") =>
          Some(path.stripPrefix(relative + "/") -> meta.startsWith("100755"))
        case _ => None
    }.filter((name, _) => Files.isRegularFile(folder.resolve(name)))

  /** Every file of the folder, executable as the file system says: for folders outside Git, as in tests. */
  val onDisk: Lister =
    folder => Packages.contents(folder).map(name => name -> Packages.isExecutable(folder.resolve(name)))

  /** Checks and packs every example. A mistake in one stops everything: a broken example is never published. */
  def build(root: Path, files: Option[Lister] = None): Either[Vector[String], Vector[Published]] =
    val listing = files.getOrElse(tracked(root))
    val dir = root.resolve(examples)
    val folders = Using.resource(Files.list(dir))(_.iterator().asScala.toVector).filter(Files.isDirectory(_)).sortBy(
      _.getFileName.toString
    )
    val built = folders.map { folder =>
      val where = s"$examples/${folder.getFileName}"
      val report = PluginCheck.manifest(folder)
      if !report.ok then Left(s"$where: " + report.lines.mkString("\n"))
      else
        val manifest = PluginManifest.read(folder).toOption.get
        if manifest.id != folder.getFileName.toString then
          Left(s"$where: the folder must have the name of the plugin, \"${manifest.id}\".")
        else
          Try {
            val api = neededApi(manifest, folder)
            val systems = manifest.source.toVector.flatMap(_.platforms)
            // The jar of a plugin with sources is built on install: one left by a build here never goes along.
            val built = manifest.jar.filter(_ => PluginBuild.sources(folder).nonEmpty).toSet
            val chosen = listing(folder).filterNot((name, _) => built(name) || Packages.skips(name))
            if chosen.isEmpty then throw PackageError("Git tracks no file of this example yet.")
            val bytes = Packages.write(
              folder,
              "plugin",
              manifest.id,
              manifest.version,
              api,
              systems,
              chosen.map(_._1),
              chosen.collect { case (name, true) => name }.toSet
            )
            val name = s"${manifest.id}-${manifest.version}-${Packages.sha256(bytes).take(12)}${Packages.extension}"
            Published(manifest, api, name, bytes)
          }.toEither.left.map(error => s"$where: " + InBackground.message(error))
    }
    val problems = built.collect { case Left(problem) => problem }
    if problems.nonEmpty then Left(problems) else Right(built.collect { case Right(found) => found })

  /** catalog.json for these packages, as scripts/catalog.sh writes it. */
  def catalog(published: Vector[Published]): String =
    val list = JsonArray()
    published.foreach { found =>
      val manifest = found.manifest
      val entry = JsonObject()
      def texts(key: String, values: Iterable[String]): Unit =
        val array = JsonArray()
        values.foreach(array.add)
        entry.add(key, array)
      entry.addProperty("id", manifest.id)
      entry.addProperty("name", manifest.name)
      entry.addProperty("version", manifest.version)
      entry.addProperty("description", manifest.description)
      // For aivrelon before packages: it lists the plugin, and Install fails at once, as no such ref can exist.
      entry.addProperty("repository", oldRepository)
      entry.addProperty("ref", oldRef)
      entry.addProperty("api", found.api.toString)
      texts("systems", manifest.source.toVector.flatMap(_.platforms))
      entry.addProperty(
        "access",
        manifest.level match
          case PluginLevel.Simple     => "simple"
          case PluginLevel.Script     => "script"
          case PluginLevel.FullAccess => "full"
      )
      texts("permissions", PluginPermission.values.filter(manifest.permissions).map(_.key))
      texts("runs", PluginDelivery.runs(manifest))
      texts("needs", PluginDelivery.needs(manifest))
      val starts = JsonArray()
      PluginDelivery.starts(manifest).foreach { start =>
        val parts = JsonArray()
        (start.kind +: start.parts).foreach(parts.add)
        starts.add(parts)
      }
      entry.add("starts", starts)
      val pack = JsonObject()
      pack.addProperty("url", found.url)
      pack.addProperty("sha256", found.sha256)
      pack.addProperty("size", found.bytes.length)
      entry.add("package", pack)
      list.add(entry)
    }
    GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(list) + "\n"

  /** A pack of aivrelon's own code ready to publish, made from the jars of the class path. */
  case class PackPublished(pack: ContentPack, bytes: Array[Byte]):
    lazy val sha256: String = Packages.sha256(bytes)
    def name: String = pack.packageName(sha256)
    def url: String = PluginCatalog.packages + name

  val packsFile = "packs.json"

  /** Every pack of [[ContentPacks]], made from this program's class path. */
  def packs(path: Vector[Path] = ContentPacks.classPath()): Either[Vector[String], Vector[PackPublished]] =
    val made = ContentPacks.all.map(pack => ContentPacks.build(pack, path).map(PackPublished(pack, _)))
    val problems = made.collect { case Left(problem) => problem }
    if problems.nonEmpty then Left(problems) else Right(made.collect { case Right(found) => found })

  private def packEntries(text: String): Vector[JsonObject] =
    Try(com.google.gson.JsonParser.parseString(text).getAsJsonArray.asScala.toVector.map(_.getAsJsonObject))
      .getOrElse(Vector.empty)
  private def key(entry: JsonObject): (String, String) =
    def text(name: String) = Option(entry.get(name)).filter(_.isJsonPrimitive).fold("")(_.getAsString)
    text("id") -> text("version")

  /** packs.json: the packs of this build, and every older version published before, so that an older aivrelon still
    * finds the one it fits. An entry is never changed: see [[unchangedPacks]].
    */
  def packsCatalog(published: Vector[PackPublished], before: String = "[]"): String =
    val list = JsonArray()
    val current = published.map { found =>
      val entry = JsonObject()
      entry.addProperty("kind", "pack")
      entry.addProperty("id", found.pack.id)
      entry.addProperty("name", found.pack.title)
      entry.addProperty("version", found.pack.version)
      entry.addProperty("description", found.pack.description)
      entry.addProperty("api", ContentPacks.api.toString)
      val pack = JsonObject()
      pack.addProperty("url", found.url)
      pack.addProperty("sha256", found.sha256)
      pack.addProperty("size", found.bytes.length)
      entry.add("package", pack)
      entry
    }
    val older = packEntries(before).filterNot(entry => current.exists(key(_) == key(entry)))
    (older ++ current).sortBy(key).foreach(list.add)
    GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(list) + "\n"

  /** A pack whose libraries changed needs a new version in [[ContentPacks]], as a plugin does in plugin.json. */
  def unchangedPacks(before: String, after: String): Vector[String] =
    def digests(text: String) = packEntries(text).map(entry =>
      key(entry) -> Try(entry.getAsJsonObject("package").get("sha256").getAsString).getOrElse("")
    ).toMap
    val old = digests(before)
    digests(after).toVector.sorted.collect {
      case ((id, version), sha) if old.get((id, version)).exists(_ != sha) =>
        s"The $id pack changed, but its version is still $version: raise its version in ContentPacks."
    }

  /** `--write-catalog <repository> [packages folder]`: writes catalog.json and packs.json, and the packages with their
    * `.sha256` beside them when a folder is named. `--write-catalog <repository> --check` only says whether both are up
    * to date.
    */
  def main(args: Seq[String]): Int = args match
    case Seq(repository, rest*) if rest.size <= 1 =>
      val root = Path.of(repository).toAbsolutePath.normalize
      build(root).flatMap(published => packs().map(published -> _)) match
        case Left(problems) =>
          problems.foreach(System.err.println)
          1
        case Right((published, made)) =>
          val text = catalog(published)
          val file = root.resolve("catalog.json")
          val packsPath = root.resolve(packsFile)
          val packsBefore = Try(Files.readString(packsPath)).getOrElse("[]")
          val packsText = packsCatalog(made, packsBefore)
          if rest == Seq("--check") then
            val same = Try(Files.readString(file)).toOption.contains(text) && packsBefore == packsText
            println(if same then "catalog.json and packs.json are up to date"
            else "catalog.json or packs.json is out of date: run scripts/catalog.sh")
            if same then 0 else 1
          else
            val unchanged = unchangedVersions(Try(Files.readString(file)).getOrElse("[]"), text) ++
              unchangedPacks(packsBefore, packsText)
            if unchanged.nonEmpty then
              unchanged.foreach(System.err.println)
              1
            else
              Files.writeString(file, text, UTF_8)
              Files.writeString(packsPath, packsText, UTF_8)
              rest.headOption.foreach { folder =>
                val out = Path.of(folder)
                Files.createDirectories(out)
                (published.map(found => (found.name, found.bytes, found.sha256)) ++
                  made.map(found => (found.name, found.bytes, found.sha256))).foreach { (name, bytes, sha) =>
                  Files.write(out.resolve(name), bytes)
                  Files.writeString(out.resolve(name + ".sha256"), Packages.digestLine(sha, name))
                }
              }
              println(s"catalog.json: ${published.size} plugins; packs.json: ${made.map(_.name).mkString(", ")}")
              0
    case _ =>
      System.err.println("Usage: --write-catalog <repository> [packages folder | --check]")
      2
