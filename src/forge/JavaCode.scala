package forge

import com.sun.source.tree.*
import com.sun.source.util.{JavacTask, TreePathScanner, TreeScanner, Trees}
import java.net.URI
import javax.tools.{DiagnosticListener, JavaFileObject, SimpleJavaFileObject, ToolProvider}
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** What the parser of the Java compiler tells about files without building the project: the declarations in them, names
  * that nothing uses and calls on a value that is surely null. It says nothing where it is not sure.
  */
object JavaCode:
  /** A class or a method. `line` starts at 0, `label` is for people: "Main.count(Order)". */
  final case class Symbol(name: String, label: String, file: String, line: Int, isClass: Boolean)

  private final class Unit_(val tree: CompilationUnitTree, val source: Analyzer.Source, val trees: Trees):
    private def start(node: Tree): Long = trees.getSourcePositions.getStartPosition(tree, node)

    /** The place of the name inside a declaration. */
    def nameAt(node: Tree, name: String): Int =
      val from = start(node).toInt.max(0)
      val found = ("(?<![\\w$])" + java.util.regex.Pattern.quote(name) + "(?![\\w$])").r.findFirstMatchIn(
        source.text.substring(from)
      )
      from + found.fold(0)(_.start)
    def at(node: Tree): Int = start(node).toInt.max(0)
    def end(node: Tree): Int = trees.getSourcePositions.getEndPosition(tree, node).toInt
    def line(at: Int): Int = tree.getLineMap.getLineNumber(at).toInt
    def report(at: Int, message: String, suggestion: String): Diagnostic =
      Diagnostic(
        line(at),
        tree.getLineMap.getColumnNumber(at).toInt,
        message,
        suggestion,
        None,
        "analyzer",
        warning = true,
        file = Some(source.name)
      )

  /** The mistakes of syntax that the parser of javac finds in one file, with its own words. None when this Java has no
    * compiler: then nobody has looked, which is not the same as no mistakes.
    */
  def syntax(text: String): Option[Vector[Diagnostic]] =
    Option(ToolProvider.getSystemJavaCompiler).flatMap(compiler =>
      Try {
        val found = Vector.newBuilder[Diagnostic]
        val heard = new DiagnosticListener[JavaFileObject]:
          def report(note: javax.tools.Diagnostic[? <: JavaFileObject]): Unit =
            if note.getKind == javax.tools.Diagnostic.Kind.ERROR && note.getLineNumber > 0 then
              found += Diagnostic(
                note.getLineNumber.toInt,
                note.getColumnNumber.toInt.max(1),
                note.getMessage(java.util.Locale.ENGLISH).linesIterator.nextOption().getOrElse("").trim,
                "",
                None,
                "javac"
              )
        val source = new SimpleJavaFileObject(URI.create("string:///Source.java"), JavaFileObject.Kind.SOURCE):
          override def getCharContent(ignoreEncodingErrors: Boolean): CharSequence = text
        compiler.getTask(
          java.io.Writer.nullWriter,
          null,
          heard,
          java.util.List.of("-proc:none"),
          null,
          java.util.List.of(source)
        )
          .asInstanceOf[JavacTask].parse()
        found.result().distinctBy(item => (item.line, item.message))
      }.toOption
    )

  /** `attributed`: also find out what every name means, as far as the project and the JDK tell. */
  private def parse(files: Vector[Analyzer.Source], attributed: Boolean = false): Vector[Unit_] =
    if files.isEmpty then Vector.empty
    else
      Option(ToolProvider.getSystemJavaCompiler).flatMap(compiler =>
        Try {
          val quiet = new DiagnosticListener[JavaFileObject]:
            def report(note: javax.tools.Diagnostic[? <: JavaFileObject]): Unit = ()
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
          val trees = Trees.instance(task)
          val parsed = task.parse().asScala.toVector.zip(files).map((tree, file) => Unit_(tree, file, trees))
          if attributed then Problems.ignore("Without types the trees are still read")(task.analyze())
          parsed
        }.toOption
      ).getOrElse(Vector.empty)

  def symbols(files: Vector[Analyzer.Source]): Vector[Symbol] =
    parse(files).flatMap { unit =>
      val found = Vector.newBuilder[Symbol]
      var owners = List.empty[String]
      unit.tree.accept(
        new TreeScanner[Unit, Unit]:
          override def visitClass(node: ClassTree, p: Unit): Unit =
            val name = node.getSimpleName.toString
            if name.nonEmpty then
              found += Symbol(
                name,
                (name :: owners).reverse.mkString("."),
                unit.source.name,
                unit.line(unit.nameAt(node, name)) - 1,
                true
              )
            owners = name :: owners
            super.visitClass(node, p)
            owners = owners.tail
          override def visitMethod(node: MethodTree, p: Unit): Unit =
            val name = node.getName.toString
            if name != "<init>" then
              val params = node.getParameters.asScala.map(_.getType.toString).mkString(", ")
              found += Symbol(
                name,
                owners.headOption.filter(_.nonEmpty).fold("")(_ + ".") + s"$name($params)",
                unit.source.name,
                unit.line(unit.nameAt(node, name)) - 1,
                false
              )
            super.visitMethod(node, p)
        ,
        ()
      )
      found.result()
    }

  /** The method around this line (from 0): its name and the text to take away, with its comment above and its line end.
    */
  def method(file: Analyzer.Source, line: Int): Option[(String, Int, Int)] =
    parse(Vector(file)).headOption.flatMap { unit =>
      var found = Option.empty[(String, Int, Int)]
      unit.tree.accept(
        new TreeScanner[Unit, Unit]:
          override def visitMethod(node: MethodTree, p: Unit): Unit =
            val (from, to) = (unit.at(node), unit.end(node))
            if node.getName.toString != "<init>" && to > from && unit.line(from) - 1 <= line &&
              line <= unit.line(to) - 1
            then
              found = Some((node.getName.toString, from, to))
            super.visitMethod(node, p)
        ,
        ()
      )
      found.map { (name, from, to) =>
        val text = file.text
        var start = text.lastIndexOf('\n', from - 1) + 1
        // A documentation comment belongs to its method.
        val above = text.substring(0, start).stripTrailing
        if above.endsWith("*/") then
          val comment = above.lastIndexOf("/**")
          if comment >= 0 && !above.substring(comment).dropRight(2).contains("*/") then
            start = text.lastIndexOf('\n', comment) + 1
        val after = text.indexOf('\n', to)
        (name, start, if after < 0 || !text.substring(to, after).isBlank then to else after + 1)
      }
    }

  /** A method that can get a new list of parameters. */
  final case class Signature(name: String, label: String, parameters: Vector[String], line: Int)

  /** The new text of every file that changes, and the changed calls, for the person to look at. */
  final case class Changed(texts: Map[String, String], calls: Vector[String])

  private def declared(unit: Unit_): Vector[MethodTree] =
    val found = Vector.newBuilder[MethodTree]
    unit.tree.accept(
      new TreeScanner[Unit, Unit]:
        override def visitMethod(node: MethodTree, p: Unit): Unit =
          if node.getName.toString != "<init>" && unit.end(node) > 0 then found += node
          super.visitMethod(node, p)
      ,
      ()
    )
    found.result()

  /** The innermost method around this line (from 0). */
  private def around(unit: Unit_, line: Int): Option[MethodTree] =
    declared(unit).filter(node =>
      unit.line(unit.at(node)) - 1 <= line && line <= unit.line(unit.end(node)) - 1
    ).lastOption

  def signature(file: Analyzer.Source, line: Int): Option[Signature] =
    parse(Vector(file)).headOption.flatMap(unit =>
      around(unit, line).map { node =>
        val written = node.getParameters.asScala.toVector.map(one => file.text.substring(unit.at(one), unit.end(one)))
        Signature(
          node.getName.toString,
          s"${node.getName}(${written.mkString(", ")})",
          written,
          unit.line(unit.at(node)) - 1
        )
      }
    )

  /** Splits at the commas, or the first `=`, that stand outside of brackets and quotes. */
  private def split(text: String, at: Char): Vector[String] =
    val blank = Analyzer.blank(text)
    var depth = 0
    val cuts = blank.indices.filter { index =>
      blank(index) match
        case '(' | '[' | '{' | '<' => depth += 1
        case ')' | ']' | '}' | '>' => depth -= 1
        case _                     => ()
      depth == 0 && blank(index) == at
    }
    (-1 +: cuts :+ text.length).sliding(2).map(pair => text.substring(pair(0) + 1, pair(1)).trim).toVector

  private def word(name: String) = ("(?<![\\w$])" + java.util.regex.Pattern.quote(name) + "(?![\\w$])").r

  /** Gives the method around `line` of `file` the parameters in `wanted`, as in `String b, int a, int limit = 10`: the
    * calls keep their values by the names of the parameters, and a new parameter takes the value after `=`. Without
    * knowing the types of a whole project, it refuses whenever a call could mean another method, or when a file of
    * another language (`foreign`, like Kotlin) names it.
    */
  def change(
    java: Vector[Analyzer.Source],
    foreign: Vector[Analyzer.Source],
    file: String,
    line: Int,
    wanted: String
  ): Either[String, Changed] =
    val units = parse(java, attributed = true)
    for
      unit <- units.find(_.source.name == file).toRight("Only a Java method can be changed")
      method <- around(unit, line).toRight("Put the cursor in the method to change")
      name = method.getName.toString
      old = method.getParameters.asScala.toVector.map(one =>
        one.getName.toString -> unit.source.text.substring(unit.at(one), unit.end(one))
      )
      _ <- Either.cond(
        !old.exists(_._2.contains("...")),
        (),
        "A method with a varying number of values cannot be changed here"
      )
      items = if wanted.isBlank then Vector.empty else split(wanted, ',')
      given_ <- items.foldLeft[Either[String, Vector[(String, String, Option[String])]]](Right(Vector.empty)) {
        (done, item) =>
          done.flatMap { list =>
            val parts = split(item, '=')
            val declaration = parts.head
            val last = "([\\w$]+)\\s*(?:\\[\\s*\\])*$".r.findFirstMatchIn(declaration).map(_.group(1))
            last.filter(found => declaration.length > found.length && !declaration.contains("..."))
              .toRight(s"\"$item\" is not a parameter. Write a type and a name, like int limit")
              .map(found =>
                list :+
                  (found, declaration, Option.when(parts.size > 1)(parts.drop(1).mkString("=")).filter(_.nonEmpty))
              )
          }
      }
      names = given_.map(_._1)
      _ <- Either.cond(names.distinct == names, (), "Two parameters have the same name")
      _ <- given_.find((found, _, value) => !old.exists(_._1 == found) && value.isEmpty)
        .map((found, declaration, _) =>
          s"$found is new: write the value for the existing calls, like $declaration = 0"
        ).toLeft(())
      body = Option(method.getBody).map(one =>
        Analyzer.blank(unit.source.text).substring(unit.at(one), unit.end(one))
      ).getOrElse("")
      _ <- old.map(_._1).find(found => !names.contains(found) && word(found).findFirstIn(body).nonEmpty).map(found =>
        s"$found is used inside the method"
      ).toLeft(())
      // Another method of this name with as many values would make a call ambiguous.
      _ <- units.flatMap(other =>
        declared(other).filter(node =>
          node.getName.toString == name && node.getParameters.size == old.size && !(other == unit && node == method)
        )
          .map(node => s"${other.source.name}:${other.line(other.at(node))}")
      ).headOption.map(place => s"Another $name with ${old.size} values is declared at $place").toLeft(())
      _ <- foreign.find(other => word(name).findFirstIn(Analyzer.blank(other.text)).nonEmpty).map(other =>
        s"$name is also named in ${other.name}, which cannot be changed"
      ).toLeft(())
      _ <- java.find(other =>
        ("::\\s*" + java_quote(name) + "(?![\\w$])").r.findFirstIn(Analyzer.blank(other.text)).nonEmpty
      ).map(other => s"$name is passed on as ::$name in ${other.name}").toLeft(())
    yield
      val order = given_.map((found, _, value) => old.indexWhere(_._1 == found) -> value.getOrElse(""))
      val calls = Vector.newBuilder[String]
      val texts = units.flatMap { one =>
        val text = one.source.text
        // Each change: the brackets of a call or of the declaration, and what stands there afterwards.
        val changes = mutable.ArrayBuffer.empty[(Int, Int, Vector[Either[(Int, Int), String]])]
        new TreePathScanner[Unit, Unit]:
          /** A method of a library with the same name, like String.replace: its calls stay as they are. */
          private def foreign: Boolean = Try {
            val called = getCurrentPath.getLeaf.asInstanceOf[MethodInvocationTree].getMethodSelect
            one.trees.getElement(com.sun.source.util.TreePath(getCurrentPath, called)) match
              case found: javax.lang.model.element.ExecutableElement =>
                val owner = found.getEnclosingElement
                owner.asType.getKind != javax.lang.model.`type`.TypeKind.ERROR && one.trees.getPath(owner) == null
              case _ => false
          }.getOrElse(false)
          override def visitMethodInvocation(node: MethodInvocationTree, p: Unit): Unit =
            val called = node.getMethodSelect match
              case found: IdentifierTree   => found.getName.toString
              case found: MemberSelectTree => found.getIdentifier.toString
              case _                       => ""
            if called == name && node.getArguments.size == old.size && one.end(node) > 0 && !foreign then
              val values = node.getArguments.asScala.toVector.map(value => one.at(value) -> one.end(value))
              val open = text.indexOf('(', one.end(node.getMethodSelect))
              changes +=
                ((
                  open,
                  one.end(node),
                  order.map((from, value) => if from >= 0 then Left(values(from)) else Right(value))
                ))
            super.visitMethodInvocation(node, p)
        .scan(one.tree, ())
        val found = changes.toVector
        if one == unit then
          val open = text.indexOf('(', one.nameAt(method, name) + name.length)
          val blank = Analyzer.blank(text)
          var depth = 0
          val close = (open until text.length).find { index =>
            if blank(index) == '(' then depth += 1 else if blank(index) == ')' then depth -= 1
            depth == 0
          }.get
          changes += ((open, close + 1, given_.map(item => Right(item._2))))
        val all = changes.toVector.sortBy(_._1)
        def render(from: Int, to: Int): String =
          val built = StringBuilder()
          var at = from
          all.filter((open, end, _) => open >= from && end <= to).foreach { (open, end, values) =>
            // One inside of another is written with the outer one.
            if open >= at then
              built ++= text.substring(at, open) ++=
                values.map(_.fold((a, b) => render(a, b), identity)).mkString("(", ", ", ")")
              at = end
          }
          built ++= text.substring(at, to)
          built.toString
        found.sortBy(_._1).foreach((open, _, values) =>
          calls += s"${one.source.name}:${one.line(open)}  ${name}" +
            values.map(_.fold((a, b) => text.substring(a, b), identity)).mkString("(", ", ", ")")
        )
        Option.when(all.nonEmpty)(one.source.name -> render(0, text.length)).filter(_._2 != text)
      }
      Changed(texts.toMap, calls.result())

  private def java_quote(name: String) = java.util.regex.Pattern.quote(name)

  /** `others` are the rest of the Java and Kotlin files: a static method may be used from them. */
  def problems(files: Vector[Analyzer.Source], others: Vector[Analyzer.Source] = Vector.empty): Vector[Diagnostic] =
    val units = parse(files)
    val words = (files ++ others).map(file => file -> "[\\w$]+".r.findAllIn(Analyzer.blank(file.text)).toVector)
    val mentions = words.flatMap(_._2).groupMapReduce(identity)(_ => 1)(_ + _)
    units.flatMap(unit => unusedImports(unit) ++ unusedLocals(unit) ++ unusedMethods(unit, mentions) ++ nulls(unit))

  /** Every name that the code reads or calls. */
  private def used(node: Tree): Set[String] =
    val found = mutable.Set.empty[String]
    node.accept(
      new TreeScanner[Unit, Unit]:
        override def visitIdentifier(node: IdentifierTree, p: Unit): Unit = found += node.getName.toString
        override def visitMemberSelect(node: MemberSelectTree, p: Unit): Unit =
          found += node.getIdentifier.toString
          super.visitMemberSelect(node, p)
        override def visitMemberReference(node: MemberReferenceTree, p: Unit): Unit =
          found += node.getName.toString
          super.visitMemberReference(node, p)
      ,
      ()
    )
    found.toSet

  private def unusedImports(unit: Unit_): Vector[Diagnostic] =
    val names = mutable.Set.empty[String]
    Option(unit.tree.getPackageAnnotations).foreach(_.forEach(note => names ++= used(note)))
    unit.tree.getTypeDecls.forEach(declared => names ++= used(declared))
    // A comment may point to a class too.
    """\{@link(?:plain)?\s+(\w+)|@(?:see|throws)\s+(\w+)""".r.findAllMatchIn(unit.source.text).foreach(found =>
      names += Option(found.group(1)).getOrElse(found.group(2))
    )
    unit.tree.getImports.asScala.toVector.flatMap { item =>
      val path = item.getQualifiedIdentifier.toString
      val name = path.substring(path.lastIndexOf('.') + 1)
      Option.when(name != "*" && !names(name))(unit.report(
        unit.at(item),
        s"The import of '$name' is never used",
        "Remove it"
      ))
    }

  private def unusedLocals(unit: Unit_): Vector[Diagnostic] =
    val found = Vector.newBuilder[Diagnostic]
    unit.tree.accept(
      new TreeScanner[Unit, Unit]:
        override def visitMethod(method: MethodTree, p: Unit): Unit =
          if method.getBody != null then
            val locals = mutable.ArrayBuffer.empty[VariableTree]
            // What is only written to is not used.
            val read = mutable.Set.empty[String]
            method.getBody.accept(
              new TreeScanner[Unit, Unit]:
                override def visitVariable(node: VariableTree, p: Unit): Unit =
                  locals += node
                  super.visitVariable(node, p)
                override def visitAssignment(node: AssignmentTree, p: Unit): Unit =
                  if !node.getVariable.isInstanceOf[IdentifierTree] then scan(node.getVariable, p)
                  scan(node.getExpression, p)
                override def visitIdentifier(node: IdentifierTree, p: Unit): Unit = read += node.getName.toString
              ,
              ()
            )
            // Fields of classes declared inside the method are not variables of it.
            val fields = mutable.Set.empty[Tree]
            method.getBody.accept(
              new TreeScanner[Unit, Unit]:
                override def visitClass(node: ClassTree, p: Unit): Unit =
                  fields ++= node.getMembers.asScala
                  super.visitClass(node, p)
              ,
              ()
            )
            locals.filterNot(fields).foreach { local =>
              val name = local.getName.toString
              // Lambda parameters and names that are ignored on purpose have no type written or are called "_".
              if !read(name) && name != "_" && !name.startsWith("ignored") && local.getType != null &&
                local.getInitializer != null
              then
                found += unit.report(unit.nameAt(local, name), s"The variable '$name' is never used", "Remove it")
            }
          super.visitMethod(method, p)
      ,
      ()
    )
    found.result()

  private val serialization = Set("readObject", "writeObject", "readResolve", "writeReplace", "readObjectNoData")

  private def unusedMethods(unit: Unit_, mentions: Map[String, Int]): Vector[Diagnostic] =
    val found = Vector.newBuilder[Diagnostic]
    val names = used(unit.tree)
    val declared = mutable.ArrayBuffer.empty[MethodTree]
    unit.tree.accept(
      new TreeScanner[Unit, Unit]:
        override def visitMethod(node: MethodTree, p: Unit): Unit =
          declared += node
          super.visitMethod(node, p)
      ,
      ()
    )
    declared.foreach { method =>
      val name = method.getName.toString
      val flags = method.getModifiers.getFlags.asScala.map(_.toString).toSet
      // An annotation may mean that a framework calls it.
      val called = !method.getModifiers.getAnnotations.isEmpty || name == "<init>" || name == "main" ||
        serialization(name)
      val unused =
        if flags("private") then !names(name)
        // A static method overrides nothing, so no name of it anywhere means nobody calls it.
        else
          flags("static") && !names(name) && mentions.getOrElse(name, 0) <= declared.count(_.getName.toString == name)
      if !called && unused then
        found += unit.report(unit.nameAt(method, name), s"The method '$name' is never used", "Remove it, or call it")
    }
    found.result()

  /** Follows one block from top to bottom: a variable that was just given null and is used before anything else could
    * change it. Whatever a condition, a loop or a lambda mentions is forgotten.
    */
  private def nulls(unit: Unit_): Vector[Diagnostic] =
    val found = Vector.newBuilder[Diagnostic]
    def isNull(expression: ExpressionTree): Boolean = expression match
      case literal: LiteralTree => literal.getKind == Tree.Kind.NULL_LITERAL
      case _                    => false
    def dereferences(node: Tree, empty: mutable.Set[String]): Unit =
      node.accept(
        new TreeScanner[Unit, Unit]:
          private def check(target: ExpressionTree, where: Tree): Unit = target match
            case id: IdentifierTree if empty(id.getName.toString) =>
              found += unit.report(
                unit.at(where),
                s"'${id.getName}' is null here, so this throws NullPointerException",
                s"Give ${id.getName} a value first, or check it with != null"
              )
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
            if node.getKind == Tree.Kind.CONDITIONAL_AND || node.getKind == Tree.Kind.CONDITIONAL_OR then
              empty --= used(node)
            else super.visitBinary(node, p)
          override def visitLambdaExpression(node: LambdaExpressionTree, p: Unit): Unit = empty --= used(node)
          override def visitNewClass(node: NewClassTree, p: Unit): Unit =
            scan(node.getArguments, p)
            if node.getClassBody != null then empty --= used(node.getClassBody)
          override def visitSwitchExpression(node: SwitchExpressionTree, p: Unit): Unit = empty --= used(node)
          override def visitAssignment(node: AssignmentTree, p: Unit): Unit =
            scan(node.getExpression, p)
            node.getVariable match
              case id: IdentifierTree =>
                if isNull(node.getExpression) then empty += id.getName.toString else empty -= id.getName.toString
              case other => scan(other, p)
        ,
        ()
      )
    unit.tree.accept(
      new TreeScanner[Unit, Unit]:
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
      ,
      ()
    )
    found.result()
