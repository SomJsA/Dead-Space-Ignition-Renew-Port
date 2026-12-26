package com.hleig.xbox360;

import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

public final class LanRoomSetup {
    private static final int DEFAULT_PORT = 27878;

    private static final class Adapter {
        final String name, address;
        Adapter(String name, String address) {
            this.name = name;
            this.address = address;
        }
        @Override public String toString() { return name + "  " + address; }
    }

    public static final class Selection {
        final String interfaceAddress, address, invite;
        final boolean host;
        final int port;

        Selection(String interfaceAddress, boolean host, String address, int port, String invite) {
            this.invite = invite;
            this.interfaceAddress = interfaceAddress;
            this.host = host;
            this.address = address;
            this.port = port;
        }

        String endpoint() { return (host ? interfaceAddress : address) + ":" + port; }
    }

    private LanRoomSetup() {}

    public static void show(Context context, Consumer<Selection> selected, Runnable canceled) {
        List<Adapter> interfaces = interfaces();
        if (interfaces.isEmpty()) {
            new AlertDialog.Builder(context).setTitle(R.string.lan_title)
                    .setMessage(R.string.lan_no_adapter).setPositiveButton(android.R.string.ok, null).show();
            canceled.run();
            return;
        }
        Spinner network = new Spinner(context);
        network.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item, interfaces));
        Spinner role = new Spinner(context);
        role.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item,
                new String[] {context.getString(R.string.lan_host), context.getString(R.string.lan_join)}));
        EditText endpoint = new EditText(context);
        endpoint.setMaxLines(2);
        endpoint.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        endpoint.setHint(R.string.lan_port);
        role.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                endpoint.setHint(position == 0 ? R.string.lan_port : R.string.lan_host_address);
                endpoint.getText().clear();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * context.getResources().getDisplayMetrics().density);
        content.setPadding(pad, pad / 2, pad, 0);
        content.addView(network);
        content.addView(role);
        content.addView(endpoint);
        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(R.string.lan_title).setView(content)
                .setNegativeButton(android.R.string.cancel, (ignored, which) -> canceled.run())
                .setOnCancelListener(ignored -> canceled.run())
                .setPositiveButton(android.R.string.ok, null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(ignored -> {
            try {
                Selection value = parse((Adapter) network.getSelectedItem(),
                        role.getSelectedItemPosition() == 0, endpoint.getText().toString().trim());
                dialog.dismiss();
                selected.accept(value);
            } catch (IllegalArgumentException error) {
                endpoint.setError(context.getString(R.string.lan_bad_address));
            }
        });
    }

    private static List<Adapter> interfaces() {
        List<Adapter> result = new ArrayList<>();
        try {
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!network.isUp() || network.isLoopback()) continue;
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        result.add(new Adapter(network.getName(), address.getHostAddress()));
                    }
                }
            }
        } catch (SocketException ignored) { }
        return result;
    }

    private static Selection parse(Adapter adapter, boolean host, String endpoint) {
        String address = "";
        String port = endpoint;
        String invite = "";
        if (!host) {
            String[] fields = endpoint.trim().split("\\s+");
            if (fields.length > 2) throw new IllegalArgumentException();
            if (fields.length == 2) {
                invite = fields[1].toUpperCase(java.util.Locale.ROOT);
                if (!invite.matches("[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{12}")) throw new IllegalArgumentException();
            }
            endpoint = fields[0];
            String[] parts = endpoint.split(":", -1);
            if (parts.length > 2 || !parts[0].matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")) {
                throw new IllegalArgumentException();
            }
            String[] octets = parts[0].split("\\.");
            for (String octet : octets) {
                if (Integer.parseInt(octet) > 255 || (octet.length() > 1 && octet.charAt(0) == '0')) {
                    throw new IllegalArgumentException();
                }
            }
            address = parts[0];
            port = parts.length == 2 ? parts[1] : "";
        }
        if (!port.isEmpty() && !port.matches("[0-9]{1,5}")) throw new IllegalArgumentException();
        int number = port.isEmpty() ? DEFAULT_PORT : Integer.parseInt(port);
        if (number < 1 || number > 65535) throw new IllegalArgumentException();
        return new Selection(adapter.address, host, address, number, invite);
    }
}
