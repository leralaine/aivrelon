# aivrelon-169: Left panel: show tool names

Problem: the left rail shows only icons. The names are in tooltips, but for tools a person does not know yet (Agents
and Battle, Flight Recorder, Live Backend Map, Workflows) the name alone does not say what the tool does, and a person
has to hover over every icon to find one.

Requirements:

- R1. Settings → Appearance has "Show tool names on the left panel", off by default. It is also in the Look section of
  the setup window. The value is kept in the preferences (`rail.names`) as soon as it changes, and read at start.
- R2. When it is on, the rail gets wider and every button shows its name next to its icon: the panels, the tools of a
  project, Settings, and the buttons of plugins (a plugin's command by its title, a plugin's panel by the panel's
  title). When it is off, the rail is as before. Turning it on or off changes the rail at once.
- R3. Every built-in button of the rail has a tooltip with its name and a short line of what it does, for example
  "Flight Recorder" and "See the history of proposals, changes, checks and commits". The accessible text stays the
  name alone. A name cut by the width of the rail is still whole in the tooltip.
- R4. The rail keeps scrolling in a short window, with or without names.

How we check (`scripts/check.sh RailTools AppRailNames AppWords AppTasks`, then `--all`):

- `RailToolsTest`: every built-in button of the rail has a line of what it does; the tooltip is the name and that line;
  the five lines of the report are word for word; a name with no line (a plugin's) gives the name alone.
- `AppRailNamesTest` (window): by default the buttons have no text and the rail is narrow; turning the setting on
  gives every button its name as text and the rail is wider; the preference is written at once; the tooltip of Flight
  Recorder names what it does; turning it off takes the names away; `state.load` of the written preferences reads the
  setting back.
- `AppWordsTest` and `AppTasksTest` keep finding the rail's buttons by their accessible text.
