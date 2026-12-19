package net.showdown.launcher;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

/**
 * Installs and starts Showdown SMP:
 *  - the pack (pack.json from the website): Fabric loader version, mods, shaders, resource packs, default settings
 *  - Minecraft itself (client jar, libraries, assets) and Mojang's Java runtime, all checked by SHA-1
 *  - or, without direct sign-in, a "Showdown SMP" installation in the official Minecraft Launcher
 * Everything lives in the game folder from OS.home() and its .launcher subfolder (Minecraft files).
 */
final class Game {
    static final Path HOME = System.getProperty("showdown.home") != null ? Paths.get(System.getProperty("showdown.home"))
            : OS.home();
    static final Path LIB = HOME.resolve(".launcher");
    /** Java trusts Windows' certificate store: antivirus HTTPS scanning (AVG, Avast, Kaspersky...) and company proxies put
     *  their own certificate in front of every secure connection, and without this the game can't reach Mojang
     *  ("authentication servers are currently not reachable"). Windows' store also holds all the normal certificates. */
    static final String WINDOWS_CERTS = OS.certsFlag();

    /** progress(text, fraction 0..1 or -1 for busy) */
    private final BiConsumer<String, Double> progress;
    private final Map<String, Object> pack;
    private final boolean lite;

    Game(Map<String, Object> pack, boolean lite, BiConsumer<String, Double> progress) {
        this.pack = pack; this.lite = lite; this.progress = progress;
    }

    String mc() { return Json.str(pack.get("mc")); }
    String loader() { return Json.str(pack.get("loader")); }
    /** "fabric" (default, older packs) or "neoforge" */
    String loaderType() { String t = Json.str(pack.get("loaderType")); return t == null ? "fabric" : t; }
    boolean neoforge() { return "neoforge".equals(loaderType()); }
    String fabricId() { return "fabric-loader-" + loader() + "-" + mc(); }
    /** the version folder / name of the modded game, as the official launcher names it */
    String versionId() { return neoforge() ? "neoforge-" + loader() : fabricId(); }

    // ========================================================================================= mods players download themselves
    /** Mods whose licence doesn't allow other sites to host them: the player downloads each from its own page (the
     *  launcher opens it), and the launcher picks the file up from the Downloads folder by its SHA-1. */
    static final class MissingDownloads extends IOException {
        final List<Map<String, Object>> files;
        MissingDownloads(List<Map<String, Object>> files) { super(files.size() + " mod(s) need downloading from their own page"); this.files = files; }
    }

    static Path downloadsDir() { return Paths.get(System.getProperty("user.home"), "Downloads"); }

    /** Installs the manual mods found in Downloads; returns the ones still missing. */
    List<Map<String, Object>> installManual(Set<String> want) throws IOException {
        List<Map<String, Object>> missing = new ArrayList<>();
        for (Object o : Json.arr(pack.get("manual"))) {
            Map<String, Object> m = Json.obj(o);
            String target = Json.str(m.get("target"));
            want.add(target);
            Path dest = HOME.resolve(target);
            if (Files.isRegularFile(dest) && Files.size(dest) > 0) continue;
            Path found = findDownload(Json.str(m.get("sha1")), Json.num(m.get("size")));
            if (found == null) { missing.add(m); continue; }
            Files.createDirectories(dest.getParent());
            Map<String, Object> patch = Json.obj(m.get("patch")), copy = Json.obj(m.get("copy"));
            if (patch.isEmpty() && copy.isEmpty()) Files.copy(found, dest, StandardCopyOption.REPLACE_EXISTING);
            else repack(found, dest, patch, copy);
        }
        return missing;
    }

    static Path findDownload(String sha1, long size) {
        String home = System.getProperty("user.home");
        for (Path dir : new Path[]{downloadsDir(), Paths.get(home, "Desktop"), Paths.get(home, "OneDrive", "Desktop")}) {
            try (var ds = Files.newDirectoryStream(dir, "*.jar")) {
                for (Path p : ds) {
                    try { if (Files.size(p) == size && sha1.equalsIgnoreCase(Net.sha1(p))) return p; } catch (IOException ignored) {}
                }
            } catch (IOException ignored) {}
        }
        return null;
    }

