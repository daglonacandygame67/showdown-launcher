"""Builds the Showdown SMP launcher for Windows: a self-contained app (its own small Java runtime) zipped for download.

usage: python build_launcher.py <jdk home> <out dir>
writes <out>/Showdown-Launcher-Windows.zip  (folder "Showdown Launcher" with Showdown Launcher.exe)
   and  <out>/ShowdownLauncher.exe            (one file: the zip embedded in a small .NET Framework stub, unpacks itself on first run)
"""
import os, shutil, stat, struct, subprocess, sys, zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
jdk, out = Path(sys.argv[1]), Path(sys.argv[2]).resolve()
work = out / "launcher-work"
def _writable(func, path, *_):
    os.chmod(path, stat.S_IWRITE); func(path)
if work.exists(): shutil.rmtree(work, onexc=_writable)    # jlink makes its files read-only
(work / "classes").mkdir(parents=True)
exe = lambda n: str(jdk / "bin" / (n + ".exe"))


def run(*a):
    print(">", " ".join(map(str, a)))
    subprocess.run([str(x) for x in a], check=True)


srcs = [str(p) for p in (HERE / "src").rglob("*.java")]
run(exe("javac"), "--release", "21", "-encoding", "UTF-8", "-d", work / "classes", *srcs)
icon = HERE / "assets/icon.png"
shutil.copy(icon, work / "classes/icon.png")
(work / "jar").mkdir()
run(exe("jar"), "--create", "--file", work / "jar/showdown-launcher.jar", "--main-class", "net.showdown.launcher.Boot", "-C", work / "classes", ".")

# .ico holding the PNG (Windows Vista and later read PNG icons)
png = icon.read_bytes()
w, h = struct.unpack(">II", png[16:24])
ico = struct.pack("<HHH", 0, 1, 1) + struct.pack("<BBBBHHII", w % 256, h % 256, 0, 0, 1, 32, len(png), 22) + png
(work / "icon.ico").write_bytes(ico)

modules = "java.base,java.desktop,java.net.http,java.naming,jdk.naming.dns,java.management,jdk.management,jdk.crypto.mscapi,jdk.charsets,jdk.zipfs"
run(exe("jlink"), "--add-modules", modules, "--strip-debug", "--no-header-files", "--no-man-pages", "--compress", "zip-6",
    "--output", work / "runtime")
run(exe("jpackage"), "--type", "app-image", "--name", "Showdown Launcher", "--app-version", "1.2.0",
    "--vendor", "Showdown SMP", "--input", work / "jar", "--main-jar", "showdown-launcher.jar",
    "--main-class", "net.showdown.launcher.Boot", "--runtime-image", work / "runtime", "--icon", work / "icon.ico",
    "--java-options", "-Djavax.net.ssl.trustStoreType=Windows-ROOT", "--java-options", "-Dsun.java2d.uiScale.enabled=true",
    "--dest", work / "image")

zpath = out / "Showdown-Launcher-Windows.zip"
with zipfile.ZipFile(zpath, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    root = work / "image"
    for f in root.rglob("*"):
        if f.is_file(): z.write(f, f.relative_to(root))
    z.writestr("Showdown Launcher/READ ME.txt",
               "Showdown SMP Launcher\r\n\r\nDouble-click 'Showdown Launcher.exe'. Press PLAY: it installs Minecraft 26.1.2 with NeoForge, the\r\n"
               "Showdown mods and the graphics mods, keeps them (and itself) up to date, and joins the server.\r\n\r\n"
               "You need a Minecraft: Java Edition account. Keep this folder anywhere (Desktop, Documents...).\r\n"
               "Game files: %APPDATA%\\.showdown-smp\r\n")
print("wrote", zpath, round(zpath.stat().st_size / 1e6, 1), "MB")

# ---- one-file .exe: the zip embedded in a tiny C# stub (csc ships with Windows' .NET Framework 4)
csc = Path(r"C:/Windows/Microsoft.NET/Framework64/v4.0.30319/csc.exe")
fw = csc.parent
one = out / "Showdown-Installer.exe"
run(csc, "/nologo", "/target:winexe", "/optimize+", f"/out:{one}", f"/win32icon:{work / 'icon.ico'}",
    f"/resource:{zpath},launcher.zip", "/r:System.Windows.Forms.dll", "/r:System.Drawing.dll",
    f"/r:{fw / 'System.IO.Compression.dll'}", f"/r:{fw / 'System.IO.Compression.FileSystem.dll'}", HERE / "stub" / "ShowdownStub.cs")
print("wrote", one, round(one.stat().st_size / 1e6, 1), "MB")
