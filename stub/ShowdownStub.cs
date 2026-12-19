// Showdown Launcher installer + starter for Windows: the whole launcher (with its own Java runtime) is embedded in this .exe.
// Run from anywhere (e.g. Downloads): copies itself to %LOCALAPPDATA%\Showdown Launcher\Showdown Launcher.exe, puts a
// "Showdown Launcher" shortcut on the Desktop and in the Start menu, unpacks the launcher (first time, a few seconds) and opens it.
// Later starts (from the shortcut) open it straight away. A newer .exe unpacks its own version and removes the old ones.
using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Threading;
using System.Windows.Forms;

[assembly: AssemblyTitle("Showdown Launcher")]
[assembly: AssemblyProduct("Showdown SMP")]
[assembly: AssemblyFileVersion("1.2.0.0")]
[assembly: AssemblyVersion("1.2.0.0")]

static class ShowdownStub {
    const string Version = "1.2.0";

    [STAThread]
    static int Main() {
        string root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Showdown Launcher");
        string dir = Path.Combine(root, Version);
        string exe = Path.Combine(dir, "Showdown Launcher", "Showdown Launcher.exe");
        try { Install(root); } catch { }                                   // shortcuts are a convenience: never block starting
        if (File.Exists(exe)) return Start(exe);

        Application.EnableVisualStyles();
        var form = new Form {
            Text = "Showdown Launcher", Width = 420, Height = 150, FormBorderStyle = FormBorderStyle.FixedDialog,
            StartPosition = FormStartPosition.CenterScreen, MaximizeBox = false, MinimizeBox = false,
            BackColor = Color.FromArgb(11, 26, 51), Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath)
        };
        var label = new Label { Text = "Setting up the Showdown Launcher (first time only)...", ForeColor = Color.White,
            Font = new Font("Segoe UI", 10f), Left = 20, Top = 20, Width = 370, Height = 24 };
        var bar = new ProgressBar { Style = ProgressBarStyle.Marquee, Left = 20, Top = 56, Width = 365, Height = 18 };
        form.Controls.Add(label); form.Controls.Add(bar);
        Exception error = null;
        form.Shown += (s, e) => new Thread(() => {
            try { Unpack(root, dir); } catch (Exception ex) { error = ex; }
            form.BeginInvoke((Action) form.Close);
        }) { IsBackground = true }.Start();
        Application.Run(form);
        if (error != null || !File.Exists(exe)) {
            MessageBox.Show("Couldn't set up the Showdown Launcher:\n\n" + (error != null ? error.Message : "files missing") +
                "\n\nCheck you have about 200 MB free, then try again.", "Showdown Launcher", MessageBoxButtons.OK, MessageBoxIcon.Error);
            return 1;
        }
        return Start(exe);
    }

    static void Unpack(string root, string dir) {
        Directory.CreateDirectory(root);
        string tmp = dir + ".part";
        if (Directory.Exists(tmp)) Directory.Delete(tmp, true);
        string zip = Path.Combine(root, "launcher-" + Version + ".zip");
        using (Stream res = Assembly.GetExecutingAssembly().GetManifestResourceStream("launcher.zip"))
        using (FileStream f = File.Create(zip)) res.CopyTo(f);
        ZipFile.ExtractToDirectory(zip, tmp);
        File.Delete(zip);
        if (Directory.Exists(dir)) Directory.Delete(dir, true);
        Directory.Move(tmp, dir);
        foreach (string old in Directory.GetDirectories(root))           // older versions
            if (!old.Equals(dir, StringComparison.OrdinalIgnoreCase)) try { Directory.Delete(old, true); } catch { }
    }

    /** Keeps a copy of this .exe in the app folder and points Desktop + Start menu shortcuts at it. */
    static void Install(string root) {
        Directory.CreateDirectory(root);
        string self = Application.ExecutablePath;
        string home = Path.Combine(root, "Showdown Launcher.exe");
        if (!self.Equals(home, StringComparison.OrdinalIgnoreCase)) {
            bool newer = !File.Exists(home) || new Version(FileVersionInfo.GetVersionInfo(home).FileVersion ?? "0.0") < new Version(Version + ".0");
            if (newer) File.Copy(self, home, true);
        }
        string desktop = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory);
        string menu = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), "Showdown Launcher.lnk");
        Shortcut(Path.Combine(desktop, "Showdown Launcher.lnk"), home);
        Shortcut(menu, home);
    }

    static void Shortcut(string lnk, string target) {
        if (File.Exists(lnk)) return;
        Type t = Type.GetTypeFromProgID("WScript.Shell");
        object shell = Activator.CreateInstance(t);
        object sc = t.InvokeMember("CreateShortcut", BindingFlags.InvokeMethod, null, shell, new object[] { lnk });
        Type st = sc.GetType();
        st.InvokeMember("TargetPath", BindingFlags.SetProperty, null, sc, new object[] { target });
        st.InvokeMember("WorkingDirectory", BindingFlags.SetProperty, null, sc, new object[] { Path.GetDirectoryName(target) });
        st.InvokeMember("IconLocation", BindingFlags.SetProperty, null, sc, new object[] { target + ",0" });
        st.InvokeMember("Description", BindingFlags.SetProperty, null, sc, new object[] { "Play Showdown SMP" });
        st.InvokeMember("Save", BindingFlags.InvokeMethod, null, sc, null);
    }

    static int Start(string exe) {
        Process.Start(new ProcessStartInfo(exe) { WorkingDirectory = Path.GetDirectoryName(exe), UseShellExecute = true });
        return 0;
    }
}
