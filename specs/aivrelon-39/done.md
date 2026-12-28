# aivrelon-39: what was done

- Before every save the previous text of a file is put into `~/.aivrelon/history` (outside the project, access only for the
  owner; up to 50 versions of a file, 30 days).
- **File → Local History…**: versions by time, how they differ from the current text, **Restore This Version** (into the editor,
  undone with Undo).
- All tests passed, the application was built. The window itself was not opened. Deleted and renamed files cannot be returned this way.
- Note: copies are made for files with passwords too (for example `.env`).
