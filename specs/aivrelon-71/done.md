# aivrelon-71: what was done

Remark about debugging in a browser (section 12.6).

**Run → Debug in Browser…**: opens an address (or an open `.html`) in Chrome, Edge or Chromium with a separate empty
profile and stops at points in the project's JavaScript files; values, steps and console output are in the Debug tab.

Checked by a test on a Mac with real headless Chrome (stop and a variable's value). Not checked: a site from a development
server, the menu item in the window. Source maps are not read: TypeScript and built code are not tied to sources.
