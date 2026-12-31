# aivrelon-149: Plugin fixes for the LTS release of Plugin Studio

Problem: an audit of Plugin Studio found faults whose cause is here, in the files that Studio copies (`sync.sh`) and in the
window's side of **Try in aivrelon**. The whole specification with every finding is in `aivrelon-plugin-studio`,
`specs/aivrelon-149/spec.md`; the numbers below are from it.

What changes:

1. **P1-05.** Try switched a plugin on that the person had switched off, and took a plugin from any folder with the same id.
   A version is installed without a question only when the plugin is on, asks for nothing more and comes from the folder
   that the person agreed to try. Installing from elsewhere and removing forget that folder.
2. **P1-06.** With Java files in `src` the jar is always built from them. Before, an archive with an old jar kept it, while
   the check had looked at the sources.
3. **P1-04.** A script that is only being checked gets the ordinary variables of the environment and no others. The check starts
   only the command that the person saw.
4. **P2-01.** The check uses every item of the panel, not the first 30. It can be stopped when the window closes.
5. **P2-03.** aivrelon writes down what became of a request to try a plugin (installed, declined, failed), so Studio can tell
   it. The newest version saved while the question is open is installed after the answer.
6. **P2-07.** `PluginShortcut`, `CommandLine` and `PluginManifest.details` stand apart from the menus and the languages.
   Studio then needs 32 files and no compiler of Kotlin. Nothing changes in what they do.

After three reviews (every remark with its decision is in `specs/aivrelon-149/remarks.md` of Studio):

7. A request, its answer and its withdrawal carry a number, the time of the file. A file is renamed before it is read. An
   older Studio or aivrelon still understands the request.
8. A quiet update is decided and installed under the lock that the switch **On** takes too. A failure puts back the old
   version and what the person allowed it.
9. A build writes only to a `.jar` inside the plugin and outside of `src`, never over `plugin.json`.
10. An import from JetBrains leaves out other plugins in the folder.
11. In a question that destroys something Enter means **Cancel**. Warnings can be read on every theme, and the focus is seen
    on every button.

After the second round of reviews:

12. Every request has an answer file of its own. An older version never replaces a newer one, and a withdrawal counts until
    the moment the plugin is replaced.
13. An update of a plugin that is switched off leaves it off, whatever it asks for.
14. A script that is checked gets variables by their exact names: `LC_API_KEY` no longer passes as a setting of the language.
15. A check that takes too long is a failed check. The command that is shown has no invisible characters.
16. Packages of plugins inside the folder are neither copied nor put into the jar.
17. The importer also reads the resources of modules that the person chose, wherever they lie.

After the third round:

18. A request with its number inside goes to `~/.aivrelon/try2`, where only this and later versions look. This program tells
    that it does (`~/.aivrelon/speaks`), so Studio knows it from an older one, which keeps reading `try`.
19. A folder is not copied while Studio saves several files in it, nor kept when it changed during the copying.
20. A program that does not listen is ended by force also when aivrelon itself ends in that moment.

After the fourth round:

21. Studio marks a save in `~/.aivrelon/saving`, never in the folder of the plugin. A copy is compared with the folder byte by
    byte. One that does not come to rest is refused with the reason, not installed.
22. An installation has a journal with what the person had allowed. One that was interrupted is taken back at the next start,
    and the plugin does not run before that.
23. A request is meant for one program. An older aivrelon gets a copy that does not change any more, and is asked once: its
    number is settled before it can see it.
24. The answer `superseded` is different from `installed`. Copies of one folder are prepared one after another.
25. The question about a replacement names the old and the new folder and what changed, and its button says
    **Replace and turn on**.
26. **On** works in the background. A dialog is never higher than the screen: its text scrolls and its buttons stay.
27. A script that was told to stop is ended also when aivrelon closes in that moment.
28. The check, the installation and the package use the same input files. A licence is not read from a hidden folder or a link.

After the fifth round:

29. Every press of **Try** has a name of its own (a route). Requests, answers and withdrawals belong to it, so two running
    Studios do not take back or answer each other's. Only the aivrelon in the version that Studio saw takes the request.
30. A list of the installed files with their digests lies beside them (`.aivrelon-installed`). A replacement keeps the data that
    the plugin made there; what both sides changed goes to `.old-data`. A program that something else than aivrelon changed
    there runs only after a new question.
31. A save of Studio that could neither finish nor go back leaves its mark, and nothing is installed from that folder until the
    author has looked at the files.
32. Switching, approving and installing share one lock between programs and read the newest settings. A question names the
    version that it is about: when another one was installed meanwhile, the answer does not count.
33. Commands are compared argument by argument and shown so that `a b` and `a`, `b` look different.
34. A script starts again only when the earlier process has ended.
35. The card of an interrupted installation says what is wrong, has no switch and names what **Remove** deletes.
36. A licence is taken only from the plugin itself, not from its libraries. The schema refuses the jar paths that the program
    refuses.

After the sixth round:

37. A copy of a folder counts only when no save there failed while it was made. An answer about a failed save settles the
    failures that were shown, not a later one.
38. A replacement carries over data only. A program that did not come with the version before, or was changed since, goes to
    `.old-data`: also what `main` or `jar` names, whatever it is called. What was installed stays known after a new answer.
    The card names programs beside the script that did not come with it.
39. An answer is about the bytes that were there when the question was put. The programs are read again, without a cache,
    before every start: the first, one after a failure and one that waited. `main` and `jar` lie where aivrelon installs them.
40. A command of the user and a program that starts by itself are different things, also when the words are the same. The
    first question shows what starts by itself, and the catalog says it part by part (`starts`).
41. **Replace** does not turn on what was switched off since the question. A switch and **Remove** are about the installation
    that the card shows. Without the lock or the newest settings nothing is changed.
42. A script whose earlier process does not end waits until it is gone, and the card says so.
43. Requests are ordered by their own number in every aivrelon, one that is taken back never takes another one with it, a refusal answers what was sent before it, and a request that
    waited for half a day is over. One that was taken back in time is answered too, so Studio knows that no question is open. The version of a program includes its jar and settings, not only the launcher.
44. An interrupted installation is on the page also without a folder, and names only the copies that exist.
45. The licence of another module is not the licence of the plugin. The schema and the program agree about names of jars.

After the first review on GitHub and its checks:

46. A script that fails in a check does not run a second time there.
47. A link among the files of a plugin is a program like any other: an answer is about the place it leads to and what lies
    there. One plugin whose files cannot be read is shown as broken, and the others stay on the page.

After the seventh round:

48. A question is about one installation on every way: a late answer to **Replace**, **Remove** or an update of the catalog
    neither stops nor replaces a version that came meanwhile.
49. A catalog that does not say what a plugin starts (`starts`) is not enough to agree to it: when the download starts
    something that the installed version does not, the user is asked again with the exact commands before anything changes.
50. Enter alone agrees to nothing in the catalog either.
51. The program of an installation that has no full list of files goes to `.old-data` too: nobody knows whether the user has
    changed it.
52. The page does not say that a plugin has no use for its old files. The question names all of them, and only these are
    deleted.
53. A request that was taken back (`withdrawn`), found too late (`expired`) or left behind by a newer one (`superseded`) has
    its own answer.
54. Names and commands in a question are shown as they are: `…` in them is written as `\u2026`.

How we check: `PluginTest`, `PluginPageTest`, `PluginScriptTest`, `UiDialogTest`, `JetBrainsImportTest`, `PluginDocsTest`, `AppCatalogTest` ("Plugin Studio asks before it turns a switched-off plugin
on"), then `scripts/check.sh --all` and the tests of Studio after `sync.sh`.
