package net.showdown.launcher;

import java.io.*;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;

/** HTTP helpers: JSON GET/POST, form POST and verified downloads. */
final class Net {
    static final String UA = "ShowdownLauncher/" + Main.VERSION;
    static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(20)).build();

    static final class HttpError extends IOException {
        final int code; final String body;
        HttpError(int code, String url, String body) { super("HTTP " + code + " from " + url); this.code = code; this.body = body; }
    }

    static String get(String url) throws IOException { return send(base(url).GET().build()); }

    static Object getJson(String url) throws IOException { return Json.parse(get(url)); }

    static Object getJson(String url, String bearer) throws IOException {
        return Json.parse(send(base(url).header("Authorization", "Bearer " + bearer).GET().build()));
    }

    static Object postJson(String url, Object body) throws IOException {
        return Json.parse(send(base(url).header("Content-Type", "application/json").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body))).build()));
    }

    static Object postForm(String url, Map<String, String> form) throws IOException {
        StringBuilder b = new StringBuilder();
        for (var e : form.entrySet()) {
            if (b.length() > 0) b.append('&');
            b.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8)).append('=').append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
        }
        return Json.parse(send(base(url).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(b.toString())).build()));
    }

    private static HttpRequest.Builder base(String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60)).header("User-Agent", UA);
    }

    private static String send(HttpRequest r) throws IOException {
        try {
            HttpResponse<String> res = HTTP.send(r, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) throw new HttpError(res.statusCode(), r.uri().toString(), res.body());
            return res.body();
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
    }

    /** Downloads url to file unless it already exists with the right SHA-1 (sha1 may be null: then only existence counts). */
    static void download(String url, Path file, String sha1) throws IOException {
        if (Files.isRegularFile(file) && (sha1 == null || sha1.equalsIgnoreCase(sha1(file)))) return;
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".part");
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                HttpResponse<Path> res = HTTP.send(base(url).GET().build(), HttpResponse.BodyHandlers.ofFile(tmp));
                if (res.statusCode() / 100 != 2) throw new HttpError(res.statusCode(), url, "");
                if (sha1 != null && !sha1.equalsIgnoreCase(sha1(tmp))) throw new IOException("checksum mismatch for " + url);
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (IOException e) { last = e; }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
        }
        Files.deleteIfExists(tmp);
        throw last;
    }

    static String sha1(Path f) throws IOException {
        try (InputStream in = Files.newInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            return HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
    }
}
