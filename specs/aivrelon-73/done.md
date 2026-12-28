# aivrelon-73: what was done

Remark A-06: full-access plugins on the window thread.

They cannot be removed from this thread: they build parts of the window themselves, and all existing plugins would break; Java does not
allow stopping hung code from outside. So now they are watched:

- a call longer than a second: a message in the status bar and in Logs, with the plugin's name;
- a call longer than 15 seconds is written down at once: if the window had to be closed by force, at the next start this plugin is turned off.

Plugin isolation is not solved by this. Checked by a test; not tried with a real hung plugin in the window.
