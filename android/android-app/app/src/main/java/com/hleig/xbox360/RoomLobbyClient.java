package com.hleig.xbox360;

import android.os.Bundle;
import android.system.ErrnoException;
import android.system.Os;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class RoomLobbyClient {
    static final String TRACE_ROUTE = "trace-route";
    static final String SYSTEM_OVERRIDE = "system-override";
    static final String HARDWARE_CRACK = "hardware-crack";
    static final String[] MODES = {TRACE_ROUTE, SYSTEM_OVERRIDE, HARDWARE_CRACK};
    static final int LEVELS = 5;
    public static final String EXTRA = "com.hleig.xbox360.ROOM_TICKET";
    private static final String[] ENV = {"MODE", "LEVEL", "ORIGIN", "TOKEN", "ID", "KEY", "ROUND", "SEAT"};
    private static final String[] SIMULATION_FILES = {
        "default.xex", "scripts/FrontEndScripts.sbn",
        "SoftwareHack/mp_1.hack", "SoftwareHack/mp_2.hack", "SoftwareHack/mp_3.hack",
        "SoftwareHack/Hack_3A_3B.hack", "SoftwareHack/Hack_3B_5.hack",
        "PacketAttack/mp_map1.tur", "PacketAttack/mp_map2.tur", "PacketAttack/mp_map3.tur",
        "PacketAttack/mp_map4.tur", "PacketAttack/mp_map5.tur",
        "HardwareCrack/mp_test1.crack", "HardwareCrack/mp_test2.crack", "HardwareCrack/mp_test3.crack",
        "HardwareCrack/mp_test4.crack", "HardwareCrack/mp_test5.crack"
    };
    static final class Rejected extends IOException {
        final String code;
        Rejected(String code) { super("The room server rejected the request"); this.code = code; }
    }

    static final class State {
        final String id, phase, mode, invite, compatibility, endReason;
        final int revision, round, level, slot, winner;
        final boolean lanAdmitted, matchmaking;
        final String[] frontends = new String[2];
        final boolean[] joined = new boolean[2], ready = new boolean[2],
                connected = new boolean[2], loaded = new boolean[2];

        State(JSONObject body, boolean guest) throws JSONException, Rejected {
            id = body.getString("room_id");
            phase = body.getString("phase");
            mode = body.getString("mode");
            invite = body.optString("invite", "");
            compatibility = body.getString("compatibility");
            slot = body.getInt("slot");
            level = body.getInt("level");
            revision = body.getInt("revision");
            round = body.getInt("round");
            matchmaking = body.optBoolean("matchmaking");
            lanAdmitted = body.optBoolean("lan_admitted");
            JSONObject end = body.optJSONObject("end");
            endReason = end == null ? "" : end.optString("reason");
            winner = end == null ? -1 : end.optInt("winner", -1);
            JSONArray players = body.getJSONArray("players");
            if (!id.matches("[0-9a-f]{32}") || !compatibility.matches("[0-9a-f]{64}")
                    || slot != (guest ? 2 : 1) || players.length() != 2) {
                throw new Rejected("bad_response");
            }
            for (int i = 0; i < 2; i++) {
                JSONObject player = players.getJSONObject(i);
                if (player.getInt("slot") != i + 1) throw new Rejected("bad_response");
                joined[i] = player.getBoolean("joined");
                ready[i] = player.getBoolean("ready");
                connected[i] = player.getBoolean("connected");
                loaded[i] = player.getBoolean("loaded");
                frontends[i] = player.optString("lan_frontend", player.optString("frontend"));
            }
        }
    }

    final String origin, lanAddress, frontend;
    String initialInvite = "";
    private final String token, hostKey, guestKey, compatibility;

    RoomLobbyClient(String origin, String token, String hostKey, String compatibility) {
        this(origin, token, hostKey, compatibility, "", "");
    }

    RoomLobbyClient(String origin, String token, String hostKey, String compatibility,
                    String lanAddress, String frontend) {
        this.origin = origin;
        this.token = token;
        this.hostKey = hostKey;
        this.compatibility = compatibility;
        this.lanAddress = lanAddress;
        this.frontend = frontend;
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        guestKey = hex(random);
    }

    private static String hex(byte[] bytes) {
        StringBuilder value = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            value.append(Character.forDigit((b & 255) >>> 4, 16));
            value.append(Character.forDigit(b & 15, 16));
        }
        return value.toString();
    }

    static String fingerprint(File root) throws IOException, GeneralSecurityException {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        StringBuilder version = new StringBuilder("HLEIG-ROOM-8\n");
        byte[] buffer = new byte[32768];
        for (String path : SIMULATION_FILES) {
            try (InputStream input = new FileInputStream(new File(root, path))) {
                for (int count; (count = input.read(buffer)) != -1;) sha.update(buffer, 0, count);
            }
            version.append(path).append(' ').append(hex(sha.digest())).append('\n');
        }
        return hex(sha.digest(version.toString().getBytes(StandardCharsets.UTF_8)));
    }

    boolean canHost() { return hostKey != null && !hostKey.isEmpty(); }
    boolean isLan() { return !lanAddress.isEmpty(); }
    boolean hardwareOnly() { return "godot".equals(frontend); }
    boolean waitsForXbox(State state) {
        return hardwareOnly() && "xbox".equals(state.frontends[2 - state.slot])
                && !state.loaded[2 - state.slot];
    }

    boolean compatible(State state) {
        return compatibility.equals(state.compatibility)
                && modeIndex(state.mode) >= 0
                && (!hardwareOnly() || (HARDWARE_CRACK.equals(state.mode) && state.level == 1))
                && state.level >= 1 && state.level <= LEVELS;
    }

    static int modeIndex(String mode) {
        for (int i = 0; i < MODES.length; i++) {
            if (MODES[i].equals(mode)) return i;
        }
        return -1;
    }

    State quick(String mode, int level) throws IOException, JSONException {
        if (isLan() || !canHost()) throw new Rejected("device_not_bound");
        return request("quick", new JSONObject().put("mode", mode).put("level", level)
                .put("compatibility", compatibility).put("guest_key", guestKey)
                .put("frontend", frontend), false);
    }

    State create(String mode, int level) throws IOException, JSONException {
        return request("create", new JSONObject().put("mode", mode).put("level", level)
                .put("compatibility", compatibility), false);
    }

    State join(String invite) throws IOException, JSONException {
        invite = invite.trim().toUpperCase(Locale.ROOT);
        if (!invite.matches("[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{12}")) throw new Rejected("invalid_invite");
        return request("join", new JSONObject().put("invite", invite)
                .put("compatibility", compatibility), true);
    }

    State refresh(State state) throws IOException, JSONException {
        return request("state", new JSONObject().put("room_id", state.id), state.slot == 2);
    }

    State act(State state, String action, Object argument) throws IOException, JSONException {
        return act(state, action, argument, state.mode);
    }

    State act(State state, String action, Object argument, String mode) throws IOException, JSONException {
        JSONObject payload = new JSONObject().put("room_id", state.id).put("revision", state.revision);
        if ("configure".equals(action)) payload.put("mode", mode).put("level", argument);
        if ("ready".equals(action)) payload.put("ready", argument);
        if ("leave".equals(action)) payload.put("round", state.round);
        return request(action, payload, state.slot == 2);
    }

    State ready(State selected, boolean ready) throws IOException, JSONException {
        try {
            return act(selected, "ready", ready);
        } catch (Rejected error) {
            if (!"room_changed".equals(error.code)) throw error;
            State state = refresh(selected);
            if (!"waiting".equals(state.phase) || state.round != selected.round || !state.mode.equals(selected.mode)
                    || state.level != selected.level || !compatible(state)) throw error;
            return state.ready[state.slot - 1] == ready ? state : act(state, "ready", ready);
        }
    }

    Bundle ticket(State state) throws Rejected {
        if (!compatible(state) || state.round < 1 || !"loading".equals(state.phase)) {
            throw new Rejected("incompatible_build");
        }
        String[] values = {state.mode, Integer.toString(state.level), origin, token, state.id,
                state.slot == 1 ? hostKey : guestKey, Integer.toString(state.round), Integer.toString(state.slot)};
        Bundle ticket = new Bundle();
        for (int i = 0; i < ENV.length; i++) ticket.putString(ENV[i], values[i]);
        return ticket;
    }

    public static void configureNative(Bundle ticket) throws IOException, ErrnoException {
        for (String key : ENV) Os.unsetenv("HLEIG_ROOM_" + key);
        if (ticket == null) return;
        for (String key : ENV) {
            String value = ticket.getString(key);
            if (value == null) throw new IOException("Room ticket is incomplete");
            Os.setenv("HLEIG_ROOM_" + key, value, true);
        }
    }

    private State request(String action, JSONObject payload, boolean guest) throws IOException, JSONException {
        if ("create".equals(action) || "join".equals(action)) {
            payload.put(isLan() ? "lan_frontend" : "frontend", frontend);
        }
        HttpURLConnection request = (HttpURLConnection) URI.create(origin + "/v1/rooms/" + action)
                .toURL().openConnection(Proxy.NO_PROXY);
        try {
            request.setConnectTimeout(4000);
            request.setReadTimeout(3000);
            request.setRequestMethod("POST");
            request.setInstanceFollowRedirects(false);
            request.setRequestProperty("Content-Type", "application/json");
            if (!token.isEmpty()) request.setRequestProperty("Authorization", "Bearer " + token);
            if (guest) payload.put("guest_key", guestKey);
            else {
                if (!canHost()) throw new Rejected("device_not_bound");
                request.setRequestProperty("X-HLEIG-Platform", "android");
                request.setRequestProperty("X-HLEIG-Device", hostKey);
            }
            byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
            request.setDoOutput(true);
            request.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = request.getOutputStream()) { output.write(body); }
            int code = request.getResponseCode();
            if (code != 200) {
                String reason = "bad_response";
                try (InputStream error = request.getErrorStream()) {
                    if (error != null) reason = new JSONObject(read(error)).getJSONObject("error").optString("code", reason);
                } catch (JSONException invalid) { /* The server may reply with a plain HTTP error. */ }
                throw new Rejected(reason);
            }
            try (InputStream input = request.getInputStream()) {
                JSONObject result = new JSONObject(read(input));
                boolean quick = "quick".equals(action);
                if (quick && !result.optBoolean("matchmaking")) throw new Rejected("bad_response");
                return new State(result, quick ? result.getInt("slot") == 2 : guest);
            }
        } finally {
            request.disconnect();
        }
    }

    private static String read(InputStream input) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        for (int count; (count = input.read(buffer)) != -1;) {
            if (body.size() + count > 16384) throw new Rejected("bad_response");
            body.write(buffer, 0, count);
        }
        return body.toString(StandardCharsets.UTF_8.name());
    }
}
