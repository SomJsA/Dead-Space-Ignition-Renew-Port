package com.hleig.xbox360;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;

public final class RoomFrameHttp {
    private static final String FRAME_TYPE = "application/vnd.hleig.room-frame-v2";
    private static final int MAX_BODY = 1024;

    private RoomFrameHttp() {}

    public static byte[] post(String origin, String token, String device, int operation, String payload)
            throws IOException {
        final String base;
        try {
            base = LeaderboardSettings.normalizeOrigin(origin);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid room server address", invalid);
        }
        final String path;
        switch (operation) {
            case 0: path = "/v1/rooms/inputs"; break;
            case 1: path = "/v1/rooms/loaded"; break;
            case 2: path = "/v1/rooms/finish"; break;
            case 3: path = "/v1/rooms/leave"; break;
            case 4: path = "/v1/rooms/state"; break;
            case 5: path = "/v1/rooms/pause"; break;
            case 6: path = "/v1/rooms/resume"; break;
            case 7: path = "/v1/rooms/control-applied"; break;
            default: throw new IOException("Invalid room request");
        }
        HttpURLConnection connection = (HttpURLConnection) URI.create(base + path)
                .toURL().openConnection(Proxy.NO_PROXY);
        try {
            connection.setConnectTimeout(1200);
            connection.setReadTimeout(1800);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Accept", FRAME_TYPE);
            if (!token.isEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (!device.isEmpty()) {
                connection.setRequestProperty("X-HLEIG-Platform", "android");
                connection.setRequestProperty("X-HLEIG-Device", device);
            }
            byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(bytes);
            }

            int status = connection.getResponseCode();
            ByteArrayOutputStream reply = new ByteArrayOutputStream();
            reply.write(status >> 8);
            reply.write(status & 255);
            if (status == 200) {
                try (InputStream input = connection.getInputStream()) {
                    byte[] buffer = new byte[512];
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        if (reply.size() + read > MAX_BODY + 2) {
                            throw new IOException("Room frame reply too large");
                        }
                        reply.write(buffer, 0, read);
                    }
                }
            }
            return reply.toByteArray();
        } finally {
            connection.disconnect();
        }
    }
}
