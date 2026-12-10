package net.showdown.launcher;

import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;

/**
 * Microsoft account sign-in for Minecraft: device-code OAuth -> Xbox Live -> XSTS -> Minecraft services -> profile.
 * Needs an Azure app client ID that Mojang has approved for the Minecraft API (pack.json "msClientId").
 */
final class Auth {
    static final class Account {
        String name, uuid, xuid, mcToken, refresh;
        long mcExpires;
        Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name); m.put("uuid", uuid); m.put("xuid", xuid); m.put("mcToken", mcToken);
            m.put("mcExpires", (double) mcExpires); m.put("refresh", refresh);
            return m;
        }
        static Account fromJson(Object o) {
            if (!(o instanceof Map)) return null;
            Account a = new Account();
            a.name = Json.str(Json.path(o, "name")); a.uuid = Json.str(Json.path(o, "uuid")); a.xuid = Json.str(Json.path(o, "xuid"));
            a.mcToken = Json.str(Json.path(o, "mcToken")); a.refresh = Json.str(Json.path(o, "refresh"));
            a.mcExpires = Json.num(Json.path(o, "mcExpires"));
            return a.name == null || a.refresh == null ? null : a;
        }
    }

    /** A sign-in problem with a message meant for the player. notApproved = this launcher can't log in directly yet. */
    static final class AuthError extends IOException {
        final boolean notApproved;
        AuthError(String msg, boolean notApproved) { super(msg); this.notApproved = notApproved; }
    }

    private static final String MS = "https://login.microsoftonline.com/consumers/oauth2/v2.0/";
    private static final String SCOPE = "XboxLive.signin offline_access";

    /** Shows the code (via the callback), waits for the player to sign in in the browser, then finishes the Minecraft login. */
    static Account deviceLogin(String clientId, Consumer<Map<String, Object>> showCode, java.util.function.BooleanSupplier cancelled) throws IOException {
        Object dc = Net.postForm(MS + "devicecode", Map.of("client_id", clientId, "scope", SCOPE));
        showCode.accept(Json.obj(dc));
        String device = Json.str(Json.path(dc, "device_code"));
        long interval = Math.max(2, Json.num(Json.path(dc, "interval")));
        long until = System.currentTimeMillis() + Json.num(Json.path(dc, "expires_in")) * 1000;
        while (System.currentTimeMillis() < until) {
            if (cancelled.getAsBoolean()) throw new AuthError("Sign-in cancelled.", false);
            sleep(interval * 1000);
            try {
                Object t = Net.postForm(MS + "token", Map.of("grant_type", "urn:ietf:params:oauth:grant-type:device_code",
                        "client_id", clientId, "device_code", device));
                return minecraft(Json.str(Json.path(t, "access_token")), Json.str(Json.path(t, "refresh_token")));
            } catch (Net.HttpError e) {
                String err = Json.str(Json.path(safe(e.body), "error"));
                if ("authorization_pending".equals(err)) continue;
                if ("slow_down".equals(err)) { interval += 5; continue; }
                if ("authorization_declined".equals(err)) throw new AuthError("Sign-in was declined.", false);
                if ("expired_token".equals(err)) break;
                throw e;
            }
        }
        throw new AuthError("The sign-in code expired. Press Sign in to try again.", false);
    }

    /** Uses the saved refresh token: renews the Minecraft token when it is close to expiring. */
    static Account refresh(String clientId, Account a) throws IOException {
        if (a.mcToken != null && a.mcExpires - System.currentTimeMillis() > 10 * 60_000L) return a;
        Object t;
        try {
            t = Net.postForm(MS + "token", Map.of("grant_type", "refresh_token", "client_id", clientId,
                    "refresh_token", a.refresh, "scope", SCOPE));
        } catch (Net.HttpError e) { throw new AuthError("Your sign-in has expired. Please sign in again.", false); }
        return minecraft(Json.str(Json.path(t, "access_token")), Json.str(Json.path(t, "refresh_token")));
    }

    private static Account minecraft(String msToken, String refresh) throws IOException {
        // Xbox Live
        Map<String, Object> xblReq = new LinkedHashMap<>();
        xblReq.put("Properties", Map.of("AuthMethod", "RPS", "SiteName", "user.auth.xboxlive.com", "RpsTicket", "d=" + msToken));
        xblReq.put("RelyingParty", "http://auth.xboxlive.com");
        xblReq.put("TokenType", "JWT");
        Object xbl = Net.postJson("https://user.auth.xboxlive.com/user/authenticate", xblReq);
        String xblToken = Json.str(Json.path(xbl, "Token"));
        String uhs = Json.str(Json.obj(Json.arr(Json.path(xbl, "DisplayClaims", "xui")).get(0)).get("uhs"));
        // XSTS
        Map<String, Object> xstsReq = new LinkedHashMap<>();
        xstsReq.put("Properties", Map.of("SandboxId", "RETAIL", "UserTokens", List.of(xblToken)));
        xstsReq.put("RelyingParty", "rp://api.minecraftservices.com/");
        xstsReq.put("TokenType", "JWT");
        Object xsts;
        try { xsts = Net.postJson("https://xsts.auth.xboxlive.com/xsts/authorize", xstsReq); }
        catch (Net.HttpError e) {
            String x = Json.str(Json.path(safe(e.body), "XErr"));
            if ("2148916233".equals(x)) throw new AuthError("This Microsoft account has no Xbox profile yet. Sign in once at minecraft.net, then try again.", false);
            if ("2148916235".equals(x)) throw new AuthError("Xbox Live isn't available in your country.", false);
            if ("2148916236".equals(x) || "2148916237".equals(x)) throw new AuthError("This account needs adult verification on xbox.com first.", false);
            if ("2148916238".equals(x)) throw new AuthError("This is a child account: an adult has to add it to a Microsoft family first.", false);
            throw e;
        }
        String xstsToken = Json.str(Json.path(xsts, "Token"));
        String xuid = null;
        try { xuid = Json.str(Json.obj(Json.arr(Json.path(xsts, "DisplayClaims", "xui")).get(0)).get("xid")); } catch (Exception ignored) {}
        // Minecraft
        Object mc;
        try { mc = Net.postJson("https://api.minecraftservices.com/authentication/login_with_xbox", Map.of("identityToken", "XBL3.0 x=" + uhs + ";" + xstsToken)); }
        catch (Net.HttpError e) {
            if (e.code == 403) throw new AuthError("Direct sign-in for this launcher is still waiting for Mojang's approval.", true);
            throw e;
        }
        String mcToken = Json.str(Json.path(mc, "access_token"));
        long expires = System.currentTimeMillis() + Json.num(Json.path(mc, "expires_in")) * 1000;
        Object prof;
        try { prof = Net.getJson("https://api.minecraftservices.com/minecraft/profile", mcToken); }
        catch (Net.HttpError e) {
            if (e.code == 404) throw new AuthError("This Microsoft account doesn't own Minecraft: Java Edition.", false);
            throw e;
        }
        Account a = new Account();
        a.name = Json.str(Json.path(prof, "name")); a.uuid = Json.str(Json.path(prof, "id"));
        a.xuid = xuid == null ? "0" : xuid; a.mcToken = mcToken; a.mcExpires = expires; a.refresh = refresh;
        return a;
    }

    private static Object safe(String body) { try { return Json.parse(body); } catch (Exception e) { return null; } }

    private static void sleep(long ms) throws IOException {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
    }
}
