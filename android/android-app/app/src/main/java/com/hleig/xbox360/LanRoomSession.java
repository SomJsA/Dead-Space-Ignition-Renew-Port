package com.hleig.xbox360;

import android.content.Context;
import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import java.io.File;
import org.json.JSONObject;

public final class LanRoomSession implements AutoCloseable {
    public final RoomLobbyClient client;
    private final PyObject session;

    private LanRoomSession(PyObject session, RoomLobbyClient client) {
        this.session = session;
        this.client = client;
    }

    public static LanRoomSession open(Context context, File game, LanRoomSetup.Selection selected, String frontend) throws Exception {
        if (!new File(game, "scripts/FrontEndScripts.sbn").isFile()) game = new File(game, "Resource");
        String fingerprint = RoomLobbyClient.fingerprint(game);
        JSONObject ticket = new JSONObject().put("role", selected.host ? "host" : "guest")
                .put("interface", selected.interfaceAddress).put("port", selected.port);
        if (!selected.host) ticket.put("address", selected.address);
        PyObject module = interpreter(context).getModule("lan_room");
        PyObject backend = module.callAttr("start_embedded_lan", ticket.toString());
        try {
            PyObject endpoint = backend.get("endpoint");
            String origin = "http://127.0.0.1:" + endpoint.callAttr("__getitem__", "port").toInt();
            String token = endpoint.callAttr("__getitem__", "token").toString();
            // Local approval identifies the host. There is no remote device credential.
            RoomLobbyClient client = new RoomLobbyClient(origin, token, selected.host ? token : "",
                    fingerprint, selected.endpoint(), frontend);
            client.initialInvite = selected.invite;
            return new LanRoomSession(backend, client);
        } catch (RuntimeException failure) {
            backend.callAttr("close");
            throw failure;
        }
    }

    private static synchronized Python interpreter(Context context) {
        if (!Python.isStarted()) Python.start(new AndroidPlatform(context.getApplicationContext()));
        return Python.getInstance();
    }

    @Override public void close() {
        session.callAttr("close");
    }

    public void closeInBackground() {
        new Thread(this::close, "close-lan-room").start();
    }
}
