package forge

/** Pieces of code by the kind of work. Their names stay short, so that they are easy to remember. */
object Kits:
  import Language.*
  private def piece(label: String, detail: String, text: String, fields: (String, String)*): Completion =
    Completion(label, text, detail, fields.map(SnippetField(_, _)).toVector)
  private def kit(id: String, title: String, language: Language)(pieces: Completion*) = id ->
    Kit(title, language, pieces.toVector)
  val all: Map[String, Kit] = scala.collection.immutable.ListMap(
    kit("python", "Python", Python)(
      piece(
        "main",
        "Start of a program",
        "def main() -> None:\n    $END$\n\n\nif __name__ == \"__main__\":\n    main()"
      ),
      piece(
        "dataclass",
        "Class for data",
        "@dataclass\nclass $Name$:\n    $field$: $str$$END$",
        "Name" -> "Name",
        "field" -> "name",
        "str" -> "str"
      ),
      piece(
        "test",
        "Test for pytest",
        "def test_$name$() -> None:\n    assert $result$ == $expected$$END$",
        "name" -> "name",
        "result" -> "result",
        "expected" -> "expected"
      ),
      piece(
        "property",
        "Property of a class",
        "@property\ndef $name$(self) -> $str$:\n    return self._$name$$END$",
        "name" -> "name",
        "str" -> "str"
      )
    ),
    kit("python-web", "Python web", Python)(
      piece(
        "get",
        "Answer to GET in FastAPI",
        "@app.get(\"/$path$\")\nasync def $name$() -> dict:\n    return {$END$}",
        "path" -> "items",
        "name" -> "read_items"
      ),
      piece(
        "post",
        "Answer to POST in FastAPI",
        "@app.post(\"/$path$\")\nasync def $name$($item$: $Item$) -> $Item$:\n    return $item$$END$",
        "path" -> "items",
        "name" -> "create_item",
        "item" -> "item",
        "Item" -> "Item"
      ),
      piece(
        "model",
        "Data that is checked",
        "class $Name$(BaseModel):\n    $field$: $str$$END$",
        "Name" -> "Item",
        "field" -> "name",
        "str" -> "str"
      ),
      piece(
        "depends",
        "Shared part of an answer",
        "$name$: Annotated[$Type$, Depends($get$)]$END$",
        "name" -> "db",
        "Type" -> "Session",
        "get" -> "get_db"
      ),
      piece(
        "django",
        "Table of Django",
        "class $Name$(models.Model):\n    $name$ = models.CharField(max_length=$length$)$END$",
        "Name" -> "Item",
        "name" -> "name",
        "length" -> "200"
      ),
      piece(
        "flask",
        "Page of Flask",
        "@app.route(\"/$path$\")\ndef $name$():\n    return \"$text$\"$END$",
        "path" -> "",
        "name" -> "index",
        "text" -> "Hello"
      )
    ),
    kit("python-data", "Data analytics", Python)(
      piece(
        "csv",
        "Read a table",
        "$data$ = pd.read_csv(\"$file$\")\n$data$.head()$END$",
        "data" -> "data",
        "file" -> "data/sales.csv"
      ),
      piece(
        "excel",
        "Read an Excel file",
        "$data$ = pd.read_excel(\"$file$\", sheet_name=\"$sheet$\")$END$",
        "data" -> "data",
        "file" -> "data.xlsx",
        "sheet" -> "Sheet1"
      ),
      piece(
        "sql",
        "Ask a database",
        "$data$ = pd.read_sql(\"$SELECT$\", $connection$)$END$",
        "data" -> "data",
        "SELECT" -> "SELECT * FROM items",
        "connection" -> "connection"
      ),
      piece(
        "group",
        "Sums by group",
        "$data$.groupby(\"$column$\", as_index=False)[\"$value$\"].sum().sort_values(\"$value$\", ascending=False)$END$",
        "data" -> "data",
        "column" -> "city",
        "value" -> "amount"
      ),
      piece(
        "pivot",
        "Pivot table",
        "$data$.pivot_table(index=\"$rows$\", columns=\"$columns$\", values=\"$value$\", aggfunc=\"$sum$\")$END$",
        "data" -> "data",
        "rows" -> "city",
        "columns" -> "month",
        "value" -> "amount",
        "sum" -> "sum"
      ),
      piece(
        "plot",
        "Chart",
        "figure, axes = plt.subplots(figsize=(8, 4))\naxes.plot($data$[\"$x$\"], $data$[\"$y$\"])\naxes.set_title(\"$title$\")\nfigure.tight_layout()\nfigure.savefig(\"$file$\")$END$",
        "data" -> "data",
        "x" -> "date",
        "y" -> "amount",
        "title" -> "Sales",
        "file" -> "chart.png"
      ),
      piece(
        "clean",
        "Throw out empty and repeated rows",
        "$data$ = $data$.dropna(subset=[\"$column$\"]).drop_duplicates()$END$",
        "data" -> "data",
        "column" -> "amount"
      )
    ),
    kit("python-ml", "Machine learning", Python)(
      piece(
        "split",
        "Two parts: to teach and to check",
        "X_train, X_test, y_train, y_test = train_test_split($X$, $y$, test_size=$size$, random_state=0)$END$",
        "X" -> "X",
        "y" -> "y",
        "size" -> "0.2"
      ),
      piece(
        "pipeline",
        "Preparation and a model",
        "model = make_pipeline(StandardScaler(), $LogisticRegression$())\nmodel.fit(X_train, y_train)$END$",
        "LogisticRegression" -> "LogisticRegression"
      ),
      piece("report", "How good the model is", "print(classification_report(y_test, model.predict(X_test)))$END$"),
      piece(
        "cross",
        "Check on several parts",
        "scores = cross_val_score(model, $X$, $y$, cv=$folds$)\nprint(scores.mean(), scores.std())$END$",
        "X" -> "X",
        "y" -> "y",
        "folds" -> "5"
      ),
      piece(
        "torch",
        "Network of PyTorch",
        "class $Name$(nn.Module):\n    def __init__(self) -> None:\n        super().__init__()\n        self.layers = nn.Sequential(nn.Linear($input$, $hidden$), nn.ReLU(), nn.Linear($hidden$, $output$))\n\n    def forward(self, x):\n        return self.layers(x)$END$",
        "Name" -> "Model",
        "input" -> "10",
        "hidden" -> "64",
        "output" -> "2"
      ),
      piece(
        "epoch",
        "Teaching loop of PyTorch",
        "for epoch in range($epochs$):\n    for inputs, targets in $loader$:\n        optimizer.zero_grad()\n        loss = criterion(model(inputs), targets)\n        loss.backward()\n        optimizer.step()$END$",
        "epochs" -> "10",
        "loader" -> "loader"
      )
    ),
    kit("python-script", "Scripts", Python)(
      piece(
        "args",
        "Words after the name of the script",
        "parser = argparse.ArgumentParser(description=\"$text$\")\nparser.add_argument(\"$name$\")\nargs = parser.parse_args()$END$",
        "text" -> "What it does",
        "name" -> "folder"
      ),
      piece(
        "files",
        "Go through files",
        "for path in Path(\"$folder$\").rglob(\"$pattern$\"):\n    $END$",
        "folder" -> ".",
        "pattern" -> "*.txt"
      ),
      piece(
        "run",
        "Run a program",
        "result = subprocess.run([$command$], check=True, capture_output=True, text=True)\nprint(result.stdout)$END$",
        "command" -> "\"git\", \"status\""
      ),
      piece(
        "page",
        "Read a page",
        "with urllib.request.urlopen(\"$address$\", timeout=30) as response:\n    text = response.read().decode()$END$",
        "address" -> "https://example.com"
      ),
      piece(
        "log",
        "Messages with time",
        "logging.basicConfig(level=logging.INFO, format=\"%(asctime)s %(levelname)s %(message)s\")$END$"
      )
    ),
    kit("kotlin-web", "Kotlin backend", Kotlin)(
      piece(
        "route",
        "Address of Ktor",
        "get(\"/$path$\") {\n    call.respond($answer$)$END$\n}",
        "path" -> "items",
        "answer" -> "items"
      ),
      piece(
        "post",
        "Answer to POST in Ktor",
        "post(\"/$path$\") {\n    val $item$ = call.receive<$Item$>()\n    $END$\n    call.respond(HttpStatusCode.Created, $item$)\n}",
        "path" -> "items",
        "item" -> "item",
        "Item" -> "Item"
      ),
      piece(
        "data",
        "Data that becomes JSON",
        "@Serializable\ndata class $Name$(val $field$: $String$)$END$",
        "Name" -> "Item",
        "field" -> "name",
        "String" -> "String"
      ),
      piece(
        "controller",
        "Controller of Spring",
        "@RestController\n@RequestMapping(\"/$path$\")\nclass $Name$Controller(private val $service$: $Name$Service) {\n    @GetMapping\n    fun all() = $service$.all()$END$\n}",
        "path" -> "items",
        "Name" -> "Item",
        "service" -> "items"
      ),
      piece(
        "table",
        "Table of Exposed",
        "object $Name$ : Table() {\n    val id = integer(\"id\").autoIncrement()\n    $END$\n    override val primaryKey = PrimaryKey(id)\n}",
        "Name" -> "Items"
      )
    ),
    kit("kotlin-android", "Android", Kotlin)(
      piece(
        "screen",
        "Screen of Compose",
        "@Composable\nfun $Name$Screen(modifier: Modifier = Modifier) {\n    Column(modifier) {\n        Text(\"$text$\")$END$\n    }\n}",
        "Name" -> "Home",
        "text" -> "Hello"
      ),
      piece(
        "state",
        "Value that a screen remembers",
        "var $name$ by remember { mutableStateOf($value$) }$END$",
        "name" -> "text",
        "value" -> "\"\""
      ),
      piece(
        "viewmodel",
        "ViewModel with its state",
        "class $Name$ViewModel : ViewModel() {\n    private val _state = MutableStateFlow($Name$State())\n    val state = _state.asStateFlow()$END$\n}",
        "Name" -> "Home"
      ),
      piece(
        "list",
        "List of Compose",
        "LazyColumn {\n    items($items$) { $item$ ->\n        Text($item$.toString())$END$\n    }\n}",
        "items" -> "items",
        "item" -> "item"
      ),
      piece(
        "preview",
        "Preview of a screen",
        "@Preview(showBackground = true)\n@Composable\nprivate fun $Name$Preview() {\n    $Name$Screen()$END$\n}",
        "Name" -> "Home"
      ),
      piece(
        "activity",
        "Activity with Compose",
        "class $Name$Activity : ComponentActivity() {\n    override fun onCreate(savedInstanceState: Bundle?) {\n        super.onCreate(savedInstanceState)\n        setContent { $END$ }\n    }\n}",
        "Name" -> "Main"
      )
    ),
    kit("kotlin-multi", "Shared Kotlin", Kotlin)(
      piece(
        "expect",
        "What every system has in its own way",
        "expect fun $name$(): $String$$END$",
        "name" -> "platformName",
        "String" -> "String"
      ),
      piece(
        "actual",
        "The way of this system",
        "actual fun $name$(): $String$ = $value$$END$",
        "name" -> "platformName",
        "String" -> "String",
        "value" -> "\"Android\""
      ),
      piece(
        "targets",
        "Systems of the library",
        "kotlin {\n    jvm()\n    iosArm64()\n    iosSimulatorArm64()\n    js { browser() }$END$\n}"
      ),
      piece(
        "flow",
        "Values one after another",
        "fun $name$(): Flow<$Int$> = flow {\n    emit($value$)$END$\n}",
        "name" -> "numbers",
        "Int" -> "Int",
        "value" -> "1"
      )
    ),
    kit("scala", "Scala", Scala)(
      piece(
        "data",
        "Data",
        "case class $Name$($field$: $String$)$END$",
        "Name" -> "Item",
        "field" -> "name",
        "String" -> "String"
      ),
      piece(
        "enum",
        "A choice of several",
        "enum $Name$:\n  case $first$, $second$$END$",
        "Name" -> "Color",
        "first" -> "Red",
        "second" -> "Green"
      ),
      piece(
        "match",
        "Choose by the shape of a value",
        "$value$ match\n  case $pattern$ => $END$\n  case _ => ()",
        "value" -> "value",
        "pattern" -> "pattern"
      ),
      piece(
        "for",
        "Steps that may fail",
        "for\n  $a$ <- $first$\n  $b$ <- $second$\nyield $END$",
        "a" -> "a",
        "first" -> "first",
        "b" -> "b",
        "second" -> "second"
      ),
      piece(
        "test",
        "Test of munit",
        "test(\"$name$\") {\n  assertEquals($result$, $expected$)$END$\n}",
        "name" -> "name",
        "result" -> "result",
        "expected" -> "expected"
      )
    ),
    kit("scala-web", "Scala backend", Scala)(
      piece(
        "route",
        "Address of the JDK server",
        "server.createContext(\"/$path$\", exchange =>\n  val body = $answer$.getBytes(\"UTF-8\")\n  exchange.sendResponseHeaders(200, body.length)\n  exchange.getResponseBody.write(body)\n  exchange.close())$END$",
        "path" -> "items",
        "answer" -> "\"[]\""
      ),
      piece("future", "Work beside", "val $name$ = Future {\n  $END$\n}", "name" -> "result")
    ),
    kit("java-web", "Java backend", Java)(
      piece(
        "controller",
        "Controller of Spring",
        "@RestController\n@RequestMapping(\"/$path$\")\npublic class $Name$Controller {\n    @GetMapping\n    public List<$Name$> all() {\n        return List.of();$END$\n    }\n}",
        "path" -> "items",
        "Name" -> "Item"
      ),
      piece(
        "service",
        "Service of Spring",
        "@Service\npublic class $Name$Service {\n    private final $Name$Repository repository;\n\n    public $Name$Service($Name$Repository repository) {\n        this.repository = repository;\n    }$END$\n}",
        "Name" -> "Item"
      ),
      piece(
        "entity",
        "Row of a table",
        "@Entity\npublic class $Name$ {\n    @Id\n    @GeneratedValue\n    private Long id;\n    $END$\n}",
        "Name" -> "Item"
      ),
      piece(
        "repository",
        "Access to a table",
        "public interface $Name$Repository extends JpaRepository<$Name$, Long> {\n    $END$\n}",
        "Name" -> "Item"
      ),
      piece(
        "post",
        "Answer to POST",
        "@PostMapping\npublic $Name$ create(@Valid @RequestBody $Name$ $item$) {\n    return $item$;$END$\n}",
        "Name" -> "Item",
        "item" -> "item"
      )
    ),
    kit("java-desktop", "JavaFX", Java)(
      piece(
        "window",
        "Window of JavaFX",
        "public class $Name$ extends Application {\n    @Override\n    public void start(Stage stage) {\n        stage.setScene(new Scene(new VBox($END$), $width$, $height$));\n        stage.setTitle(\"$title$\");\n        stage.show();\n    }\n}",
        "Name" -> "Main",
        "width" -> "640",
        "height" -> "400",
        "title" -> "My program"
      ),
      piece(
        "button",
        "Button with an action",
        "Button $name$ = new Button(\"$text$\");\n$name$.setOnAction(event -> {\n    $END$\n});",
        "name" -> "button",
        "text" -> "OK"
      ),
      piece(
        "task",
        "Long work outside the window",
        "Task<$Void$> task = new Task<>() {\n    @Override\n    protected $Void$ call() {\n        $END$\n        return null;\n    }\n};\nThread.ofVirtual().start(task);",
        "Void" -> "Void"
      ),
      piece(
        "property",
        "Property for binding",
        "private final StringProperty $name$ = new SimpleStringProperty(\"$value$\");$END$",
        "name" -> "title",
        "value" -> ""
      )
    ),
    kit("java-android", "Android in Java", Java)(
      piece(
        "activity",
        "Activity",
        "public class $Name$Activity extends AppCompatActivity {\n    @Override\n    protected void onCreate(Bundle savedInstanceState) {\n        super.onCreate(savedInstanceState);\n        setContentView(R.layout.$layout$);$END$\n    }\n}",
        "Name" -> "Main",
        "layout" -> "activity_main"
      ),
      piece(
        "find",
        "Part of a screen",
        "$Button$ $name$ = findViewById(R.id.$name$);$END$",
        "Button" -> "Button",
        "name" -> "button"
      ),
      piece("click", "Action of a button", "$name$.setOnClickListener(view -> {\n    $END$\n});", "name" -> "button"),
      piece(
        "intent",
        "Open another screen",
        "startActivity(new Intent(this, $Name$Activity.class));$END$",
        "Name" -> "Second"
      ),
      piece(
        "toast",
        "Short message",
        "Toast.makeText(this, \"$text$\", Toast.LENGTH_SHORT).show();$END$",
        "text" -> "Done"
      )
    ),
    kit("web-node", "Node.js", JavaScript)(
      piece(
        "args",
        "Words after the name of the program",
        "const { values, positionals } = parseArgs({ allowPositionals: true, options: { $name$: { type: \"$string$\" } } });$END$",
        "name" -> "output",
        "string" -> "string"
      ),
      piece(
        "readfile",
        "Read a file",
        "const $text$ = await readFile(\"$file$\", \"utf8\");$END$",
        "text" -> "text",
        "file" -> "data.txt"
      ),
      piece(
        "server",
        "Server without libraries",
        "createServer((request, response) => {\n  response.end(\"$text$\");$END$\n}).listen($port$);",
        "text" -> "Hello",
        "port" -> "3000"
      ),
      piece(
        "env",
        "Setting from outside",
        "const $name$ = process.env.$NAME$ ?? \"$value$\";$END$",
        "name" -> "port",
        "NAME" -> "PORT",
        "value" -> "3000"
      )
    ),
    kit("net-web", "ASP.NET Core", CSharp)(
      piece(
        "get",
        "Answer to GET",
        "app.MapGet(\"/$path$\", () => $answer$);$END$",
        "path" -> "items",
        "answer" -> "Results.Ok()"
      ),
      piece(
        "post",
        "Answer to POST",
        "app.MapPost(\"/$path$\", ($Item$ $item$) => Results.Created($\"/$path$\", $item$));$END$",
        "path" -> "items",
        "Item" -> "Item",
        "item" -> "item"
      ),
      piece(
        "controller",
        "Controller",
        "[ApiController]\n[Route(\"[controller]\")]\npublic class $Name$Controller : ControllerBase\n{\n    [HttpGet]\n    public IActionResult Get() => Ok();$END$\n}",
        "Name" -> "Items"
      ),
      piece(
        "context",
        "Database of Entity Framework",
        "public class $Name$Context(DbContextOptions<$Name$Context> options) : DbContext(options)\n{\n    public DbSet<$Item$> $Items$ => Set<$Item$>();$END$\n}",
        "Name" -> "Shop",
        "Item" -> "Item",
        "Items" -> "Items"
      ),
      piece(
        "service",
        "Service of the program",
        "builder.Services.AddScoped<$Service$>();$END$",
        "Service" -> "ItemService"
      )
    ),
    kit("net-desktop", ".NET programs", CSharp)(
      piece(
        "main",
        "Start of a program",
        "public static class Program\n{\n    public static void Main(string[] args)\n    {\n        $END$\n    }\n}"
      ),
      piece(
        "record",
        "Record",
        "public record $Name$($string$ $Field$);$END$",
        "Name" -> "Item",
        "string" -> "string",
        "Field" -> "Name"
      ),
      piece(
        "fact",
        "Test of xUnit",
        "[Fact]\npublic void $Name$()\n{\n    Assert.Equal($expected$, $result$);$END$\n}",
        "Name" -> "Works",
        "expected" -> "1",
        "result" -> "1"
      ),
      piece(
        "notify",
        "Property that tells about changes",
        "private $string$ _$name$ = $value$;\npublic $string$ $Name$\n{\n    get => _$name$;\n    set { _$name$ = value; PropertyChanged?.Invoke(this, new(nameof($Name$))); }\n}$END$",
        "string" -> "string",
        "name" -> "title",
        "value" -> "\"\"",
        "Name" -> "Title"
      )
    ),
    kit("net-unity", "Unity", CSharp)(
      piece(
        "behaviour",
        "Script of an object",
        "public class $Name$ : MonoBehaviour\n{\n    private void Start()\n    {\n        $END$\n    }\n\n    private void Update()\n    {\n    }\n}",
        "Name" -> "Player"
      ),
      piece(
        "field",
        "Value for the Inspector",
        "[SerializeField] private $float$ $name$ = $value$;$END$",
        "float" -> "float",
        "name" -> "speed",
        "value" -> "5f"
      ),
      piece(
        "coroutine",
        "Work over several frames",
        "private IEnumerator $Name$()\n{\n    yield return new WaitForSeconds($seconds$);\n    $END$\n}",
        "Name" -> "Wait",
        "seconds" -> "1f"
      ),
      piece(
        "trigger",
        "Something came in",
        "private void OnTriggerEnter(Collider other)\n{\n    if (other.CompareTag(\"$Player$\"))\n    {\n        $END$\n    }\n}",
        "Player" -> "Player"
      ),
      piece(
        "asset",
        "Data as an asset",
        "[CreateAssetMenu(menuName = \"$menu$\")]\npublic class $Name$ : ScriptableObject\n{\n    $END$\n}",
        "menu" -> "Game/Item",
        "Name" -> "Item"
      )
    ),
    kit("swift-app", "SwiftUI", Swift)(
      piece(
        "view",
        "Screen",
        "struct $Name$View: View {\n    var body: some View {\n        VStack {\n            Text(\"$text$\")$END$\n        }\n    }\n}",
        "Name" -> "Home",
        "text" -> "Hello"
      ),
      piece(
        "state",
        "Value of a screen",
        "@State private var $name$ = $value$$END$",
        "name" -> "count",
        "value" -> "0"
      ),
      piece(
        "model",
        "Data that screens watch",
        "@Observable\nfinal class $Name$ {\n    var $field$ = $value$$END$\n}",
        "Name" -> "Store",
        "field" -> "items",
        "value" -> "[String]()"
      ),
      piece(
        "list",
        "List",
        "List($items$, id: \\.self) { $item$ in\n    Text($item$)$END$\n}",
        "items" -> "items",
        "item" -> "item"
      ),
      piece("preview", "Preview", "#Preview {\n    $Name$View()$END$\n}", "Name" -> "Home")
    ),
    kit("swift-server", "Swift tools", Swift)(
      piece(
        "main",
        "Start of a program",
        "@main\nstruct $Name$ {\n    static func main() async throws {\n        $END$\n    }\n}",
        "Name" -> "Tool"
      ),
      piece(
        "codable",
        "Data that becomes JSON",
        "struct $Name$: Codable, Sendable {\n    let $field$: $String$$END$\n}",
        "Name" -> "Item",
        "field" -> "name",
        "String" -> "String"
      ),
      piece(
        "actor",
        "Safe shared data",
        "actor $Name$ {\n    private var $items$: [$String$] = []$END$\n}",
        "Name" -> "Store",
        "items" -> "items",
        "String" -> "String"
      ),
      piece(
        "test",
        "Test",
        "@Test func $name$() {\n    #expect($result$ == $expected$)$END$\n}",
        "name" -> "works",
        "result" -> "1",
        "expected" -> "1"
      )
    ),
    kit("cpp-system", "C++ programs", Cpp)(
      piece(
        "unique",
        "Owner of an object",
        "auto $name$ = std::make_unique<$Type$>($END$);",
        "name" -> "item",
        "Type" -> "Type"
      ),
      piece(
        "raii",
        "Class that closes what it opened",
        "class $Name$ {\npublic:\n    $Name$() = default;\n    ~$Name$() { $END$ }\n    $Name$(const $Name$&) = delete;\n    $Name$& operator=(const $Name$&) = delete;\n};",
        "Name" -> "Resource"
      ),
      piece(
        "thread",
        "Thread that joins by itself",
        "std::jthread $name$([](std::stop_token stop) {\n    while (!stop.stop_requested()) {\n        $END$\n    }\n});",
        "name" -> "worker"
      ),
      piece(
        "concept",
        "Rule for a template",
        "template <typename T>\nconcept $Name$ = requires(T value) {\n    $END$\n};",
        "Name" -> "Printable"
      )
    ),
    kit("cpp-game", "Games in C++", Cpp)(
      piece(
        "loop",
        "Game loop with even steps",
        "using Clock = std::chrono::steady_clock;\nconstexpr double step = 1.0 / $rate$;\ndouble rest = 0.0;\nauto last = Clock::now();\nwhile ($running$) {\n    const auto now = Clock::now();\n    rest += std::chrono::duration<double>(now - last).count();\n    last = now;\n    for (; rest >= step; rest -= step) $update$(step);\n    $draw$();$END$\n}",
        "rate" -> "60",
        "running" -> "running",
        "update" -> "update",
        "draw" -> "draw"
      ),
      piece(
        "vector",
        "Point in a plane",
        "struct Vec2 {\n    float x{}, y{};\n    Vec2 operator+(Vec2 other) const { return {x + other.x, y + other.y}; }\n    Vec2 operator*(float by) const { return {x * by, y * by}; }\n};$END$"
      ),
      piece(
        "entity",
        "Thing in the game",
        "struct $Name$ : Entity {\n    void update(double dt) override {\n        $END$\n    }\n};",
        "Name" -> "Player"
      ),
      piece(
        "hit",
        "Do two boxes touch",
        "bool touches(const Box& a, const Box& b) {\n    return a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height;\n}$END$"
      )
    ),
    kit("cpp-board", "Devices", Cpp)(
      piece("sketch", "Start of an Arduino program", "void setup() {\n    $END$\n}\n\nvoid loop() {\n}"),
      piece(
        "register",
        "Register of a device",
        "constexpr std::uintptr_t $NAME$_ADDRESS = $address$;\ninline volatile std::uint32_t& $NAME$ = *reinterpret_cast<volatile std::uint32_t*>($NAME$_ADDRESS);$END$",
        "NAME" -> "GPIO_ODR",
        "address" -> "0x40020014"
      ),
      piece(
        "interrupt",
        "Answer to an interrupt",
        "extern \"C\" void $Name$_IRQHandler() {\n    $END$\n}",
        "Name" -> "TIM2"
      ),
      piece(
        "bit",
        "One bit on, off, other way",
        "$reg$ |= 1u << $pin$;\n$reg$ &= ~(1u << $pin$);\n$reg$ ^= 1u << $pin$;$END$",
        "reg" -> "GPIO_ODR",
        "pin" -> "5"
      )
    ),
    kit("go-web", "Go backend", Go)(
      piece(
        "handler",
        "Answer to a request",
        "mux.HandleFunc(\"$GET$ /$path$\", func(w http.ResponseWriter, r *http.Request) {\n\t$END$\n})",
        "GET" -> "GET",
        "path" -> "items"
      ),
      piece(
        "json",
        "Answer with JSON",
        "w.Header().Set(\"Content-Type\", \"application/json\")\njson.NewEncoder(w).Encode($value$)$END$",
        "value" -> "value"
      ),
      piece(
        "middleware",
        "Step before every answer",
        "func $name$(next http.Handler) http.Handler {\n\treturn http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {\n\t\t$END$\n\t\tnext.ServeHTTP(w, r)\n\t})\n}",
        "name" -> "logged"
      ),
      piece(
        "query",
        "Rows of a table",
        "rows, err := db.QueryContext(ctx, \"$SELECT$\")\nif err != nil {\n\treturn err\n}\ndefer rows.Close()\nfor rows.Next() {\n\t$END$\n}\nreturn rows.Err()",
        "SELECT" -> "SELECT id, name FROM items"
      )
    ),
    kit("go-devops", "Go for servers", Go)(
      piece(
        "exec",
        "Run a program with a time limit",
        "ctx, cancel := context.WithTimeout(context.Background(), $time$*time.Second)\ndefer cancel()\noutput, err := exec.CommandContext(ctx, $command$).CombinedOutput()$END$",
        "time" -> "30",
        "command" -> "\"docker\", \"ps\""
      ),
      piece(
        "stop",
        "Wait for the end politely",
        "ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)\ndefer stop()\n<-ctx.Done()$END$"
      ),
      piece(
        "tick",
        "Again and again",
        "ticker := time.NewTicker($time$ * time.Second)\ndefer ticker.Stop()\nfor range ticker.C {\n\t$END$\n}",
        "time" -> "10"
      ),
      piece(
        "retry",
        "Try several times",
        "for attempt := range $times$ {\n\tif err = $work$(); err == nil {\n\t\tbreak\n\t}\n\ttime.Sleep(time.Duration(attempt+1) * time.Second)\n}$END$",
        "times" -> "5",
        "work" -> "check"
      )
    ),
    kit("go-cli", "Go programs", Go)(
      piece(
        "flags",
        "Settings of a command",
        "$name$ := flag.String(\"$name$\", \"$value$\", \"$help$\")\nflag.Parse()$END$",
        "name" -> "output",
        "value" -> "",
        "help" -> "where to write"
      ),
      piece(
        "lines",
        "Go through lines",
        "scanner := bufio.NewScanner(os.Stdin)\nfor scanner.Scan() {\n\tline := scanner.Text()\n\t$END$\n}"
      ),
      piece(
        "fail",
        "Stop with a message",
        "fmt.Fprintln(os.Stderr, \"$text$:\", err)\nos.Exit(1)$END$",
        "text" -> "cannot read the file"
      ),
      piece(
        "table",
        "Test with several cases",
        "func Test$Name$(t *testing.T) {\n\tcases := map[string]struct{ in, want string }{\n\t\t\"$case$\": {\"\", \"\"},$END$\n\t}\n\tfor name, c := range cases {\n\t\tt.Run(name, func(t *testing.T) {\n\t\t\tif got := $Name$(c.in); got != c.want {\n\t\t\t\tt.Errorf(\"got %q, want %q\", got, c.want)\n\t\t\t}\n\t\t})\n\t}\n}",
        "Name" -> "Name",
        "case" -> "empty"
      )
    ),
    kit("rust-system", "Rust programs", Rust)(
      piece(
        "error",
        "Error of your own",
        "#[derive(Debug)]\nenum $Name$ {\n    $Io$(std::io::Error),$END$\n}",
        "Name" -> "Error",
        "Io" -> "Io"
      ),
      piece(
        "drop",
        "What happens at the end",
        "impl Drop for $Name$ {\n    fn drop(&mut self) {\n        $END$\n    }\n}",
        "Name" -> "Name"
      ),
      piece(
        "extern",
        "Function for C",
        "#[unsafe(no_mangle)]\npub extern \"C\" fn $name$($value$: i32) -> i32 {\n    $value$$END$\n}",
        "name" -> "name",
        "value" -> "value"
      ),
      piece(
        "tests",
        "Tests of this file",
        "#[cfg(test)]\nmod tests {\n    use super::*;\n\n    #[test]\n    fn $name$() {\n        $END$\n    }\n}",
        "name" -> "works"
      )
    ),
    kit("rust-web", "Rust backend", Rust)(
      piece(
        "handler",
        "Answer of Axum",
        "async fn $name$() -> Json<$Item$> {\n    $END$\n}",
        "name" -> "read",
        "Item" -> "Item"
      ),
      piece(
        "route",
        "Addresses of Axum",
        "let app = Router::new().route(\"/$path$\", get($name$));$END$",
        "path" -> "items",
        "name" -> "read"
      ),
      piece(
        "data",
        "Data that becomes JSON",
        "#[derive(Debug, Serialize, Deserialize)]\nstruct $Name$ {\n    $field$: $String$,$END$\n}",
        "Name" -> "Item",
        "field" -> "name",
        "String" -> "String"
      ),
      piece(
        "state",
        "Shared state",
        "#[derive(Clone)]\nstruct AppState {\n    $db$: $Pool$,$END$\n}",
        "db" -> "db",
        "Pool" -> "PgPool"
      )
    ),
    kit("rust-cli", "Rust tools", Rust)(
      piece(
        "args",
        "Settings of a command with clap",
        "#[derive(Parser)]\nstruct Args {\n    /// $help$\n    $name$: $String$,$END$\n}",
        "help" -> "What it is",
        "name" -> "name",
        "String" -> "String"
      ),
      piece("lines", "Go through lines", "for line in std::io::stdin().lines() {\n    let line = line?;\n    $END$\n}"),
      piece(
        "main",
        "Start that may fail",
        "fn main() -> Result<(), Box<dyn std::error::Error>> {\n    $END$\n    Ok(())\n}"
      ),
      piece(
        "fail",
        "Stop with a message",
        "eprintln!(\"$text$\");\nstd::process::exit(1);$END$",
        "text" -> "Cannot read the file"
      )
    )
  )
