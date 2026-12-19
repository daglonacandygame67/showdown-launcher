package net.showdown.launcher;

import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;

/**
 * The launcher's entry point since 1.2.0: keeps the launcher itself up to date.
 *
 * pack.json may hold  "launcherJar": {"version": "1.2.1", "url": "...", "sha1": "..."}.  When that version is newer than
 * the one built into this app, Boot downloads the jar (sha1 checked) into the game folder's .launcher/launcher-updates and
 * starts its Main instead of the built-in one. No reinstall, same on Windows and Mac.
 * Safe by design: every failure (offline, bad download, a jar that won't start) falls back to the newest good jar, and
 * from there to the built-in launcher, so a broken update can never leave anyone without a working launcher.
 * The check waits at most 4 s; -Dshowdown.noupdate=1 skips it.
 */
public final class Boot {
    private Boot() {}

    public static void main(String[] args) {
        Path jar = null;
        try { if (!"1".equals(System.getProperty("showdown.noupdate"))) jar = update(); }
        catch (Throwable t) { System.err.println("[boot] update check failed: " + t); }
        if (jar != null) {
            try {
                URLClassLoader cl = new URLClassLoader(new URL[]{jar.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
                Thread.currentThread().setContextClassLoader(cl);
                System.setProperty("showdown.bootVersion", Main.VERSION);
                cl.loadClass("net.showdown.launcher.Main").getMethod("main", String[].class).invoke(null, (Object) args);
                return;
            } catch (Throwable t) {
                System.err.println("[boot] " + jar.getFileName() + " won't start, using the built-in launcher: " + t);
                try { Files.writeString(dir().resolve("bad-" + jar.getFileName() + ".txt"), t.toString()); } catch (Exception ignored) {}
                Thread.currentThread().setContextClassLoader(Boot.class.getClassLoader());
            }
        }
        Main.main(args);
    }

    static Path dir() throws Exception {
        Path d = Game.LIB.resolve("launcher-updates");
        Files.createDirectories(d);
        return d;
    }

    /** The jar to run, or null for the built-in launcher. */
    static Path update() throws Exception {
        Path d = dir();
        // what we already have
        String haveV = null; Path have = null;
        Path cur = d.resolve("current.json");
        if (Files.exists(cur)) {
            Map<String, Object> c = Json.obj(Json.parse(Files.readString(cur)));
            String v = Json.str(c.get("version"));
            Path f = d.resolve(Json.str(c.get("file")));
            if (v != null && Files.isRegularFile(f) && !Files.exists(d.resolve("bad-" + f.getFileName() + ".txt"))
                    && Main.newer(v, Main.VERSION) && sha1(f).equalsIgnoreCase(Json.str(c.get("sha1")))) { haveV = v; have = f; }
        }
        // what the server offers (short timeout: never hold up the launcher for long)
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).followRedirects(HttpClient.Redirect.NORMAL).build();
            String body = http.send(HttpRequest.newBuilder(URI.create(Main.PACK_URL + "?t=" + System.currentTimeMillis() / 60000))
                    .timeout(Duration.ofSeconds(4)).header("User-Agent", "ShowdownLauncher/" + Main.VERSION).build(), HttpResponse.BodyHandlers.ofString()).body();
            Map<String, Object> lj = Json.obj(Json.obj(Json.parse(body)).get("launcherJar"));
            String v = Json.str(lj.get("version")), url = Json.str(lj.get("url")), sha = Json.str(lj.get("sha1"));
            if (v != null && url != null && sha != null && Main.newer(v, Main.VERSION) && (haveV == null || Main.newer(v, haveV))) {
                Path f = d.resolve("launcher-" + v.replaceAll("[^0-9A-Za-z.\\-]", "_") + ".jar");
                if (!Files.exists(d.resolve("bad-" + f.getFileName() + ".txt"))) {
                    Path tmp = d.resolve(f.getFileName() + ".part");
                    HttpResponse<InputStream> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60))
                            .header("User-Agent", "ShowdownLauncher/" + Main.VERSION).build(), HttpResponse.BodyHandlers.ofInputStream());
                    if (r.statusCode() == 200) {
                        try (InputStream in = r.body()) { Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING); }
                        if (sha1(tmp).equalsIgnoreCase(sha)) {
                            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
                            Files.writeString(cur, "{\"version\":\"" + v + "\",\"file\":\"" + f.getFileName() + "\",\"sha1\":\"" + sha + "\"}");
                            haveV = v; have = f;
                            System.err.println("[boot] launcher updated to " + v);
                        } else Files.deleteIfExists(tmp);              // tampered or broken download: refused
                    }
                }
            }
        } catch (Exception e) { System.err.println("[boot] offline or no update: " + e); }
        // tidy: older downloaded launchers
        try (var s = Files.list(d)) {
            for (Path p : (Iterable<Path>) s::iterator)
                if (p.getFileName().toString().startsWith("launcher-") && p.toString().endsWith(".jar") && !p.equals(have)) Files.deleteIfExists(p);
        } catch (Exception ignored) {}
        return have;
    }

    static String sha1(Path f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        try (InputStream in = Files.newInputStream(f)) { byte[] b = new byte[65536]; int n; while ((n = in.read(b)) > 0) md.update(b, 0, n); }
        return HexFormat.of().formatHex(md.digest());
    }
}
