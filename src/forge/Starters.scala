package forge

import java.nio.file.{Files, Path}

/** A new project: what is written first and which commands follow. `inside` runs them in the new folder. */
case class Starter(group: String, title: String, detail: String, program: String, files: String => Vector[(String, String)], commands: String => Vector[Vector[String]], inside: Boolean, name: String = "my-app"):
  /** A folder name that every tool accepts. */
  def fits(name: String): Boolean = if program == "dotnet" then name.matches("[A-Za-z][A-Za-z0-9_.-]{0,60}") && !name.endsWith(".") else name.matches("[a-z][a-z0-9._-]{0,60}") && !name.endsWith(".")
  def shown(name: String): String = commands(name).map(_.mkString(" ")).mkString("\n")

object Starter:
  private def web(title: String, detail: String)(command: String*): Starter =
    Starter("JavaScript and TypeScript", title, detail, "npx", _ => Vector.empty, name => Vector(command.toVector.map(part => if part == "NAME" then name else part)), inside = false)
  private def viteFiles(template: String) = web("", "")("npx", "--yes", "create-vite@latest", "NAME", "--template", template, "--no-interactive")
  private val ignored = "node_modules/\ndist/\n.env\n*.log\n"
  private def manifest(name: String, scripts: String) = s"""{
    |  "name": "$name",
    |  "version": "0.1.0",
    |  "private": true,
    |  "type": "module",
    |  "scripts": {
    |$scripts
    |  }
    |}
    |""".stripMargin
  private def own(title: String, detail: String, files: String => Vector[(String, String)], commands: Vector[String]*): Starter =
    Starter("JavaScript and TypeScript", title, detail, "npm", files, _ => commands.toVector, inside = true)

  val web: Vector[Starter] = Vector(
    viteFiles("react-ts").copy(title = "React", detail = "React with TypeScript and Vite"),
    viteFiles("react").copy(title = "React, JavaScript", detail = "React and Vite without types"),
    web("Next.js", "React for pages that a server prepares")("npx", "--yes", "create-next-app@latest", "NAME", "--yes", "--disable-git"),
    web("Angular", "The usual Angular project with its own commands")("npx", "--yes", "@angular/cli@latest", "new", "NAME", "--defaults", "--interactive=false", "--skip-git"),
    web("NestJS", "A server with modules and controllers")("npx", "--yes", "@nestjs/cli@latest", "new", "NAME", "--package-manager", "npm", "--skip-git"),
    own("Node.js with Express", "A small server that answers on localhost:3000", name => Vector(
      "package.json" -> manifest(name, "    \"start\": \"node src/index.js\",\n    \"dev\": \"node --watch src/index.js\",\n    \"test\": \"node --test\""),
      ".gitignore" -> ignored,
      "src/app.js" -> "import express from \"express\";\n\nexport const app = express();\n\napp.use(express.json());\n\napp.get(\"/\", (request, response) => {\n  response.json({ message: \"Hello\" });\n});\n",
      "src/index.js" -> "import { app } from \"./app.js\";\n\nconst port = process.env.PORT ?? 3000;\n\napp.listen(port, () => {\n  console.log(`http://localhost:${port}`);\n});\n",
      "test/app.test.js" -> "import assert from \"node:assert/strict\";\nimport { test } from \"node:test\";\nimport { app } from \"../src/app.js\";\n\ntest(\"says hello\", async () => {\n  const server = app.listen(0);\n  try {\n    const response = await fetch(`http://localhost:${server.address().port}/`);\n    assert.deepEqual(await response.json(), { message: \"Hello\" });\n  } finally {\n    server.close();\n  }\n});\n"),
      Vector("npm", "install", "express")),
    own("TypeScript", "A program for Node.js, nothing more", name => Vector(
      "package.json" -> manifest(name, "    \"start\": \"node src/index.ts\",\n    \"check\": \"tsc --noEmit\",\n    \"test\": \"node --test\""),
      ".gitignore" -> ignored,
      "tsconfig.json" -> "{\n  \"compilerOptions\": {\n    \"target\": \"es2024\",\n    \"module\": \"nodenext\",\n    \"strict\": true,\n    \"noEmit\": true,\n    \"allowImportingTsExtensions\": true,\n    \"erasableSyntaxOnly\": true,\n    \"types\": [\"node\"]\n  },\n  \"include\": [\"src\", \"test\"]\n}\n",
      "src/greet.ts" -> "export function greet(name: string): string {\n  return `Hello, ${name}`;\n}\n",
      "src/index.ts" -> "import { greet } from \"./greet.ts\";\n\nconsole.log(greet(\"world\"));\n",
      "test/greet.test.ts" -> "import assert from \"node:assert/strict\";\nimport { test } from \"node:test\";\nimport { greet } from \"../src/greet.ts\";\n\ntest(\"greets by name\", () => {\n  assert.equal(greet(\"Ann\"), \"Hello, Ann\");\n});\n"),
      Vector("npm", "install", "--save-dev", "typescript", "@types/node")))

  /** Writes the first files. The folder must be new. */
  def prepare(starter: Starter, parent: Path, name: String): Either[String, Path] =
    val folder = parent.resolve(name)
    if !starter.fits(name) then Left(if starter.program == "dotnet" then "Use letters, digits, dots and dashes in the name" else "Use small letters, digits and dashes in the name")
    else if !Files.isDirectory(parent) then Left("The folder does not exist: " + parent)
    else if Files.exists(folder) then Left(s"\"$name\" exists already in this folder")
    else scala.util.Try {
      if starter.inside then
        Files.createDirectory(folder)
        starter.files(name).foreach { (path, text) =>
          Files.createDirectories(folder.resolve(path).getParent)
          Files.writeString(folder.resolve(path), text)
        }
      folder
    }.toEither.left.map(error => "Cannot create the folder: " + error.getMessage)

