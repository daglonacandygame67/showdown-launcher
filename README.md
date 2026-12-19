# Showdown SMP Launcher

Installs and starts **Showdown SMP** in one click: Minecraft 26.1.2 with NeoForge, the Showdown mod, planes, cars, trains, voice chat
and (on Full graphics) shaders. It keeps everything up to date and joins the server.

## Download
Get the latest from the [Releases page](../../releases/latest):
- **Windows:** `Showdown-Installer.exe` (puts a shortcut on your Desktop), or the portable `Showdown-Launcher-Windows.zip`
- **Mac (Apple M1/M2/M3/M4):** `Showdown-Launcher-Mac-Apple-Silicon.zip`
- **Mac (Intel):** `Showdown-Launcher-Mac-Intel.zip`

Mac: unzip, drag to Applications, then right-click > Open the first time. If macOS says it's damaged, run
`xattr -cr "/Applications/Showdown Launcher.app"` in Terminal.

You need Minecraft: Java Edition. Sign in with your Microsoft account inside the launcher.

## Safety
Every file is downloaded from its official source (Modrinth, Mojang, NeoForge) or this repo's releases and checked against the SHA-1 in `pack.json`
before it's used; a changed or tampered file is refused. Mods were also scanned for malware before being added.

## For the server owner
`pack.json` is what every launcher reads. To ship an update: upload new files to a release, update `pack.json`, push.
Build the launcher: `py build_launcher.py <jdk> dist` (Windows) and `py build_mac.py dist/launcher-work/jar/showdown-launcher.jar dist` (Mac).

Credits: MiniaTuria Legacy blocks by Hasukko (miniaturia.club). Minecraft is a trademark of Mojang/Microsoft.
