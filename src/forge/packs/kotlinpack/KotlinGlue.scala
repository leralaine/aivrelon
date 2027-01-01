package forge
package packs.kotlinpack

/** What the base reaches of the Kotlin pack. Nothing outside `forge.packs` names this code: the base finds it through
  * [[PackLoader]], so a base without the pack never loads the Kotlin compiler.
  */
object KotlinGlue extends KotlinPackCode:
  def find(files: Vector[Analyzer.Source], openInView: Boolean): Option[Vector[Diagnostic]] =
    // The compiler looks for its parts through the loader of the thread as well as its own.
    val thread = Thread.currentThread
    val before = thread.getContextClassLoader
    thread.setContextClassLoader(getClass.getClassLoader)
    try KotlinLazy.find(files, openInView)
    finally thread.setContextClassLoader(before)
