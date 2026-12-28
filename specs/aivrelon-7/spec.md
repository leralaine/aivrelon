# aivrelon-7: .NET

Status: done, see [done.md](done.md)
Branch: `aivrelon-7`

## Why

So that work with .NET can start in aivrelon: open a project, write code, build, run and test.

## Requirements

- **NR-01.** A new language C#: `.cs` files, colouring, completion, file outline, comments, folded `using`. It can be turned off like the other languages.
- **NR-02.** The program recognizes `.sln`, `.slnx` and `.csproj` projects and shows their files. The `bin` and `obj` folders are hidden.
- **NR-03.** The Build menu and build panel: restore packages, build, clean, run, test. All through `dotnet`.
- **NR-04.** Running a program with Main and the Run button, output visible in Services.
- **NR-05.** New project: console program, web service, library, tests. `dotnet new` creates them.
- **NR-06.** Build errors are visible in Problems, a press opens the right line.
- **NR-07.** NuGet packages: add and remove.
- **NR-08.** If the .NET SDK is not installed, the program says so and leads to Microsoft's download page. It installs nothing itself.
- **NR-09.** Works on Mac, Windows and Linux.

## Order of work

1. The C# language and project files.
2. Build, run, tests and errors in Problems.
3. New project and packages.

## What there will not be yet

- F# and Visual Basic: only open and edit as text.
- Real debugging. Renaming across the project appeared together with the language server.
- Drawing WPF and WinForms windows.
