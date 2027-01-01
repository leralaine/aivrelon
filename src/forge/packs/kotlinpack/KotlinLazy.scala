package forge
package packs.kotlinpack

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.*
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** What [[JavaLazy]] does for Java, for Kotlin: the parser of its compiler reads the files and every function is walked
  * the way it would run. It does not follow every branch, and it knows nothing of code outside the Kotlin files of the
  * project.
  */
object KotlinLazy:
  /** None when there is no entity among the files or they cannot be read: then the simpler check of the text is used.
    */
  def find(files: Vector[Analyzer.Source], openInView: Boolean = false): Option[Vector[Diagnostic]] =
    if files.isEmpty then None
    else
      Try {
        val walk = Walk(
          KotlinParser.parseAll(files.map(file => file.name -> file.text)).zip(files).map((tree, file) =>
            (tree, file.copy(text = file.text.replace("\r\n", "\n")))
          ),
          openInView
        )
        Option.when(walk.hasEntities)(walk.run())
      }.recover { case _: LinkageError => None }.toOption.flatten

  private final case class Link(target: String, lazily: Boolean, many: Boolean, hidden: Boolean)

  /** A function; `owner` is empty for one outside any class. */
  private final case class Method(owner: Option[Type], tree: KtNamedFunction, file: Analyzer.Source):
    val name = Option(tree.getName).getOrElse("")
    val params = tree.getValueParameters.asScala.toVector

  /** A property of a class: of the primary constructor or of the body. */
  private final case class Field(
    name: String,
    declared: String,
    initializer: KtExpression,
    getter: KtExpression,
    marks: Map[String, KtAnnotationEntry]
  )

  private final class Type(val tree: KtClassOrObject, val file: Analyzer.Source):
    val name = Option(tree.getName).getOrElse("")
    val isInterface = tree match
      case kind: KtClass => kind.isInterface
      case _             => false
    val marks = annotations(tree.getAnnotationEntries)
    val parents =
      tree.getSuperTypeListEntries.asScala.toVector.flatMap(entry => Option(entry.getTypeReference).map(_.getText))
    private val members: Vector[KtDeclaration] = tree.getDeclarations.asScala.toVector.flatMap {
      case companion: KtObjectDeclaration if companion.isCompanion => companion.getDeclarations.asScala.toVector
      case other                                                   => Vector(other)
    }
    val fields: Map[String, Field] =
      (tree.getPrimaryConstructorParameters.asScala.toVector.filter(_.hasValOrVar).map(p =>
        Field(p.getName, typeName(p.getTypeReference), p.getDefaultValue, null, annotations(p.getAnnotationEntries))
      ) ++
        members.collect { case p: KtProperty =>
          Field(
            p.getName,
            typeName(p.getTypeReference),
            p.getInitializer,
            Option(p.getGetter).map(_.getBodyExpression).orNull,
            annotations(p.getAnnotationEntries)
          )
        }).map(field => field.name -> field).toMap
    val methods: Vector[Method] = members.collect { case f: KtNamedFunction => Method(Some(this), f, file) }

  /** One loaded row. A link that is in `loaded` is in memory. */
  private final class Row(val entity: String, val path: String, val root: String):
    val loaded = mutable.Map.empty[String, Row]

  private enum Value:
    /** An entity, or many of them. `waiting` is set while Hibernate has not read it yet. */
    case Ref(row: Row, many: Boolean, waiting: Option[(Row, String)] = None)
    case Repo(repository: Option[Type], entity: String)
    case Bean(kind: Type)
    case Template
    case Query(row: Row)

    /** A Specification: what its `root.fetch(…)` loads together with the rows. */
    case Spec(paths: Vector[String])

    /** An entity graph built in code; `prefix` is set for a subgraph. */
    case Graph(paths: mutable.LinkedHashSet[String], prefix: String)
    case Other
  import Value.*

  private val manyTypes = Set(
    "List",
    "MutableList",
    "Set",
    "MutableSet",
    "Collection",
    "MutableCollection",
    "Iterable",
    "Page",
    "Slice",
    "Stream",
    "Sequence",
    "Array",
    "Window",
    "SortedSet",
    "Map",
    "MutableMap"
  )

  private def annotations(list: java.util.List[KtAnnotationEntry]): Map[String, KtAnnotationEntry] =
    list.asScala.flatMap(entry => Option(entry.getShortName).map(_.asString -> entry)).toMap

  /** The arguments of an annotation by name; the one without a name is "value". */
  private def arguments(annotation: KtAnnotationEntry): Map[String, KtExpression] =
    annotation.getValueArguments.asScala.toVector.flatMap(argument =>
      Option(argument.getArgumentExpression).map(e =>
        Option(argument.getArgumentName).map(_.getAsName.asString).getOrElse("value") -> e
      )
    ).toMap

  private def strings(tree: KtExpression): Vector[String] = tree match
    case null                             => Vector.empty
    case text: KtStringTemplateExpression => Vector(text.getEntries.map(entry =>
        if entry.isInstanceOf[KtStringTemplateEntryWithExpression] then " " else entry.getText
      ).mkString)
    case list: KtCollectionLiteralExpression => list.getInnerExpressions.asScala.toVector.flatMap(strings)
    case joined: KtBinaryExpression => Vector(strings(joined.getLeft).mkString + strings(joined.getRight).mkString)
    case call: KtCallExpression     =>
      call.getValueArguments.asScala.toVector.flatMap(a => strings(a.getArgumentExpression))
    // "…".trimIndent()
    case qualified: KtQualifiedExpression => strings(qualified.getReceiverExpression)
    case _                                => Vector.empty

  private def typeName(reference: KtTypeReference): String = Option(reference).map(_.getText).getOrElse("")

  /** The raw name of a type and the names inside its angle brackets. */
  private def shape(text: String): (String, Vector[String]) =
    val names =
      """[\w.]+""".r.findAllIn(text.replaceAll("@[\\w:]+(\\([^)]*\\))?\\s*", "")).map(_.split('.').last).toVector
    (names.headOption.getOrElse(""), names.drop(1))

  /** The paths that a JPQL query loads with JOIN FETCH, such as "items" and "items.product". */
  private def fetched(query: String): Vector[String] =
    val from = """(?i)\bfrom\s+\w+\s+(?:as\s+)?(\w+)""".r.findFirstMatchIn(query).map(_.group(1))
    var aliases = from.map(_ -> "").toMap
    """(?i)\bjoin\s+(fetch\s+)?(\w+)\.([\w.]+)(?:\s+(?:as\s+)?(?!(?:where|join|left|right|inner|on|order|group)\b)(\w+))?""".r.findAllMatchIn(
      query
    ).flatMap { found =>
      val prefix = aliases.getOrElse(found.group(2), "")
      val path = if prefix.isEmpty then found.group(3) else prefix + "." + found.group(3)
      Option(found.group(4)).foreach(alias => aliases += alias -> path)
      Option.when(found.group(1) != null)(path)
    }.toVector

  private def join(path: String, part: String) = if path.isEmpty then part else path + "." + part

  private final class Walk(units: Vector[(KtFile, Analyzer.Source)], openInView: Boolean):
    private val types: Vector[Type] = units.flatMap((tree, file) =>
      KotlinParser.all(tree).collect { case kind: KtClassOrObject if kind.getName != null => Type(kind, file) }.toVector
    )
    private val byName: Map[String, Type] = types.map(kind => kind.name -> kind).toMap
    private val topLevel: Vector[Method] = units.flatMap((tree, file) =>
      tree.getDeclarations.asScala.collect { case f: KtNamedFunction => Method(None, f, file) }
    )

    // ---- what is an entity ----

    private val entities: Set[String] = types.filter(_.marks.contains("Entity")).map(_.name).toSet
    def hasEntities = entities.nonEmpty

    private def family(name: String): Vector[Type] =
      byName.get(name).toVector.flatMap(kind =>
        kind +: kind.parents.flatMap(parent => family(shape(parent)._1).filter(_ != kind))
      )

    private val links: Map[String, Map[String, Link]] = entities.map { entity =>
      entity -> family(entity).reverse.flatMap(_.fields.values.flatMap { field =>
        Vector("OneToMany", "ManyToMany", "ElementCollection", "ManyToOne", "OneToOne").find(field.marks.contains).map {
          relation =>
            val told = arguments(field.marks(relation))
            val settings = told.get("fetch").map(_.getText).getOrElse("")
            val many = !relation.endsWith("ToOne")
            val (raw, inside) = shape(field.declared)
            val target = told.get("targetEntity").map(_.getText.takeWhile(_ != ':')).getOrElse(if many then
              inside.lastOption.getOrElse("")
            else raw)
            field.name -> Link(
              target,
              if many then !settings.endsWith("EAGER") else settings.endsWith("LAZY"),
              many,
              field.marks.contains("JsonIgnore") || field.marks.contains("JsonBackReference")
            )
        }
      }).toMap
    }.toMap

    /** Repositories of Spring Data: the interface and the entity it answers with. */
    private val repositories: Map[String, String] = types.filter(_.isInterface).flatMap { kind =>
      kind.parents.map(shape).collectFirst {
        case (parent, first +: _) if parent.endsWith("Repository") && entities(first) => kind.name -> first
      }
    }.toMap

    private val namedGraphs: Map[String, Vector[String]] = units.flatMap((tree, _) =>
      KotlinParser.all(tree).flatMap {
        case entry: KtAnnotationEntry if Option(entry.getShortName).exists(_.asString == "NamedEntityGraph") =>
          named(entry.getValueArguments.asScala.toVector.flatMap(a =>
            Option(a.getArgumentName).map(_.getAsName.asString -> a.getArgumentExpression)
          ).toMap)
        // NamedEntityGraph(…) inside @NamedEntityGraphs is written as a call.
        case call: KtCallExpression if Option(call.getCalleeExpression).exists(_.getText == "NamedEntityGraph") =>
          named(call.getValueArguments.asScala.toVector.flatMap(a =>
            Option(a.getArgumentName).map(_.getAsName.asString -> a.getArgumentExpression)
          ).toMap)
        case _ => None
      }
    ).toMap

    private def named(values: Map[String, KtExpression]): Option[(String, Vector[String])] =
      val paths = """NamedAttributeNode\s*\(\s*(?:value\s*=\s*)?"(\w+)"""".r.findAllMatchIn(
        values.get("attributeNodes").map(_.getText).getOrElse("")
      ).map(_.group(1)).toVector
      values.get("name").flatMap(strings(_).headOption).map(_ -> paths)

    private def row(entity: String, paths: Vector[String] = Vector.empty): Row =
      val top = Row(entity, "", entity)
      load(top, paths)
      top
    private def load(top: Row, paths: Iterable[String]): Unit =
      paths.foreach(path =>
        path.split('.').foldLeft(Option(top)) { (at, part) =>
          at.flatMap(current =>
            links.get(current.entity).flatMap(_.get(part)).map(link =>
              current.loaded.getOrElseUpdate(part, Row(link.target, join(current.path, part), current.root))
            )
          )
        }
      )

    private def callee(call: KtCallExpression): String = Option(call.getCalleeExpression).map(_.getText).getOrElse("")
    private def argumentsOf(call: KtCallExpression): Vector[KtExpression] =
      call.getValueArguments.asScala.toVector.flatMap(a => Option(a.getArgumentExpression))
    private def isFunction(tree: KtExpression) = tree.isInstanceOf[KtLambdaExpression] ||
      tree.isInstanceOf[KtCallableReferenceExpression]

    /** What the `fetch` calls of a criteria lambda load: root.fetch<Any, Any>("items"). A `join` loads nothing. */
    private def criteria(body: PsiElement): Vector[String] =
      val found = mutable.LinkedHashSet.empty[String]
      val aliases = mutable.Map.empty[String, String]
      def path(tree: KtExpression): Option[String] = tree match
        case qualified: KtQualifiedExpression =>
          qualified.getSelectorExpression match
            case call: KtCallExpression if callee(call) == "fetch" && argumentsOf(call).nonEmpty =>
              val part = argumentsOf(call).head match
                case text: KtStringTemplateExpression => strings(text).mkString
                // The metamodel: Order_.items
                case other => other.getText.split('.').last
              Some(join(path(qualified.getReceiverExpression).getOrElse(""), part))
            case _ => None
        case cast: KtBinaryExpressionWithTypeRHS => path(cast.getLeft)
        case name: KtNameReferenceExpression     => aliases.get(name.getReferencedName)
        case _                                   => None
      KotlinParser.all(body).foreach {
        case property: KtProperty             => path(property.getInitializer).foreach(aliases(property.getName) = _)
        case qualified: KtQualifiedExpression => path(qualified).foreach(found += _)
        case _                                =>
      }
      found.toVector
    private def specs(values: Vector[Value]): Vector[String] =
      values.flatMap { case Spec(paths) => paths; case _ => Vector.empty }

    // ---- transactions and beans ----

    private def opens(marks: Map[String, KtAnnotationEntry]): Boolean =
      marks.get("Transactional").exists(a =>
        !arguments(a).get("propagation").map(_.getText).exists(p => p.endsWith("NOT_SUPPORTED") || p.endsWith("NEVER"))
      )
    private def transactional(method: Method): Boolean =
      val own = annotations(method.tree.getAnnotationEntries)
      if own.contains("Transactional") then opens(own) else method.owner.exists(owner => opens(owner.marks))

    /** The function that a call on a bean runs: of the class itself, or of a class that implements the interface. */
    private def methodsOf(kind: Type, name: String, count: Int): Vector[Method] =
      val owners =
        if kind.isInterface then types.filter(_.parents.exists(shape(_)._1 == kind.name)) else family(kind.name)
      owners.flatMap(_.methods).filter(m =>
        m.name == name && m.params.size == count && m.tree.getBodyExpression != null
      ).take(1)

    private val called: Set[String] =
      units.flatMap((tree, _) => KotlinParser.all(tree).collect { case call: KtCallExpression => callee(call) }).toSet

    // ---- the walk ----

    private val found = mutable.LinkedHashMap.empty[(String, Int, String), Diagnostic]

    private final class Frame(
      val method: Method,
      var session: Boolean,
      val self: Option[Row],
      val depth: Int,
      val stack: Set[KtNamedFunction]
    ):
      val names = mutable.Map.empty[String, Value]
      val returned = mutable.ArrayBuffer.empty[(Value, KtExpression)]

      /** The receiver inside `run`, `apply` and `with`: its properties need no name before them. */
      var implicitly: Value = Other

      /** Inside a function of an entity the mistake is where that function was called. */
      var blame = Option.empty[(Frame, PsiElement)]

    private def controller(kind: Type) = kind.marks.contains("Controller") || kind.marks.contains("RestController")
    private lazy val hidden = openInView && types.exists(controller)

    private def report(frame: Frame, at: PsiElement, key: String, message: String, suggestion: String): Unit =
      frame.blame match
        case Some((caller, place)) => report(
            caller,
            place,
            key,
            message.replace(
              s"'${frame.method.name}' has no open transaction",
              s"'${caller.method.name}' has no open transaction"
            ),
            suggestion
          )
        case None => add(frame.method, at, key, message, suggestion)
    private def add(method: Method, at: PsiElement, key: String, message: String, suggestion: String): Unit =
      val text = method.file.text
      val offset = at.getTextRange.getStartOffset
      val line = text.substring(0, offset).count(_ == '\n') + 1
      val column = offset - text.lastIndexOf('\n', offset - 1)
      val note = if hidden && message.startsWith("LazyInitializationException") then
        ". A web request hides it: spring.jpa.open-in-view is on"
      else ""
      found.getOrElseUpdate(
        (method.file.name, line, key),
        Diagnostic(
          line,
          column,
          message + note,
          suggestion,
          None,
          "analyzer",
          warning = true,
          file = Some(method.file.name)
        )
      )

    /** The object is used: inside a transaction Hibernate reads it now, outside it throws. */
    private def touch(value: Value, frame: Frame, at: PsiElement): Value = value match
      case Ref(child, many, Some((parent, field))) =>
        if !frame.session then
          report(
            frame,
            at,
            child.root + "." + child.path,
            s"LazyInitializationException is likely: ${parent.entity}.$field is loaded lazily and is not loaded here, and '${frame.method.name}' has no open transaction",
            s"""Load it with JOIN FETCH or @EntityGraph(attributePaths = ["${child.path}"]), or make '${frame.method.name}' @Transactional"""
          )
        parent.loaded(field) = child
        Ref(child, many)
      case other => other

    private def follow(at: Row, field: String): Option[Value] =
      links.get(at.entity).flatMap(_.get(field)).map { link =>
        at.loaded.get(field) match
          case Some(child) => Ref(child, link.many)
          case None        =>
            val child = Row(link.target, join(at.path, field), at.root)
            if link.lazily then Ref(child, link.many, Some(at -> field))
            else
              at.loaded(field) = child
              Ref(child, link.many)
      }

    private def bean(kind: String): Value =
      if repositories.contains(kind) then Repo(byName.get(kind), repositories(kind))
      else if kind == "TransactionTemplate" || kind == "TransactionOperations" then Template
      else if kind == "Specification" then Spec(Vector.empty)
      else byName.get(kind).filter(t => !entities(t.name)).map(Bean(_)).getOrElse(Other)

    /** A repository that is not among the files is known by its name: orderRepository answers with Order. */
    private def byConvention(name: String): Value =
      entities.find(entity => name.toLowerCase.matches(entity.toLowerCase + "(repository|repo|dao)")).map(Repo(
        None,
        _
      )).getOrElse(Other)

    private def property(kind: Type, name: String, frame: Frame): Option[Value] =
      family(kind.name).flatMap(_.fields.get(name)).headOption.map { field =>
        if field.getter != null then eval(field.getter, frame)
        else
          bean(shape(field.declared)._1) match
            // A Specification or a repository kept in a property without a written type.
            case Spec(_) | Other if field.initializer != null => eval(field.initializer, frame)
            case other                                        => other
      }

    private def variable(name: String, frame: Frame): Value =
      frame.names.getOrElse(
        name, {
          val received = frame.implicitly match
            case Ref(current, false, _) => follow(current, name)
            case _                      => None
          received.orElse(frame.self.flatMap(follow(_, name))).getOrElse {
            frame.method.owner.flatMap(property(_, name, frame)).getOrElse {
              if byName.contains(name) then bean(name) else byConvention(name)
            }
          }
        }
      )

    /** A value of a parameter that is only known by its declared type: it was loaded somewhere else. */
    private def detached(declared: String): Value =
      val (raw, inside) = shape(declared)
      if entities(raw) then Ref(row(raw), many = false)
      else if manyTypes(raw) && inside.lastOption.exists(entities) then Ref(row(inside.last), many = true)
      else bean(raw)

    private def repositoryCall(repo: Repo, name: String, args: Vector[Value]): Value =
      val also = specs(args) ++ args.flatMap { case Graph(paths, _) => paths; case _ => Vector.empty }
      // findAll(Pageable) and findAll(Specification) differ only in the type.
      val declared = repo.repository.toVector.flatMap(_.methods).find(m =>
        m.name == name && m.params.size == args.size &&
          m.params.zip(args).forall((param, value) =>
            (shape(typeName(param.getTypeReference))._1 == "Specification") == value.isInstanceOf[Spec]
          )
      )
      def answer(paths: Vector[String], many: Boolean) = Ref(row(repo.entity, paths ++ also), many)
      declared match
        case Some(method) =>
          val marks = annotations(method.tree.getAnnotationEntries)
          val query = marks.get("Query").map(arguments).getOrElse(Map.empty)
          // A native query is plain SQL: whatever it joins, no link is loaded, and a graph changes nothing.
          val native = marks.contains("NativeQuery") || query.get("nativeQuery").exists(_.getText == "true")
          // Spring refuses such a method when it is called, so nothing comes out of it.
          if native && marks.contains("EntityGraph") then return Other
          val graph = if native then Vector.empty
          else
            marks.get("EntityGraph").toVector.flatMap { annotation =>
              val values = arguments(annotation)
              values.get("attributePaths").toVector.flatMap(strings) ++
                values.get("value").toVector.flatMap(strings).flatMap(namedGraphs.getOrElse(_, Vector.empty))
            }
          val jpql = if native then "" else query.get("value").toVector.flatMap(strings).mkString
          val (raw, inside) = shape(typeName(method.tree.getTypeReference))
          if raw == repo.entity then answer(graph ++ fetched(jpql), many = false)
          else if inside.contains(repo.entity) then answer(graph ++ fetched(jpql), many = manyTypes(raw))
          else Other
        case None =>
          name match
            case "findById" | "findByIdOrNull" | "getById" | "getOne" | "getReferenceById" | "findOne" =>
              answer(Vector.empty, many = false)
            case "findAll" | "findAllById" | "saveAll"      => answer(Vector.empty, many = true)
            case "save" | "saveAndFlush"                    => args.headOption.getOrElse(Other)
            case derived if derived.startsWith("findBy")    => answer(Vector.empty, many = false)
            case derived if derived.startsWith("findAllBy") => answer(Vector.empty, many = true)
            case _                                          => Other

    /** Runs a function with these arguments and gives back what it answers. */
    private def call(
      method: Method,
      args: Vector[Value],
      frame: Frame,
      session: Boolean,
      self: Option[Row],
      blame: Option[PsiElement] = None
    ): Value =
      val body = method.tree.getBodyExpression
      if frame.depth >= 6 || frame.stack(method.tree) || body == null then Other
      else
        val inner = Frame(method, session, self, frame.depth + 1, frame.stack + method.tree)
        inner.blame = blame.map(frame -> _).orElse(frame.blame)
        method.params.zipWithIndex.foreach((param, i) =>
          inner.names(param.getName) =
            args.lift(i).filter(_ != Other).getOrElse(bean(shape(typeName(param.getTypeReference))._1))
        )
        val value = eval(body, inner)
        val answers = if method.tree.hasBlockBody then inner.returned.map(_._1).toVector else Vector(value)
        answers.collectFirst { case value: (Ref | Spec | Graph) => value }.getOrElse(Other)

    /** A lambda gets one value, such as an element of a list; `receiver` is for `run` and `apply`, where it is `this`.
      */
    private def apply(function: KtExpression, value: Value, frame: Frame, receiver: Boolean = false): Value =
      function match
        case lambda: KtLambdaExpression =>
          val before = frame.implicitly
          if receiver then
            frame.implicitly = value
            frame.names("this") = value
          else
            frame.names(lambda.getValueParameters.asScala.headOption.map(_.getName).getOrElse("it")) = value
          try Option(lambda.getBodyExpression).map(eval(_, frame)).getOrElse(Other)
          finally
            frame.implicitly = before
            if receiver then frame.names.remove("this")
        case reference: KtCallableReferenceExpression =>
          member(value, reference.getCallableReference.getText, frame, reference)
        case other =>
          eval(other, frame)
          Other

    /** `value.name` without brackets. */
    private def member(target: Value, name: String, frame: Frame, at: PsiElement): Value = target match
      case Ref(_, false, Some(_)) if name == "id" => Other
      case waiting @ Ref(_, _, Some(_))           => member(touch(waiting, frame, at), name, frame, at)
      case Ref(current, false, _)                 =>
        if name == "id" then Other
        else
          follow(current, name).getOrElse(
            family(current.entity).flatMap(_.fields.get(name)).headOption.filter(_.getter != null).map { field =>
              val owner = family(current.entity).head
              val getter = field.getter.getParent.getParent
              // A computed property runs like a function of the entity: the mistake is where it was read.
              val inner = Frame(frame.method, frame.session, Some(current), frame.depth + 1, frame.stack)
              inner.blame = Some(frame -> at)
              if frame.depth >= 6 || owner.name.isEmpty || getter == null then Other else eval(field.getter, inner)
            }.getOrElse(Other)
          )
      // getContent() of a page and the like are properties in Kotlin.
      case Ref(_, true, _) if name == "content"  => target
      case Bean(kind)                            => property(kind, name, frame).getOrElse(Other)
      case Query(rows) if name == "resultList"   => Ref(rows, many = true)
      case Query(rows) if name == "singleResult" => Ref(rows, many = false)
      case _                                     => Other

    /** `value.name(…)`. `raw` are the arguments as written: lambdas are run when the value is known. */
    private def invoke(
      target: Value,
      name: String,
      args: Vector[Value],
      raw: Vector[KtExpression],
      frame: Frame,
      at: PsiElement
    ): Value =
      def lambdas(value: Value) = raw.filter(isFunction).map(apply(_, value, frame))
      name match
        // The scope functions of Kotlin work on every value.
        case "let"                            => raw.find(isFunction).map(apply(_, target, frame)).getOrElse(Other)
        case "also" | "takeIf" | "takeUnless" =>
          lambdas(target)
          target
        case "run"   => raw.find(isFunction).map(apply(_, target, frame, receiver = true)).getOrElse(Other)
        case "apply" =>
          raw.find(isFunction).foreach(apply(_, target, frame, receiver = true))
          target
        case _ =>
          target match
            case repo: Repo => repositoryCall(repo, name, args)
            case Bean(kind) =>
              methodsOf(kind, name, args.size).headOption.map(m =>
                call(m, args, frame, frame.session || transactional(m), None)
              ).getOrElse(Other)
            case Template =>
              if name.startsWith("execute") then
                val before = frame.session
                frame.session = true
                try lambdas(Other).headOption.getOrElse(Other)
                finally frame.session = before
              else Other
            case Spec(paths) =>
              name match
                case "and" | "or" => Spec(paths ++ specs(args))
                case _            => target
            case Graph(paths, prefix) =>
              val names = raw.collect { case text: KtStringTemplateExpression => join(prefix, strings(text).mkString) }
              paths ++= names
              if name.startsWith("addSubgraph") then Graph(paths, names.headOption.getOrElse(prefix)) else Other
            case Query(rows) if name == "setHint" || name == "setEntityGraph" =>
              args.foreach { case Graph(paths, _) => load(rows, paths); case _ => }
              target
            case Query(rows) =>
              name match
                case "getResultList" | "getResultStream" | "list" => Ref(rows, many = true)
                case "getSingleResult" | "getSingleResultOrNull" | "uniqueResult" | "uniqueResultOptional" | "getFirstResult" =>
                  Ref(rows, many = false)
                case _ => target
            case Ref(_, false, Some(_)) if name == "getId" => Other
            case waiting @ Ref(_, _, Some(_)) => invoke(touch(waiting, frame, at), name, args, raw, frame, at)
            case Ref(current, true, _)        =>
              val one = Ref(current, many = false)
              name match
                case "get" | "getFirst" | "getLast" | "next" | "findFirst" | "findAny" | "elementAt" | "single" | "singleOrNull" |
                    "firstOrNull" | "lastOrNull" | "first" | "last" | "find" | "random" | "maxBy" | "minBy" | "maxByOrNull" | "minByOrNull" =>
                  lambdas(one)
                  one
                case "map" | "flatMap" | "mapNotNull" =>
                  lambdas(one).headOption match
                    case Some(Ref(row, _, waiting)) => Ref(row, many = true, waiting)
                    case _                          => Other
                case "filter" | "filterNot" | "sorted" | "sortedBy" | "sortedByDescending" | "onEach" | "takeWhile" | "dropWhile" | "removeIf" =>
                  lambdas(one)
                  target
                case "iterator" | "stream" | "asSequence" | "distinct" | "distinctBy" | "take" | "drop" | "limit" | "skip" | "toList" | "toMutableList" |
                    "toSet" | "getContent" | "reversed" =>
                  lambdas(one)
                  target
                case _ =>
                  lambdas(one)
                  Other
            case Ref(current, false, _) =>
              // The same value stands for an Optional of the entity.
              name match
                case "get" | "orElse" | "orElseThrow" | "orElseGet" | "orElseNull" | "getOrNull" => target
                case "map" | "flatMap"                          => lambdas(target).headOption.getOrElse(Other)
                case "ifPresent" | "ifPresentOrElse" | "filter" =>
                  lambdas(target)
                  target
                case "getId" => Other
                case _       =>
                  val own =
                    family(current.entity).flatMap(_.methods).find(m => m.name == name && m.params.size == args.size)
                  val getter = Option.when(name.matches("(get|is)[A-Z].*")) {
                    val rest = name.drop(if name.startsWith("is") then 2 else 3)
                    rest.head.toLower.toString + rest.tail
                  }
                  getter.flatMap(follow(current, _))
                    .orElse(own.map(m => call(m, args, frame, frame.session, Some(current), Some(at))))
                    .getOrElse { lambdas(Other); Other }
            case Other =>
              lambdas(Other)
              name match
                case "where" | "allOf" | "anyOf" if args.exists(_.isInstanceOf[Spec]) => Spec(specs(args))
                case "ok" | "of" | "ofNullable" | "requireNonNull" | "body" => args.headOption.getOrElse(Other)
                case _                                                      => Other

    /** A call with a receiver (`orders.findAll()`) or without one (`helper(order)`). */
    private def evalCall(node: KtCallExpression, receiver: Option[KtExpression], frame: Frame): Value =
      val raw = argumentsOf(node)
      val name = callee(node)
      def args = raw.map {
        case lambda: KtLambdaExpression if lambda.getValueParameters.size == 3 => Spec(criteria(lambda))
        case f if isFunction(f)                                                => Other
        case other                                                             => eval(other, frame)
      }
      // Order::class.java
      def classOf(tree: KtExpression) = Option(tree).map(_.getText).collect {
        case text if text.contains("::class") => text.takeWhile(_ != ':')
      }.filter(entities)
      receiver match
        case None =>
          name match
            case "Specification"         => Spec(raw.headOption.toVector.flatMap(criteria(_)))
            case "with" if raw.size == 2 => apply(raw(1), eval(raw(0), frame), frame, receiver = true)
            case "println" | "print"     =>
              args.foreach(touch(_, frame, node))
              Other
            case "listOf" | "mapOf" | "to" =>
              args
              Other
            case "run" => raw.find(isFunction).map(apply(_, Other, frame)).getOrElse(Other)
            case _     =>
              val values = args
              // A call inside one class goes past the proxy of Spring: its @Transactional opens nothing.
              frame.method.owner.flatMap(methodsOf(_, name, values.size).headOption)
                .map(call(_, values, frame, frame.session, frame.self))
                .orElse(topLevel.find(m => m.name == name && m.params.size == values.size).map(call(
                  _,
                  values,
                  frame,
                  frame.session,
                  None
                )))
                .getOrElse {
                  raw.filter(isFunction).foreach(apply(_, Other, frame))
                  Other
                }
        case Some(_: KtThisExpression) if frame.self.isEmpty && frame.implicitly == Other => evalCall(node, None, frame)
        case Some(expression)                                                             =>
          val target = eval(expression, frame)
          val values = args
          if name == "find" && target == Other && raw.headOption.flatMap(classOf).isDefined then
            val graphs = raw.drop(2).flatMap(graphsIn(_, frame))
            Ref(row(classOf(raw.head).get, graphs), many = false)
          else if name == "createQuery" && raw.lastOption.flatMap(classOf).isDefined then
            Query(row(classOf(raw.last).get, fetched(strings(raw.head).mkString)))
          else if name == "createEntityGraph" && target == Other then Graph(mutable.LinkedHashSet.empty, "")
          else if name == "getEntityGraph" && target == Other then
            Graph(
              mutable.LinkedHashSet.from(raw.headOption.toVector.flatMap(strings).flatMap(namedGraphs.getOrElse(
                _,
                Vector.empty
              ))),
              ""
            )
          else if name == "initialize" && expression.getText.endsWith("Hibernate") then
            values.headOption.foreach {
              case Ref(child, _, Some((parent, field))) => parent.loaded(field) = child
              case _                                    =>
            }
            Other
          else
            // Printing a collection that is not loaded reads it.
            if name == "println" || name == "print" || name == "valueOf" then values.foreach(touch(_, frame, node))
            invoke(target, name, values, raw, frame, node.getCalleeExpression)

    /** The graphs inside hints such as mapOf("jakarta.persistence.fetchgraph" to graph). */
    private def graphsIn(tree: KtExpression, frame: Frame): Vector[String] =
      KotlinParser.all(tree).collect { case name: KtNameReferenceExpression => frame.names.get(name.getReferencedName) }
        .flatMap { case Some(Graph(paths, _)) => paths.toVector; case _ => Vector.empty }.toVector

    private def eval(tree: KtExpression, frame: Frame): Value = tree match
      case null                        => Other
      case node: KtCallExpression      => evalCall(node, None, frame)
      case node: KtQualifiedExpression =>
        node.getSelectorExpression match
          case call: KtCallExpression          => evalCall(call, Some(node.getReceiverExpression), frame)
          case name: KtNameReferenceExpression =>
            member(eval(node.getReceiverExpression, frame), name.getReferencedName, frame, name)
          case _ => Other
      case node: KtNameReferenceExpression => variable(node.getReferencedName, frame)
      case _: KtThisExpression             => frame.names.get("this").orElse(frame.self.map(Ref(
          _,
          many = false
        ))).getOrElse(frame.method.owner.map(Bean(_)).getOrElse(Other))
      case node: KtParenthesizedExpression     => eval(node.getExpression, frame)
      case node: KtBinaryExpressionWithTypeRHS => eval(node.getLeft, frame)
      case node: KtPostfixExpression           => eval(node.getBaseExpression, frame)
      case node: KtBinaryExpression            =>
        if node.getOperationToken == KtTokens.EQ then
          val value = eval(node.getRight, frame)
          node.getLeft match
            case name: KtNameReferenceExpression => frame.names(name.getReferencedName) = value
            case other                           => eval(other, frame)
          value
        else
          val left = eval(node.getLeft, frame)
          val right = eval(node.getRight, frame)
          if node.getOperationToken == KtTokens.ELVIS && left == Other then right
          else if node.getOperationToken == KtTokens.ELVIS then left else Other
      case node: KtProperty =>
        val value = eval(node.getInitializer, frame)
        frame.names(node.getName) = if value == Other && node.getInitializer == null then
          bean(shape(typeName(node.getTypeReference))._1)
        else value
        Other
      case node: KtBlockExpression =>
        node.getStatements.asScala.foldLeft(Other: Value)((_, statement) => eval(statement, frame))
      case node: KtStringTemplateExpression =>
        node.getEntries.foreach {
          case entry: KtStringTemplateEntryWithExpression =>
            touch(eval(entry.getExpression, frame), frame, entry.getExpression)
          case _ =>
        }
        Other
      case node: KtForExpression =>
        val element = touch(eval(node.getLoopRange, frame), frame, node.getLoopRange) match
          case Ref(row, true, _) => Ref(row, many = false)
          case _                 => Other
        Option(node.getLoopParameter).flatMap(p => Option(p.getName)).foreach(frame.names(_) = element)
        eval(node.getBody, frame)
        Other
      case node: KtArrayAccessExpression =>
        node.getIndexExpressions.asScala.foreach(eval(_, frame))
        touch(eval(node.getArrayExpression, frame), frame, node) match
          case Ref(row, true, _) => Ref(row, many = false)
          case _                 => Other
      case node: KtReturnExpression =>
        val value = eval(node.getReturnedExpression, frame)
        // return@map belongs to a lambda, not to the function.
        if node.getTargetLabel == null && node.getReturnedExpression != null then
          frame.returned += (value -> node.getReturnedExpression)
        value
      case node: KtIfExpression =>
        eval(node.getCondition, frame)
        val first = eval(node.getThen, frame)
        val second = eval(node.getElse, frame)
        if first == Other then second else first
      case node: KtWhenExpression =>
        eval(node.getSubjectExpression, frame)
        node.getEntries.asScala.toVector.map(entry => eval(entry.getExpression, frame)).find(
          _ != Other
        ).getOrElse(Other)
      case node: KtLambdaExpression =>
        if node.getValueParameters.size == 3 then Spec(criteria(node)) else apply(node, Other, frame)
      case node =>
        node.getChildren.foreach(inside)
        def inside(element: PsiElement): Unit = element match
          // A class declared inside a function runs nothing by itself.
          case _: KtClassOrObject       =>
          case expression: KtExpression => eval(expression, frame)
          case other                    => other.getChildren.foreach(inside)
        Other

    /** Jackson reads every getter of the answer, after the transaction has ended. */
    private def written(value: Value): Option[(Row, String)] =
      def missing(current: Row, seen: Set[String]): Option[(Row, String)] =
        links.getOrElse(current.entity, Map.empty).toVector.sortBy(_._1).filterNot(_._2.hidden).iterator.flatMap {
          (field, link) =>
            current.loaded.get(field) match
              case Some(child) => if seen(child.entity) then None else missing(child, seen + child.entity)
              case None        => Option.when(link.lazily)(current -> field)
        }.nextOption()
      value match
        case Ref(_, _, Some((parent, field))) => Some(parent -> field)
        case Ref(current, _, None)            => missing(current, Set(current.entity))
        case _                                => None

    private def graphsOnSql(): Unit =
      for
        kind <- types if repositories.contains(kind.name)
        method <- kind.methods
        marks = annotations(method.tree.getAnnotationEntries)
        graph <- marks.get("EntityGraph")
        if marks.contains("NativeQuery") ||
          marks.get("Query").exists(arguments(_).get("nativeQuery").exists(_.getText == "true"))
      do
        add(
          method,
          graph,
          "graph",
          s"A native query cannot use @EntityGraph: '${method.name}' fails when it is called",
          "Write it in JPQL with JOIN FETCH, or remove the graph"
        )

    def run(): Vector[Diagnostic] =
      graphsOnSql()
      val entries = types.filter(kind => !entities(kind.name) && !kind.isInterface).flatMap(_.methods) ++ topLevel
      for
        method <- entries if method.tree.getBodyExpression != null
        // A private helper is looked at from the functions that call it, with what they pass.
        if !method.tree.hasModifier(KtTokens.PRIVATE_KEYWORD) || !called(method.name)
      do
        val web = openInView && method.owner.exists(controller)
        val frame = Frame(method, web || transactional(method), None, 0, Set(method.tree))
        method.params.foreach { param =>
          val value = detached(typeName(param.getTypeReference)) match
            // Who calls the function decides whether the object is loaded; without a caller it is taken as not loaded.
            case _: Ref if called(method.name) => Other
            case other                         => other
          frame.names(param.getName) = value
        }
        val value = eval(method.tree.getBodyExpression, frame)
        val json = method.owner.exists(_.marks.contains("RestController")) ||
          annotations(method.tree.getAnnotationEntries).contains("ResponseBody")
        if !web && json then
          val answers =
            if method.tree.hasBlockBody then frame.returned.toVector else Vector(value -> method.tree.getBodyExpression)
          answers.foreach { (answer, at) =>
            // What an unknown bean answers is taken as not loaded.
            val answered = if answer == Other && at.getText.matches("(?s)[\\w.]+\\(.*") then
              detached(typeName(method.tree.getTypeReference))
            else answer
            written(answered).foreach { (row, field) =>
              report(
                frame,
                at,
                "json",
                s"LazyInitializationException is likely: '${method.name}' answers with ${row.root}, and writing it as JSON reads the lazy field ${row.entity}.$field, which is not loaded",
                "Answer with a data class of your own, load the field with JOIN FETCH or @EntityGraph, or mark it @JsonIgnore"
              )
            }
          }
      found.values.toVector
