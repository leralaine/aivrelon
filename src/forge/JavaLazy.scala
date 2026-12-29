package forge

import com.sun.source.tree.*
import com.sun.source.util.{JavacTask, TreeScanner, Trees}
import java.net.URI
import javax.tools.{Diagnostic as CompilerNote, DiagnosticListener, JavaFileObject, SimpleJavaFileObject, ToolProvider}
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** Finds where Java code reads a lazy link of Hibernate that nothing has loaded.
  *
  * The parser of the Java compiler reads the files, then every method is walked the way it would run: what a repository
  * was asked to load (@EntityGraph, JOIN FETCH), whether a transaction is open (@Transactional, TransactionTemplate),
  * and where the object goes afterwards: into a helper, a lambda, a loop, another service or the JSON answer of a
  * controller. It does not follow every branch of an `if`, and it knows nothing of code outside the project.
  */
object JavaLazy:
  /** None when this Java has no compiler: then the simpler check of the text is used. */
  def find(files: Vector[Analyzer.Source], openInView: Boolean = false): Option[Vector[Diagnostic]] =
    if files.isEmpty then Some(Vector.empty)
    else
      Option(ToolProvider.getSystemJavaCompiler).flatMap(compiler =>
        Try {
          val quiet = new DiagnosticListener[JavaFileObject]:
            def report(note: CompilerNote[? <: JavaFileObject]): Unit = ()
          val sources = files.zipWithIndex.map { (file, index) =>
            new SimpleJavaFileObject(
              URI.create(s"string:///$index/${file.name.split('/').last.replaceAll("[^\\w.]", "_")}"),
              JavaFileObject.Kind.SOURCE
            ):
              override def getCharContent(ignoreEncodingErrors: Boolean): CharSequence = file.text
          }
          val task = compiler.getTask(
            java.io.Writer.nullWriter,
            null,
            quiet,
            java.util.List.of("-proc:none"),
            null,
            sources.asJava
          ).asInstanceOf[JavacTask]
          val units = task.parse().asScala.toVector
          Walk(units.zip(files), Trees.instance(task), openInView).run()
        }.toOption
      )

  private final case class Link(target: String, lazily: Boolean, many: Boolean, hidden: Boolean)
  private final case class Method(owner: Type, tree: MethodTree):
    val name = tree.getName.toString
    val params = tree.getParameters.asScala.toVector
  private final class Type(val tree: ClassTree, val unit: CompilationUnitTree, val file: Analyzer.Source):
    val name = tree.getSimpleName.toString
    val isInterface = tree.getKind == Tree.Kind.INTERFACE
    val fields = tree.getMembers.asScala.toVector.collect { case v: VariableTree => v.getName.toString -> v }.toMap
    val methods = tree.getMembers.asScala.toVector.collect { case m: MethodTree => Method(this, m) }
    val parents = (Option(tree.getExtendsClause).toVector ++ tree.getImplementsClause.asScala).map(_.toString)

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

  private val manyTypes =
    Set("List", "Set", "Collection", "Iterable", "Page", "Slice", "Stream", "Window", "SortedSet", "Map")

  private final class Walk(units: Vector[(CompilationUnitTree, Analyzer.Source)], trees: Trees, openInView: Boolean):
    private val types: Vector[Type] = units.flatMap { (unit, file) =>
      val found = mutable.ArrayBuffer.empty[Type]
      unit.accept(
        new TreeScanner[Unit, Unit]:
          override def visitClass(node: ClassTree, p: Unit): Unit =
            found += Type(node, unit, file)
            super.visitClass(node, p)
        ,
        ()
      )
      found
    }
    private val byName = types.map(kind => kind.name -> kind).toMap

    private def annotations(list: java.util.List[? <: AnnotationTree]): Map[String, AnnotationTree] =
      list.asScala.map(a => a.getAnnotationType.toString.split('.').last -> a).toMap
    private def of(tree: ModifiersTree) = annotations(tree.getAnnotations)
    private def argument(annotation: AnnotationTree, name: String): Option[String] =
      annotation.getArguments.asScala.collectFirst {
        case a: AssignmentTree if a.getVariable.toString == name => a.getExpression.toString
      }
    private def strings(tree: ExpressionTree): Vector[String] = tree match
      case literal: LiteralTree => Option(literal.getValue).map(_.toString).toVector
      case array: NewArrayTree  => Option(array.getInitializers).toVector.flatMap(_.asScala.flatMap(strings))
      case joined: BinaryTree   =>
        Vector(strings(joined.getLeftOperand).mkString + strings(joined.getRightOperand).mkString)
      case assigned: AssignmentTree => strings(assigned.getExpression)
      case _                        => Vector.empty

    /** The raw name of a type and the names inside its angle brackets. */
    private def shape(tree: Tree): (String, Vector[String]) =
      val text = Option(tree).map(_.toString.replaceAll("@\\w+(\\([^)]*\\))?\\s*", "")).getOrElse("")
      val names = """[\w.]+""".r.findAllIn(text).map(_.split('.').last).toVector
      (names.headOption.getOrElse(""), names.drop(1))

    // ---- what is an entity ----

    private val entities: Set[String] =
      types.filter(kind => of(kind.tree.getModifiers).contains("Entity")).map(_.name).toSet

    private def family(name: String): Vector[Type] =
      byName.get(name).toVector.flatMap(kind =>
        kind +: kind.parents.flatMap(parent => family(parent.takeWhile(_ != '<').split('.').last).filter(_ != kind))
      )

    private val links: Map[String, Map[String, Link]] = entities.map { entity =>
      entity -> family(entity).reverse.flatMap { kind =>
        val onFields = kind.fields.toVector.map((name, field) => (name, field.getType, of(field.getModifiers)))
        val onGetters = kind.methods.filter(m => m.params.isEmpty && m.name.matches("get[A-Z].*"))
          .map(m =>
            (m.name.drop(3).head.toLower.toString + m.name.drop(4), m.tree.getReturnType, of(m.tree.getModifiers))
          )
        (onFields ++ onGetters).flatMap { (name, declared, marks) =>
          Vector("OneToMany", "ManyToMany", "ElementCollection", "ManyToOne", "OneToOne").find(marks.contains).map {
            relation =>
              val settings = argument(marks(relation), "fetch").getOrElse("")
              val many = !relation.endsWith("ToOne")
              val (raw, inside) = shape(declared)
              val target = argument(marks(relation), "targetEntity").map(_.stripSuffix(".class")).getOrElse(if many then
                inside.lastOption.getOrElse("")
              else raw)
              name -> Link(
                target,
                if many then !settings.endsWith("EAGER") else settings.endsWith("LAZY"),
                many,
                marks.contains("JsonIgnore") || marks.contains("JsonBackReference")
              )
          }
        }
      }.toMap
    }.toMap

    /** Repositories of Spring Data: the interface and the entity it answers with. */
    private val repositories: Map[String, String] = types.filter(_.isInterface).flatMap { kind =>
      kind.tree.getImplementsClause.asScala.map(shape).collectFirst {
        case (parent, first +: _) if parent.endsWith("Repository") && entities(first) => kind.name -> first
      }
    }.toMap

    private val namedGraphs: Map[String, Vector[String]] = types.flatMap { kind =>
      val found = mutable.ArrayBuffer.empty[(String, Vector[String])]
      kind.tree.getModifiers.accept(
        new TreeScanner[Unit, Unit]:
          override def visitAnnotation(node: AnnotationTree, p: Unit): Unit =
            if node.getAnnotationType.toString.endsWith("NamedEntityGraph") then
              val values = node.getArguments.asScala.collect { case a: AssignmentTree =>
                a.getVariable.toString -> a.getExpression
              }.toMap
              val paths = """value\s*=\s*"(\w+)"""".r.findAllMatchIn(
                values.get("attributeNodes").map(_.toString).getOrElse("")
              ).map(_.group(1)).toVector
              values.get("name").flatMap(strings(_).headOption).foreach(name => found += name -> paths)
            super.visitAnnotation(node, p)
        ,
        ()
      )
      found
    }.toMap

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

    /** What the `fetch` calls of a criteria lambda load: root.fetch("items").fetch("product"). A `join` loads nothing.
      */
    private def criteria(body: Tree): Vector[String] =
      val found = mutable.LinkedHashSet.empty[String]
      val aliases = mutable.Map.empty[String, String]
      def path(tree: ExpressionTree): Option[String] = tree match
        case node: MethodInvocationTree =>
          node.getMethodSelect match
            case member: MemberSelectTree if member.getIdentifier.toString == "fetch" && !node.getArguments.isEmpty =>
              val part = node.getArguments.get(0) match
                case text: LiteralTree => String.valueOf(text.getValue)
                // The metamodel: Order_.items
                case other => other.toString.split('.').last
              Some(join(path(member.getExpression).getOrElse(""), part))
            case _ => None
        case cast: TypeCastTree   => path(cast.getExpression)
        case name: IdentifierTree => aliases.get(name.getName.toString)
        case _                    => None
      body.accept(
        new TreeScanner[Unit, Unit]:
          override def visitVariable(node: VariableTree, p: Unit): Unit =
            Option(node.getInitializer).flatMap(path).foreach(aliases(node.getName.toString) = _)
            super.visitVariable(node, p)
          override def visitMethodInvocation(node: MethodInvocationTree, p: Unit): Unit =
            path(node).foreach(found += _)
            super.visitMethodInvocation(node, p)
        ,
        ()
      )
      found.toVector
    private def specs(values: Vector[Value]): Vector[String] =
      values.flatMap { case Spec(paths) => paths; case _ => Vector.empty }
    private def join(path: String, part: String) = if path.isEmpty then part else path + "." + part

    // ---- transactions and beans ----

    private def opens(marks: Map[String, AnnotationTree]): Boolean =
      marks.get("Transactional").exists(a =>
        !argument(a, "propagation").exists(p => p.endsWith("NOT_SUPPORTED") || p.endsWith("NEVER"))
      )
    private def transactional(method: Method): Boolean =
      val own = of(method.tree.getModifiers)
      if own.contains("Transactional") then opens(own) else opens(of(method.owner.tree.getModifiers))

    /** The method that a call on a bean runs: of the class itself, or of a class that implements the interface. */
    private def methodsOf(kind: Type, name: String, count: Int): Vector[Method] =
      val owners = if kind.isInterface then
        types.filter(_.parents.exists(_.takeWhile(_ != '<').split('.').last == kind.name))
      else family(kind.name)
      owners.flatMap(_.methods).filter(m => m.name == name && m.params.size == count && m.tree.getBody != null).take(1)

    private val called: Set[String] =
      val found = mutable.Set.empty[String]
      units.foreach((unit, _) =>
        unit.accept(
          new TreeScanner[Unit, Unit]:
            override def visitMethodInvocation(node: MethodInvocationTree, p: Unit): Unit =
              node.getMethodSelect match
                case name: IdentifierTree     => found += name.getName.toString
                case member: MemberSelectTree => found += member.getIdentifier.toString
                case _                        =>
              super.visitMethodInvocation(node, p)
          ,
          ()
        )
      )
      found.toSet

    // ---- the walk ----

    private val found = mutable.LinkedHashMap.empty[(String, Int, String), Diagnostic]

    private final class Frame(
      val method: Method,
      var session: Boolean,
      val self: Option[Row],
      val depth: Int,
      val stack: Set[MethodTree]
    ):
      val names = mutable.Map.empty[String, Value]
      val returned = mutable.ArrayBuffer.empty[(Value, Tree)]
      def owner = method.owner

      /** Inside a method of an entity the mistake is where that method was called. */
      var blame = Option.empty[(Frame, Tree)]

    private def place(frame: Frame, tree: Tree): (Int, Int) =
      val positions = trees.getSourcePositions
      val unit = frame.owner.unit
      val end = positions.getEndPosition(unit, tree)
      val at = tree match
        case member: MemberSelectTree if end >= 0 => end - member.getIdentifier.length
        case _                                    => positions.getStartPosition(unit, tree)
      val map = unit.getLineMap
      if at < 0 then (1, 1) else (map.getLineNumber(at).toInt, map.getColumnNumber(at).toInt)

    private def report(frame: Frame, tree: Tree, key: String, message: String, suggestion: String): Unit =
      frame.blame match
        case Some((caller, at)) => report(
            caller,
            at,
            key,
            message.replace(
              s"'${frame.method.name}' has no open transaction",
              s"'${caller.method.name}' has no open transaction"
            ),
            suggestion
          )
        case None => add(frame, tree, key, message, suggestion)

    private def controller(kind: Type): Boolean =
      val marks = of(kind.tree.getModifiers)
      marks.contains("Controller") || marks.contains("RestController")
    private lazy val hidden = openInView && types.exists(controller)
    private def add(frame: Frame, tree: Tree, key: String, message: String, suggestion: String): Unit =
      val (line, column) = place(frame, tree)
      val file = frame.owner.file.name
      val note = if hidden && message.startsWith("LazyInitializationException") then
        ". A web request hides it: spring.jpa.open-in-view is on"
      else ""
      found.getOrElseUpdate(
        (file, line, key),
        Diagnostic(line, column, message + note, suggestion, None, "analyzer", warning = true, file = Some(file))
      )

    /** The object is used: inside a transaction Hibernate reads it now, outside it throws. */
    private def touch(value: Value, frame: Frame, at: Tree): Value = value match
      case Ref(child, many, Some((parent, field))) =>
        if !frame.session then
          report(
            frame,
            at,
            child.root + "." + child.path,
            s"LazyInitializationException is likely: ${parent.entity}.$field is loaded lazily and is not loaded here, and '${frame.method.name}' has no open transaction",
            s"""Load it with JOIN FETCH or @EntityGraph(attributePaths = "${child.path}"), or make '${frame.method.name}' @Transactional"""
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

    private def property(method: String): Option[String] =
      Option.when(method.matches("(get|is)[A-Z].*")) {
        val rest = method.drop(if method.startsWith("is") then 2 else 3)
        rest.head.toLower.toString + rest.tail
      }

    private def variable(name: String, frame: Frame): Value =
      frame.names.getOrElse(
        name, {
          frame.self.flatMap(follow(_, name)).getOrElse {
            family(frame.owner.name).flatMap(_.fields.get(name)).headOption match
              case Some(field) =>
                bean(shape(field.getType)._1) match
                  // A Specification kept in a constant.
                  case Spec(_) if field.getInitializer != null => eval(field.getInitializer, frame)
                  case other                                   => other
              case None if byName.contains(name) => bean(name)
              case None                          => byConvention(name)
          }
        }
      )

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

    /** A value of a parameter or a variable that is only known by its declared type: it was loaded somewhere else. */
    private def detached(declared: Tree): Value =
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
            (shape(param.getType)._1 == "Specification") == value.isInstanceOf[Spec]
          )
      )
      def answer(paths: Vector[String], many: Boolean) = Ref(row(repo.entity, paths ++ also), many)
      declared match
        case Some(method) =>
          val marks = of(method.tree.getModifiers)
          // A native query is plain SQL: whatever it joins, no link is loaded, and a graph changes nothing.
          val native = marks.contains("NativeQuery") ||
            marks.get("Query").exists(argument(_, "nativeQuery").contains("true"))
          // Spring refuses such a method when it is called, so nothing comes out of it.
          if native && marks.contains("EntityGraph") then return Other
          val graph = if native then Vector.empty
          else
            marks.get("EntityGraph").toVector.flatMap { a =>
              val values = a.getArguments.asScala.toVector.collect { case v: AssignmentTree =>
                v.getVariable.toString -> v.getExpression
              }.toMap
              values.get("attributePaths").toVector.flatMap(strings) ++
                values.get("value").toVector.flatMap(strings).flatMap(namedGraphs.getOrElse(_, Vector.empty))
            }
          val query = if native then ""
          else
            marks.get("Query").toVector.flatMap(_.getArguments.asScala.flatMap {
              case v: AssignmentTree if v.getVariable.toString != "value" => Vector.empty
              case v                                                      => strings(v)
            }).mkString
          val (raw, inside) = shape(method.tree.getReturnType)
          if raw == repo.entity then answer(graph ++ fetched(query), many = false)
          else if inside.contains(repo.entity) then answer(graph ++ fetched(query), many = manyTypes(raw))
          else Other
        case None =>
          name match
            case "findById" | "getById" | "getOne" | "getReferenceById" | "findOne" =>
              answer(Vector.empty, many = false)
            case "findAll" | "findAllById" | "saveAll"      => answer(Vector.empty, many = true)
            case "save" | "saveAndFlush"                    => args.headOption.getOrElse(Other)
            case derived if derived.startsWith("findBy")    => answer(Vector.empty, many = false)
            case derived if derived.startsWith("findAllBy") => answer(Vector.empty, many = true)
            case _                                          => Other

    /** Runs a method with these arguments and gives back what it answers. */
    private def call(
      method: Method,
      args: Vector[Value],
      frame: Frame,
      session: Boolean,
      self: Option[Row],
      blame: Option[Tree] = None
    ): Value =
      if frame.depth >= 6 || frame.stack(method.tree) || method.tree.getBody == null then Other
      else
        val inner = Frame(method, session, self, frame.depth + 1, frame.stack + method.tree)
        inner.blame = blame.map(frame -> _).orElse(frame.blame)
        method.params.zipWithIndex.foreach((param, i) =>
          inner.names(param.getName.toString) = args.lift(i).filter(_ != Other).getOrElse(bean(shape(param.getType)._1))
        )
        walk(method.tree.getBody, inner)
        inner.returned.collectFirst { case (value: (Ref | Spec | Graph), _) => value }.getOrElse(Other)

    /** A lambda or a method reference gets one value, such as an element of a list. */
    private def apply(function: ExpressionTree, value: Value, frame: Frame): Value = function match
      case lambda: LambdaExpressionTree =>
        lambda.getParameters.asScala.headOption.foreach(param => frame.names(param.getName.toString) = value)
        lambda.getBody match
          case body: ExpressionTree => eval(body, frame)
          case body                 =>
            val before = frame.returned.size
            walk(body, frame)
            // Returns of a lambda are not returns of the method.
            val answers = frame.returned.drop(before).map(_._1).toVector
            frame.returned.dropRightInPlace(frame.returned.size - before)
            answers.collectFirst { case ref: Ref => ref }.getOrElse(Other)
      case reference: MemberReferenceTree =>
        value match
          case Ref(_, false, _) =>
            invoke(value, reference.getName.toString, Vector.empty, Vector.empty, frame, reference)
          case _ => Other
      case other =>
        eval(other, frame)
        Other

    /** A call of `name` on a value. `raw` are the arguments as written: lambdas are run when the value is known. */
    private def invoke(
      target: Value,
      name: String,
      args: Vector[Value],
      raw: Vector[ExpressionTree],
      frame: Frame,
      at: Tree
    ): Value =
      def lambdas(value: Value) = raw.collect { case f: (LambdaExpressionTree | MemberReferenceTree) =>
        apply(f, value, frame)
      }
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
          val names = raw.collect { case text: LiteralTree => join(prefix, String.valueOf(text.getValue)) }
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
        case Ref(current, _, Some(_)) if (name == "getId" || name == "getClass") && !target.asInstanceOf[Ref].many =>
          Other
        case waiting @ Ref(_, _, Some(_)) => invoke(touch(waiting, frame, at), name, args, raw, frame, at)
        case Ref(current, true, _)        =>
          val one = Ref(current, many = false)
          name match
            case "get" | "getFirst" | "getLast" | "next" | "findFirst" | "findAny" | "elementAt" => one
            case "map" | "flatMap" | "mapMulti"                                                  =>
              lambdas(one).headOption match
                case Some(Ref(row, _, waiting)) => Ref(row, many = true, waiting)
                case _                          => Other
            case "filter" | "sorted" | "peek" | "takeWhile" | "dropWhile" | "removeIf" =>
              lambdas(one)
              target
            case "iterator" | "stream" | "parallelStream" | "distinct" | "limit" | "skip" | "toList" | "getContent" | "collect" | "boxed" =>
              target
            case _ =>
              lambdas(one)
              Other
        case Ref(current, false, _) =>
          // The same value stands for an Optional of the entity.
          name match
            case "get" | "orElse" | "orElseThrow" | "orElseGet" => target
            case "map" | "flatMap"                              => lambdas(target).headOption.getOrElse(Other)
            case "ifPresent" | "ifPresentOrElse" | "filter"     =>
              lambdas(target)
              target
            case "getId" => Other
            case _       =>
              val own =
                family(current.entity).flatMap(_.methods).find(m => m.name == name && m.params.size == args.size)
              val field = property(name).orElse(Option.when(args.isEmpty)(name))
              field.flatMap(follow(current, _))
                .orElse(own.map(m => call(m, args, frame, frame.session, Some(current), Some(at))))
                .getOrElse { lambdas(Other); Other }
        case Other =>
          lambdas(Other)
          name match
            // Specification.where(…), Specification.allOf(…)
            case "where" | "allOf" | "anyOf" if args.exists(_.isInstanceOf[Spec]) => Spec(specs(args))
            case "ok" | "of" | "ofNullable" | "requireNonNull" | "body"           => args.headOption.getOrElse(Other)
            case _                                                                => Other

    private def evalCall(node: MethodInvocationTree, frame: Frame): Value =
      val raw = node.getArguments.asScala.toVector
      def args = raw.map {
        case lambda: LambdaExpressionTree if lambda.getParameters.size == 3 => Spec(criteria(lambda.getBody))
        case _: LambdaExpressionTree | _: MemberReferenceTree               => Other
        case other                                                          => eval(other, frame)
      }
      def own(name: String, values: Vector[Value]) =
        // A call inside one class goes past the proxy of Spring: its @Transactional opens nothing.
        methodsOf(
          frame.owner,
          name,
          values.size
        ).headOption.map(call(_, values, frame, frame.session, frame.self)).getOrElse(Other)
      node.getMethodSelect match
        case name: IdentifierTree     => own(name.getName.toString, args)
        case member: MemberSelectTree =>
          val name = member.getIdentifier.toString
          member.getExpression match
            case self: IdentifierTree if self.getName.toString == "this" && frame.self.isEmpty => own(name, args)
            case receiver                                                                      =>
              val target = eval(receiver, frame)
              val values = args
              raw.lastOption.map(_.toString) match
                // entityManager.find(Order.class, id) and createQuery("… join fetch …", Order.class)
                case Some(_)
                    if name == "find" && target == Other && raw.head.toString.endsWith(".class") &&
                      entities(raw.head.toString.stripSuffix(".class")) =>
                  val graphs = raw.drop(2).flatMap(graphsIn(_, frame))
                  Ref(row(raw.head.toString.stripSuffix(".class"), graphs), many = false)
                case Some(last)
                    if name == "createQuery" && last.endsWith(".class") && entities(last.stripSuffix(".class")) =>
                  Query(row(last.stripSuffix(".class"), fetched(strings(raw.head).mkString)))
                case _ if name == "createEntityGraph" && target == Other => Graph(mutable.LinkedHashSet.empty, "")
                case _ if name == "getEntityGraph" && target == Other    =>
                  Graph(
                    mutable.LinkedHashSet.from(raw.headOption.toVector.flatMap(strings).flatMap(namedGraphs.getOrElse(
                      _,
                      Vector.empty
                    ))),
                    ""
                  )
                case _ =>
                  if name == "initialize" && receiver.toString.endsWith("Hibernate") then
                    values.headOption.foreach {
                      case Ref(child, _, Some((parent, field))) => parent.loaded(field) = child
                      case _                                    =>
                    }
                    Other
                  else
                    // Printing a collection that is not loaded reads it.
                    if name == "println" || name == "print" || name == "valueOf" then
                      values.foreach(touch(_, frame, node))
                    invoke(target, name, values, raw, frame, member)
        case other =>
          eval(other, frame)
          args
          Other

    /** The graphs inside hints such as Map.of("jakarta.persistence.fetchgraph", graph). */
    private def graphsIn(tree: ExpressionTree, frame: Frame): Vector[String] = tree match
      case call: MethodInvocationTree => call.getArguments.asScala.toVector.flatMap(graphsIn(_, frame))
      case name: IdentifierTree       =>
        frame.names.get(name.getName.toString) match
          case Some(Graph(paths, _)) => paths.toVector
          case _                     => Vector.empty
      case _ => Vector.empty

    private def eval(tree: ExpressionTree, frame: Frame): Value = tree match
      case null                       => Other
      case node: MethodInvocationTree => evalCall(node, frame)
      case node: IdentifierTree       =>
        val name = node.getName.toString
        if name == "this" then frame.self.map(Ref(_, many = false)).getOrElse(Bean(frame.owner))
        else variable(name, frame)
      case node: MemberSelectTree =>
        eval(node.getExpression, frame) match
          case Ref(current, false, None)         => follow(current, node.getIdentifier.toString).getOrElse(Other)
          case Bean(kind) if kind == frame.owner => variable(node.getIdentifier.toString, frame)
          case _                                 => Other
      case node: ParenthesizedTree => eval(node.getExpression, frame)
      case node: TypeCastTree      => eval(node.getExpression, frame)
      case node: AssignmentTree    =>
        val value = eval(node.getExpression, frame)
        node.getVariable match
          case name: IdentifierTree => frame.names(name.getName.toString) = value
          case other                => eval(other, frame)
        value
      case node: ConditionalExpressionTree =>
        walk(node.getCondition, frame)
        val first = eval(node.getTrueExpression, frame)
        val second = eval(node.getFalseExpression, frame)
        if first == Other then second else first
      case node: LambdaExpressionTree =>
        criteria(node.getBody) match
          // (root, query, builder) -> …
          case paths if paths.nonEmpty || node.getParameters.size == 3 => Spec(paths)
          case _                                                       => apply(node, Other, frame)
      case node =>
        walk(node, frame)
        Other

    /** Visits statements; every expression found on the way is run by `eval`. */
    private def walk(tree: Tree, frame: Frame): Unit =
      if tree != null then
        tree.accept(
          new TreeScanner[Unit, Unit]:
            override def scan(node: Tree, p: Unit): Unit = node match
              case null                       =>
              case variableTree: VariableTree =>
                val value = eval(variableTree.getInitializer, frame)
                val declared = Option(variableTree.getType).map(shape(_)._1).getOrElse("")
                frame.names(variableTree.getName.toString) =
                  if value == Other && variableTree.getInitializer == null then bean(declared) else value
              case loop: EnhancedForLoopTree =>
                val element = touch(eval(loop.getExpression, frame), frame, loop.getExpression) match
                  case Ref(row, true, _) => Ref(row, many = false)
                  case _                 => Other
                frame.names(loop.getVariable.getName.toString) = element
                walk(loop.getStatement, frame)
              case answer: ReturnTree =>
                Option(answer.getExpression).foreach(e => frame.returned += (eval(e, frame) -> answer))
              case expression: ExpressionTree => eval(expression, frame)
              case _: ClassTree               =>
              case other                      => super.scan(other, p)
          ,
          ()
        )

    // ---- the answer of a controller ----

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
        case Ref(current, _, Some((parent, field))) => Some(parent -> field)
        case Ref(current, _, None)                  => missing(current, Set(current.entity))
        case _                                      => None

    private def graphsOnSql(): Unit =
      for
        kind <- types if repositories.contains(kind.name)
        method <- kind.methods
        marks = of(method.tree.getModifiers)
        graph <- marks.get("EntityGraph") if marks.contains("NativeQuery") ||
          marks.get("Query").exists(argument(_, "nativeQuery").contains("true"))
      do
        add(
          Frame(method, false, None, 0, Set.empty),
          graph,
          "graph",
          s"A native query cannot use @EntityGraph: '${method.name}' fails when it is called",
          "Write it in JPQL with JOIN FETCH, or remove the graph"
        )

    def run(): Vector[Diagnostic] =
      if entities.isEmpty then return Vector.empty
      graphsOnSql()
      for
        kind <- types if !entities(kind.name) && !kind.isInterface
        method <- kind.methods if method.tree.getBody != null && method.name != "<init>"
        // A private helper is looked at from the methods that call it, with what they pass.
        if !method.tree.getModifiers.getFlags.toString.contains("private") || !called(method.name)
      do
        val web = openInView && controller(kind)
        val frame = Frame(method, web || transactional(method), None, 0, Set(method.tree))
        method.params.foreach { param =>
          val value = detached(param.getType)
          value match
            // Who calls the method decides whether the object is loaded; without a caller it is taken as not loaded.
            case _: Ref if called(method.name) =>
            case other                         => frame.names(param.getName.toString) = other
          if !frame.names.contains(param.getName.toString) then frame.names(param.getName.toString) = Other
        }
        walk(method.tree.getBody, frame)
        val marks = of(kind.tree.getModifiers)
        if !web && (marks.contains("RestController") || of(method.tree.getModifiers).contains("ResponseBody")) then
          frame.returned.foreach { (value, at) =>
            // What an unknown bean answers is taken as not loaded.
            val answered = if value == Other && at.toString.matches("(?s)return [\\w.]+\\(.*") then
              detached(method.tree.getReturnType)
            else value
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
