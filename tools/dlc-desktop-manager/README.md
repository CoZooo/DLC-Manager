[简体中文](README.zh.md)

# DLC Desktop Manager

Manage Minecraft modpacks outside the game. Pick an instance, change optional content, apply a preset, download missing files, or connect to a server to manage its content.

## Get started

1. Choose the build for your operating system and processor. The native edition runs directly. The lightweight edition requires Java 17 or newer for the same architecture and prefers the highest installed long-term support (LTS) version. To choose a specific runtime, set `DLC_DESKTOP_JAVA_HOME` to its installation directory.
2. Open the **Modpack library** on the left and click **Add instance**. Select a game folder to add one modpack or your launcher’s instance folder to import several. You can also drop a folder onto the window or paste its full path and click **Import**.
3. Select a modpack and open **Manage DLC**. Browse categories, search for content or choose a preset. Review dependencies and conflicts before applying changes.
4. Select another modpack on the left to switch instances. Removing an entry from the library leaves its game files in place.

After a batch import, the library shows how many modpacks it found and how many it added. Existing entries count as found, but are added only once. If your current instance is still available, it stays selected. Otherwise, the manager selects the first instance it found.

When opening the manager from a game or launcher, set the working directory to the current game directory or pass `--gameDir "path to instance"`. The manager selects that instance and looks for neighboring instances to add to the library.

The manager recognizes common instance layouts from XMCL, Prism Launcher, MultiMC, Modrinth App, CurseForge, PCL and other launchers. The name, icon and game version shown depend on the files available in each instance.

## What you can do

In the launcher layout, use the arrow at the top left to return home from a workspace. When there's no background image, the home screen gives **Overview** more room. Click a count to open the corresponding page for DLC, presets, add-on packs or updates.

- **Local content:** Enable or disable optional content, download resources, manage add-on packs, read notices, check for updates and roll back changes.
- **Remote management:** Connect to a configured DLC Manager server to manage files, downloads, presets and updates, or sync content.
- **Appearance:** Switch between the modpack home screen and the original manager using the top-right switch. Each layout remembers its light or dark mode. The modpack home screen also supports theme styles and backgrounds.
- **More actions:** Open the current instance's settings, mods folder, downloads, notice or diagnostics. Authors can customize this menu.
- **Author tools:** Open DC Editor or Build Update Package from the original manager home screen, or enable the top-left shortcut in manager settings.
- **Download proxy:** In Manager Settings, choose Off, System default or Custom. For a custom HTTP or SOCKS5 proxy, enter the host and port, then save.
- **Plugins:** In the library, choose **Plugins** next to an instance to review, enable or disable its features.

On macOS, open the app directly or drag **DLC Manager** from the disk image to Applications. On Windows, the lightweight edition runs from a single EXE.

DC Editor and interactive pages use the system web engine: WebView2 on Windows, WebKit on macOS, or WebKitGTK on Linux.

## Build a local update package

1. Install Git. Open **Modpack Author Tools → Build Update Package**. Select the modpack folder and an **Update package folder** outside it. If the modpack is in a Git repository, choose **Let DLC Manager manage snapshots** for independent snapshots or **Use the existing Git repository** to read committed files directly. The latter requires keeping the repository and its history and saving packages outside the repository. Neither option switches branches or modifies the staging area.
   The baseline is the starting point for comparing files. Choose **Current folder snapshot** before editing, or select the last release's tag, branch or commit under **Baseline Git reference** if you have already made changes.
2. Edit the modpack and rescan. Click a file to inspect its diff. Uncheck changes to defer them. Project settings accept exclusions such as `cache/**`. Review imports, archives and file restores before applying them to the modpack. You can review and undo changes from the operation history.
3. Choose a platform and a target modpack version different from the baseline in `config/dlc_manager/version.dc`. Select **Write changelog (optional)** to edit Markdown with a live preview. A single entry is shown to everyone. For multiple languages, choose **Add translation**, select the original and target languages, and switch between language tabs to edit each entry. Blank entries are omitted.
4. Review `update.dc` and export the ZIP and its `.sha256` file locally. The package includes assets under `config/dlc_manager/desktop/` and excludes local preferences, version state and saved worlds. By default, the installer checks installation, backup, rollback and reinstallation on an isolated copy of the baseline. Packages requiring external actions are marked as untested. Changes to the source or a failed rehearsal block export. No upload takes place.

The manager checks file metadata and skips symbolic links, Windows junctions and files with multiple hard links inside the instance. Replacing an existing file with a link does not schedule its deletion. To distribute a shared resource, put an independent copy in the modpack folder.

Release history lets you verify an archive, read its manifest, repeat a rehearsal, reuse settings or target an earlier snapshot without changing your source folder. Mod checks report declared IDs, dependencies, conflicts and configuration references. They do not test whether the game starts.

Project records and snapshots of uncommitted changes live under `state/author/projects` in the user data directory. Export a backup before moving the repository or rewriting its history. The backup includes the files needed to restore an independent project on another computer. Unsaved DC Editor documents live separately under `state/dc-editor` and are not part of an update project backup.

## For modpack authors

Set the modpack link and an optional desktop background in `config/dlc_manager/config.dc`. Image paths are relative to the game directory. The wiki button stays hidden unless the modpack supplies a valid HTTP or HTTPS link.

```dc
[modpack]
modpackUrl = "https://example.org/guide"

[ui]
backgroundImage = "config/dlc_manager/desktop/cover.webp"
```

To add an interactive field guide or make presets the first action, copy the [sample folder](examples/desktop) into the game's `config/dlc_manager/` directory. Edit the [extension manifest](examples/desktop/extension.dc) and its page assets, then follow the [home screen customization guide](examples/README.md).

[Back to DLC Manager](../../README.md)
