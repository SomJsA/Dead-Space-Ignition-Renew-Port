package com.hleig.xbox360;

import android.content.Context;
import android.provider.Settings;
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
                    store.optString("custom_origin"), readToken(store),
                    store.optString("masked_code"));
        } catch (IOException | JSONException | GeneralSecurityException | IllegalArgumentException missing) {
            return new LeaderboardSettings(OFF, "", "", "");
        }
    }

    boolean save(Context context) {
        synchronized (LeaderboardSettings.class) {
            AtomicFile file = preferences(context);
            FileOutputStream output = null;
            try {
                JSONObject body = new JSONObject().put("mode", mode).put("custom_origin", customOrigin)
                        .put("masked_code", maskedCode);
                if (paired()) {
                    body.put("player_grant", wrap(customOrigin, customToken));
                } else {
                    body.put("custom_token", customToken);
                }
                output = file.startWrite();
                output.write(body.toString().getBytes(StandardCharsets.UTF_8));
                file.finishWrite(output);
                return true;
            } catch (IOException | JSONException | GeneralSecurityException | java.security.ProviderException failed) {
                if (output != null) {
                    file.failWrite(output);
                }
                return false;
            }
        }
    }

    private static final String DEVICE_ALIAS = "somjs.player.device.v1";

    boolean paired() {
        return !maskedCode.isEmpty() && customToken.startsWith("sjg1_");
    }

    private static javax.crypto.SecretKey key(boolean create)
            throws IOException, GeneralSecurityException {
        java.security.KeyStore store = java.security.KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(DEVICE_ALIAS)) {
            return (javax.crypto.SecretKey) store.getKey(DEVICE_ALIAS, null);
        }
        if (!create) throw new GeneralSecurityException("Missing device key");
        javax.crypto.KeyGenerator gen = javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore");
        gen.init(new android.security.keystore.KeyGenParameterSpec.Builder(DEVICE_ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT
                        | android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return gen.generateKey();
    }

    private static String wrap(String origin, String token) throws IOException, GeneralSecurityException {
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key(true));
        cipher.updateAAD(origin.getBytes(StandardCharsets.UTF_8));
        return android.util.Base64.encodeToString(cipher.getIV(), android.util.Base64.NO_WRAP) + "."
                + android.util.Base64.encodeToString(cipher.doFinal(token.getBytes(StandardCharsets.US_ASCII)),
                        android.util.Base64.NO_WRAP);
    }

    private static String readToken(JSONObject store) throws IOException, GeneralSecurityException {
        if (!store.has("player_grant")) {
            String legacy = store.optString("custom_token");
            if (somjsCredential(legacy)) throw new IOException("Unexpected plain credential");
            return legacy;
        }
        String value = store.optString("player_grant");
        int dot = value.indexOf('.');
        if (dot < 1) throw new IOException("Invalid device credential");
        byte[] iv = android.util.Base64.decode(value.substring(0,dot), android.util.Base64.NO_WRAP);
        byte[] bytes = android.util.Base64.decode(value.substring(dot + 1), android.util.Base64.NO_WRAP);
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, key(false), new javax.crypto.spec.GCMParameterSpec(128, iv));
        cipher.updateAAD(store.optString("custom_origin").getBytes(StandardCharsets.UTF_8));
        return new String(cipher.doFinal(bytes), StandardCharsets.US_ASCII);
    }

    static boolean somjsCredential(String value) {
        return value.toUpperCase(Locale.ROOT).matches("(SJ1-|SJ[GSA]1_).*");
    }

    static String playerCenter(String origin) {
        URI uri = URI.create(normalizeOrigin(origin));
        if (!"/hleig".equals(uri.getRawPath()) || !("https".equals(uri.getScheme())
                || "127.0.0.1".equals(uri.getHost()))) throw new IllegalArgumentException();
        return uri.getScheme() + "://" + uri.getRawAuthority() + "/accounts/";
    }

    private static String playerDevice(Context context, String origin)
            throws IOException, GeneralSecurityException {
        return deviceKey(context, origin + "\0" + context.getPackageName());
    }

    static LeaderboardSettings pair(Context context, String rawOrigin, String raw)
            throws IOException, GeneralSecurityException, JSONException {
        String origin = normalizeOrigin(rawOrigin);
        playerCenter(origin);
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if (!value.matches("SJ1(-[A-Z2-9]{5}){4}")) throw new IllegalArgumentException();
        String device = playerDevice(context, origin);
        JSONObject data = new JSONObject().put("game", "hleig").put("code", value)
                .put("platform", "android").put("device", device);
        JSONObject reply = new JSONObject(new Session(origin, "", device)
                .post("devices/redeem", data.toString()));
        String grant = reply.getString("token");
        String id = reply.getString("public_id");
        String slot = reply.getString("device_id");
        if (!"hleig".equals(reply.optString("game")) || !grant.matches("sjg1_[A-Za-z0-9_-]{43}")
                || !id.matches("P[A-Z2-9]{10}") || !slot.matches("D-[A-Z2-9]{10}")) {
            throw new IOException("Invalid account response");
        }
        return new LeaderboardSettings(CUSTOM, origin, grant, id + " / " + slot);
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

    Session session(Context context) throws IOException, GeneralSecurityException {
        String origin = normalizeOrigin(customOrigin);
        String token = customToken;
        return new Session(origin, token, paired() ? playerDevice(context, origin) : deviceKey(context, origin));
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
        if (paired()) {
            JSONObject result = new JSONObject(session(context).post("devices/release", "{}"));
            if (!"released".equals(result.optString("status"))) throw new IOException();
            return;
        }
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
            boolean accounts = "devices/redeem".equals(operation) || "devices/release".equals(operation);
            String endpoint = accounts ? playerCenter(origin) + "v1/" : origin + "/v2/xam/";
            HttpURLConnection request = (HttpURLConnection) URI.create(endpoint + operation)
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
