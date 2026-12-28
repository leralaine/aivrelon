# aivrelon-9: what was done

## First start (25.12.2026)

- A new person sees files and the editor. AI, databases, Docker, build and console are off, AI access to code too.
- A small window with three buttons: choose a preset, set it up in detail, leave it so. It appears once.
- Whoever already used aivrelon notices nothing: no window, everything on as before.

## Presets

31 presets: 2–5 for a language, "Learning to program" and "Only notes and texts". Several can be chosen, they add up.

A preset changes languages, panels on the left, console tabs, mode, code templates, build tool and the first new project template. Before agreeing you see what appears, what goes away and which programs are missing. The last change can be undone.

So that presets really differ, these were added:

- code templates by occupation: 24 sets, more than a hundred items;
- new projects in Python (5), Java, Kotlin, Go (2), Rust (2), C++ (2) and Swift;
- running a program in the project folder, not a separate copy: Python takes packages from `.venv`, Go, Rust, Swift and Gradle run the whole project.

If a language is off, its files in the project are hidden. Now above the file list it says how many there are and which. A press opens the language list.

## Detailed setup

Ten sections: languages, look, editor, panels, plugins, AI, Git and accounts, databases and Docker, build and run, keys. The main questions on top, the rare ones under More. There is a search and a picture of the window that changes at once.

Open it later: Configure → My setup or Presets, the aivrelon menu on Mac, the word setup in search.

## Check

- `PresetsTest`: presets are whole and differ from each other, templates insert correctly, the setup is saved and read, programs run in place.
- Python and Go projects were created and run on a Mac. Projects with packages, Rust, Java, Kotlin and C++ are checked on Windows in GitHub.
- The windows were walked step by step in the light and dark theme.
- Not checked: the Swift template by running it, presets with Android SDK and Unity on a computer that has these programs.
