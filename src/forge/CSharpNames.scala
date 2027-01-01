package forge

import CSharp.{isUsing, mask, using}

/** Which C# names a file sees, and which `using` it lacks. */
object CSharpNames:
  private def spaces(code: String): Vector[(Boolean, String)] = mask(code).linesIterator.map(_.trim).collect {
    case using(global, static, alias, path) if static == null && alias == null => (global != null) -> path
  }.toVector

  /** What every file of a new project sees without a `using`. */
  val implicitly: Vector[String] = Vector(
    "System",
    "System.Collections.Generic",
    "System.IO",
    "System.Linq",
    "System.Net.Http",
    "System.Threading",
    "System.Threading.Tasks"
  )
  val implicitlyWeb: Vector[String] = Vector(
    "System.Net.Http.Json",
    "Microsoft.AspNetCore.Builder",
    "Microsoft.AspNetCore.Hosting",
    "Microsoft.AspNetCore.Http",
    "Microsoft.AspNetCore.Routing",
    "Microsoft.Extensions.Configuration",
    "Microsoft.Extensions.DependencyInjection",
    "Microsoft.Extensions.Hosting",
    "Microsoft.Extensions.Logging"
  )

  /** Seen from every file. The project files say whether .NET adds its usual ones; without a project it does. */
  def everywhere(projects: Vector[String]): Set[String] =
    val usual = projects.isEmpty ||
      projects.exists(text => "(?i)<ImplicitUsings>\\s*(enable|true)".r.findFirstIn(text).nonEmpty)
    if !usual then Set.empty
    else
      (implicitly ++
        (if projects.exists(_.contains("Microsoft.NET.Sdk.Web")) then implicitlyWeb else Vector.empty)).map(_ +
        ".*").toSet

  private val namespace = "\\bnamespace\\s+([\\w.]+)\\s*([;{])".r
  private val declaration = "\\b(?:class|interface|enum|struct|record(?:\\s+(?:class|struct))?)\\s+([A-Z]\\w*)".r
  def scan(code: String): ClassIndex.Found =
    val masked = mask(code)
    val space = namespace.findFirstMatchIn(masked)
    val level = if space.exists(_.group(2) == "{") then 1 else 0
    val depth = masked.scanLeft(0)((now, char) => if char == '{' then now + 1 else if char == '}' then now - 1 else now)
    val own = space.toVector.flatMap(found =>
      declaration.findAllMatchIn(masked).filter(item => depth(item.start) == level).map(item =>
        found.group(1) + "." + item.group(1)
      )
    ).toSet
    ClassIndex.Found(own, spaces(code).filter(_._1).map(_._2 + ".*").toSet)

  private val before = Set(
    "new",
    "return",
    "is",
    "as",
    "in",
    "out",
    "ref",
    "await",
    "case",
    "throw",
    "public",
    "private",
    "protected",
    "internal",
    "static",
    "readonly",
    "sealed",
    "override",
    "virtual",
    "abstract",
    "async",
    "const",
    "params",
    "this",
    "partial",
    "required",
    "else",
    "event",
    "extern",
    "yield",
    "when",
    "and",
    "or",
    "not",
    "volatile",
    "scoped",
    "where",
    "var"
  )
  def missing(code: String, index: ClassIndex, only: String => Boolean): Vector[Imports.Missing] =
    val body = mask(code).split("\n", -1).map(line =>
      if isUsing(line.trim) || line.trim.startsWith("namespace ") then "" else line
    ).mkString("\n")
    val present = spaces(code).map(_._2).toSet
    val inside = namespace.findAllMatchIn(mask(code)).map(_.group(1)).flatMap(name =>
      name.split('.').inits.map(_.mkString("."))
    ).toSet
    val declared =
      (declaration.findAllMatchIn(body).map(_.group(1)) ++
        "\\bdelegate\\s+[\\w<>\\[\\]?.]+\\s+(\\w+)".r.findAllMatchIn(body).map(_.group(1)) ++
        code.linesIterator.map(_.trim).collect { case using(_, _, alias, _) if alias != null => alias } ++
        "[\\w>]\\s*<\\s*(?:in\\s+|out\\s+)?(T\\w*)\\b".r.findAllMatchIn(body).map(_.group(1))).toSet
    // `int Count(` names a member of its own, `new Count(` uses a type.
    val used = "(?:([\\w>\\]?]+)\\s+)?(?<![\\w.@>\\]?])([A-Z]\\w*)\\b(\\s*(?:[({;=]))?".r.findAllMatchIn(body)
      .filterNot(item => item.group(3) != null && item.group(1) != null && !before(item.group(1))).map(_.group(
        2
      )).distinct
    used.filter(name => only(name) && !declared(name)).toVector.flatMap { name =>
      val found = (index.find(name) ++ index.find(name + "Attribute")).distinct
      def space(path: String) = path.take(path.lastIndexOf('.'))
      if found.exists(path => present(space(path)) || inside(space(path)) || index.everywhere(space(path))) then None
      else Option.when(found.nonEmpty)(Imports.Missing(name, index.likely(found, present.toVector)))
    }

  /** Types that people use most. A language server knows all of them. */
  /** The classes of .NET by their short names. */
  lazy val standard: ClassIndex = ClassIndex(types.groupBy(_.split('.').last))
  val types: Vector[String] = Vector(
    "System" ->
      "Action Array ArgumentException ArgumentNullException ArgumentOutOfRangeException Attribute BitConverter Buffer Console ConsoleColor ConsoleKey Convert DateOnly DateTime DateTimeKind DateTimeOffset DayOfWeek Enum Environment EventArgs EventHandler Exception Func GC Guid HashCode IAsyncDisposable IComparable IDisposable IEquatable IFormatProvider IndexOutOfRangeException InvalidOperationException Lazy Math MathF Memory NotImplementedException NotSupportedException Nullable NullReferenceException ObjectDisposedException OperationCanceledException OverflowException Predicate Random ReadOnlyMemory ReadOnlySpan Span StringComparer StringComparison StringSplitOptions TimeOnly TimeProvider TimeSpan TimeZoneInfo TimeoutException Tuple Type Uri UriBuilder Version WeakReference Obsolete Flags",
    "System.Collections" -> "ArrayList BitArray IEnumerable IEnumerator IList IDictionary",
    "System.Collections.Generic" ->
      "Comparer Dictionary EqualityComparer HashSet IAsyncEnumerable ICollection IComparer IDictionary IEnumerable IEnumerator IEqualityComparer IList IReadOnlyCollection IReadOnlyDictionary IReadOnlyList ISet KeyNotFoundException KeyValuePair LinkedList List PriorityQueue Queue SortedDictionary SortedList SortedSet Stack",
    "System.Collections.Concurrent" ->
      "BlockingCollection ConcurrentBag ConcurrentDictionary ConcurrentQueue ConcurrentStack",
    "System.Collections.Frozen" -> "FrozenDictionary FrozenSet",
    "System.Collections.Immutable" -> "ImmutableArray ImmutableDictionary ImmutableHashSet ImmutableList",
    "System.Collections.ObjectModel" -> "ObservableCollection ReadOnlyCollection",
    "System.Collections.Specialized" -> "INotifyCollectionChanged NameValueCollection",
    "System.ComponentModel" ->
      "BackgroundWorker Description DefaultValue INotifyPropertyChanged PropertyChangedEventArgs PropertyChangedEventHandler",
    "System.ComponentModel.DataAnnotations" ->
      "EmailAddress Key MaxLength MinLength Range RegularExpression Required StringLength ValidationContext ValidationResult Validator",
    "System.ComponentModel.DataAnnotations.Schema" -> "Column DatabaseGenerated ForeignKey NotMapped Table",
    "System.Data" -> "CommandType DataTable DbType IDbConnection",
    "System.Diagnostics" -> "Activity ActivitySource Debug Debugger Process ProcessStartInfo Stopwatch Trace",
    "System.Diagnostics.CodeAnalysis" ->
      "MaybeNullWhen MemberNotNull NotNull NotNullWhen SetsRequiredMembers SuppressMessage",
    "System.Globalization" -> "CultureInfo DateTimeStyles NumberFormatInfo NumberStyles",
    "System.IO" ->
      "BinaryReader BinaryWriter Directory DirectoryInfo EndOfStreamException File FileAccess FileInfo FileMode FileNotFoundException FileShare FileStream FileSystemWatcher IOException MemoryStream Path SearchOption Stream StreamReader StreamWriter StringReader StringWriter TextReader TextWriter",
    "System.IO.Compression" -> "BrotliStream CompressionLevel CompressionMode GZipStream ZipArchive ZipFile",
    "System.Linq" -> "Enumerable IGrouping ILookup IOrderedEnumerable IQueryable Queryable",
    "System.Linq.Expressions" -> "Expression",
    "System.Net" -> "Dns HttpStatusCode IPAddress IPEndPoint WebUtility",
    "System.Net.Http" ->
      "ByteArrayContent DelegatingHandler FormUrlEncodedContent HttpClient HttpClientHandler HttpContent HttpMethod HttpRequestException HttpRequestMessage HttpResponseMessage IHttpClientFactory MultipartFormDataContent StringContent",
    "System.Net.Http.Headers" -> "AuthenticationHeaderValue MediaTypeHeaderValue MediaTypeWithQualityHeaderValue",
    "System.Net.Http.Json" -> "JsonContent",
    "System.Net.Sockets" -> "Socket TcpClient TcpListener UdpClient",
    "System.Net.WebSockets" -> "ClientWebSocket WebSocket",
    "System.Numerics" -> "BigInteger Complex INumber Matrix4x4 Quaternion Vector2 Vector3 Vector4",
    "System.Reflection" -> "Assembly BindingFlags FieldInfo MethodInfo PropertyInfo",
    "System.Runtime.CompilerServices" ->
      "CallerArgumentExpression CallerFilePath CallerLineNumber CallerMemberName InternalsVisibleTo MethodImpl MethodImplOptions Unsafe",
    "System.Runtime.InteropServices" ->
      "CollectionsMarshal DllImport LibraryImport Marshal MemoryMarshal OSPlatform RuntimeInformation StructLayout",
    "System.Security.Claims" -> "Claim ClaimsIdentity ClaimsPrincipal ClaimTypes",
    "System.Security.Cryptography" -> "Aes HMACSHA256 MD5 RandomNumberGenerator RSA SHA1 SHA256 SHA512",
    "System.Text" -> "Encoding Rune StringBuilder",
    "System.Text.Json" ->
      "JsonDocument JsonElement JsonException JsonNamingPolicy JsonSerializer JsonSerializerOptions JsonValueKind Utf8JsonReader Utf8JsonWriter",
    "System.Text.Json.Nodes" -> "JsonArray JsonNode JsonObject JsonValue",
    "System.Text.Json.Serialization" ->
      "JsonConverter JsonIgnore JsonIgnoreCondition JsonPropertyName JsonSerializable JsonSerializerContext JsonStringEnumConverter",
    "System.Text.RegularExpressions" -> "GeneratedRegex Match Regex RegexOptions",
    "System.Threading" ->
      "AutoResetEvent CancellationToken CancellationTokenSource Interlocked Lock ManualResetEvent Monitor Mutex PeriodicTimer ReaderWriterLockSlim SemaphoreSlim SynchronizationContext Thread ThreadPool Volatile",
    "System.Threading.Channels" -> "Channel ChannelReader ChannelWriter",
    "System.Threading.Tasks" -> "Parallel ParallelOptions Task TaskCompletionSource ValueTask",
    "System.Xml" -> "XmlDocument XmlReader XmlWriter",
    "System.Xml.Linq" -> "XAttribute XDocument XElement XNamespace",
    "System.Xml.Serialization" -> "XmlSerializer",
    "Microsoft.AspNetCore.Authorization" -> "AllowAnonymous Authorize",
    "Microsoft.AspNetCore.Builder" -> "IApplicationBuilder WebApplication WebApplicationBuilder",
    "Microsoft.AspNetCore.Http" ->
      "HttpContext HttpRequest HttpResponse IFormFile IHttpContextAccessor IResult RequestDelegate Results StatusCodes TypedResults",
    "Microsoft.AspNetCore.Mvc" ->
      "ActionResult ApiController Controller ControllerBase FromBody FromForm FromHeader FromQuery FromRoute FromServices HttpDelete HttpGet HttpPatch HttpPost HttpPut IActionResult ProblemDetails ProducesResponseType Route",
    "Microsoft.AspNetCore.Components" ->
      "ComponentBase EventCallback Inject NavigationManager Parameter RenderFragment",
    "Microsoft.AspNetCore.Mvc.Testing" -> "WebApplicationFactory",
    "Microsoft.AspNetCore.SignalR" -> "Hub IHubContext",
    "Microsoft.EntityFrameworkCore" ->
      "DbContext DbContextOptions DbContextOptionsBuilder DbSet EntityState IEntityTypeConfiguration ModelBuilder",
    "Microsoft.EntityFrameworkCore.Metadata.Builders" -> "EntityTypeBuilder",
    "Microsoft.EntityFrameworkCore.Migrations" -> "Migration MigrationBuilder",
    "Microsoft.Extensions.Caching.Memory" -> "IMemoryCache MemoryCacheEntryOptions",
    "Microsoft.Extensions.Configuration" -> "ConfigurationBuilder IConfiguration IConfigurationSection",
    "Microsoft.Extensions.DependencyInjection" ->
      "IServiceCollection IServiceScope IServiceScopeFactory ServiceCollection ServiceLifetime ServiceProvider",
    "Microsoft.Extensions.Hosting" -> "BackgroundService Host IHost IHostedService",
    "Microsoft.Extensions.Logging" -> "ILogger ILoggerFactory LogLevel LoggerFactory LoggerMessage",
    "Microsoft.Extensions.Options" -> "IOptions IOptionsMonitor IOptionsSnapshot Options",
    "Microsoft.VisualStudio.TestTools.UnitTesting" -> "DataRow TestClass TestInitialize TestMethod",
    "NUnit.Framework" -> "SetUp TearDown TestCase TestFixture",
    "Xunit" -> "ClassData Fact IAsyncLifetime IClassFixture InlineData MemberData Theory"
  ).flatMap((space, names) => names.split(' ').map(space + "." + _))
