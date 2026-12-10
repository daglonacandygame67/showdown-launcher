package net.showdown.launcher;

import java.nio.file.Path;
import java.nio.file.Paths;

/** Windows / macOS / Linux differences: game folder, Mojang Java runtime, native libraries, Java binary. */
final class OS {
    private OS() {}
    static final String NAME = System.getProperty("os.name", "").toLowerCase();
    static final boolean WIN = NAME.contains("win"), MAC = NAME.contains("mac") || NAME.contains("darwin");
    static final boolean ARM = System.getProperty("os.arch", "").toLowerCase().matches("aarch64|arm64");

    /** Game folder: %APPDATA%\.showdown-smp, ~/Library/Application Support/showdown-smp, ~/.showdown-smp */
    static Path home() {
        String user = System.getProperty("user.home");
        if (WIN) return Paths.get(System.getenv().getOrDefault("APPDATA", user), ".showdown-smp");
        if (MAC) return Paths.get(user, "Library", "Application Support", "showdown-smp");
        return Paths.get(user, ".showdown-smp");
    }

    /** Key in Mojang's java-runtime index. */
    static String mojangRuntime() {
        if (WIN) return ARM ? "windows-arm64" : "windows-x64";
        if (MAC) return ARM ? "mac-os-arm64" : "mac-os";
        return "linux";
    }

    /** OS name used in Mojang library/argument rules. */
    static String ruleName() { return WIN ? "windows" : MAC ? "osx" : "linux"; }

    /** Is this an LWJGL-style natives classifier for this machine? */
    static boolean nativesMatch(String name) {
        String c = name.substring(name.lastIndexOf(":natives-") + 9);
        if (WIN) return ARM ? c.equals("windows-arm64") : c.equals("windows");
        if (MAC) return ARM ? c.equals("macos-arm64") : c.equals("macos");
        return ARM ? c.equals("linux-arm64") : c.equals("linux");
    }

    /** Java binary inside a Mojang runtime folder (no console window on Windows). */
    static Path javaIn(Path runtime) {
        if (WIN) return runtime.resolve("bin/javaw.exe");
        if (MAC) return runtime.resolve("jre.bundle/Contents/Home/bin/java");
        return runtime.resolve("bin/java");
    }

    /** Extra JVM flag: trust Windows' certificate store (antivirus HTTPS scanning), nothing elsewhere. */
    static String certsFlag() { return WIN ? "-Djavax.net.ssl.trustStoreType=Windows-ROOT" : "-Dshowdown.os=" + ruleName(); }
}
