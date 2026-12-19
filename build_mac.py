"""Builds the Showdown Launcher for macOS (Apple Silicon and Intel) on any OS, without Apple tools.
usage: py build_mac.py <launcher jar> <out dir>
Each zip holds "Showdown Launcher.app": the launcher jar + an Eclipse Adoptium Java 21 runtime (sha256 checked)."""
import hashlib, io, json, os, sys, tarfile, urllib.request, zipfile
from pathlib import Path
from PIL import Image

HERE = Path(__file__).resolve().parent
jar, out = Path(sys.argv[1]), Path(sys.argv[2]); out.mkdir(parents=True, exist_ok=True)
VERSION = "1.2.0"
UA = {'User-Agent': 'showdown-launcher-build/1.0'}

def get(url): return urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=300).read()

icns = io.BytesIO(); Image.open(HERE / "assets/icon.png").convert("RGBA").save(icns, format="ICNS"); icns = icns.getvalue()

PLIST = f"""<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>CFBundleName</key><string>Showdown Launcher</string>
  <key>CFBundleDisplayName</key><string>Showdown Launcher</string>
  <key>CFBundleIdentifier</key><string>net.showdownsmp.launcher</string>
  <key>CFBundleVersion</key><string>{VERSION}</string>
  <key>CFBundleShortVersionString</key><string>{VERSION}</string>
  <key>CFBundleExecutable</key><string>ShowdownLauncher</string>
  <key>CFBundleIconFile</key><string>icon.icns</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>LSMinimumSystemVersion</key><string>11.0</string>
  <key>NSHighResolutionCapable</key><true/>
</dict></plist>
"""
RUN = """#!/bin/sh
# Showdown Launcher: start the launcher with the Java runtime bundled in this app.
APP="$(cd "$(dirname "$0")/.." && pwd)"
exec "$APP/runtime/Contents/Home/bin/java" -Xdock:name="Showdown Launcher" -Dapple.awt.application.name="Showdown Launcher" \\
     -jar "$APP/Resources/showdown-launcher.jar" "$@"
"""
README = """Showdown SMP Launcher for Mac

1. Unzip, then drag "Showdown Launcher" into your Applications folder.
2. The first time, RIGHT-click it and choose Open (then Open again). Apple asks this for apps that
   aren't from the App Store. If it says the app is "damaged", open Terminal and run:
       xattr -cr "/Applications/Showdown Launcher.app"
   then open it again.
3. Sign in with Microsoft and press PLAY. It installs Minecraft with Fabric and the Showdown mods,
   keeps them up to date, and joins the server.

Game files: ~/Library/Application Support/showdown-smp
"""

for arch, label in (("aarch64", "Apple-Silicon"), ("x64", "Intel")):
    meta = json.loads(get(f"https://api.adoptium.net/v3/assets/latest/21/hotspot?architecture={arch}&image_type=jre&os=mac&vendor=eclipse"))
    pkg = meta[0]["binary"]["package"]
    tgz = get(pkg["link"])
    if hashlib.sha256(tgz).hexdigest() != pkg["checksum"]: raise SystemExit(f"checksum mismatch for {pkg['name']}")
    print("Java runtime", pkg["name"], "sha256 ok")
    zpath = out / f"Showdown-Launcher-Mac-{label}.zip"
    root = "Showdown Launcher.app/Contents/"
    with zipfile.ZipFile(zpath, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        def add(name, data, mode=0o644):
            zi = zipfile.ZipInfo(name); zi.external_attr = (0o100000 | mode) << 16; zi.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(zi, data)
        add(root + "Info.plist", PLIST)
        add(root + "MacOS/ShowdownLauncher", RUN, 0o755)
        add(root + "Resources/showdown-launcher.jar", jar.read_bytes())
        add(root + "Resources/icon.icns", icns)
        with tarfile.open(fileobj=io.BytesIO(tgz), mode="r:gz") as t:
            for m in t.getmembers():
                parts = m.name.split("/", 1)                      # strip "jdk-21.x-jre/"
                if len(parts) < 2 or not parts[1]: continue
                name = root + "runtime/" + parts[1]
                if m.isdir(): continue
                if m.issym() or m.islnk():
                    target = t.getmember(os.path.normpath(os.path.join(os.path.dirname(m.name), m.linkname)).replace("\\", "/")) if m.issym() else t.getmember(m.linkname)
                    f = t.extractfile(target)
                    if f: add(name, f.read(), target.mode & 0o777 or 0o644)
                    continue
                f = t.extractfile(m)
                if f: add(name, f.read(), m.mode & 0o777 or 0o644)
        add("READ ME.txt", README)
    print("wrote", zpath, round(zpath.stat().st_size / 1e6, 1), "MB")
