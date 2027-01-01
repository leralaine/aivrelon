package forge

import forge.packs.kotlinpack.KotlinParser

/** Files read side by side give the same trees as files read one after another. */
class KotlinParserTest extends munit.FunSuite:
  test("many Kotlin files are read side by side into the same trees") {
    val files = Vector.tabulate(24)(i =>
      s"src/F$i.kt" -> (1 to 40).map(k =>
        s"class C${i}_$k(val a: Int) { fun f(x: Int) = if (x > $k) x - a else listOf(1, 2).sum() }"
      ).mkString("\n")
    )
    def shape(tree: org.jetbrains.kotlin.psi.KtFile) =
      KotlinParser.all(tree).map(_.getClass.getSimpleName).mkString(",")
    val together = KotlinParser.parseAll(files)
    val alone = files.map((name, text) => KotlinParser.parse(name, text))
    assertEquals(together.map(_.getName), files.map((name, _) => name.split('/').last))
    assertEquals(together.map(shape), alone.map(shape))
    assert(together.forall(tree => !KotlinParser.broken(tree)))
  }
