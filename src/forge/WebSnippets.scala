package forge

/** Ready pieces of code for the libraries that a project uses. */
object WebSnippets:
  private def piece(label: String, detail: String, text: String, fields: (String, String)*): Completion =
    Completion(label, text, detail, fields.map(SnippetField(_, _)).toVector)
  private def react(typed: Boolean) = Vector(
    if typed then
      piece(
        "component",
        "React component",
        "interface $Name$Props {\n  $title$: string;\n}\n\nexport function $Name$({ $title$ }: $Name$Props) {\n  return <div>{$title$}$END$</div>;\n}",
        "Name" -> "Name",
        "title" -> "title"
      )
    else
      piece(
        "component",
        "React component",
        "export function $Name$({ $title$ }) {\n  return <div>{$title$}$END$</div>;\n}",
        "Name" -> "Name",
        "title" -> "title"
      )
    ,
    piece(
      "state",
      "useState",
      "const [$value$, set$Value$] = useState($start$);",
      "value" -> "value",
      "Value" -> "Value",
      "start" -> "0"
    ),
    piece("effect", "useEffect", "useEffect(() => {\n  $END$\n}, [$deps$]);", "deps" -> ""),
    piece(
      "memo",
      "useMemo",
      "const $value$ = useMemo(() => $result$, [$deps$]);",
      "value" -> "value",
      "result" -> "result",
      "deps" -> ""
    ),
    piece(
      "callback",
      "useCallback",
      "const $name$ = useCallback(($input$) => {\n  $END$\n}, [$deps$]);",
      "name" -> "handle",
      "input" -> "",
      "deps" -> ""
    ),
    piece(
      "ref",
      "useRef",
      if typed then "const $name$ = useRef<$HTMLDivElement$>(null);" else "const $name$ = useRef(null);",
      (Vector("name" -> "ref") ++ (if typed then Vector("HTMLDivElement" -> "HTMLDivElement") else Vector.empty))*
    ),
    piece(
      "reducer",
      "useReducer",
      "const [$state$, dispatch] = useReducer($reducer$, $start$);",
      "state" -> "state",
      "reducer" -> "reducer",
      "start" -> "{}"
    ),
    piece(
      "context",
      "createContext",
      "export const $Name$Context = createContext($value$);",
      "Name" -> "Name",
      "value" -> "null"
    ),
    piece(
      "hook",
      "Hook of your own",
      "export function use$Name$($input$) {\n  $END$\n}",
      "Name" -> "Name",
      "input" -> ""
    )
  )
  private val angular = Vector(
    piece(
      "component",
      "Angular component",
      "@Component({\n  selector: 'app-$name$',\n  template: `<p>$text$</p>`,\n})\nexport class $Name$ {\n  $END$\n}",
      "name" -> "name",
      "text" -> "text",
      "Name" -> "Name"
    ),
    piece(
      "service",
      "Angular service",
      "@Injectable({ providedIn: 'root' })\nexport class $Name$ {\n  $END$\n}",
      "Name" -> "Name"
    ),
    piece("signal", "Signal", "readonly $name$ = signal($value$);", "name" -> "value", "value" -> "0"),
    piece(
      "computed",
      "Computed signal",
      "readonly $name$ = computed(() => $value$);",
      "name" -> "total",
      "value" -> "this.value()"
    ),
    piece(
      "input",
      "Input of a component",
      "readonly $name$ = input<$string$>();",
      "name" -> "title",
      "string" -> "string"
    ),
    piece(
      "output",
      "Output of a component",
      "readonly $name$ = output<$void$>();",
      "name" -> "saved",
      "void" -> "void"
    ),
    piece(
      "inject",
      "Injected service",
      "private readonly $http$ = inject($HttpClient$);",
      "http" -> "http",
      "HttpClient" -> "HttpClient"
    ),
    piece("route", "Route", "{ path: '$path$', component: $Name$ },", "path" -> "users", "Name" -> "Users")
  )
  private val nest = Vector(
    piece(
      "controller",
      "NestJS controller",
      "@Controller('$path$')\nexport class $Name$Controller {\n  @Get()\n  findAll() {\n    return [];$END$\n  }\n}",
      "path" -> "users",
      "Name" -> "Users"
    ),
    piece("service", "NestJS service", "@Injectable()\nexport class $Name$Service {\n  $END$\n}", "Name" -> "Users"),
    piece("get", "Answer to GET", "@Get(':$id$')\nfindOne(@Param('$id$') $id$: string) {\n  $END$\n}", "id" -> "id"),
    piece("post", "Answer to POST", "@Post()\ncreate(@Body() body: $Dto$) {\n  $END$\n}", "Dto" -> "CreateDto")
  )
  private val express = Vector(
    piece(
      "get",
      "Answer to GET",
      "app.get(\"$path$\", (request, response) => {\n  response.json({ $END$ });\n});",
      "path" -> "/users"
    ),
    piece(
      "post",
      "Answer to POST",
      "app.post(\"$path$\", (request, response) => {\n  response.status(201).json(request.body);$END$\n});",
      "path" -> "/users"
    ),
    piece(
      "router",
      "Express router",
      "import { Router } from \"express\";\n\nexport const $name$ = Router();\n\n$name$.get(\"/\", (request, response) => {\n  $END$\n});",
      "name" -> "users"
    ),
    piece("middleware", "Express middleware", "app.use((request, response, next) => {\n  $END$\n  next();\n});")
  )
  private def tests(runner: TestRunner) =
    val check =
      if runner == TestRunner.Node then "assert.equal($actual$, $expected$);" else "expect($actual$).toBe($expected$);"
    Vector(
      piece(
        "test",
        "Test",
        s"test(\"$$does$$\", () => {\n  $check$$END$$\n});",
        "does" -> "works",
        "actual" -> "actual",
        "expected" -> "expected"
      ),
      piece("describe", "Group of tests", "describe(\"$name$\", () => {\n  $END$\n});", "name" -> "name")
    )
  def of(libraries: Vector[WebLibrary], runner: TestRunner, file: String): Vector[Completion] =
    if Tests.file(file) then tests(runner)
    else
      val kind = WebKind.of(file)
      // JSX may be written in every file of JavaScript.
      val tags = kind.contains(WebKind.Script) || kind.contains(WebKind.Tsx)
      val typed = kind.contains(WebKind.TypeScript) || kind.contains(WebKind.Tsx)
      libraries.flatMap {
        case WebLibrary.React =>
          if tags || file.contains("use") then react(typed) else Vector.empty
        case WebLibrary.Angular => angular
        case WebLibrary.Nest    => nest
        case WebLibrary.Express => if libraries.contains(WebLibrary.Nest) then Vector.empty else express
        case _                  => Vector.empty
      }.distinctBy(_.label)
