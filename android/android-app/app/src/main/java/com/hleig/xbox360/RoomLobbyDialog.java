package com.hleig.xbox360;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class RoomLobbyDialog {
    public interface Launch { boolean start(Bundle ticket); }

    private final Activity owner;
    private final RoomLobbyClient client;
    private final Launch launch;
    private final AlertDialog dialog;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Spinner modes, levels;
    private final EditText invite;
    private final TextView status, host, guest;
    private final Button create, quick, join, copy, configure, approve, ready, start, reset, leave, close;
    private RoomLobbyClient.State room;
    private Callable<RoomLobbyClient.State> queuedAction;
    private int launchedRound;
    private boolean busy, inGame, disposed, foreground;
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (disposed || !foreground) return;
            RoomLobbyClient.State current = room;
            if (current != null) update(() -> client.refresh(current), false);
            main.postDelayed(this, 900);
        }
    };

    public RoomLobbyDialog(Activity owner, RoomLobbyClient client, Launch launch, Runnable closed) {
        this.owner = owner;
        this.client = client;
        this.launch = launch;
        LinearLayout content = new LinearLayout(owner);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(8));
        content.addView(text(client.isLan() ? client.lanAddress : client.origin));

        modes = new Spinner(owner);
        modes.setAdapter(new ArrayAdapter<>(owner, android.R.layout.simple_spinner_dropdown_item,
                new String[] {owner.getString(R.string.room_trace_route), owner.getString(R.string.room_system_override),
                              owner.getString(R.string.room_hardware_crack)}));
        levels = new Spinner(owner);
        String[] choices = new String[RoomLobbyClient.LEVELS];
        for (int i = 0; i < choices.length; i++) choices[i] = owner.getString(R.string.room_level, i + 1);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(owner, android.R.layout.simple_spinner_dropdown_item, choices);
        levels.setAdapter(adapter);
        if (client.hardwareOnly()) modes.setSelection(RoomLobbyClient.modeIndex(RoomLobbyClient.HARDWARE_CRACK));
        create = button(R.string.room_create);
        configure = button(R.string.room_apply_selection);
        content.addView(row(modes, levels));
        content.addView(row(create, configure));
        quick = button(R.string.room_quick_match);
        content.addView(quick);
        quick.setOnClickListener(v -> {
            int level = levels.getSelectedItemPosition() + 1;
            String mode = selectedMode();
            update(() -> client.quick(mode, level));
        });

        invite = new EditText(owner);
        invite.setSingleLine(true);
        invite.setHint(R.string.room_invite);
        invite.setMinWidth(dp(160));
        invite.setFilters(new InputFilter[] {new InputFilter.AllCaps(), new InputFilter.LengthFilter(12)});
        invite.setText(client.initialInvite);
        join = button(R.string.room_join);
        copy = button(R.string.room_copy);
        content.addView(row(invite, join, copy));

        host = text("");
        guest = text("");
        content.addView(host);
        content.addView(guest);
        status = text(owner.getString(client.canHost() ? R.string.room_choose_action : R.string.room_host_needs_code));
        content.addView(status);
        approve = button(R.string.lan_approve);
        content.addView(approve);
        ready = button(R.string.room_ready);
        start = button(R.string.room_start);
        reset = button(R.string.room_reset);
        leave = button(R.string.room_leave);
        close = button(android.R.string.cancel);
        content.addView(row(ready, start, reset, leave, close));
        ScrollView scroll = new ScrollView(owner);
        scroll.addView(content);
        dialog = new AlertDialog.Builder(owner).setTitle(R.string.room_title).setView(scroll).create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(ignored -> { dispose(); closed.run(); });

        create.setOnClickListener(v -> {
            int level = levels.getSelectedItemPosition() + 1;
            String mode = selectedMode();
            update(() -> client.create(mode, level));
        });
        join.setOnClickListener(v -> {
            String code = invite.getText().toString();
            update(() -> client.join(code));
        });
        invite.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { enableJoin(); }
        });
        copy.setOnClickListener(v -> {
            ClipboardManager clipboard = owner.getSystemService(ClipboardManager.class);
            if (clipboard != null && room != null && !room.invite.isEmpty()) {
                String invitation = client.isLan() ? client.lanAddress + "\n" + room.invite : room.invite;
                clipboard.setPrimaryClip(ClipData.newPlainText(owner.getString(R.string.room_invite), invitation));
            }
        });
        configure.setOnClickListener(v -> {
            RoomLobbyClient.State current = room;
            if (current != null) {
                int level = levels.getSelectedItemPosition() + 1;
                String mode = selectedMode();
                update(() -> client.act(current, "configure", level, mode));
            }
        });
        ready.setOnClickListener(v -> { if (room != null) act("ready", !room.ready[room.slot - 1]); });
        approve.setOnClickListener(v -> act("approve", null));
        start.setOnClickListener(v -> act("start", null));
        reset.setOnClickListener(v -> act("reset", null));
        leave.setOnClickListener(v -> act("leave", null));
        close.setOnClickListener(v -> dialog.dismiss());
        display();
    }

    public void show() { dialog.show(); setForeground(true); }
    public boolean engaged() { return room != null || busy; }

    public void setForeground(boolean value) {
        foreground = value;
        main.removeCallbacks(poll);
        if (value && !disposed) main.post(poll);
    }

    public void gameReturned() {
        if (disposed || !inGame) return;
        inGame = false;
        dialog.show();
        RoomLobbyClient.State current = room;
        if (current != null) update(() -> client.refresh(current), false);
    }

    public void close() { dialog.dismiss(); dispose(); }

    private String selectedMode() {
        return RoomLobbyClient.MODES[modes.getSelectedItemPosition()];
    }

    private void dispose() {
        disposed = true;
        main.removeCallbacks(poll);
        network.shutdownNow();
    }

    private void act(String action, Object argument) {
        RoomLobbyClient.State current = room;
        if (current == null) return;
        update(() -> {
            RoomLobbyClient.State result = "ready".equals(action) ? client.ready(current, (Boolean) argument)
                    : client.act(current, action, argument);
            return "leave".equals(action) ? null : result;
        });
    }

    private void update(Callable<RoomLobbyClient.State> operation) {
        update(operation, true);
    }

    private void update(Callable<RoomLobbyClient.State> operation, boolean userAction) {
        if (disposed || inGame || !foreground) return;
        if (busy) {
            if (userAction && queuedAction == null) {
                queuedAction = operation;
                display();
            }
            return;
        }
        busy = true;
        if (userAction) display();
        network.execute(() -> {
            try {
                RoomLobbyClient.State value = operation.call();
                main.post(() -> {
                    accept(value, userAction);
                    runQueuedAction();
                });
            } catch (RoomLobbyClient.Rejected e) {
                main.post(() -> failedAndRunQueued(e.code));
            } catch (Exception e) {
                main.post(() -> failedAndRunQueued("connection"));
            }
        });
    }

    private void accept(RoomLobbyClient.State next, boolean userAction) {
        if (disposed) return;
        busy = false;
        boolean changed = userAction || !sameLobby(room, next);
        if (changed && next != null && (room == null || room.level != next.level)
                && next.level >= 1 && next.level <= RoomLobbyClient.LEVELS) {
            levels.setSelection(next.level - 1);
        }
        if (changed && next != null && (room == null || !next.mode.equals(room.mode))) {
            modes.setSelection(Math.max(0, RoomLobbyClient.modeIndex(next.mode)));
        }
        room = next != null && !"closed".equals(next.phase) ? next : null;
        if (room == null) launchedRound = 0;
        if (changed) {
            if (next != null && "closed".equals(next.phase)) {
                status.setText("timeout".equals(next.endReason)
                        ? R.string.room_host_timed_out : R.string.room_host_left);
            } else {
                phaseText();
            }
            display();
        }
        if (!foreground || room == null || !client.compatible(room) || !"loading".equals(room.phase)
                || room.round <= launchedRound || room.loaded[room.slot - 1] || client.waitsForXbox(room)) return;
        launchedRound = room.round;
        try {
            inGame = launch.start(client.ticket(room));
        } catch (RoomLobbyClient.Rejected e) {
            failed(e.code);
        }
        if (inGame) dialog.hide();
        else act("leave", null);
    }

    private static boolean sameLobby(RoomLobbyClient.State previous, RoomLobbyClient.State next) {
        if (previous == null || next == null) return previous == next;
        return previous.revision == next.revision && previous.phase.equals(next.phase)
                && previous.matchmaking == next.matchmaking && previous.invite.equals(next.invite) && previous.lanAdmitted == next.lanAdmitted
                && Arrays.equals(previous.connected, next.connected)
                && Arrays.equals(previous.loaded, next.loaded)
                && Arrays.equals(previous.frontends, next.frontends);
    }

    private void runQueuedAction() {
        Callable<RoomLobbyClient.State> action = queuedAction;
        queuedAction = null;
        if (action != null) update(action);
    }

    private void failedAndRunQueued(String code) {
        failed(code);
        runQueuedAction();
    }

    private void failed(String code) {
        if (disposed) return;
        busy = false;
        if (client.isLan()) android.util.Log.w("HLEIG-LAN", "Room request failed: " + code);
        int message = R.string.room_rejected;
        switch (code) {
            case "connection":
            case "peer_timeout":
                message = client.isLan() && !client.canHost() && room == null
                        ? R.string.lan_host_unreachable
                        : R.string.room_reconnect;
                break;
            case "invalid_invite": case "invite_unavailable": message = R.string.room_bad_invite; break;
            case "incompatible_build": message = R.string.room_wrong_build; break;
            case "device_not_bound": message = R.string.room_host_needs_code; break;
            case "room_changed": message = R.string.room_changed; break;
            case "room_unavailable": case "room_closed":
                room = null;
                launchedRound = 0;
                message = R.string.room_closed;
                break;
            case "lan_approval_required": message = R.string.lan_wait_approval; break;
        }
        status.setText(message);
        display();
    }

    private void enableJoin() { join.setEnabled(!busy && room == null && invite.length() == 12); }

    private void display() {
        boolean available = !busy && !inGame;
        boolean hosting = room != null && room.slot == 1;
        boolean waiting = room != null && "waiting".equals(room.phase);
        boolean matching = room != null && client.compatible(room);
        if (room != null && !room.invite.contentEquals(invite.getText())) invite.setText(room.invite);
        invite.setEnabled(available && room == null);
        enableJoin();
        dialog.setCancelable(room == null && available);
        levels.setEnabled(!client.hardwareOnly() && available && (room == null || hosting && waiting && matching && !room.matchmaking));
        modes.setEnabled(levels.isEnabled());
        create.setEnabled(available && room == null && client.canHost());
        showButton(quick, !client.isLan() && client.canHost() && room == null, available);
        copy.setVisibility(room != null && !room.invite.isEmpty() ? View.VISIBLE : View.GONE);
        boolean pending = client.isLan() && waiting && room.connected[1] && !room.lanAdmitted;
        showButton(configure, hosting && waiting && !room.matchmaking && !client.hardwareOnly(), available && matching);
        showButton(approve, hosting && pending, available && matching);
        showButton(ready, waiting, available && matching && (!pending || hosting));
        ready.setText(room != null && room.ready[room.slot - 1] ? R.string.room_unready : R.string.room_ready);
        showButton(start, hosting && waiting, available && matching && room.ready[0] && room.ready[1]
                && room.connected[0] && room.connected[1]);
        showButton(reset, hosting && "ended".equals(room.phase), available && matching);
        showButton(leave, room != null, available);
        showButton(close, room == null, available);
        host.setText(owner.getString(R.string.room_host_status, player(0)));
        guest.setText(owner.getString(R.string.room_guest_status, player(1)));
    }

    private void phaseText() {
        if (room == null) { status.setText(R.string.room_choose_action); return; }
        if (!client.compatible(room)) { status.setText(R.string.room_wrong_build); return; }
        if (client.isLan() && "waiting".equals(room.phase) && room.connected[1] && !room.lanAdmitted && room.slot == 2) {
            status.setText(R.string.lan_wait_approval);
            return;
        }
        switch (room.phase) {
            case "waiting": status.setText(room.joined[1] ? R.string.room_wait_ready : R.string.room_share_invite); break;
            case "loading": status.setText(R.string.room_loading); break;
            case "ended":
                if ("finished".equals(room.endReason) && room.winner > 0) {
                    status.setText(owner.getString(R.string.room_winner, room.winner));
                } else if ("left".equals(room.endReason)) {
                    status.setText(R.string.room_guest_left);
                } else if ("timeout".equals(room.endReason)) {
                    status.setText(R.string.room_guest_timed_out);
                } else if ("load_timeout".equals(room.endReason)) {
                    status.setText(R.string.room_load_timed_out);
                } else {
                    status.setText(room.winner == 0 ? R.string.room_tie : R.string.room_ended);
                }
                break;
            default: status.setText(R.string.room_running);
        }
    }

    private String player(int slot) {
        int text = R.string.room_open_seat;
        if (room != null && room.joined[slot]) {
            text = !room.connected[slot] ? R.string.room_disconnected : room.loaded[slot] ? R.string.room_loaded
                    : room.ready[slot] ? R.string.room_ready_status : R.string.room_connected;
        }
        return owner.getString(text);
    }

    private static void showButton(Button button, boolean visible, boolean enabled) {
        button.setVisibility(visible ? View.VISIBLE : View.GONE);
        button.setEnabled(enabled);
    }

    private LinearLayout row(View... views) {
        LinearLayout row = new LinearLayout(owner);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        for (View view : views) row.addView(view, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private Button button(int label) { Button view = new Button(owner); view.setText(label); return view; }
    private TextView text(String label) { TextView view = new TextView(owner); view.setText(label); return view; }
    private int dp(int value) { return Math.round(value * owner.getResources().getDisplayMetrics().density); }
}
