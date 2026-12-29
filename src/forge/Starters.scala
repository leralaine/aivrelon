package forge

import java.nio.file.{Files, Path}

/** A new project: what is written first and which commands follow. `inside` runs them in the new folder. */
case class Starter(
  group: String,
  title: String,
  detail: String,
  program: String,
  files: String => Vector[(String, String)],
  commands: String => Vector[Vector[String]],
  inside: Boolean,
  name: String = "my-app"
):
  /** A folder name that every tool accepts. */
  def fits(name: String): Boolean = if program == "dotnet" then
    name.matches("[A-Za-z][A-Za-z0-9_.-]{0,60}") && !name.endsWith(".")
  else name.matches("[a-z][a-z0-9._-]{0,60}") && !name.endsWith(".")
  def shown(name: String): String = commands(name).map(_.mkString(" ")).mkString("\n")

object Starter:
  private def web(title: String, detail: String)(command: String*): Starter =
    Starter(
      "JavaScript and TypeScript",
      title,
      detail,
      "npx",
      _ => Vector.empty,
      name => Vector(command.toVector.map(part => if part == "NAME" then name else part)),
      inside = false
    )
  private def viteFiles(template: String) =
    web("", "")("npx", "--yes", "create-vite@latest", "NAME", "--template", template, "--no-interactive")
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
  private def own(
    title: String,
    detail: String,
    files: String => Vector[(String, String)],
    commands: Vector[String]*
  ): Starter =
    Starter("JavaScript and TypeScript", title, detail, "npm", files, _ => commands.toVector, inside = true)

  val web: Vector[Starter] = Vector(
    viteFiles("react-ts").copy(title = "React", detail = "React with TypeScript and Vite"),
    viteFiles("react").copy(title = "React, JavaScript", detail = "React and Vite without types"),
    web(
      "Next.js",
      "React for pages that a server prepares"
    )("npx", "--yes", "create-next-app@latest", "NAME", "--yes", "--disable-git"),
    web(
      "Angular",
      "The usual Angular project with its own commands"
    )("npx", "--yes", "@angular/cli@latest", "new", "NAME", "--defaults", "--interactive=false", "--skip-git"),
    web(
      "NestJS",
      "A server with modules and controllers"
    )("npx", "--yes", "@nestjs/cli@latest", "new", "NAME", "--package-manager", "npm", "--skip-git"),
    own(
      "Node.js with Express",
      "A small server that answers on localhost:3000",
      name =>
        Vector(
          "package.json" -> manifest(
            name,
            "    \"start\": \"node src/index.js\",\n    \"dev\": \"node --watch src/index.js\",\n    \"test\": \"node --test\""
          ),
          ".gitignore" -> ignored,
          "src/app.js" ->
            "import express from \"express\";\n\nexport const app = express();\n\napp.use(express.json());\n\napp.get(\"/\", (request, response) => {\n  response.json({ message: \"Hello\" });\n});\n",
          "src/index.js" ->
            "import { app } from \"./app.js\";\n\nconst port = process.env.PORT ?? 3000;\n\napp.listen(port, () => {\n  console.log(`http://localhost:${port}`);\n});\n",
          "test/app.test.js" ->
            "import assert from \"node:assert/strict\";\nimport { test } from \"node:test\";\nimport { app } from \"../src/app.js\";\n\ntest(\"says hello\", async () => {\n  const server = app.listen(0);\n  try {\n    const response = await fetch(`http://localhost:${server.address().port}/`);\n    assert.deepEqual(await response.json(), { message: \"Hello\" });\n  } finally {\n    server.close();\n  }\n});\n"
        ),
      Vector("npm", "install", "express")
    ),
    own(
      "TypeScript",
      "A program for Node.js, nothing more",
      name =>
        Vector(
          "package.json" -> manifest(
            name,
            "    \"start\": \"node src/index.ts\",\n    \"check\": \"tsc --noEmit\",\n    \"test\": \"node --test\""
          ),
          ".gitignore" -> ignored,
          "tsconfig.json" ->
            "{\n  \"compilerOptions\": {\n    \"target\": \"es2024\",\n    \"module\": \"nodenext\",\n    \"strict\": true,\n    \"noEmit\": true,\n    \"allowImportingTsExtensions\": true,\n    \"erasableSyntaxOnly\": true,\n    \"types\": [\"node\"]\n  },\n  \"include\": [\"src\", \"test\"]\n}\n",
          "src/greet.ts" -> "export function greet(name: string): string {\n  return `Hello, ${name}`;\n}\n",
          "src/index.ts" -> "import { greet } from \"./greet.ts\";\n\nconsole.log(greet(\"world\"));\n",
          "test/greet.test.ts" ->
            "import assert from \"node:assert/strict\";\nimport { test } from \"node:test\";\nimport { greet } from \"../src/greet.ts\";\n\ntest(\"greets by name\", () => {\n  assert.equal(greet(\"Ann\"), \"Hello, Ann\");\n});\n"
        ),
      Vector("npm", "install", "--save-dev", "typescript", "@types/node")
    )
  )

  // Projects in other languages: a few files, and the program of the language does the rest.
  private def simple(
    group: String,
    title: String,
    detail: String,
    program: String,
    name: String,
    files: String => Vector[(String, String)],
    commands: String => Vector[Vector[String]]
  ): Starter =
    Starter(group, title, detail, program, files, commands, inside = true, name)
  private val pythonIgnored = ".venv/\n__pycache__/\n.pytest_cache/\n.env\n"

  /** Packages live inside the project, so projects do not disturb each other. */
  private def python(title: String, detail: String, name: String, packages: String, files: (String, String)*): Starter =
    val own = PythonHome.inside(Path.of("")).toString
    simple(
      "Python",
      title,
      detail,
      PythonHome.name,
      name,
      _ => (Vector("requirements.txt" -> packages, ".gitignore" -> pythonIgnored).filter(_._2.nonEmpty) ++ files),
      _ =>
        Vector(Vector(PythonHome.name, "-m", "venv", ".venv")) ++ Option.when(packages.nonEmpty)(Vector(
          own,
          "-m",
          "pip",
          "install",
          "--disable-pip-version-check",
          "-r",
          "requirements.txt"
        ))
    )
  private def cmake(title: String, detail: String, name: String, main: String): Starter =
    simple(
      "C++",
      title,
      detail,
      "cmake",
      name,
      made =>
        Vector(
          "CMakeLists.txt" ->
            s"cmake_minimum_required(VERSION 3.20)\nproject($made LANGUAGES CXX)\n\nset(CMAKE_CXX_STANDARD 20)\nset(CMAKE_CXX_STANDARD_REQUIRED ON)\n\nadd_executable($made src/main.cpp)\n",
          ".gitignore" -> "build/\n",
          "src/main.cpp" -> main
        ),
      _ => Vector(Vector("cmake", "-S", ".", "-B", "build"))
    )
  val languages: Vector[Starter] = Vector(
    python(
      "Python program",
      "A program and its tests",
      "my-program",
      "pytest\n",
      "main.py" ->
        "def greet(name: str) -> str:\n    return f\"Hello, {name}\"\n\n\nif __name__ == \"__main__\":\n    print(greet(\"world\"))\n",
      "test_main.py" ->
        "from main import greet\n\n\ndef test_greets_by_name() -> None:\n    assert greet(\"Ada\") == \"Hello, Ada\"\n"
    ),
    python(
      "FastAPI service",
      "A service that answers with JSON",
      "my-api",
      "fastapi\nuvicorn\n",
      "main.py" ->
        "import uvicorn\nfrom fastapi import FastAPI\n\napp = FastAPI()\n\n\n@app.get(\"/\")\nasync def home() -> dict:\n    return {\"message\": \"Hello\"}\n\n\nif __name__ == \"__main__\":\n    uvicorn.run(app, host=\"127.0.0.1\", port=8000)\n"
    ),
    python(
      "Data analysis",
      "A table, sums and a chart with pandas",
      "my-analysis",
      "pandas\nmatplotlib\n",
      "data/sales.csv" ->
        "month,city,amount\n2026-01,Riga,120\n2026-01,Oslo,95\n2026-02,Riga,140\n2026-02,Oslo,130\n2026-03,Riga,155\n2026-03,Oslo,160\n",
      "analysis.py" ->
        "import matplotlib\n\nmatplotlib.use(\"Agg\")\nimport matplotlib.pyplot as plt\nimport pandas as pd\n\n\ndef main() -> None:\n    data = pd.read_csv(\"data/sales.csv\")\n    table = data.pivot_table(index=\"month\", columns=\"city\", values=\"amount\", aggfunc=\"sum\")\n    print(table)\n\n    figure, axes = plt.subplots(figsize=(8, 4))\n    table.plot(ax=axes, marker=\"o\")\n    axes.set_title(\"Sales by month\")\n    figure.tight_layout()\n    figure.savefig(\"chart.png\")\n    print(\"The chart is in chart.png\")\n\n\nif __name__ == \"__main__\":\n    main()\n"
    ),
    python(
      "Machine learning",
      "A first model with scikit-learn",
      "my-model",
      "scikit-learn\n",
      "train.py" ->
        "from sklearn.datasets import load_iris\nfrom sklearn.linear_model import LogisticRegression\nfrom sklearn.metrics import classification_report\nfrom sklearn.model_selection import train_test_split\nfrom sklearn.pipeline import make_pipeline\nfrom sklearn.preprocessing import StandardScaler\n\n\ndef main() -> None:\n    X, y = load_iris(return_X_y=True)\n    X_train, X_test, y_train, y_test = train_test_split(X, y, test_size=0.2, random_state=0)\n    model = make_pipeline(StandardScaler(), LogisticRegression())\n    model.fit(X_train, y_train)\n    print(classification_report(y_test, model.predict(X_test)))\n\n\nif __name__ == \"__main__\":\n    main()\n"
    ),
    python(
      "Script",
      "One file that works with a folder",
      "my-script",
      "",
      "script.py" ->
        "import argparse\nfrom pathlib import Path\n\n\ndef main() -> None:\n    parser = argparse.ArgumentParser(description=\"Shows the largest files of a folder\")\n    parser.add_argument(\"folder\", nargs=\"?\", default=\".\")\n    folder = Path(parser.parse_args().folder)\n    files = [path for path in folder.iterdir() if path.is_file()]\n    for path in sorted(files, key=lambda path: path.stat().st_size, reverse=True)[:10]:\n        print(f\"{path.stat().st_size:>12}  {path.name}\")\n\n\nif __name__ == \"__main__\":\n    main()\n"
    ),
    simple(
      "Java and Kotlin",
      "Java program",
      "Gradle and tests",
      "gradle",
      "my-program",
      _ => Vector.empty,
      _ => Vector(Vector("gradle", "init", "--type", "java-application", "--dsl", "kotlin", "--use-defaults"))
    ),
    simple(
      "Java and Kotlin",
      "Kotlin program",
      "Gradle and tests",
      "gradle",
      "my-kotlin",
      _ => Vector.empty,
      _ => Vector(Vector("gradle", "init", "--type", "kotlin-application", "--dsl", "kotlin", "--use-defaults"))
    ),
    simple(
      "Scala",
      "Scala program",
      "A program and its tests, with Scala CLI",
      "scala-cli",
      "my-scala",
      _ =>
        Vector(
          "project.scala" -> "//> using scala 3\n//> using test.dep org.scalameta::munit::1.3.7\n",
          ".gitignore" -> ".scala-build/\n.bsp/\n",
          "src/Main.scala" ->
            "def greet(name: String): String = s\"Hello, $name\"\n\n@main def run(): Unit =\n  println(greet(\"world\"))\n",
          "test/Main.test.scala" ->
            "class MainTest extends munit.FunSuite:\n  test(\"greets by name\") {\n    assertEquals(greet(\"Ada\"), \"Hello, Ada\")\n  }\n"
        ),
      _ => Vector.empty
    ),
    simple(
      "Scala",
      "Scala web service",
      "A service that answers with JSON",
      "scala-cli",
      "my-scala-api",
      _ =>
        Vector(
          "project.scala" -> "//> using scala 3\n",
          ".gitignore" -> ".scala-build/\n.bsp/\n",
          "src/Main.scala" ->
            "import com.sun.net.httpserver.HttpServer\nimport java.net.InetSocketAddress\n\n@main def serve(): Unit =\n  val server = HttpServer.create(InetSocketAddress(\"127.0.0.1\", 8000), 0)\n  server.createContext(\"/\", exchange =>\n    val body = \"\"\"{\"message\": \"Hello\"}\"\"\".getBytes(\"UTF-8\")\n    exchange.getResponseHeaders.add(\"Content-Type\", \"application/json\")\n    exchange.sendResponseHeaders(200, body.length)\n    exchange.getResponseBody.write(body)\n    exchange.close())\n  server.start()\n  println(\"http://127.0.0.1:8000\")\n"
        ),
      _ => Vector.empty
    ),
    simple(
      "Go",
      "Go program",
      "A command-line program",
      "go",
      "my-tool",
      _ =>
        Vector(
          "main.go" ->
            "package main\n\nimport (\n\t\"flag\"\n\t\"fmt\"\n)\n\nfunc greet(name string) string {\n\treturn \"Hello, \" + name\n}\n\nfunc main() {\n\tname := flag.String(\"name\", \"world\", \"who to greet\")\n\tflag.Parse()\n\tfmt.Println(greet(*name))\n}\n",
          "main_test.go" ->
            "package main\n\nimport \"testing\"\n\nfunc TestGreet(t *testing.T) {\n\tif got := greet(\"Ada\"); got != \"Hello, Ada\" {\n\t\tt.Errorf(\"got %q\", got)\n\t}\n}\n"
        ),
      name => Vector(Vector("go", "mod", "init", name))
    ),
    simple(
      "Go",
      "Go web service",
      "Answers with JSON on localhost:8080",
      "go",
      "my-service",
      _ =>
        Vector(
          "main.go" ->
            "package main\n\nimport (\n\t\"encoding/json\"\n\t\"log\"\n\t\"net/http\"\n)\n\nfunc home(w http.ResponseWriter, r *http.Request) {\n\tw.Header().Set(\"Content-Type\", \"application/json\")\n\tjson.NewEncoder(w).Encode(map[string]string{\"message\": \"Hello\"})\n}\n\nfunc main() {\n\tmux := http.NewServeMux()\n\tmux.HandleFunc(\"GET /{$}\", home)\n\tlog.Println(\"http://localhost:8080\")\n\tlog.Fatal(http.ListenAndServe(\"127.0.0.1:8080\", mux))\n}\n"
        ),
      name => Vector(Vector("go", "mod", "init", name))
    ),
    simple(
      "Rust",
      "Rust program",
      "A command-line program",
      "cargo",
      "my-tool",
      _ => Vector.empty,
      name => Vector(Vector("cargo", "init", "--name", name))
    ),
    simple(
      "Rust",
      "Rust web service",
      "Axum on localhost:3000",
      "cargo",
      "my-service",
      name =>
        Vector(
          "Cargo.toml" -> s"[package]\nname = \"$name\"\nversion = \"0.1.0\"\nedition = \"2024\"\n\n[dependencies]\n",
          ".gitignore" -> "/target\n",
          "src/main.rs" ->
            "use axum::{Json, Router, routing::get};\nuse serde::Serialize;\n\n#[derive(Serialize)]\nstruct Message {\n    message: &'static str,\n}\n\nasync fn home() -> Json<Message> {\n    Json(Message { message: \"Hello\" })\n}\n\n#[tokio::main]\nasync fn main() -> std::io::Result<()> {\n    let app = Router::new().route(\"/\", get(home));\n    let listener = tokio::net::TcpListener::bind(\"127.0.0.1:3000\").await?;\n    println!(\"http://localhost:3000\");\n    axum::serve(listener, app).await\n}\n"
        ),
      _ =>
        Vector(
          Vector("cargo", "add", "axum"),
          Vector("cargo", "add", "tokio", "--features", "full"),
          Vector("cargo", "add", "serde", "--features", "derive")
        )
    ),
    cmake(
      "C++ program",
      "CMake and one file",
      "my-program",
      "#include <iostream>\n#include <string>\n\nstd::string greet(const std::string& name) { return \"Hello, \" + name; }\n\nint main() {\n    std::cout << greet(\"world\") << '\\n';\n}\n"
    ),
    cmake(
      "Game loop",
      "The heart of a game, ready for a graphics library",
      "my-game",
      "#include <chrono>\n#include <iostream>\n#include <thread>\n\nstruct Ball {\n    double height = 10.0;\n    double speed = 0.0;\n\n    void update(double dt) {\n        speed -= 9.8 * dt;\n        height += speed * dt;\n        if (height < 0.0) {\n            height = 0.0;\n            speed = -speed * 0.7;\n        }\n    }\n};\n\nint main() {\n    using Clock = std::chrono::steady_clock;\n    constexpr double step = 1.0 / 60.0;\n    Ball ball;\n    double rest = 0.0;\n    auto last = Clock::now();\n    for (int frame = 0; frame < 120; ++frame) {\n        const auto now = Clock::now();\n        rest += std::chrono::duration<double>(now - last).count();\n        last = now;\n        for (; rest >= step; rest -= step) ball.update(step);\n        if (frame % 20 == 0) std::cout << \"height \" << ball.height << '\\n';\n        std::this_thread::sleep_for(std::chrono::milliseconds(16));\n    }\n}\n"
    ),
    simple(
      "Swift",
      "Swift program",
      "A Swift package for a terminal",
      "swift",
      "my-tool",
      _ => Vector.empty,
      _ => Vector(Vector("swift", "package", "init", "--type", "executable"))
    )
  )
  def all: Vector[Starter] = web ++ Dotnet.starters ++ languages

  /** Writes the first files. The folder must be new. */
  def prepare(starter: Starter, parent: Path, name: String): Either[String, Path] =
    val folder = parent.resolve(name)
    if !starter.fits(name) then
      Left(if starter.program == "dotnet" then "Use letters, digits, dots and dashes in the name"
      else "Use small letters, digits and dashes in the name")
    else if !Files.isDirectory(parent) then Left("The folder does not exist: " + parent)
    else if Files.exists(folder) then Left(s"\"$name\" exists already in this folder")
    else
      scala.util.Try {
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
    if project.has(WebLibrary.Angular) then Some("Angular" -> angular)
    else if project.has(WebLibrary.Nest) then Some("NestJS" -> nest) else None

  /** `users/list` is a name with folders. */
  def fits(name: String): Boolean = name.matches("[A-Za-z][A-Za-z0-9-]*(/[A-Za-z][A-Za-z0-9-]*){0,6}")
  def command(project: NodeProject, kind: String, name: String): Option[Vector[String]] =
    if project.has(WebLibrary.Angular) then
      project.tool("@angular/cli", "ng").map(program =>
        Vector("node", program.toString, "generate", kind, name, "--interactive=false")
      )
    else
      project.tool("@nestjs/cli", "nest").map(program =>
        Vector("node", program.toString, "generate", kind, name) ++
          (if kind == "resource" then Vector("--type", "rest", "--crud") else Vector.empty)
      )

  /** A React component as one file. */
  def component(name: String, typed: Boolean): String =
    if typed then
      s"interface ${name}Props {\n  title: string;\n}\n\nexport function $name({ title }: ${name}Props) {\n  return <section>{title}</section>;\n}\n"
    else s"export function $name({ title }) {\n  return <section>{title}</section>;\n}\n"

/** Files that belong together: a class, its page, its styles and its tests. */
object RelatedFiles:
  private val endings =
    "(\\.(module|test|spec|stories|styles))*\\.(tsx?|jsx?|mts|mjs|html|css|scss|less|cs|razor|cshtml|razor\\.cs|cshtml\\.cs|razor\\.css)$"
  private def stem(name: String) = name.replaceFirst(endings, "")
  def of(name: String, all: Vector[String]): Vector[String] =
    val folder = name.take(name.lastIndexOf('/') + 1)
    val own = stem(name)
    if own == name then Vector.empty
    else
      all.filter(other =>
        other != name && other.startsWith(folder) && !other.drop(folder.length).contains('/') && stem(other) == own
      ).sorted

  /** The class of an Angular tag such as `app-menu`. */
  def selector(tag: String, code: String): Boolean =
    ("selector\\s*:\\s*['\"`][^'\"`]*(?<![\\w-])" + java.util.regex.Pattern.quote(tag) + "(?![\\w-])").r.findFirstIn(
      code
    ).nonEmpty
