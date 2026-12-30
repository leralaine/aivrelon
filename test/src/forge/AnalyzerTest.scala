package forge

class AnalyzerTest extends munit.FunSuite:
  private def java(name: String, text: String) = Analyzer.Source(name, Language.Java, text)
  // The unused names of these small samples are not what is tested here; ReportTest looks at them.
  private def found(files: Analyzer.Source*) =
    Analyzer.find(files.toVector).filterNot(d => Inspections.of(d).exists(_.id.startsWith("unused"))).map(d =>
      d.line -> d.message
    )
  private val order = java(
    "Order.java",
    """@Entity
public class Order {
  @Id Long id;
  @OneToMany(mappedBy = "order")
  private List<Item> items;
  @ManyToOne(fetch = FetchType.LAZY)
  private Customer customer;
  public List<Item> getItems() { return items; }
}
"""
  )

  test("lazy loading outside a transaction is reported, inside it is not") {
    val service = java(
      "OrderService.java",
      """public class OrderService {
  public int count(Order order) {
    return order.getItems().size();
  }
  @Transactional
  public int safe(Order order) {
    return order.getItems().size();
  }
  public void loop(List<Order> orders) {
    for (Order one : orders) print(one.getCustomer().getName());
  }
  public long id(Order order) { return order.getCustomer().getId(); }
  public int fresh() { Order made = new Order(); return made.getItems().size(); }
  public void load(Long key) {
    var one = orderRepository.findById(key).orElseThrow();
    one.getItems().clear();
  }
}
"""
    )
    assertEquals(found(order, service).map(_._1), Vector(3, 10, 16))
    assert(found(order, service).head._2.contains("Order.items"))
    val controller =
      java("Api.java", "@RestController\nclass Api {\n  public Order one() { return service.one(); }\n}\n")
    assert(found(order, controller).exists(_._2.contains("JSON")))
  }
  test("resources that stay open and collections that only grow") {
    val code = java(
      "Files.java",
      """class A {
  static final Map<String, Object> SEEN = new HashMap<>();
  void bad(String path) throws Exception {
    BufferedReader reader = new BufferedReader(new FileReader(path));
    SEEN.put(path, reader.readLine());
  }
  void good(String path) throws Exception {
    try (BufferedReader reader = new BufferedReader(new FileReader(path))) { reader.readLine(); }
    Scanner keys = new Scanner(System.in);
    InputStream in = new FileInputStream(path);
    in.close();
  }
  InputStream handed(String path) throws Exception { InputStream in = new FileInputStream(path); return in; }
}
"""
    )
    assertEquals(found(code).map(_._1), Vector(2, 4))
  }
  test("transactions that Spring does not see, strings and lost errors") {
    val code = java(
      "B.java",
      """class B {
  @Transactional private void hidden() {}
  public void outer() { save(); }
  @Transactional public void save() {}
  boolean same(String a) { return a == "x"; }
  void quiet() { try { log(); } catch (Exception e) {} }
  void meant() { try { log(); } catch (Exception e) { /* nothing to do */ } }
  String text = "a == \"b\" new FileInputStream(";
}
"""
    )
    assertEquals(found(code).map(_._1), Vector(2, 3, 5, 6))
  }
  test("Kotlin, Python and JavaScript have their own traps") {
    val entity = Analyzer.Source(
      "Post.kt",
      Language.Kotlin,
      "@Entity\nclass Post(\n  @OneToMany var comments: MutableList<Comment> = mutableListOf()\n)\n"
    )
    val use = Analyzer.Source(
      "Feed.kt",
      Language.Kotlin,
      "class Feed {\n  fun show(post: Post) {\n    println(post.comments.size)\n  }\n}\n"
    )
    assertEquals(found(entity, use).map(_._1), Vector(3))
    assertEquals(
      found(Analyzer.Source("a.py", Language.Python, "f = open('a')\nprint(f.read())\n")).map(_._1),
      Vector(1)
    )
    assertEquals(found(Analyzer.Source("a.js", Language.JavaScript, "setInterval(tick, 100);\n")).map(_._1), Vector(1))
    assertEquals(
      found(Analyzer.Source("b.js", Language.JavaScript, "const t = setInterval(tick, 100);\nclearInterval(t);\n")),
      Vector.empty
    )
  }
