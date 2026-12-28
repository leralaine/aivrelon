# aivrelon-109: cut up ForgeIde.scala

Item 1 from docs/code-review-2026-12-27.md. The code of the main window is spread by function over `src/forge/Ide*.scala` (traits of `ForgeIde`),
without changing behaviour: methods are moved as they are, fields go there too if they need nothing from the window itself.
