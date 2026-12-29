package forge

import org.jetbrains.kotlin.cli.FrontendConfigurationKeysKt
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.cli.jvm.compiler.{EnvironmentConfigFiles, KotlinCoreEnvironment}
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.com.intellij.psi.{PsiElement, PsiErrorElement}
import org.jetbrains.kotlin.config.{CommonConfigurationKeys, CompilerConfiguration}
import org.jetbrains.kotlin.psi.{KtFile, KtPsiFactory}

/** The parser of the Kotlin compiler. Its environment is made once, at the first Kotlin file, and lives as long as the
  * program.
  */
object KotlinParser:
  private lazy val factory: KtPsiFactory =
    // There is no IDEA installation around: the compiler must not look for one.
    System.setProperty("idea.io.use.nio2", "true")
    val configuration = CompilerConfiguration()
    configuration.put(CommonConfigurationKeys.MESSAGE_COLLECTOR_KEY, MessageCollector.Companion.getNONE)
    // The compiler asks for the list of its plugins, and there are none.
    FrontendConfigurationKeysKt.setExtensionsStorage(configuration, CompilerPluginRegistrar.ExtensionStorage())
    val environment = KotlinCoreEnvironment.Companion.createForProduction(
      Disposer.newDisposable(),
      configuration,
      EnvironmentConfigFiles.JVM_CONFIG_FILES
    )
    KtPsiFactory(environment.getProject, false)

  def parse(name: String, text: String): KtFile =
    synchronized(factory.createFile(name.split('/').last, text.replace("\r\n", "\n")))

  /** The files read side by side. The parser builds a tree only when it is first walked, so each tree is walked once
    * here, on the threads of the common pool: 100 large files take a quarter of the time they take one after another.
    */
  def parseAll(files: Vector[(String, String)]): Vector[KtFile] =
    val made = files.map((name, text) => parse(name, text))
    if made.size > 1 then
      java.util.Arrays.stream(made.toArray).parallel().forEach(tree => { all(tree).foreach(_ => ()); () })
    made

  /** The element and everything inside it, in the order of the text. */
  def all(element: PsiElement): Iterator[PsiElement] = Iterator(element) ++ element.getChildren.iterator.flatMap(all)

  def broken(file: KtFile): Boolean = all(file).exists(_.isInstanceOf[PsiErrorElement])
