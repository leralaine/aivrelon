# aivrelon-3: lighter and darker theme

Status: done 25.12.2026
Branch: `aivrelon-3`

## Why

A ready theme could not be made a little lighter or darker. Now it is one slider.

## Requirements

- **TR-01.** Settings → Appearance has a **Darkness** slider from 0 (the lightest) to 100 (the darkest).
- **TR-02.** The current violet theme (Graphite, also aivrelon in the Full IDE profile) stands at 60%. Other themes have their own mark. At it a theme looks exactly as before.
- **TR-03.** Colours change smoothly, the hue of a theme is kept: green stays green. Around 30% a theme switches once from dark to light: text in the middle could not be read.
- **TR-04.** Text is readable at any value: contrast at least 4.5, secondary at least 3, code at least 7.
- **TR-05.** Every theme remembers its value. The **Original** button returns the original look.
- **TR-06.** It works for themes from AI and themes of plugins too. Contrast does not change: it is needed exactly as it is.
- **TR-07.** The change is visible at once in all windows; the program icon follows the theme if that is on.
