# Differences between aivrelon and IntelliJ IDEA

A list of what turned up while developing two Kotlin applications (a to-do list in aivrelon, a temperature converter in IntelliJ).
The "Status" column says whether it was checked.

| # | What | aivrelon | IntelliJ IDEA | Status |
|---|-----|----------|---------------|--------|
| 1 | Where the Kotlin compiler comes from | Only `kotlinc` from PATH. A `kotlinc` file was not found in the IDE. | Built in: `plugins\Kotlin\kotlinc` inside the installation. | Checked. Fixed: aivrelon looks for the compiler in `.tools\kotlinc`, in PATH and in IntelliJ installations (`KotlinHome`). |
| 2 | Running `kotlinc.bat` from IntelliJ | — | `kotlinc.bat` does not work when the install path has spaces: `Could not find or load main class org.jetbrains.kotlin.preloading.Preloader`. | Checked. Fixed: the compiler is started directly with `java -cp lib\* org.jetbrains.kotlin.cli.jvm.K2JVMCompiler`. |
| 3 | Encoding of program output | Output was read in the system encoding. Cyrillic showed as `????` or as `Ð”ÐµÐ»Ð°`. | Not checked (UTF-8 expected). | Checked in aivrelon. Fixed: Java and Kotlin run with `-Dstdout.encoding=UTF-8`, the IDE reads output as UTF-8. |
| 4 | Opening a project folder | A folder opens from the menu, from Recent and by a command-line argument. | `idea64.exe <folder>` with an instance already running gave `Start Failed`: the process is running, the socket did not come up (`Invalid argument: bind`). The project did not open. | Checked. |
| 5 | How Kotlin is run | The Run button compiles the file (`kotlinc`, then `java -jar`) and shows the output in a panel. | Through a run configuration or the green arrow at `fun main`. In IntelliJ the green button and Run give "The file in the editor is not runnable", although a module and JDK 25 are set. The reason was not found. | Checked in aivrelon. Does not run in IntelliJ (see the description). |
| 6 | Restoring after a restart | Opens the last project and its tabs, not the demo. | By default reopens previous projects. | Checked in aivrelon (a restart brought back `aivrelon-windows` with `Program.cs`). Not checked in IntelliJ. |
| 7 | A second project | Asks: "This window" or "New window". | Opens the project in a new window or replaces the current one, depending on a setting. | In aivrelon the project choice was checked; the "New window" button was checked only by a test of the start command. Not checked in IntelliJ. |
| 8 | Folder chooser | The Windows system dialog. | IntelliJ's own dialog. | Checked in aivrelon. Not checked in IntelliJ. |
| 9 | Building without a build file | The compiler is called directly, Gradle is not needed. | Kotlin usually needs an SDK and a module setup. | Not checked. |

## Results

- The to-do application (`C:\Users\Msi\kotlin-web-aivrelon`): built and run in aivrelon. Adding an item over HTTP works, Cyrillic is kept. Port 8081.
- The temperature converter (`C:\Users\Msi\kotlin-web-intellij`): built with the compiler bundled with IntelliJ and checked over HTTP (`36.6 °C = 97.9 °F = 309.75 K`). It was not run from IntelliJ itself. Port 8082.

## What is left

- Open `C:\Users\Msi\kotlin-web-intellij` in IntelliJ (File → Open) and run it with the green arrow at `fun main`, then update rows 5, 7, 8 and 9.
- Check how IntelliJ prints Cyrillic in the run console (row 3).
