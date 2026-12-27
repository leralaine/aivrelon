package forge

import com.sun.source.tree.*
import com.sun.source.util.{JavacTask, TreePathScanner, TreeScanner, Trees}
import java.net.URI
import javax.tools.{DiagnosticListener, JavaFileObject, SimpleJavaFileObject, ToolProvider}
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** What the parser of the Java compiler tells about files without building the project: the declarations in them,
  * names that nothing uses and calls on a value that is surely null. It says nothing where it is not sure.
  */
object JavaCode:
  /** A class or a method. `line` starts at 0, `label` is for people: "Main.count(Order)". */
  final case class Symbol(name: String, label: String, file: String, line: Int, isClass: Boolean)

  private final class Unit_(val tree: CompilationUnitTree, val source: Analyzer.Source, val trees: Trees):
    private def start(node: Tree): Long = trees.getSourcePositions.getStartPosition(tree, node)
    /** The place of the name inside a declaration. */
    def nameAt(node: Tree, name: String): Int =
      val from = start(node).toInt.max(0)
      val found = ("(?<![\\w$])" + java.util.regex.Pattern.quote(name) + "(?![\\w$])").r.findFirstMatchIn(source.text.substring(from))
      from + found.fold(0)(_.start)
    def at(node: Tree): Int = start(node).toInt.max(0)
    def end(node: Tree): Int = trees.getSourcePositions.getEndPosition(tree, node).toInt
    def line(at: Int): Int = tree.getLineMap.getLineNumber(at).toInt
    def report(at: Int, message: String, suggestion: String): Diagnostic =
      Diagnostic(line(at), tree.getLineMap.getColumnNumber(at).toInt, message, suggestion, None, "analyzer", warning = true, file = Some(source.name))

  private def parse(files: Vector[Analyzer.Source]): Vector[Unit_] =
    if files.isEmpty then Vector.empty
    else Option(ToolProvider.getSystemJavaCompiler).flatMap(compiler => Try {
      val quiet = new DiagnosticListener[JavaFileObject]:
        def report(note: javax.tools.Diagnostic[? <: JavaFileObject]): Unit = ()
      val sources = files.zipWithIndex.map { (file, index) =>
        new SimpleJavaFileObject(URI.create(s"string:///$index/${file.name.split('/').last.replaceAll("[^\\w.]", "_")}"), JavaFileObject.Kind.SOURCE):
          override def getCharContent(ignoreEncodingErrors: Boolean): CharSequence = file.text
      }
      val task = compiler.getTask(java.io.Writer.nullWriter, null, quiet, java.util.List.of("-proc:none"), null, sources.asJava).asInstanceOf[JavacTask]
      val trees = Trees.instance(task)
      task.parse().asScala.toVector.zip(files).map((tree, file) => Unit_(tree, file, trees))
    }.toOption).getOrElse(Vector.empty)

  def symbols(files: Vector[Analyzer.Source]): Vector[Symbol] =
    parse(files).flatMap { unit =>
      val found = Vector.newBuilder[Symbol]
      var owners = List.empty[String]
      unit.tree.accept(new TreeScanner[Unit, Unit]:
        override def visitClass(node: ClassTree, p: Unit): Unit =
          val name = node.getSimpleName.toString
          if name.nonEmpty then
            found += Symbol(name, (name :: owners).reverse.mkString("."), unit.source.name, unit.line(unit.nameAt(node, name)) - 1, true)
          owners = name :: owners
          super.visitClass(node, p)
          owners = owners.tail
        override def visitMethod(node: MethodTree, p: Unit): Unit =
          val name = node.getName.toString
          if name != "<init>" then
            val params = node.getParameters.asScala.map(_.getType.toString).mkString(", ")
            found += Symbol(name, owners.headOption.filter(_.nonEmpty).fold("")(_ + ".") + s"$name($params)", unit.source.name, unit.line(unit.nameAt(node, name)) - 1, false)
          super.visitMethod(node, p)
      , ())
      found.result()
    }

  /** The method around this line (from 0): its name and the text to take away, with its comment above and its line end. */
  def method(file: Analyzer.Source, line: Int): Option[(String, Int, Int)] =
    parse(Vector(file)).headOption.flatMap { unit =>
      var found = Option.empty[(String, Int, Int)]
      unit.tree.accept(new TreeScanner[Unit, Unit]:
        override def visitMethod(node: MethodTree, p: Unit): Unit =
          val (from, to) = (unit.at(node), unit.end(node))
          if node.getName.toString != "<init>" && to > from && unit.line(from) - 1 <= line && line <= unit.line(to) - 1 then
            found = Some((node.getName.toString, from, to))
          super.visitMethod(node, p)
      , ())
      found.map { (name, from, to) =>
        val text = file.text
        var start = text.lastIndexOf('\n', from - 1) + 1
        // A documentation comment belongs to its method.
        val above = text.substring(0, start).stripTrailing
        if above.endsWith("*/") then
          val comment = above.lastIndexOf("/**")
          if comment >= 0 && !above.substring(comment).dropRight(2).contains("*/") then start = text.lastIndexOf('\n', comment) + 1
        val after = text.indexOf('\n', to)
        (name, start, if after < 0 || !text.substring(to, after).isBlank then to else after + 1)
      }
    }

  /** `others` are the rest of the Java and Kotlin files: a static method may be used from them. */
  def problems(files: Vector[Analyzer.Source], others: Vector[Analyzer.Source] = Vector.empty): Vector[Diagnostic] =
    val units = parse(files)
    val words = (files ++ others).map(file => file -> "[\\w$]+".r.findAllIn(Analyzer.blank(file.text)).toVector)
    val mentions = words.flatMap(_._2).groupMapReduce(identity)(_ => 1)(_ + _)
    units.flatMap(unit => unusedImports(unit) ++ unusedLocals(unit) ++ unusedMethods(unit, mentions) ++ nulls(unit))

  /** Every name that the code reads or calls. */
  private def used(node: Tree): Set[String] =
    val found = mutable.Set.empty[String]
    node.accept(new TreeScanner[Unit, Unit]:
      override def visitIdentifier(node: IdentifierTree, p: Unit): Unit = found += node.getName.toString
      override def visitMemberSelect(node: MemberSelectTree, p: Unit): Unit =
        found += node.getIdentifier.toString
        super.visitMemberSelect(node, p)
      override def visitMemberReference(node: MemberReferenceTree, p: Unit): Unit =
        found += node.getName.toString
        super.visitMemberReference(node, p)
    , ())
    found.toSet

  private def unusedImports(unit: Unit_): Vector[Diagnostic] =
    val names = mutable.Set.empty[String]
    Option(unit.tree.getPackageAnnotations).foreach(_.forEach(note => names ++= used(note)))
    unit.tree.getTypeDecls.forEach(declared => names ++= used(declared))
    // A comment may point to a class too.
    """\{@link(?:plain)?\s+(\w+)|@(?:see|throws)\s+(\w+)""".r.findAllMatchIn(unit.source.text).foreach(found => names += Option(found.group(1)).getOrElse(found.group(2)))
    unit.tree.getImports.asScala.toVector.flatMap { item =>
      val path = item.getQualifiedIdentifier.toString
      val name = path.substring(path.lastIndexOf('.') + 1)
      Option.when(name != "*" && !names(name))(unit.report(unit.at(item), s"The import of '$name' is never used", "Remove it"))
    }

  private def unusedLocals(unit: Unit_): Vector[Diagnostic] =
    val found = Vector.newBuilder[Diagnostic]
    unit.tree.accept(new TreeScanner[Unit, Unit]:
      override def visitMethod(method: MethodTree, p: Unit): Unit =
        if method.getBody != null then
          val locals = mutable.ArrayBuffer.empty[VariableTree]
          // What is only written to is not used.
          val read = mutable.Set.empty[String]
          method.getBody.accept(new TreeScanner[Unit, Unit]:
            override def visitVariable(node: VariableTree, p: Unit): Unit =
              locals += node
              super.visitVariable(node, p)
            override def visitAssignment(node: AssignmentTree, p: Unit): Unit =
              if !node.getVariable.isInstanceOf[IdentifierTree] then scan(node.getVariable, p)
              scan(node.getExpression, p)
            override def visitIdentifier(node: IdentifierTree, p: Unit): Unit = read += node.getName.toString
          , ())
          // Fields of classes declared inside the method are not variables of it.
          val fields = mutable.Set.empty[Tree]
          method.getBody.accept(new TreeScanner[Unit, Unit]:
            override def visitClass(node: ClassTree, p: Unit): Unit =
              fields ++= node.getMembers.asScala
              super.visitClass(node, p)
          , ())
          locals.filterNot(fields).foreach { local =>
            val name = local.getName.toString
            // Lambda parameters and names that are ignored on purpose have no type written or are called "_".
            if !read(name) && name != "_" && !name.startsWith("ignored") && local.getType != null && local.getInitializer != null then
              found += unit.report(unit.nameAt(local, name), s"The variable '$name' is never used", "Remove it")
          }
        super.visitMethod(method, p)
    , ())
    found.result()

  private val serialization = Set("readObject", "writeObject", "readResolve", "writeReplace", "readObjectNoData")

  private def unusedMethods(unit: Unit_, mentions: Map[String, Int]): Vector[Diagnostic] =
    val found = Vector.newBuilder[Diagnostic]
    val names = used(unit.tree)
    val declared = mutable.ArrayBuffer.empty[MethodTree]
    unit.tree.accept(new TreeScanner[Unit, Unit]:
      override def visitMethod(node: MethodTree, p: Unit): Unit =
        declared += node
        super.visitMethod(node, p)
    , ())
    declared.foreach { method =>
      val name = method.getName.toString
      val flags = method.getModifiers.getFlags.asScala.map(_.toString).toSet
      // An annotation may mean that a framework calls it.
      val called = !method.getModifiers.getAnnotations.isEmpty || name == "<init>" || name == "main" || serialization(name)
      val unused =
        if flags("private") then !names(name)
        // A static method overrides nothing, so no name of it anywhere means nobody calls it.
        else flags("static") && !names(name) && mentions.getOrElse(name, 0) <= declared.count(_.getName.toString == name)
      if !called && unused then found += unit.report(unit.nameAt(method, name), s"The method '$name' is never used", "Remove it, or call it")
    }
    found.result()

  /** Follows one block from top to bottom: a variable that was just given null and is used before anything else
    * could change it. Whatever a condition, a loop or a lambda mentions is forgotten.
    */
  private def nulls(unit: Unit_): Vector[Diagnostic] =
    val found = Vector.newBuilder[Diagnostic]
    def isNull(expression: ExpressionTree): Boolean = expression match
      case literal: LiteralTree => literal.getKind == Tree.Kind.NULL_LITERAL
      case _ => false
    def dereferences(node: Tree, empty: mutable.Set[String]): Unit =
      node.accept(new TreeScanner[Unit, Unit]:
        private def check(target: ExpressionTree, where: Tree): Unit = target match
          case id: IdentifierTree if empty(id.getName.toString) =>
            found += unit.report(unit.at(where), s"'${id.getName}' is null here, so this throws NullPointerException", s"Give ${id.getName} a value first, or check it with != null")
            empty -= id.getName.toString
          case _ => ()
        override def visitMemberSelect(node: MemberSelectTree, p: Unit): Unit =
          check(node.getExpression, node)
          super.visitMemberSelect(node, p)
        override def visitArrayAccess(node: ArrayAccessTree, p: Unit): Unit =
          check(node.getExpression, node)
          super.visitArrayAccess(node, p)
        // These run only sometimes or later.
        override def visitConditionalExpression(node: ConditionalExpressionTree, p: Unit): Unit = empty --= used(node)
        override def visitBinary(node: BinaryTree, p: Unit): Unit =
          if node.getKind == Tree.Kind.CONDITIONAL_AND || node.getKind == Tree.Kind.CONDITIONAL_OR then empty --= used(node)
          else super.visitBinary(node, p)
        override def visitLambdaExpression(node: LambdaExpressionTree, p: Unit): Unit = empty --= used(node)
        override def visitNewClass(node: NewClassTree, p: Unit): Unit =
          scan(node.getArguments, p)
          if node.getClassBody != null then empty --= used(node.getClassBody)
        override def visitSwitchExpression(node: SwitchExpressionTree, p: Unit): Unit = empty --= used(node)
        override def visitAssignment(node: AssignmentTree, p: Unit): Unit =
          scan(node.getExpression, p)
          node.getVariable match
            case id: IdentifierTree => if isNull(node.getExpression) then empty += id.getName.toString else empty -= id.getName.toString
            case other => scan(other, p)
      , ())
    unit.tree.accept(new TreeScanner[Unit, Unit]:
      override def visitBlock(block: BlockTree, p: Unit): Unit =
        val empty = mutable.Set.empty[String]
        // Only variables of this block: a field may be changed by any call.
        val own = mutable.Set.empty[String]
        block.getStatements.forEach {
          case variable: VariableTree =>
            val name = variable.getName.toString
            own += name
            Option(variable.getInitializer).foreach(dereferences(_, empty))
            if Option(variable.getInitializer).exists(isNull) then empty += name else empty -= name
          case simple @ (_: ExpressionStatementTree | _: ReturnTree | _: ThrowTree) =>
            dereferences(simple, empty)
            empty.filterInPlace(own)
          case other => empty --= used(other)
        }
        super.visitBlock(block, p)
    , ())
    found.result()
