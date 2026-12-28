# aivrelon-75: what was done

Remarks Q-02 and UX-02: checks of the window and accessibility.

New tests build parts of the window (Database and Docker panels, JVM and Debug tabs) without showing them on screen and check that
every control has a name for screen readers and that buttons do not go past the edge.

UX-02 (buttons appear disabled to the macOS accessibility service) is not fixed: the reason is in JavaFX 25.0.1. A new version of
JavaFX can be checked only after downloading it. The tests do not build the whole main window.