/** Pieces that generators of the libraries add to a project. */
object Generators:
  private val angular = Vector("component", "service", "directive", "pipe", "guard", "interface", "class", "enum")
  private val nest = Vector("resource", "module", "controller", "service", "guard", "pipe", "class")
  def of(project: NodeProject): Option[(String, Vector[String])] =
    if project.has(WebLibrary.Angular) then Some("Angular" -> angular) else if project.has(WebLibrary.Nest) then Some("NestJS" -> nest) else None
  /** `users/list` is a name with folders. */
  def fits(name: String): Boolean = name.matches("[A-Za-z][A-Za-z0-9-]*(/[A-Za-z][A-Za-z0-9-]*){0,6}")
  def command(project: NodeProject, kind: String, name: String): Option[Vector[String]] =
    if project.has(WebLibrary.Angular) then project.tool("@angular/cli", "ng").map(program => Vector("node", program.toString, "generate", kind, name, "--interactive=false"))
    else project.tool("@nestjs/cli", "nest").map(program => Vector("node", program.toString, "generate", kind, name) ++ (if kind == "resource" then Vector("--type", "rest", "--crud") else Vector.empty))
  /** A React component as one file. */
  def component(name: String, typed: Boolean): String =
    if typed then s"interface ${name}Props {\n  title: string;\n}\n\nexport function $name({ title }: ${name}Props) {\n  return <section>{title}</section>;\n}\n"
    else s"export function $name({ title }) {\n  return <section>{title}</section>;\n}\n"

/** Files that belong together: a class, its page, its styles and its tests. */
object RelatedFiles:
  private val endings = "(\\.(module|test|spec|stories|styles))*\\.(tsx?|jsx?|mts|mjs|html|css|scss|less|cs|razor|cshtml|razor\\.cs|cshtml\\.cs|razor\\.css)$"
  private def stem(name: String) = name.replaceFirst(endings, "")
  def of(name: String, all: Vector[String]): Vector[String] =
    val folder = name.take(name.lastIndexOf('/') + 1)
    val own = stem(name)
    if own == name then Vector.empty else all.filter(other => other != name && other.startsWith(folder) && !other.drop(folder.length).contains('/') && stem(other) == own).sorted
  /** The class of an Angular tag such as `app-menu`. */
  def selector(tag: String, code: String): Boolean = ("selector\\s*:\\s*['\"`][^'\"`]*(?<![\\w-])" + java.util.regex.Pattern.quote(tag) + "(?![\\w-])").r.findFirstIn(code).nonEmpty
