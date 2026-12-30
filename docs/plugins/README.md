# aivrelon plugins

A plugin adds to aivrelon what you are missing: a button, a request to AI, a code template, a theme or a whole panel.

| Chapter | For whom |
|---|---|
| [1. Your first plugin in 5 minutes](1-first-plugin.md) | Everyone. No programming needed |
| [2. A plugin with the help of AI](2-with-ai.md) | Those who want to just describe the idea in words |
| [3. A plugin with a script](3-script.md) | Those who program a little |
| [4. Full access](4-full-access.md) | Those who write Java and want to change the window itself |
| [5. Porting a JetBrains plugin](5-from-jetbrains.md) | Those who have a favourite plugin for IntelliJ IDEA |
| [Reference](reference.md) | All fields, events and actions |
| [Changes of the API](api-changes.md) | What each version of the plugin API added |
| [Packages and the catalog](packages.md) | How plugins of the catalog are delivered, checked and published |

Ready examples are in [examples/plugins](../../examples/plugins/README.md), a starter for a new plugin in [plugin-kit](../../plugin-kit).

## What to choose

- A button that asks AI, inserts text or runs a program → chapter 1.
- The plugin has to watch a file itself, calculate, change text or show a panel → chapter 2 or 3.
- The window itself has to change, a language has to be added or something of your own drawn → chapter 4.
- There is already a plugin or theme for IntelliJ IDEA → chapter 5.

## How to share

Zip the plugin folder and change the extension `.zip` to `.aivplugin`. The other person installs this file through **Settings → Plugins → Install file…**.

The examples are in the catalog (**Settings → Plugins → Catalog…**) as packages: see [Packages and the catalog](packages.md).
