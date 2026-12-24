[简体中文](README.zh.md)

# DLC Desktop Manager

Manage Minecraft modpacks outside the game. Pick an instance, change optional content, apply a preset, download missing files, or connect to a server to manage its content.

## Get started

1. Choose the build for your operating system and processor. The native edition runs directly. The lightweight edition requires a matching JRE 17 or newer.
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
- **Author tools:** Open DC Editor from the original manager home screen or enable the top-left icon shortcut in manager settings.
- **Download proxy:** In Manager Settings, choose Off, System default or Custom. For a custom HTTP or SOCKS5 proxy, enter the host and port, then save.
- **Plugins:** In the library, choose **Plugins** next to an instance to review, enable or disable its features.

On macOS, open the app directly or drag **DLC Manager** from the disk image to Applications. On Windows, the lightweight edition runs from a single EXE.

Author tools and interactive pages use the system web engine: WebView2 on Windows, WebKit on macOS, or WebKitGTK on Linux.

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
