//> using scala 3.10.1
//> using jvm 25
// A warning is an error: an import nobody uses, or a call that is on its way out, must not pile up again.
//> using options -Wunused:imports,privates,locals,patvars,implicits,nowarn -deprecation -feature -Werror
//> using mainClass forge.Main
//> using exclude examples
//> using exclude tools
//> using resourceDir resources
// Without a classifier JavaFX takes the build for the system it is resolved on.
//> using dep org.openjfx:javafx-controls:27.0.1.1
//> using dep org.fxmisc.richtext:richtextfx:0.11.8
//> using javaOpt "-Djavafx.enablePreview=true"
//> using javaOpt --enable-native-access=ALL-UNNAMED
// google-java-format reads Java with the parser of the compiler.
//> using javaOpt "--add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED"
//> using javaOpt "--add-exports=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED"
//> using javaOpt "--add-exports=jdk.compiler/com.sun.tools.javac.file=ALL-UNNAMED"
//> using javaOpt "--add-exports=jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED"
//> using javaOpt "--add-exports=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED"
//> using javaOpt "--add-exports=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED"
//> using dep com.google.googlejavaformat:google-java-format:2.0.0
//> using test.dep org.scalameta::munit::1.3.7
// Tests keep Java preferences in the memory of their JVM (forge.MemoryPreferencesFactory): on macOS the store of the
// system is one file per user, and full runs in several worktrees at once lost each other's writes (aivrelon-185).
//> using test.javaOpt "-Djava.util.prefs.PreferencesFactory=forge.MemoryPreferencesFactory"
//> using dep com.google.code.gson:gson:2.15.0
// The parser of Kotlin. Its formatter needs an older one and is fetched by tools/FetchKtfmt.scala, see Ktfmt.
//> using dep org.jetbrains.kotlin:kotlin-compiler-embeddable:2.5.0
