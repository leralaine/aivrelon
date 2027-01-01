package forge

import javafx.application.Platform
import javafx.scene.{Node, SnapshotParameters}
import javafx.scene.control.{ButtonBase, TextInputControl}
import javafx.scene.image.WritableImage
import javafx.scene.paint.Color
import javafx.scene.transform.Transform
import javafx.stage.{PopupWindow, Stage, Window}
import java.nio.file.{Files, Path}
import java.util.prefs.Preferences
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** The pictures of the front pages (`docs/screenshots`), drawn by the window itself on a made-up project: a coffee shop
  * whose author is "Aurora Team". Skipped unless AIVRELON_SHOTS names a folder:
  * `AIVRELON_SHOTS=$PWD/docs/screenshots scripts/check.sh ShowcaseShots`. AIVRELON_SHOTS_THEME picks the theme of the
  * full IDE (Prism by default). The three buttons of a Mac window are not in the scene and are painted on.
  */
class ShowcaseShotsTest extends UiSuite:
  private var ide: ForgeIde = scala.compiletime.uninitialized
  private var folder: Path = scala.compiletime.uninitialized
  private val out = Path.of(sys.env.getOrElse("AIVRELON_SHOTS", "/nonexistent"))
  private val look = Path.of(sys.env.getOrElse("AIVRELON_LOOK", "/nonexistent"))
  private val theme = sys.env.getOrElse("AIVRELON_SHOTS_THEME", "Prism")
  private val node = "aivrelon-shots-" + ProcessHandle.current.pid

  private def files = Map(
    "src/main/java/shop/order/Order.java" ->
      """package shop.order;
        |
        |import jakarta.persistence.*;
        |import java.math.BigDecimal;
        |import java.util.ArrayList;
        |import java.util.List;
        |
        |/** An order of one customer. Items are loaded only when somebody asks for them. */
        |@Entity
        |@Table(name = "orders")
        |public class Order {
        |
        |    @Id
        |    @GeneratedValue
        |    private Long id;
        |
        |    private String customer;
        |
        |    @OneToMany(mappedBy = "order", fetch = FetchType.LAZY, cascade = CascadeType.ALL)
        |    private final List<OrderItem> items = new ArrayList<>();
        |
        |    public String getCustomer() {
        |        return customer;
        |    }
        |
        |    public List<OrderItem> getItems() {
        |        return items;
        |    }
        |
        |    public BigDecimal total() {
        |        return items.stream()
        |                .map(OrderItem::price)
        |                .reduce(BigDecimal.ZERO, BigDecimal::add);
        |    }
        |}
        |""".stripMargin,
    "src/main/java/shop/order/OrderItem.java" ->
      """package shop.order;
        |
        |import jakarta.persistence.*;
        |import java.math.BigDecimal;
        |
        |@Entity
        |public class OrderItem {
        |
        |    @Id
        |    @GeneratedValue
        |    private Long id;
        |
        |    @ManyToOne(fetch = FetchType.LAZY)
        |    private Order order;
        |
        |    private String title;
        |
        |    private BigDecimal price;
        |
        |    public String title() {
        |        return title;
        |    }
        |
        |    public BigDecimal price() {
        |        return price;
        |    }
        |}
        |""".stripMargin,
    "src/main/java/shop/order/OrderRepository.java" ->
      """package shop.order;
        |
        |import java.util.List;
        |import org.springframework.data.jpa.repository.JpaRepository;
        |
        |public interface OrderRepository extends JpaRepository<Order, Long> {
        |
        |    List<Order> findByCustomer(String customer);
        |}
        |""".stripMargin,
    "src/main/java/shop/order/ReportService.java" ->
      """package shop.order;
        |
        |import java.math.BigDecimal;
        |import java.util.List;
        |import org.springframework.stereotype.Service;
        |
        |/** Short reports for the shop owner. */
        |@Service
        |public class ReportService {
        |
        |    private final OrderRepository orders;
        |
        |    public ReportService(OrderRepository orders) {
        |        this.orders = orders;
        |    }
        |
        |    public BigDecimal spentBy(String customer) {
        |        return orders.findByCustomer(customer).stream()
        |                .map(Order::total)
        |                .reduce(BigDecimal.ZERO, BigDecimal::add);
        |    }
        |
        |    public List<String> titlesFor(String customer) {
        |        return orders.findByCustomer(customer).stream()
        |                .flatMap(order -> order.getItems().stream())
        |                .map(OrderItem::title)
        |                .distinct()
        |                .sorted()
        |                .toList();
        |    }
        |}
        |""".stripMargin,
    "src/main/java/shop/catalog/ProductRepository.java" ->
      """package shop.catalog;
        |
        |import java.math.BigDecimal;
        |import java.util.List;
        |import org.springframework.data.jdbc.repository.query.Query;
        |import org.springframework.data.repository.Repository;
        |
        |/** The beans on the shelf, most precious first. */
        |public interface ProductRepository extends Repository<Product, Long> {
        |
        |    record Product(Long id, String title, String origin, BigDecimal price, int stock) {}
        |
        |    @Query(TEXT
        |            select id, title, origin, price, stock
        |            from product
        |            order by price desc
        |            TEXT)
        |    List<Product> byPrice();
        |
        |    @Query("select * from product where stock < :least order by stock")
        |    List<Product> runningLow(int least);
        |}
        |""".stripMargin.replace("TEXT", "\"" * 3),
    "src/main/resources/application.properties" -> "spring.jpa.open-in-view=false\n",
    "scripts/forecast.py" ->
      """from dataclasses import dataclass
        |from statistics import mean
        |
        |
        |@dataclass(frozen=True)
        |class Day:
        |    name: str
        |    orders: int
        |
        |
        |def forecast(history: list[Day], window: int = 3) -> float:
        |    "A moving average of the last few days."
        |    recent = history[-window:]
        |    return mean(day.orders for day in recent)
        |
        |
        |week = [
        |    Day("Mon", 42),
        |    Day("Tue", 57),
        |    Day("Wed", 61),
        |    Day("Thu", 58),
        |    Day("Fri", 73),
        |]
        |
        |print(f"Expected tomorrow: {forecast(week):.0f} orders")
        |""".stripMargin,
    "NOTES.md" ->
      """# Aurora Shop
        |
        |A small coffee shop that sells beans online.
        |
        |## This week
        |
        |- [x] Orders keep their items
        |- [x] A report of what a customer spent
        |- [ ] Forecast tomorrow's orders
        |- [ ] Send the receipt by email
        |
        |## How to run
        |
        |    ./gradlew bootRun
        |""".stripMargin,
    "build.gradle" -> "plugins {\n    id 'java'\n    id 'org.springframework.boot' version '4.2.1'\n}\n"
  )

  private def run(command: String*): Unit = runAt(Map.empty, command*)
  private def runAt(env: Map[String, String], command: String*): Unit =
    val builder = ProcessBuilder(command*).directory(folder.toFile).inheritIO()
    env.foreach((key, value) => builder.environment().put(key, value))
    val process = builder.start()
    assert(process.waitFor() == 0, command.mkString(" "))

  override def beforeAll(): Unit =
    if Files.isDirectory(out) || Files.isDirectory(look) then
      Try(Platform.startup(() => ()))
      Platform.setImplicitExit(false)
      folder = Files.createDirectory(Files.createTempDirectory("aivrelon-shots").toRealPath().resolve("aurora-shop"))
      files.foreach { (name, text) =>
        val file = folder.resolve(name)
        Files.createDirectories(file.getParent)
        Files.writeString(file, text)
      }
      run(
        "sqlite3",
        "shop.db",
        "create table product(id integer primary key, title text, origin text, price real, stock integer);" +
          "insert into product(title,origin,price,stock) values('Morning Blend','Colombia',12.5,40),('Ethiopia Guji','Ethiopia',16.0,18)," +
          "('Night Owl Decaf','Peru',13.0,25),('Kenya AA','Kenya',17.5,9),('House Espresso','Brazil',11.0,64);"
      )
      // Three days of work by two made-up people, so the authors of lines and the history have something to say.
      val report = folder.resolve("src/main/java/shop/order/ReportService.java")
      val whole = Files.readString(report)
      val titles = whole.indexOf("\n    public List<String> titlesFor")
      val later = Vector("scripts/forecast.py", "NOTES.md").map(folder.resolve(_))
      val kept = later.map(file => file -> Files.readString(file))
      Files.writeString(report, whole.substring(0, titles) + "}\n")
      later.foreach(Files.delete)
      def commit(who: String, mail: String, day: String, title: String) =
        val when = s"2026-12-$day 10:30:00 +0000"
        run("git", "add", "-A")
        runAt(
          Map("GIT_AUTHOR_DATE" -> when, "GIT_COMMITTER_DATE" -> when),
          "git",
          "-c",
          s"user.name=$who",
          "-c",
          s"user.email=$mail",
          "commit",
          "-q",
          "-m",
          title
        )
      run("git", "init", "-q", "-b", "main")
      commit("Aurora Team", "team@aurora.example", "14", "Orders, items and what a customer spent")
      Files.writeString(report, whole)
      commit("Mika Lund", "mika@aurora.example", "21", "List what a customer bought")
      kept.foreach((file, text) => Files.writeString(file, text))
      commit("Aurora Team", "team@aurora.example", "28", "Forecast tomorrow's orders")
      val home = Files.createTempDirectory("aivrelon-home").toRealPath().toString
      System.setProperty("user.home", home)
      System.setProperty("aivrelon.prefs", node)
      val prefs = Preferences.userRoot().node(node)
      prefs.node("session").put("project", folder.toString)
      prefs.putBoolean("updates.automatic", false)
      // The tree wide enough for the names of the shop.
      prefs.putDouble("dock.project", 290)
      on {
        watchWindows()
        ide = ForgeIde()
        stage = Stage()
        stage.setOpacity(0)
        ide.start(stage)
      }
      waitFor("the project is opened")(ide.project.nonEmpty)

  override def afterAll(): Unit =
    if ide != null then
      Try(on(ide.shutdown()))
      super.afterAll()
      Try(Preferences.userRoot().node(node).removeNode())

  private def pause(millis: Int = 900): Unit = Thread.sleep(millis)
  private def console(shown: Boolean): Unit = on(ide.bottomTabs.setVisible(shown))

  private def open(name: String): Unit =
    on(ide.openFile(ide.project.get.at(folder.resolve(name)).fold(reason => fail(reason), identity)))
    waitFor(name)(ide.codeArea.getText.nonEmpty)

  private def expand(): Unit =
    def walk(item: javafx.scene.control.TreeItem[String]): Unit =
      if !item.isLeaf && !item.getValue.startsWith(".") then
        item.setExpanded(true)
        item.getChildren.asScala.toVector.foreach(walk)
    walk(ide.fileTree.getRoot)

  private def picture(window: Window): WritableImage =
    val params = SnapshotParameters()
    params.setTransform(Transform.scale(2, 2))
    params.setFill(Color.TRANSPARENT)
    window.getScene.getRoot.snapshot(params, null)

  private def awt(image: WritableImage): java.awt.image.BufferedImage =
    val (w, h) = (image.getWidth.toInt, image.getHeight.toInt)
    val pixels = new Array[Int](w * h)
    image.getPixelReader.getPixels(0, 0, w, h, javafx.scene.image.PixelFormat.getIntArgbInstance, pixels, 0, w)
    val made = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
    made.setRGB(0, 0, w, h, pixels, 0, w)
    made

  private def shot(name: String, to: Path = out): Unit =
    pause()
    val (scene, popups, (sceneWidth, sceneHeight)) = on {
      ide.codeArea.requestFocus()
      stage.getScene.getRoot.applyCss()
      stage.getScene.getRoot.layout()
      val shown = Window.getWindows.asScala.collect { case popup: PopupWindow if popup.isShowing => popup }.toVector
      val placed = shown.map { popup =>
        val x = (popup.getX + popup.getScene.getX - stage.getX - stage.getScene.getX) * 2
        val y = (popup.getY + popup.getScene.getY - stage.getY - stage.getScene.getY) * 2
        (picture(popup), x.toInt, y.toInt)
      }
      (picture(stage), placed, (stage.getScene.getWidth, stage.getScene.getHeight))
    }
    // A part laid out past the window (a hidden one) made the picture larger than the window: it is cut to the window.
    val whole = awt(scene)
    val base =
      whole.getSubimage(0, 0, (sceneWidth * 2).toInt.min(whole.getWidth), (sceneHeight * 2).toInt.min(whole.getHeight))
    val (w, h) = (base.getWidth, base.getHeight)
    val drawn = base.createGraphics()
    drawn.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
    popups.foreach((image, x, y) => drawn.drawImage(awt(image), x, y, null))
    // The three window buttons belong to macOS and are not in the picture of the scene.
    Vector("#ff5f57", "#febc2e", "#28c840").zipWithIndex.foreach { (colour, i) =>
      drawn.setColor(java.awt.Color.decode(colour))
      drawn.fill(java.awt.geom.Ellipse2D.Double(36 + i * 40, 40, 24, 24))
    }
    drawn.dispose()
    // The corners of a Mac window are round; the rest of the picture stays clear.
    val out = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
    val round = out.createGraphics()
    round.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
    round.setPaint(java.awt.TexturePaint(base, java.awt.geom.Rectangle2D.Double(0, 0, w, h)))
    round.fill(java.awt.geom.RoundRectangle2D.Double(0, 0, w, h, 48, 48))
    round.dispose()
    javax.imageio.ImageIO.write(out, "png", to.resolve(name + ".png").toFile)

  test("pictures") {
    assume(Files.isDirectory(out), "set AIVRELON_SHOTS to a folder")
    System.setProperty("java.awt.headless", "true")
    on {
      stage.setX(0); stage.setY(30)
      stage.setWidth(1280); stage.setHeight(800)
      ide.state.performance.set(PerformanceMode.Full.title)
      ide.state.theme.set(theme)
      ide.state.languages.values.foreach(_.set(true))
      // The line that offers Java Code Help is for this computer, not for the picture.
      ide.helpLater += Language.Java
      if ide.rightPanel.isVisible then ide.toggleAi()
    }
    pause(1500)

    // 1. The analyzer sees lazy loading that will fail.
    open("src/main/java/shop/order/ReportService.java")
    on(expand())
    on(ide.analysis.now())
    waitFor("problems")(ide.diagnostics.nonEmpty || ide.analyzerProblems.nonEmpty)
    on(ide.showConsole("Problems"))
    shot("full-analyzer")

    // 2. Completion while typing.
    open("src/main/java/shop/order/Order.java")
    on {
      val area = ide.codeArea
      val at = area.getText.indexOf("    public BigDecimal total()")
      area.insertText(at, "    public List<String> titles() {\n        return Li;\n    }\n\n")
      area.moveTo(at + "    public List<String> titles() {\n        return Li".length)
      area.requestFocus()
      area.requestFollowCaret()
    }
    pause()
    on(ide.showCompletions())
    pause()
    on {
      Window.getWindows.asScala.collect { case popup: PopupWindow => popup }.foreach(_.setOpacity(0))
    }
    console(false)
    shot("full-completion")
    console(true)
    on {
      ide.completionList.hide()
      val area = ide.codeArea
      val at = area.getText.indexOf("    public List<String> titles()")
      area.deleteText(at, area.getText.indexOf("    public BigDecimal total()"))
    }

    // 3. Database without leaving the editor.
    open("src/main/java/shop/catalog/ProductRepository.java")
    on(ide.showSide("database"))
    pause(2500)
    on {
      val fields = nodes(ide.sideContent).collect { case field: TextInputControl => field }
      nodes(ide.sideContent).collect { case box: javafx.scene.control.ComboBox[?] => box }
        .filter(box => box.getValue == null && !box.getItems.isEmpty)
        .foreach(_.getSelectionModel.selectFirst())
      fields.headOption.foreach(_.setText("select title, origin, price, stock\nfrom product\norder by price desc"))
      nodes(ide.sideContent).collectFirst { case b: ButtonBase if b.getText == "Run Query" => b }.foreach(_.fire())
    }
    pause(2500)
    console(false)
    shot("full-database")
    console(true)

    // 4. AI, and what it may see.
    on(ide.showSide("explorer"))
    on(expand())
    open("src/main/java/shop/order/ReportService.java")
    on(ide.showAi())
    on(ide.showConsole("Problems"))
    pause(1500)
    shot("full-ai")
    on(ide.toggleAi())

    // 5. Git: what changed, and who changed each line.
    on {
      val area = ide.codeArea
      val at = area.getText.indexOf("    public BigDecimal spentBy")
      area.insertText(at, "    /** Everything this customer has ever paid. */\n")
      ide.project.get.modified.foreach(_ => ())
    }
    on(ide.saveAll())
    pause()
    on(ide.showSide("vcs"))
    on(ide.toggleAnnotations())
    waitFor("the authors of the lines")(ide.authors._2.nonEmpty)
    on(ide.showConsole("Git"))
    waitFor("the history")(
      nodes(ide.bottomTabs).exists {
        case list: javafx.scene.control.ListView[?] => list.getItems.asScala.exists(_.toString.contains("Forecast"))
        case _                                      => false
      }
    )
    on {
      // The newest commit shows what it changed, and the lines of the second author are in sight.
      nodes(ide.bottomTabs).collectFirst {
        case list: javafx.scene.control.ListView[?] if list.getItems.asScala.exists(_.toString.contains("Forecast")) =>
          list
      }.foreach(_.getSelectionModel.select(1))
      ide.codeArea.showParagraphAtTop(12)
    }
    pause(1500)
    on(ide.codeArea.showParagraphAtTop(12))
    shot("full-git")
    on(ide.toggleAnnotations())

    // 6. The light version: just the file and the text.
    on(ide.showSide("explorer"))
    on {
      ide.state.performance.set(PerformanceMode.Notepad.title)
      ide.state.theme.set("Light")
    }
    pause(1500)
    open("scripts/forecast.py")
    on(expand())
    console(false)
    shot("notepad-python")
  }

  /** The parts aivrelon-137 changed, to be looked at rather than shown on the front pages: the find bar, Replace, Go to
    * Line and the rail, in a dark and a light theme and at the least window. Skipped unless AIVRELON_LOOK names a
    * folder.
    */
  test("the look of the find bar, Go to Line and the rail") {
    assume(Files.isDirectory(look), "set AIVRELON_LOOK to a folder")
    System.setProperty("java.awt.headless", "true")
    for (themeName, width, height) <- Vector(("Prism", 1280, 800), ("Light", 1280, 800), ("Prism", 1100, 700)) do
      val tag = s"${themeName.toLowerCase}-$width"
      on {
        stage.setX(0); stage.setY(30)
        stage.setWidth(width); stage.setHeight(height)
        ide.state.performance.set(PerformanceMode.Full.title)
        ide.state.theme.set(themeName)
        ide.helpLater += Language.Java
        if ide.rightPanel.isVisible then ide.toggleAi()
        ide.showSide("explorer")
      }
      pause(1500)
      open("src/main/java/shop/order/Order.java")
      on(ide.codeArea.moveTo(0))
      val bar = on(ide.findBar)
      on {
        bar.open(bar.Mode.Find, "items")
        bar.matchCase.setSelected(true)
      }
      shot(s"find-$tag", look)
      on(bar.open(bar.Mode.Replace, "items"))
      on(bar.replacement.setText("lines"))
      shot(s"replace-$tag", look)
      on {
        bar.matchCase.setSelected(false)
        bar.open(bar.Mode.Line)
      }
      shot(s"line-$tag", look)
      on(bar.query.setText("100"))
      on(javafx.event.Event.fireEvent(
        bar.query,
        javafx.scene.input.KeyEvent(
          javafx.scene.input.KeyEvent.KEY_PRESSED,
          "",
          "",
          javafx.scene.input.KeyCode.ENTER,
          false,
          false,
          false,
          false
        )
      ))
      shot(s"line-past-end-$tag", look)
  }
