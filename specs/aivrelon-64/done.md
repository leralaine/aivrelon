# aivrelon-64: what was done

All five remarks of the "performance and code organization" review (27.12.2026) are fixed.

1. **Replace All** counts and writes closed files in the background. A replacement is tied to the text it was counted on: if the file was changed
   meanwhile, it is not touched, and the IDE names such files.
2. The **project tree**, when a folder is opened again, forgets the former items (`FolderTree`).
3. An **emptied but not saved file** counts as empty: search and replace do not take the old text from disk (`Project.loaded`).
4. The **tree filter** rebuilds it after a pause of 150 ms, shows no more than 1000 lines and after clearing returns the opened
   folders.
5. **Terminal selection** is ordered once per frame.

Not done from the report's advice: reading a large folder and filtering names in the background. Delay times and memory were not measured.
Checked by tests (empty buffer, someone else's edit between counting and writing, 50 folder openings, selection). The Find in Files window and
the tree filter were not checked by hand: nothing types into their fields in the background. Not compared with IntelliJ.
