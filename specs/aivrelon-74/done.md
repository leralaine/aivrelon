# aivrelon-74: what was done

Remark A-01: split `ForgeIde.scala` — the beginning.

The Database and Docker panels (aivrelon-68), the Find in Files window (`FindWindow.scala`) and the JVM tab
(`JvmPanel.scala`) were moved out of it into their own files. Each part receives from the window only what is listed in its `Ide`.

`ForgeIde.scala` is still about 4,900 lines: editor, running, settings and AI remain in it. The Find in Files window and the JVM
tab were not opened by hand after the move.
