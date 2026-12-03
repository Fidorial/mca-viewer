# MCA & NBT Viewer

![License: MIT](https://img.shields.io/badge/license-MIT-green.svg)
![IntelliJ Platform 2024.2+](https://img.shields.io/badge/IntelliJ%20Platform-2024.2%2B-blue)
![Java 21](https://img.shields.io/badge/Java-21-orange)

An IntelliJ Platform plugin that opens Minecraft world files directly in the IDE, like any other file, so you no longer have to switch to NBT Explorer.

Open a region file (`.mca`) or an NBT file (`level.dat`, a structure, a schematic...) and you get a tree view in the style of NBT Explorer, with a details pane, full editing and safe saving.

## Features

- **Region files**: Anvil `.mca` and McRegion `.mcr`, from `region/`, `entities/` and `poi/`. Every saved chunk is listed with its world coordinates and is only decompressed when you expand it.
- **All chunk compressions**: GZip, Zlib, uncompressed, **LZ4** (Minecraft 1.20.5+), and oversized chunks stored in external `c.X.Z.mcc` files.
- **NBT files**: `level.dat`, `playerdata/*.dat`, structure `.nbt`, `.schem`, `.schematic`, `.litematic`... GZip, Zlib or uncompressed, detected automatically.
- **Details pane**: the selected tag shown as SNBT, arrays shown as tables, UUIDs decoded, plus chunk information (position, block range, sectors, compressed size, last save time, `DataVersion`, status).
- **Editing**: change values, rename, add, delete or reorder tags, edit any tag as SNBT, paste SNBT, delete whole chunks. Undo / redo, then save with **Ctrl+S**.
- **Safe saving**: refuses to write while the world is open in Minecraft, writes atomically, keeps a `.bak` copy, and only rewrites the chunks you edited.
- **Clipboard helpers**: copy as SNBT (ready for `/data merge`), copy a value, a name or an NBT path (ready for `/data get`).
- **Quality of life**: type to search the tree; the view reloads automatically when Minecraft saves the file.

## Supported files

| File | Typical location | Notes |
|---|---|---|
| `r.X.Z.mca` | `region/`, `entities/`, `poi/` (in the world folder and in each dimension folder) | Anvil format (Minecraft 1.2+) |
| `r.X.Z.mcr` | `region/` | McRegion format (Beta 1.3 to 1.1) |
| `c.X.Z.mcc` | next to the region files | External chunks larger than 1 MiB |
| `level.dat`, `level.dat_old` | world folder | Recognised by content |
| `*.dat` | `playerdata/`, `data/` | Recognised by content |
| `*.nbt` | `generated/`, data packs | Structure files, recognised by content |
| `.schem`, `.schematic`, `.litematic` | anywhere | Schematic formats |

`.nbt` and `.dat` files are recognised by their content rather than by their extension, so the plugin does not take over files that belong to other tools.

Only **Java Edition** files are supported (big-endian NBT). Bedrock Edition worlds are not.

## Requirements

- Any JetBrains IDE built on the IntelliJ Platform **2024.2 or newer**: IntelliJ IDEA (Community or Ultimate), PyCharm, WebStorm, CLion, Rider, and so on. The plugin only depends on the base platform.
- Works side by side with the [Minecraft Development](https://plugins.jetbrains.com/plugin/8327-minecraft-development) plugin.

## Installation

1. Build the plugin (see [Building from source](#building-from-source)), or get the `.zip` from a release.
2. In your IDE, open **Settings → Plugins**.
3. Click the gear icon, then **Install Plugin from Disk...**, and choose `mca-viewer-1.0.0.zip`.
4. Restart the IDE if it asks you to.

## Usage

Open any supported file from the Project view. It opens in an **NBT Tree** editor:

- **Left**: the tree. In a region file, each chunk appears as `Chunk [x, z]` with its world position, and its data is only read when you expand it.
- **Right**: the details of the selected node.
- **Top**: the toolbar (save, reload, add, edit, delete, undo, redo, expand / collapse, copy) and a status line with the chunk count, region position and compression.

Right-click a node for every action. Start typing anywhere in the tree to search it.

### Keyboard shortcuts

| Action | Shortcut |
|---|---|
| Save | Ctrl+S |
| Edit value | F2 |
| Rename | Shift+F6 |
| Add tag | Alt+Insert or Insert |
| Delete tag / chunk | Delete |
| Paste SNBT as a new tag | Ctrl+V |
| Copy as SNBT | Ctrl+C |
| Move up / down | Alt+Shift+↑ / Alt+Shift+↓ |
| Undo / Redo | Ctrl+Z / Ctrl+Shift+Z |

Shortcuts are shown for the default Windows / Linux keymap. Save, copy, paste, delete, rename, add, undo and redo follow your IDE keymap, so on macOS they use ⌘ instead of Ctrl.

### Copying for commands

- **Copy as SNBT**: single-line SNBT, ready to paste into `/data merge`.
- **Copy as Formatted SNBT**: indented, multi-line SNBT.
- **Copy NBT Path**: a path such as `sections[3].block_states.palette`, ready for `/data get`.
- **Copy Value** and **Copy Name**.

## Safe saving

Editing world files is risky, so saving is deliberately careful:

- **World lock check**: if the world's `session.lock` is held (the world is open in Minecraft or a server is running), saving is refused. Quit to the title screen or stop the server, then save again.
- **Changed on disk**: if the file was modified since it was loaded (for example by Minecraft), you are asked before your version replaces it. Unsaved edits are never discarded by an automatic reload.
- **Atomic write**: the new content is written to a temporary file, flushed to disk, then moved over the original in one step. A failed save leaves the original untouched.
- **Backup**: before the first save in an editor tab, the original file is copied to `<name>.bak` (for example `r.0.0.mca.bak`). Backups open in read-only mode.
- **Minimal rewrite**: in a region file, only the edited chunks are serialised again, with their original compression. Every other chunk is copied byte for byte from the file as it is on disk at save time. Like the game, a chunk of 1 MiB or more is stored in an external `.mcc` file.
- **Unsaved edits are kept** if you close the tab: reopen the file before closing the IDE to save them.

> Always keep your own backup of a world you care about before editing it.

## Building from source

You need **JDK 21 or newer**. The Gradle wrapper is included.

```bash
git clone https://github.com/Fidorial/mca-viewer.git
cd mca-viewer
./gradlew buildPlugin
```

The plugin is written to `build/distributions/mca-viewer-1.0.0.zip`.

To try it in a sandbox IDE without installing it:

```bash
./gradlew runIde
```

By default, the build downloads IntelliJ IDEA Community 2024.2.6 and compiles against it. This is the oldest supported version, so newer APIs cannot be used by mistake. To build against an IDE already installed on your machine instead:

```bash
./gradlew buildPlugin -PplatformLocalPath="/opt/idea"
```

An IDE from 2026 or later is compiled for Java 25: run Gradle with JDK 25 in that case.

### Project layout

```
src/main/java/moe/fidorial/mcaviewer/
├── nbt/     NBT reader and writer, SNBT parser and printer, compressions (including LZ4)
├── region/  Anvil / McRegion reading and writing, external .mcc chunks
├── io/      Atomic file writes and session.lock detection
└── ide/     IDE integration: file types, editor, tree, details pane, dialogs
```

The plugin has no runtime dependency besides the IntelliJ Platform: NBT, SNBT and LZ4 are all implemented in the project.

## License

Released under the [MIT License](LICENSE).

---

*Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.*
