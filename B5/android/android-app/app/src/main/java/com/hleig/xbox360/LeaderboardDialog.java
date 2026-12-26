package com.hleig.xbox360;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.function.Consumer;

public final class LeaderboardDialog {
    private LeaderboardDialog() {}

    public static void show(Activity activity, Runnable changed) {
        LeaderboardSettings saved = LeaderboardSettings.read(activity);
        boolean bound = !saved.maskedCode.isEmpty();
        LinearLayout fields = new LinearLayout(activity);
        fields.setOrientation(LinearLayout.VERTICAL);
        int inset = (int) (24 * activity.getResources().getDisplayMetrics().density);
        fields.setPadding(inset, 0, inset, 0);
        Spinner mode = new Spinner(activity);
        ArrayAdapter<String> choices = new ArrayAdapter<>(activity,
                android.R.layout.simple_spinner_dropdown_item, new String[]{
                activity.getString(R.string.leaderboard_off),
                activity.getString(R.string.leaderboard_custom),
                activity.getString(R.string.player_account)});
        mode.setAdapter(choices);
        mode.setSelection(saved.paired() ? 2 : saved.mode == LeaderboardSettings.CUSTOM ? 1 : 0);
        fields.addView(mode);
        EditText origin = field(activity, fields, R.string.leaderboard_address,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        origin.setText(saved.customOrigin);
        EditText token = field(activity, fields, R.string.leaderboard_token,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setSaveEnabled(false);
        token.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        token.setText(saved.paired() ? "" : saved.customToken);
        origin.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable s) { token.setText(""); }
        });
        EditText code = field(activity, fields, R.string.leaderboard_code,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        code.setSaveEnabled(false);
        android.widget.Button center = new android.widget.Button(activity);
        center.setText(R.string.player_open);
        center.setVisibility(saved.paired() ? View.VISIBLE : View.GONE);
        fields.addView(center);
        TextView status = new TextView(activity);
        fields.addView(status);
        center.setOnClickListener(v -> {
            try {
                String url = LeaderboardSettings.playerCenter(origin.getText().toString());
                String lang = activity.getResources().getConfiguration().getLocales().get(0).getLanguage();
                activity.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(url + ("zh".equals(lang) ? "#zh" : "#en"))));
            } catch (IllegalArgumentException | android.content.ActivityNotFoundException invalid) {
                status.setText(R.string.player_invalid);
            }
        });
        if (bound) {
            if (saved.paired()) {
                token.setVisibility(View.GONE);
                code.setText(saved.maskedCode);
                status.setText(R.string.player_connected);
            }
            code.setHint(saved.maskedCode);
            mode.setEnabled(false);
            origin.setEnabled(false);
            token.setEnabled(false);
            code.setEnabled(false);
        } else {
            mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int selected, long id) {
                    boolean account = selected == 2;
                    if (token.getTag() != null && !token.getTag().equals(selected)) {
                        token.setText("");
                        code.setText("");
                    }
                    token.setTag(selected);
                    origin.setEnabled(selected != 0);
                    token.setEnabled(selected != 0);
                    token.setHint(account ? R.string.player_pair_code : R.string.leaderboard_token);
                    code.setEnabled(selected == 1);
                    code.setVisibility(account ? View.GONE : View.VISIBLE);
                    center.setVisibility(account ? View.VISIBLE : View.GONE);
                    status.setText(account ? activity.getString(R.string.player_hint) : "");
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {}
            });
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.addView(fields);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.leaderboard_title)
                .setView(scroll).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(saved.paired() ? R.string.player_release : bound ? R.string.leaderboard_unbind : R.string.leaderboard_save, null)
                .create();
        dialog.setOnShowListener(event -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
            if (bound) {
                perform(dialog, status, changed, () -> {
                    saved.unbind(activity);
                    if (saved.paired()) return new LeaderboardSettings(LeaderboardSettings.OFF, "", "", "");
                    return new LeaderboardSettings(saved.mode, saved.customOrigin, saved.customToken, "");
                }, null, activity);
                return;
            }
            try {
                int selected = mode.getSelectedItemPosition() == 1 ? LeaderboardSettings.CUSTOM : LeaderboardSettings.OFF;
                String address = origin.getText().toString().trim();
                String secret = token.getText().toString().trim();
                if (mode.getSelectedItemPosition() == 2) {
                    final String host = LeaderboardSettings.normalizeOrigin(address);
                    LeaderboardSettings.playerCenter(host);
                    if (!secret.toUpperCase(java.util.Locale.ROOT).matches("SJ1(-[A-Z2-9]{5}){4}")) {
                        throw new IllegalArgumentException();
                    }
                    perform(dialog, status, changed, () -> LeaderboardSettings.pair(activity,host,secret),
                            null,activity);
                    return;
                }
                String digits = selected == LeaderboardSettings.OFF ? ""
                        : LeaderboardSettings.normalizeCode(code.getText().toString());
                if (selected == LeaderboardSettings.CUSTOM) {
                    address = LeaderboardSettings.normalizeOrigin(address);
                }
                if (!LeaderboardSettings.validToken(secret) || LeaderboardSettings.somjsCredential(secret)) {
                    throw new IllegalArgumentException();
                }
                LeaderboardSettings proposed = new LeaderboardSettings(selected, address, secret, "");
                if (digits.isEmpty() || selected == LeaderboardSettings.OFF) {
                    finish(dialog, status, changed, proposed, activity);
                } else {
                    bind(dialog, status, changed, proposed, digits, null, activity);
                }
            } catch (IllegalArgumentException invalid) {
                status.setText(mode.getSelectedItemPosition() == 2 ? R.string.player_invalid : R.string.leaderboard_invalid);
            }
        }));
        dialog.show();
    }

    private static EditText field(Activity activity, LinearLayout fields, int hint, int type) {
        EditText field = new EditText(activity);
        field.setInputType(type);
        field.setSingleLine(true);
        field.setHint(hint);
        fields.addView(field);
        return field;
    }

    private interface Work {
        LeaderboardSettings run() throws Exception;
    }

    private static void bind(AlertDialog dialog, TextView status, Runnable changed,
                             LeaderboardSettings proposed, String digits, String ticket, Activity activity) {
        perform(dialog, status, changed, () -> new LeaderboardSettings(
                proposed.mode, proposed.customOrigin, proposed.customToken,
                proposed.bind(activity, digits, ticket)), warning -> new AlertDialog.Builder(activity)
                .setTitle(R.string.leaderboard_replace_title)
                .setMessage(R.string.leaderboard_replace_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.leaderboard_replace_confirm,
                        (confirm, which) -> bind(dialog, status, changed, proposed, digits, warning.ticket, activity))
                .show(), activity);
    }

    private static void perform(AlertDialog dialog, TextView status, Runnable changed,
                                Work operation, Consumer<LeaderboardSettings.ReplacementRequired> replace,
                                Activity activity) {
        View submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        submit.setEnabled(false);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
        dialog.setCancelable(false);
        status.setText(R.string.leaderboard_wait);
        new Thread(() -> {
            try {
                LeaderboardSettings updated = operation.run();
                activity.runOnUiThread(() -> finish(dialog, status, changed, updated, activity));
            } catch (Exception error) {
                activity.runOnUiThread(() -> {
                    submit.setEnabled(true);
                    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
                    dialog.setCancelable(true);
                    if (replace != null && error instanceof LeaderboardSettings.ReplacementRequired) {
                        status.setText("");
                        replace.accept((LeaderboardSettings.ReplacementRequired) error);
                    } else {
                        status.setText("HTTP 401".equals(error.getMessage()) ? R.string.player_credentials
                                : "HTTP 409".equals(error.getMessage()) ? R.string.player_limit
                                : R.string.leaderboard_unavailable);
                    }
                });
            }
        }, "leaderboard-settings").start();
    }

    private static void finish(AlertDialog dialog, TextView status, Runnable changed,
                               LeaderboardSettings settings, Activity activity) {
        if (settings.save(activity)) {
            dialog.dismiss();
            changed.run();
        } else {
            status.setText(R.string.leaderboard_unavailable);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
            dialog.setCancelable(true);
        }
    }
}
