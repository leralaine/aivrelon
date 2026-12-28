# aivrelon-7: what was done

## C# (25.12.2026)

- `.cs` files: colouring, file outline, comments, folded `using`, ready pieces of code. The language is turned off like the others. `.razor` and `.cshtml` pages are coloured as HTML.
- `using` is added by itself while you type: for the project's classes and the most frequent .NET classes. What .NET includes itself is not written a second time.
- The invisible mark with which Windows programs start a file is kept in place.

## .NET panel

It appears on the left when the folder has `.sln`, `.slnx` or `.csproj`. The `bin` and `obj` folders are hidden.

- Build, run, run again after every edit, test, restore packages, clean, publish.
- Build errors are shown in Problems, a press opens the line. The Build menu works with .NET too.
- xUnit, NUnit and MSTest tests are in the Tests tab: all or one file, a failed one opens at the right line.
- NuGet packages: add, update, remove. The command is visible before the run. Another project can be referenced.
- No .NET SDK: the program says so and leads to Microsoft's page. It installs nothing itself.

## New project

File → New Project: console program, web service, site, Blazor, library with tests. `dotnet new` creates them.

## Exact hints

Errors while typing, go to definition and renaming across the project come from Microsoft's C# language server. If it is absent, the panel offers to install it and shows the command. It loads the project, so the program asks permission first.

## What is not there yet

- Debugging of .NET: breakpoints work only in Node.js.
- F# and Visual Basic open as text. WPF and WinForms windows are not drawn.

## How it was checked

- The `DotnetTest` suite and all earlier ones, a walk in the window without .NET installed.
- Real projects, build, tests, packages and the language server are checked by GitHub on Windows. .NET is not installed on this Mac, and was not installed for the check.
