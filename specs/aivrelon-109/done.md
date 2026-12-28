ForgeIde.scala: 5049 → 308 lines. The build and tests pass (AppMenuTest now reads IdeMenus.scala).
A window was started: project, settings sections, side panels, menu, assistant, suggestions — without errors. Debugging, running programs and Git were not checked by hand.
The parts are still one window with shared state: this is a split into files, not independent controllers.
