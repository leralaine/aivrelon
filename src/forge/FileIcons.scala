package forge

import javafx.scene.Node
import javafx.scene.control.Label
import javafx.scene.layout.StackPane
import javafx.scene.paint.Color
import javafx.scene.shape.{SVGPath, StrokeLineCap, StrokeLineJoin}

/** The small picture of a file: a coloured tile with a few letters or a drawing. Every extension gets its own. */
object FileIcons:
  /** What a tile shows. `letters` is empty when `drawing` says it. */
  case class Look(color: String, letters: String = "", drawing: String = "")

  private val picture = "M3 4 H21 V20 H3 Z M3 17 L9 11 L14 16 L17 13 L21 17 M16 8.5 A1.2 1.2 0 1 1 15.9 8.5"
  private val box = "M4 8 L12 4 L20 8 V17 L12 21 L4 17 Z M4 8 L12 12 L20 8 M12 12 V21"
  private val note = "M9 18 A3 3 0 1 1 9 17.9 V5 L19 3 V15 M19 16 A3 3 0 1 1 19 15.9"
  private val film = "M3 5 H21 V19 H3 Z M10 9 L15 12 L10 15 Z"
  private val lock = "M5 11 H19 V21 H5 Z M8 11 V7 A4 4 0 0 1 16 7 V11"
  private val gear =
    "M12 8.5 A3.5 3.5 0 1 1 11.9 8.5 M12 2 V5 M12 19 V22 M2 12 H5 M19 12 H22 M5 5 L7 7 M17 17 L19 19 M5 19 L7 17 M17 7 L19 5"
  private val branch =
    "M7 5 V19 M7 5 A2 2 0 1 1 6.9 5 M7 19 A2 2 0 1 1 6.9 19 M17 8 A2 2 0 1 1 16.9 8 M17 10 C17 14 12 13 7 16"
  private val cylinder = "M4 6 C4 2 20 2 20 6 C20 10 4 10 4 6 V18 C4 22 20 22 20 18 V6 M4 12 C4 16 20 16 20 12"
  private val terminal = "M4 6 L10 12 L4 18 M12 18 H20"
  private val key = "M8 16 A4.5 4.5 0 1 1 8 15.9 M11.5 12.5 L20 4 M16 8 L19 11"
  private val book = "M12 6 C9 3 5 4 3 5 V19 C6 17 9 18 12 20 C15 18 18 17 21 19 V5 C19 4 15 3 12 6 V20"
  private val letterA = "M5 20 L12 4 L19 20 M8 14 H16"
  private val containers =
    "M3 11 H7 V15 H3 Z M8.5 11 H12.5 V15 H8.5 Z M14 11 H18 V15 H14 Z M8.5 6 H12.5 V10 H8.5 Z M3 17 C6 21 17 21 21 13"
  private val dotted = "M7 12 H7.2 M12 12 H12.2 M17 12 H17.2"
  private val chart = "M4 20 V4 M4 20 H21 M8 16 V11 M12.5 16 V7 M17 16 V13"

  private def all(look: Look, extensions: String*): Seq[(String, Look)] = extensions.map(_ -> look)
  private def each(color: String, pairs: (String, String)*): Seq[(String, Look)] =
    pairs.map((extension, letters) => extension -> Look(color, letters))

  private val byExtension: Map[String, Look] = (
    each("#f58a6b", "swift" -> "Sw") ++
      each(
        "#72a7ff",
        "cpp" -> "C+",
        "cc" -> "C+",
        "cxx" -> "C+",
        "c" -> "C",
        "h" -> "H",
        "hpp" -> "H+",
        "hxx" -> "H+",
        "m" -> "M",
        "mm" -> "M+"
      ) ++
      each("#e6b86a", "java" -> "J", "class" -> "Jc", "jar" -> "Jr", "war" -> "Wr", "gradle" -> "Gr", "jsp" -> "Jp") ++
      each("#b89cff", "kt" -> "K", "kts" -> "Ks") ++
      each("#e5707e", "scala" -> "Sc", "sc" -> "Sc", "sbt" -> "Sb", "rb" -> "Rb", "erb" -> "Er") ++
      each("#68d5db", "go" -> "Go", "mod" -> "Md", "dart" -> "Da") ++
      each("#e69b69", "rs" -> "Rs", "ml" -> "Ml", "mli" -> "Mi") ++
      each("#78b7e8", "py" -> "Py", "pyi" -> "Pi", "pyc" -> "Pc", "ipynb" -> "Nb") ++
      each(
        "#a78bfa",
        "cs" -> "C#",
        "csproj" -> "Pj",
        "sln" -> "Sn",
        "slnx" -> "Sx",
        "fs" -> "F#",
        "fsproj" -> "Fp",
        "vb" -> "Vb",
        "vbproj" -> "Vp",
        "xaml" -> "Xm",
        "axaml" -> "Ax",
        "razor" -> "Rz",
        "cshtml" -> "Cs",
        "resx" -> "Rx",
        "props" -> "Pr",
        "targets" -> "Tg",
        "php" -> "Ph",
        "ex" -> "Ex",
        "exs" -> "Es",
        "hs" -> "Hs",
        "clj" -> "Cj"
      ) ++
      each("#e8d44d", "js" -> "JS", "mjs" -> "Mj", "cjs" -> "Cj", "jsx" -> "Jx", "lua" -> "Lu") ++
      each("#5b9fe8", "ts" -> "TS", "tsx" -> "Tx", "mts" -> "Mt", "cts" -> "Ct", "r" -> "R", "pl" -> "Pl") ++
      each(
        "#ef8354",
        "html" -> "<>",
        "htm" -> "<>",
        "vue" -> "V",
        "svelte" -> "Sv",
        "astro" -> "As",
        "xml" -> "</",
        "xsd" -> "Xs",
        "plist" -> "Pl"
      ) ++
      each("#8f9bff", "css" -> "#", "scss" -> "S#", "sass" -> "Sa", "less" -> "L#") ++
      each(
        "#9fc67a",
        "json" -> "{}",
        "jsonc" -> "{}",
        "json5" -> "{5",
        "yml" -> "Y",
        "yaml" -> "Y",
        "toml" -> "T",
        "graphql" -> "Gq",
        "gql" -> "Gq",
        "proto" -> "Pb",
        "tf" -> "Tf"
      ) ++
      each("#b7bdd9", "txt" -> "Tx", "rtf" -> "Rt", "log" -> "Lg", "tex" -> "Tx", "rst" -> "Rs") ++
      all(Look("#7ec8e3", drawing = book), "md", "mdx", "adoc") ++
      all(
        Look("#f2a7c6", drawing = picture),
        "png",
        "jpg",
        "jpeg",
        "gif",
        "webp",
        "bmp",
        "tif",
        "tiff",
        "heic",
        "avif"
      ) ++
      all(Look("#f5b863", drawing = picture), "svg", "ico", "icns", "psd", "ai", "fig", "sketch") ++
      all(
        Look("#c9a27e", drawing = box),
        "zip",
        "tar",
        "gz",
        "tgz",
        "bz2",
        "xz",
        "zst",
        "7z",
        "rar",
        "aivplugin",
        "nupkg",
        "whl",
        "deb",
        "rpm",
        "pkg"
      ) ++
      all(Look("#c58cf0", drawing = note), "mp3", "wav", "flac", "ogg", "m4a", "aac") ++
      all(Look("#e58ad0", drawing = film), "mp4", "mov", "mkv", "avi", "webm") ++
      all(Look("#d9c36a", drawing = lock), "lock") ++
      all(Look("#a9b4c9", drawing = gear), "ini", "conf", "cfg", "config", "properties", "editorconfig") ++
      all(Look("#6fd0b0", drawing = cylinder), "sql", "db", "sqlite", "sqlite3", "parquet") ++
      all(Look("#8bd47e", drawing = terminal), "sh", "bash", "zsh", "fish", "ps1", "bat", "cmd") ++
      all(Look("#e9c46a", drawing = key), "env", "pem", "key", "crt", "cer", "p12", "pfx", "pub") ++
      all(Look("#d7a6a6", drawing = letterA), "ttf", "otf", "woff", "woff2") ++
      all(Look("#e5707e", "Pd"), "pdf") ++ all(Look("#6f9ff0", "W"), "doc", "docx", "odt", "pages") ++
      all(Look("#6fc08a", drawing = chart), "csv", "tsv", "xls", "xlsx", "ods", "numbers") ++
      all(Look("#f09a5c", "Sl"), "ppt", "pptx", "key_", "odp") ++
      all(
        Look("#9aa3b8", drawing = dotted),
        "exe",
        "dll",
        "so",
        "dylib",
        "a",
        "o",
        "obj",
        "bin",
        "dat",
        "pdb",
        "lib",
        "wasm"
      )
  ).toMap

  /** Files known by their whole name, whatever the extension. */
  private val byName: Map[String, Look] = (
    all(
      Look("#5fb3e8", drawing = containers),
      "dockerfile",
      "containerfile",
      ".dockerignore",
      "docker-compose.yml",
      "docker-compose.yaml",
      "compose.yml",
      "compose.yaml"
    ) ++
      all(Look("#f08a5d", drawing = branch), ".gitignore", ".gitattributes", ".gitmodules", ".gitkeep", ".hgignore") ++
      all(Look("#e5707e", "Np"), "package.json", ".npmrc", ".nvmrc") ++
      all(Look("#d9c36a", drawing = lock), "package-lock.json", "yarn.lock", "pnpm-lock.yaml", "cargo.lock") ++
      all(Look("#8bd47e", "Mk"), "makefile", "cmakelists.txt", "justfile") ++
      all(Look("#e9c46a", drawing = book), "license", "licence", "copying", "notice") ++
      all(Look("#7ec8e3", drawing = book), "readme", "changelog", "authors", "contributing")
  ).toMap

  def look(fileName: String): Look =
    val name = fileName.substring(math.max(
      fileName.lastIndexOf('/'),
      fileName.lastIndexOf('\\')
    ) + 1).toLowerCase(java.util.Locale.ROOT)
    val extension = if name.lastIndexOf('.') >= 0 then name.substring(name.lastIndexOf('.') + 1) else ""
    byName.get(name)
      .orElse(if name.startsWith(".env") then byExtension.get("env")
      else if name.startsWith("dockerfile.") then byName.get("dockerfile") else None)
      .orElse(byExtension.get(extension))
      .getOrElse {
        // Its own colour, the same every time, and its first letters.
        val letters = (if extension.nonEmpty then extension else name.stripPrefix(".")).take(2).capitalize
        val hue = math.floorMod((if extension.nonEmpty then extension else name).hashCode * 47, 360)
        val color = Color.hsb(hue, 0.38, 0.88)
        Look(
          "#%02x%02x%02x".format(
            math.round(color.getRed * 255),
            math.round(color.getGreen * 255),
            math.round(color.getBlue * 255)
          ),
          letters
        )
      }

  def apply(fileName: String): Node =
    val found = look(fileName)
    val tile = StackPane()
    tile.getStyleClass.add("file-icon")
    tile.setStyle("-fx-background-color: " + found.color)
    if found.drawing.isEmpty then tile.getChildren.add(Label(found.letters))
    else
      val path = SVGPath()
      path.setContent(found.drawing)
      path.setFill(Color.TRANSPARENT)
      path.setStroke(Color.web("#23284a"))
      path.setStrokeWidth(2.4)
      path.setStrokeLineCap(StrokeLineCap.ROUND)
      path.setStrokeLineJoin(StrokeLineJoin.ROUND)
      path.setScaleX(0.55)
      path.setScaleY(0.55)
      // Drawn in a space of 24, shown in one of 13.
      tile.getChildren.add(javafx.scene.Group(path))
    tile
