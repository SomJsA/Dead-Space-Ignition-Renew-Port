package com.hleig.xbox360;

import android.content.Context;
import android.provider.Settings;
import android.system.ErrnoException;
import android.system.Os;
import android.util.AtomicFile;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class LeaderboardSettings {
    static final int CUSTOM = 1;
    static final int OFF = 2;
    private static final int MAX_RESPONSE = 256 * 1024;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    final int mode;
    final String customOrigin;
    final String customToken;
    final String maskedCode;

    LeaderboardSettings(int mode, String customOrigin, String customToken, String maskedCode) {
        // Unknown and retired preset modes cannot inherit credentials.
        boolean configured = mode == CUSTOM && !customOrigin.trim().isEmpty();
        this.mode = configured ? CUSTOM : OFF;
        this.customOrigin = configured ? customOrigin : "";
        this.customToken = configured ? customToken : "";
        this.maskedCode = configured ? maskedCode : "";
    }

    private static AtomicFile preferences(Context context) {
        return new AtomicFile(new File(context.getNoBackupFilesDir(), "leaderboard-settings.json"));
    }

    public static synchronized LeaderboardSettings read(Context context) {
        try {
            JSONObject store = new JSONObject(new String(preferences(context).readFully(), StandardCharsets.UTF_8));
            return new LeaderboardSettings(store.optInt("mode", OFF),
                    store.optString("custom_origin"), store.optString("custom_token"),
                    store.optString("masked_code"));
        } catch (IOException | JSONException missing) {
            return new LeaderboardSettings(OFF, "", "", "");
        }
    }

    boolean save(Context context) {
        synchronized (LeaderboardSettings.class) {
            AtomicFile file = preferences(context);
            FileOutputStream output = null;
            try {
                JSONObject body = new JSONObject().put("mode", mode).put("custom_origin", customOrigin)
                        .put("custom_token", customToken).put("masked_code", maskedCode);
                output = file.startWrite();
                output.write(body.toString().getBytes(StandardCharsets.UTF_8));
                file.finishWrite(output);
                return true;
            } catch (IOException | JSONException failed) {
                if (output != null) {
                    file.failWrite(output);
                }
                return false;
            }
        }
    }

    static String normalizeOrigin(String value) {
        try {
            URI parsed = new URI(value.trim());
            String scheme = parsed.getScheme();
            String host = parsed.getHost();
            int port = parsed.getPort();
            String path = parsed.getRawPath();
            boolean mounted = "/hleig".equals(path) || "/hleig/".equals(path);
            if (scheme == null || host == null || parsed.getRawUserInfo() != null
                    || parsed.getRawQuery() != null || parsed.getRawFragment() != null
                    || (!mounted && !path.isEmpty() && !path.equals("/")) || port == 0 || port > 65535
                    || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
                throw new IllegalArgumentException();
            }
            scheme = scheme.toLowerCase(Locale.ROOT);
            if (port == (scheme.equals("https") ? 443 : 80)) {
                port = -1;
            }
            return scheme + "://" + host.toLowerCase(Locale.ROOT) + (port < 0 ? "" : ":" + port)
                    + (mounted ? "/hleig" : "");
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(e);
        }
    }

    static String normalizeCode(String input) {
        StringBuilder digits = new StringBuilder();
        for (int offset = 0; offset < input.length();) {
            int codePoint = input.codePointAt(offset);
            int digit = Character.digit(codePoint, 10);
            if (digit < 0) {
                throw new IllegalArgumentException();
            }
            digits.append((char) ('0' + digit));
            offset += Character.charCount(codePoint);
        }
        return digits.toString();
    }

    static String maskCode(String digits) {
        int size = digits.length();
        return size == 0 ? "" : size <= 6 ? "***"
                : digits.substring(0, 3) + "***" + digits.substring(size - 3);
    }

    static boolean validToken(String token) {
        return token.length() <= 512 && token.chars().allMatch(c -> c >= 33 && c <= 126);
    }

    private static synchronized byte[] installationKey(Context context) throws IOException {
        AtomicFile file = new AtomicFile(new File(context.getNoBackupFilesDir(), "leaderboard-key"));
        try {
            byte[] saved = file.readFully();
            if (saved.length != 32) {
                throw new IOException("Invalid leaderboard installation key");
            }
            return saved;
        } catch (FileNotFoundException missing) {
            if (file.getBaseFile().exists()) {
                throw missing;
            }
        }
        byte[] created = new byte[32];
        new SecureRandom().nextBytes(created);
        FileOutputStream output = file.startWrite();
        try {
            output.write(created);
            file.finishWrite(output);
        } catch (IOException e) {
            file.failWrite(output);
            throw e;
        }
        return created;
    }

    private static String deviceKey(Context context, String origin)
            throws IOException, GeneralSecurityException {
        String id = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
        byte[] key = id == null || id.isEmpty() || id.equals("9774d56d682e549c")
                ? installationKey(context)
                : MessageDigest.getInstance("SHA-256").digest(
                        ("hleig-android-device-v2\0" + id).getBytes(StandardCharsets.UTF_8));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return hex(mac.doFinal(origin.getBytes(StandardCharsets.US_ASCII)));
    }

    private static String hex(byte[] digest) {
        StringBuilder hex = new StringBuilder(64);
        for (byte value : digest) {
            hex.append(HEX[(value & 255) >>> 4]).append(HEX[value & 15]);
        }
        return hex.toString();
    }

    Session configureNative(Context context)
            throws IOException, GeneralSecurityException, ErrnoException {
        Os.setenv("HLEIG_LB_MODE", "off", true);
        if (maskedCode.isEmpty() || (mode != CUSTOM)) {
            return null;
        }
        Session session = session(context);
        Os.setenv("HLEIG_LB_MODE", "active", true);
        return session;
    }

    private Session session(Context context) throws IOException, GeneralSecurityException {
        String origin = normalizeOrigin(customOrigin);
        String token = customToken;
        return new Session(origin, token, deviceKey(context, origin));
    }

    RoomLobbyClient roomClient(Context context) throws IOException, GeneralSecurityException {
        return roomClient(context, GameDataLocator.find(context), "xbox");
    }

    public boolean hasServer() { return mode == CUSTOM; }

    public RoomLobbyClient roomClient(Context context, File game, String frontend)
            throws IOException, GeneralSecurityException {
        if (mode != CUSTOM) throw new RoomLobbyClient.Rejected("server_disabled");
        Session configured = session(context);
        if (!validToken(configured.token)) throw new IOException("Invalid room server credential");
        return new RoomLobbyClient(configured.origin, configured.token,
                maskedCode.isEmpty() ? null : configured.device,
                RoomLobbyClient.fingerprint(game), "", frontend);
    }

    String bind(Context context, String digits, String ticket)
            throws IOException, GeneralSecurityException, JSONException {
        Session session = session(context);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update(("hleig-code-v2\0" + session.origin + "\0").getBytes(StandardCharsets.US_ASCII));
        digest.update(digits.getBytes(StandardCharsets.US_ASCII));
        String mask = maskCode(digits);
        JSONObject payload = new JSONObject().put("code_key", hex(digest.digest())).put("masked_code", mask);
        if (ticket != null) {
            payload.put("replacement_ticket", ticket);
        }
        JSONObject reply = new JSONObject(session.post("bind", payload.toString()));
        String status = reply.optString("status");
        if (status.equals("replace_required")) {
            String replacement = reply.optString("replacement_ticket");
            if (replacement.matches("[0-9a-f]{64}")) {
                throw new ReplacementRequired(replacement);
            }
        }
        if (!status.equals("bound")) {
            throw new IOException();
        }
        return mask;
    }

    static final class ReplacementRequired extends IOException {
        final String ticket;

        ReplacementRequired(String ticket) {
            this.ticket = ticket;
        }
    }

    void unbind(Context context) throws IOException, GeneralSecurityException, JSONException {
        JSONObject reply = new JSONObject(session(context).post("unbind", "{}"));
        if (!reply.optString("status").equals("unbound")) {
            throw new IOException();
        }
    }

    static final class Session {
        final String origin;
        final String token;
        final String device;

        Session(String origin, String token, String device) {
            this.origin = origin;
            this.token = token;
            this.device = device;
        }

        String post(String operation, String json) throws IOException {
            HttpURLConnection request = (HttpURLConnection) URI.create(origin + "/v2/xam/" + operation)
                    .toURL().openConnection(java.net.Proxy.NO_PROXY);
            request.setConnectTimeout(2000);
            request.setReadTimeout(2000);
            request.setInstanceFollowRedirects(false);
            request.setRequestMethod("POST");
            request.setRequestProperty("Content-Type", "application/json");
            request.setRequestProperty("Connection", "close");
            request.setRequestProperty("X-HLEIG-Platform", "android");
            request.setRequestProperty("X-HLEIG-Device", device);
            if (!token.isEmpty()) {
                request.setRequestProperty("Authorization", "Bearer " + token);
            }
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            request.setDoOutput(true);
            request.setFixedLengthStreamingMode(bytes.length);
            try {
                try (java.io.OutputStream output = request.getOutputStream()) {
                    output.write(bytes);
                }
                int status = request.getResponseCode();
                if (status != 200) {
                    throw new IOException("HTTP " + status);
                }
                try (InputStream input = request.getInputStream()) {
                    ByteArrayOutputStream body = new ByteArrayOutputStream();
                    byte[] buffer = new byte[4096];
                    for (int count; (count = input.read(buffer)) != -1;) {
                        if (body.size() + count > MAX_RESPONSE) {
                            throw new IOException("Leaderboard response is too large");
                        }
                        body.write(buffer, 0, count);
                    }
                    return body.toString(StandardCharsets.UTF_8.name());
                }
            } finally {
                request.disconnect();
            }
        }
    }
}