    /** Copies a mod jar, replacing or adding the given entries (e.g. a NeoForge mod descriptor for an older content pack),
     *  and duplicating entries under a new folder (copy: old prefix -> new prefix, e.g. textures/items/ -> textures/item/). */
    static void repack(Path src, Path dest, Map<String, Object> patch, Map<String, Object> copy) throws IOException {
        Path tmp = dest.resolveSibling(dest.getFileName() + ".part");
        try (var in = new java.util.zip.ZipInputStream(new BufferedInputStream(Files.newInputStream(src)));
             var out = new java.util.zip.ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
            for (java.util.zip.ZipEntry e; (e = in.getNextEntry()) != null; ) {
                if (patch.containsKey(e.getName())) continue;
                byte[] data = in.readAllBytes();
                out.putNextEntry(new java.util.zip.ZipEntry(e.getName()));
                out.write(data);
                out.closeEntry();
                for (var c : copy.entrySet()) {
                    String from = c.getKey(), to = Json.str(c.getValue());
                    if (!e.isDirectory() && e.getName().startsWith(from)) {
                        out.putNextEntry(new java.util.zip.ZipEntry(to + e.getName().substring(from.length())));
                        out.write(data);
                        out.closeEntry();
                    }
                }
            }
            for (var e : patch.entrySet()) {
                out.putNextEntry(new java.util.zip.ZipEntry(e.getKey()));
                out.write(Base64.getDecoder().decode(Json.str(e.getValue())));
                out.closeEntry();
            }
        }
        Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Where the launcher keeps the player's own mods (added with My mods). */
    static Path myModsDir() { return HOME.resolve("my-mods"); }

    // ========================================================================================= the pack (mods etc.)
    void installPack() throws IOException {
        List<Object> files = new ArrayList<>();
        for (Object f : Json.arr(pack.get("files")))
            if (!lite || Json.bool(Json.path(f, "lite"))) files.add(f);
        Set<String> want = new HashSet<>();
        List<Callable<Void>> jobs = new ArrayList<>();
        AtomicLong done = new AtomicLong(), total = new AtomicLong();
        for (Object f : files) {
            String path = Json.str(Json.path(f, "path"));
            want.add(path);
            long size = Json.num(Json.path(f, "size"));
            total.addAndGet(size);
            jobs.add(() -> {
                Net.download(Json.str(Json.path(f, "url")), HOME.resolve(path), Json.str(Json.path(f, "sha1")));
                progress.accept("Downloading mods and shaders", (double) done.addAndGet(size) / Math.max(1, total.get()));
                return null;
            });
        }
        run(jobs, 6);
        List<Map<String, Object>> missing = installManual(want);
        // the player's own mods (My mods in the launcher): copied in next to the pack and never cleaned away.
        // A pack mod with the same file name always wins.
        Set<String> keep = new HashSet<>(want);
        Path mine = myModsDir();
        if (Files.isDirectory(mine)) try (var ds = Files.newDirectoryStream(mine, "*.jar")) {
            for (Path p : ds) {
                String rel = "mods/" + p.getFileName();
                if (want.contains(rel)) continue;
                Path dest = HOME.resolve(rel);
                Files.createDirectories(dest.getParent());
                if (!Files.exists(dest) || Files.size(dest) != Files.size(p)) Files.copy(p, dest, StandardCopyOption.REPLACE_EXISTING);
                keep.add(rel);
            }
        }
        // remove files from older pack versions (and the shader / big mods when switching to Lite)
        Path managed = LIB.resolve("managed.json");
        if (Files.exists(managed))
            for (Object p : Json.arr(Json.parse(Files.readString(managed))))
                if (!want.contains(Json.str(p))) Files.deleteIfExists(HOME.resolve(Json.str(p)));
        // any other mod jar (e.g. left by the old installer, or an incompatible version) would clash: remove it
        try (var ds = Files.newDirectoryStream(HOME.resolve("mods"), "*.jar")) {
            for (Path p : ds) if (!keep.contains("mods/" + p.getFileName())) Files.deleteIfExists(p);
        } catch (NoSuchFileException ignored) {}
        Files.createDirectories(LIB);
        Files.writeString(managed, Json.write(new ArrayList<>(want)));
        if (!missing.isEmpty()) throw new MissingDownloads(missing);
        // default settings: only written the first time, so the player's own changes are kept
        for (var e : Json.obj(pack.get("overrides")).entrySet()) {
            Path p = HOME.resolve(e.getKey());
            if (Files.exists(p)) continue;
            Files.createDirectories(p.getParent());
            Files.write(p, Base64.getDecoder().decode(Json.str(e.getValue())));
        }
        Path iris = HOME.resolve("config/iris.properties"), mark = LIB.resolve("lite-shaders-off");
        if (lite && Files.exists(iris) && Files.readString(iris).contains("enableShaders=true")) {      // no shaders in Lite
            Files.writeString(iris, Files.readString(iris).replace("enableShaders=true", "enableShaders=false"));
            Files.writeString(mark, "1");
        } else if (!lite && Files.exists(mark)) {                                                     // back to Full: shaders on again
            if (Files.exists(iris)) Files.writeString(iris, Files.readString(iris).replace("enableShaders=false", "enableShaders=true"));
            Files.delete(mark);
        }
    }

    // ========================================================================================= Minecraft + loader + Java
    private Map<String, Object> vanilla, modded;
    private final List<Path> classpath = new ArrayList<>();
    private Path javaExe;

    /** Mojang's version json for the pack's Minecraft version (cached for offline starts). */
    private void loadVanilla() throws IOException {
        if (vanilla != null) return;
        Path vjson = LIB.resolve("versions").resolve(mc()).resolve(mc() + ".json");
        try {
            Object manifest = Net.getJson("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json");
            for (Object v : Json.arr(Json.path(manifest, "versions")))
                if (mc().equals(Json.str(Json.path(v, "id")))) {
                    Net.download(Json.str(Json.path(v, "url")), vjson, Json.str(Json.path(v, "sha1")));
                    break;
                }
        } catch (IOException e) { if (!Files.exists(vjson)) throw e; }               // offline: use the saved copy
        vanilla = Json.obj(Json.parse(Files.readString(vjson)));
    }

    void installGame() throws IOException {
        progress.accept("Checking Minecraft " + mc(), -1.0);
        loadVanilla();
        Path vdir = LIB.resolve("versions").resolve(mc());
        Object client = Json.path(vanilla, "downloads", "client");
        Path clientJar = vdir.resolve(mc() + ".jar");
        progress.accept("Downloading Minecraft", -1.0);
        Net.download(Json.str(Json.path(client, "url")), clientJar, Json.str(Json.path(client, "sha1")));
        installJava();                                                              // the NeoForge installer needs it

        Path mjson = LIB.resolve("versions").resolve(versionId()).resolve(versionId() + ".json");
        if (neoforge()) {
            if (!Files.exists(mjson)) runNeoForgeInstaller(LIB);
        } else {
            try {
                String body = Net.get("https://meta.fabricmc.net/v2/versions/loader/" + mc() + "/" + loader() + "/profile/json");
                Files.createDirectories(mjson.getParent());
                Files.writeString(mjson, body);
            } catch (IOException e) { if (!Files.exists(mjson)) throw e; }
        }
        modded = Json.obj(Json.parse(Files.readString(mjson)));

        List<Callable<Void>> jobs = new ArrayList<>();
        classpath.clear();
        Set<String> seen = new HashSet<>();
        // the loader's libraries first (they win over a vanilla copy of the same library)
        for (Object l : Json.arr(modded.get("libraries"))) library(l, seen, jobs, "https://maven.fabricmc.net/");
        for (Object l : Json.arr(vanilla.get("libraries"))) library(l, seen, jobs, "https://libraries.minecraft.net/");
        if (!neoforge()) classpath.add(clientJar);     // NeoForge loads its own patched copy: a second one clashes (module error)
        progress.accept("Downloading Minecraft libraries", -1.0);
        run(jobs, 8);

        installAssets();
    }

    /** One library entry from a version json: Mojang/NeoForge style (downloads.artifact) or Fabric style (name + url). */
    private void library(Object l, Set<String> seen, List<Callable<Void>> jobs, String defaultRepo) {
        if (!allowed(Json.arr(Json.path(l, "rules")))) return;
        String name = Json.str(Json.path(l, "name"));
        if (name.contains(":natives-") && !OS.nativesMatch(name)) return;
        String[] parts = name.split(":");
        String key = ga(name) + (parts.length > 3 ? ":" + parts[3] : "");
        if (!seen.add(key)) return;
        Object art = Json.path(l, "downloads", "artifact");
        Path file; String url, sha1;
        if (art != null) {
            file = LIB.resolve("libraries").resolve(Json.str(Json.path(art, "path")));
            url = Json.str(Json.path(art, "url")); sha1 = Json.str(Json.path(art, "sha1"));
        } else if (Json.path(l, "downloads") != null) {
            return;                                                                 // natives-only entry of old versions
        } else {
            String rel = mavenPath(name);
            file = LIB.resolve("libraries").resolve(rel);
            String base = Json.str(Json.path(l, "url"));
            if (base == null) base = defaultRepo;
            url = (base.endsWith("/") ? base : base + "/") + rel; sha1 = Json.str(Json.path(l, "sha1"));
        }
        classpath.add(file);
        if (url == null || url.isEmpty()) return;                                   // made by the installer (patched client)
        jobs.add(() -> { Net.download(url, file, sha1); return null; });
    }

    /** Runs the official NeoForge installer (headless) into dir: it writes versions/neoforge-x/ and builds the patched client. */
    private void runNeoForgeInstaller(Path dir) throws IOException {
        progress.accept("Installing NeoForge " + loader() + " (first time only, about a minute)", -1.0);
        Files.createDirectories(dir);
        Path lp = dir.resolve("launcher_profiles.json");
        if (!Files.exists(lp)) Files.writeString(lp, "{\"profiles\":{}}");          // the installer insists on this file
        Path inst = LIB.resolve("installers").resolve("neoforge-" + loader() + "-installer.jar");
        Net.download("https://maven.neoforged.net/releases/net/neoforged/neoforge/" + loader() + "/neoforge-" + loader() + "-installer.jar", inst, null);
        Path java = OS.WIN ? javaExe.resolveSibling("java.exe") : javaExe;
        Path log = LIB.resolve("installers").resolve("neoforge-install.log");
        ProcessBuilder pb = new ProcessBuilder(java.toString(), WINDOWS_CERTS, "-jar", inst.toString(), "--install-client", dir.toString())
                .directory(inst.getParent().toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        try {
            int code = pb.start().waitFor();
            Path mjson = dir.resolve("versions").resolve(versionId()).resolve(versionId() + ".json");
            if (code != 0 || !Files.exists(mjson)) throw new IOException("The NeoForge installer failed (log: " + log + ")");
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
    }

    private void installAssets() throws IOException {
        Object ai = vanilla.get("assetIndex");
        String id = Json.str(Json.path(ai, "id"));
        Path idx = LIB.resolve("assets/indexes").resolve(id + ".json");
        Net.download(Json.str(Json.path(ai, "url")), idx, Json.str(Json.path(ai, "sha1")));
        Map<String, Object> objects = Json.obj(Json.path(Json.parse(Files.readString(idx)), "objects"));
        List<Callable<Void>> jobs = new ArrayList<>();
        AtomicLong done = new AtomicLong();
        int n = objects.size();
        for (Object o : objects.values()) {
            String h = Json.str(Json.path(o, "hash"));
            Path f = LIB.resolve("assets/objects").resolve(h.substring(0, 2)).resolve(h);
            jobs.add(() -> {
                if (!Files.exists(f) || Files.size(f) != Json.num(Json.path(o, "size")))
                    Net.download("https://resources.download.minecraft.net/" + h.substring(0, 2) + "/" + h, f, h);
                long d = done.incrementAndGet();
                if (d % 50 == 0 || d == n) progress.accept("Downloading sounds and textures", (double) d / n);
                return null;
            });
        }
        run(jobs, 16);
    }

    private void installJava() throws IOException {
        String comp = Json.str(Json.path(vanilla, "javaVersion", "component"));
        if (comp == null) comp = "java-runtime-epsilon";
        Path dir = LIB.resolve("runtime").resolve(comp);
        javaExe = OS.javaIn(dir);
        Path stamp = dir.resolve(".showdown-ok");
        if (Files.exists(stamp) && Files.exists(javaExe)) return;
        progress.accept("Downloading Java", -1.0);
        Object all = Net.getJson("https://launchermeta.mojang.com/v1/products/java-runtime/2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json");
        List<Object> list = Json.arr(Json.path(all, OS.mojangRuntime(), comp));
        if (list.isEmpty()) throw new IOException("Mojang has no Java runtime '" + comp + "' for " + OS.mojangRuntime());
        Object man = Net.getJson(Json.str(Json.path(list.get(0), "manifest", "url")));
        Map<String, Object> files = Json.obj(Json.path(man, "files"));
        List<Callable<Void>> jobs = new ArrayList<>();
        AtomicLong done = new AtomicLong();
        int n = files.size();
        for (var e : files.entrySet()) {
            Path p = dir.resolve(e.getKey());
            String type = Json.str(Json.path(e.getValue(), "type"));
            if ("directory".equals(type)) { Files.createDirectories(p); continue; }
            if (!"file".equals(type)) continue;
            Object raw = Json.path(e.getValue(), "downloads", "raw");
            boolean exec = Json.bool(Json.path(e.getValue(), "executable"));
            jobs.add(() -> {
                Net.download(Json.str(Json.path(raw, "url")), p, Json.str(Json.path(raw, "sha1")));
                if (exec && !OS.WIN) p.toFile().setExecutable(true, false);
                progress.accept("Downloading Java", (double) done.incrementAndGet() / n);
                return null;
            });
        }
        run(jobs, 12);
        Files.writeString(stamp, comp);
    }

    // ========================================================================================= launch (direct)
    Process launch(Auth.Account acc, int ramGb, String server, String clientId) throws IOException {
        Path natives = LIB.resolve("natives");
        for (String s : new String[]{"java", "jna", "lwjgl", "netty"}) Files.createDirectories(natives.resolve(s));
        Map<String, String> vars = new HashMap<>();
        vars.put("auth_player_name", acc.name);
        vars.put("version_name", versionId());
        vars.put("game_directory", HOME.toString());
        vars.put("assets_root", LIB.resolve("assets").toString());
        vars.put("assets_index_name", Json.str(Json.path(vanilla, "assetIndex", "id")));
        vars.put("auth_uuid", acc.uuid);
        vars.put("auth_access_token", acc.mcToken);
        vars.put("clientid", clientId == null ? "" : clientId);
        vars.put("auth_xuid", acc.xuid == null ? "0" : acc.xuid);
        vars.put("user_type", "msa");
        vars.put("version_type", "release");
        vars.put("natives_directory", natives.toString());
        vars.put("launcher_name", "ShowdownLauncher");
        vars.put("launcher_version", Main.VERSION);
        vars.put("library_directory", LIB.resolve("libraries").toString());
        vars.put("classpath_separator", File.pathSeparator);
        vars.put("quickPlayMultiplayer", server);
        StringBuilder cp = new StringBuilder();
        for (Path p : classpath) { if (cp.length() > 0) cp.append(File.pathSeparator); cp.append(p); }
        vars.put("classpath", cp.toString());

        List<String> cmd = new ArrayList<>();
        cmd.add(javaExe.toString());
        cmd.add("-Xmx" + ramGb + "G");
        cmd.add("-Xms" + Math.min(2, ramGb) + "G");
        cmd.addAll(List.of("-XX:+UseG1GC", "-XX:+UnlockExperimentalVMOptions", "-XX:G1NewSizePercent=20", "-XX:G1ReservePercent=20",
                "-XX:MaxGCPauseMillis=50", "-XX:G1HeapRegionSize=32M"));
        cmd.add(WINDOWS_CERTS);
        args(Json.arr(Json.path(vanilla, "arguments", "jvm")), vars, cmd);
        args(Json.arr(Json.path(modded, "arguments", "jvm")), vars, cmd);
        cmd.add(Json.str(modded.get("mainClass")));
        args(Json.arr(Json.path(vanilla, "arguments", "game")), vars, cmd);
        args(Json.arr(Json.path(modded, "arguments", "game")), vars, cmd);

        Files.createDirectories(HOME.resolve("logs"));
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(HOME.toFile()).redirectErrorStream(true)
                .redirectOutput(HOME.resolve("logs/launcher-game-output.log").toFile());
        return pb.start();
    }

    private static void args(List<Object> list, Map<String, String> vars, List<String> out) {
        for (Object a : list) {
            if (a instanceof String s) { out.add(subst(s, vars)); continue; }
            if (!allowed(Json.arr(Json.path(a, "rules")))) continue;
            Object v = Json.path(a, "value");
            if (v instanceof String s) out.add(subst(s, vars));
            else for (Object x : Json.arr(v)) out.add(subst(Json.str(x), vars));
        }
    }

    private static String subst(String s, Map<String, String> vars) {
        StringBuilder b = new StringBuilder();
        int i = 0;
        while (true) {
            int st = s.indexOf("${", i);
            if (st < 0) { b.append(s, i, s.length()); return b.toString(); }
            int en = s.indexOf('}', st);
            b.append(s, i, st);
            String k = s.substring(st + 2, en);
            b.append(vars.getOrDefault(k, ""));
            i = en + 1;
        }
    }

    /** Mojang library / argument rules, for this OS (see OS); the only feature on is joining a server (quick play). */
    static boolean allowed(List<Object> rules) {
        if (rules.isEmpty()) return true;
        boolean ok = false;
        for (Object r : rules) {
            boolean match = true;
            Object os = Json.path(r, "os");
            if (os != null) {
                String name = Json.str(Json.path(os, "name")), arch = Json.str(Json.path(os, "arch"));
                if (name != null && !name.equals(OS.ruleName()) && !(OS.MAC && name.equals("macos"))) match = false;
                if (arch != null && (OS.ARM ? !arch.matches("arm64|aarch64") : !arch.matches("x64|x86_64|x86"))) match = false;
            }
            Object feats = Json.path(r, "features");
            if (feats != null)
                for (var e : Json.obj(feats).entrySet())
                    if (Json.bool(e.getValue()) != e.getKey().equals("is_quick_play_multiplayer")) match = false;
            if (match) ok = "allow".equals(Json.str(Json.path(r, "action")));
        }
        return ok;
    }

    // ========================================================================================= official launcher mode
    /** Adds (or updates) the "Showdown SMP" installation in the official Minecraft Launcher. */
    void installOfficialProfile(int ramGb) throws IOException {
        Path mcDir = OS.MAC ? Paths.get(System.getProperty("user.home"), "Library", "Application Support", "minecraft")
                : Paths.get(System.getenv().getOrDefault("APPDATA", System.getProperty("user.home")), ".minecraft");
        Path lp = mcDir.resolve("launcher_profiles.json");
        if (!Files.exists(lp))
            throw new IOException("The Minecraft Launcher isn't set up on this PC. Install it from minecraft.net, open it once, then press Play again.");
        progress.accept("Adding Showdown SMP to the Minecraft Launcher", -1.0);
        if (neoforge()) {
            if (!Files.exists(mcDir.resolve("versions").resolve(versionId()).resolve(versionId() + ".json"))) {
                loadVanilla();
                installJava();
                runNeoForgeInstaller(mcDir);
            }
        } else {
            Path vj = mcDir.resolve("versions").resolve(fabricId()).resolve(fabricId() + ".json");
            Files.createDirectories(vj.getParent());
            Files.writeString(vj, Net.get("https://meta.fabricmc.net/v2/versions/loader/" + mc() + "/" + loader() + "/profile/json"));
        }
        Map<String, Object> root = Json.obj(Json.parse(Files.readString(lp, StandardCharsets.UTF_8)));
        Map<String, Object> profiles = Json.obj(root.get("profiles"));
        root.put("profiles", profiles);
        Map<String, Object> p = Json.obj(profiles.get("showdown-smp"));
        p.put("name", "Showdown SMP");
        p.put("type", "custom");
        p.put("lastVersionId", versionId());
        p.put("gameDir", HOME.toString());
        p.put("javaArgs", "-Xmx" + ramGb + "G -Xms2G -XX:+UseG1GC -XX:+UnlockExperimentalVMOptions -XX:G1NewSizePercent=20 -XX:MaxGCPauseMillis=50 " + WINDOWS_CERTS);
        p.put("lastUsed", java.time.Instant.now().toString());
        if (!p.containsKey("created")) p.put("created", java.time.Instant.now().toString());
        Object icon = pack.get("icon");
        if (icon != null) p.put("icon", icon);
        profiles.put("showdown-smp", p);
        Files.writeString(lp, Json.write(root), StandardCharsets.UTF_8);
    }

    /** Opens the official Minecraft Launcher. Returns false if it can't be found. */
    static boolean openOfficialLauncher() {
        if (OS.MAC) {
            try { new ProcessBuilder("open", "-a", "Minecraft").start(); return true; } catch (IOException e) { return false; }
        }
        String pf86 = System.getenv().getOrDefault("ProgramFiles(x86)", "C:\\Program Files (x86)");
        String local = System.getenv().getOrDefault("LOCALAPPDATA", "");
        for (String c : new String[]{"C:\\XboxGames\\Minecraft Launcher\\Content\\Minecraft.exe",
                pf86 + "\\Minecraft Launcher\\MinecraftLauncher.exe", local + "\\Programs\\Minecraft Launcher\\MinecraftLauncher.exe"}) {
            if (Files.isRegularFile(Paths.get(c))) {
                try { new ProcessBuilder(c).start(); return true; } catch (IOException ignored) {}
            }
        }
        try {        // Microsoft Store version
            new ProcessBuilder("explorer.exe", "shell:AppsFolder\\Microsoft.4297127D64EC6_8wekyb3d8bbwe!Minecraft").start();
            return true;
        } catch (IOException e) { return false; }
    }

    // ========================================================================================= helpers
    private static String ga(String maven) { String[] p = maven.split(":"); return p[0] + ":" + p[1]; }

    static String mavenPath(String name) {
        String[] p = name.split(":");
        String ext = "jar", ver = p[2];
        if (ver.contains("@")) { ext = ver.substring(ver.indexOf('@') + 1); ver = ver.substring(0, ver.indexOf('@')); }
        String file = p[1] + "-" + ver + (p.length > 3 ? "-" + p[3] : "") + "." + ext;
        return p[0].replace('.', '/') + "/" + p[1] + "/" + ver + "/" + file;
    }

    private static void run(List<Callable<Void>> jobs, int threads) throws IOException {
        if (jobs.isEmpty()) return;
        ExecutorService ex = Executors.newFixedThreadPool(threads);
        try {
            for (Future<Void> f : ex.invokeAll(jobs)) {
                try { f.get(); }
                catch (ExecutionException e) {
                    Throwable c = e.getCause();
                    throw c instanceof IOException io ? io : new IOException(c);
                }
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
        finally { ex.shutdownNow(); }
    }
}
