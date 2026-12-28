# Suggestions for aivrelon

What was noticed during work and is not done yet is written here. The file can be given to Claude or another AI: each item says what is wrong and what is proposed. Finished items are removed.

## Noticed on 25.12.2026

1. **Three repositories with the same code.** `src` and `test` are the same in the repositories for Mac, Windows and Linux, so every feature has to be carried over three times. Proposal: one repository with a separate build and a separate installer for each system. Needs the owner's decision: she asked for separate repositories before.
2. **A test depends on the environment.** `FindMainTest` "a Java program of several files runs" fails when the `JAVA_TOOL_OPTIONS` variable is set: Java prints a line about it, and the test compares the whole output. Proposal: remove the variable for the program started in the test.
3. **Renaming a class compares words.** The same words in comments and strings change too. Proposal: for Java use the compiler from the JDK and find the real references to the class.
4. **Open tabs of the demo project.** When the demo is first saved into a folder, an open tab may not be restored and the first file opens. Proposal: carry the tab names over into `src/`.
5. **Drag and drop in the tree.** As in IntelliJ: moving a file with the mouse into another folder with the same code update as Move.
6. **Several files at once.** Select several rows of the tree and delete, copy or move them together.
