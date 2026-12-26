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
                activity.getString(R.string.leaderboard_custom)});
        mode.setAdapter(choices);
        mode.setSelection(saved.mode == LeaderboardSettings.CUSTOM ? 1 : 0);
        fields.addView(mode);
        EditText origin = field(activity, fields, R.string.leaderboard_address,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        origin.setText(saved.customOrigin);
        EditText token = field(activity, fields, R.string.leaderboard_token,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setText(saved.customToken);
        origin.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable s) { token.setText(""); }
        });
        EditText code = field(activity, fields, R.string.leaderboard_code,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        code.setSaveEnabled(false);
        if (bound) {
            code.setHint(saved.maskedCode);
            mode.setEnabled(false);
            origin.setEnabled(false);
            token.setEnabled(false);
            code.setEnabled(false);
        } else {
            mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int selected, long id) {
                    origin.setEnabled(selected == LeaderboardSettings.CUSTOM);
                    token.setEnabled(selected == LeaderboardSettings.CUSTOM);
                    code.setEnabled(selected == LeaderboardSettings.CUSTOM);
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {}
            });
        }
        TextView status = new TextView(activity);
        fields.addView(status);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.leaderboard_title)
                .setView(fields).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(bound ? R.string.leaderboard_unbind : R.string.leaderboard_save, null)
                .create();
        dialog.setOnShowListener(event -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
            if (bound) {
                perform(dialog, status, changed, () -> {
                    saved.unbind(activity);
                    return new LeaderboardSettings(saved.mode, saved.customOrigin, saved.customToken, "");
                }, null, activity);
                return;
            }
            try {
                int selected = mode.getSelectedItemPosition() == 1 ? LeaderboardSettings.CUSTOM : LeaderboardSettings.OFF;
                String address = origin.getText().toString().trim();
                String secret = token.getText().toString().trim();
                String digits = selected == LeaderboardSettings.OFF ? ""
                        : LeaderboardSettings.normalizeCode(code.getText().toString());
                if (selected == LeaderboardSettings.CUSTOM) {
                    address = LeaderboardSettings.normalizeOrigin(address);
                }
                if (!LeaderboardSettings.validToken(secret)) {
                    throw new IllegalArgumentException();
                }
                LeaderboardSettings proposed = new LeaderboardSettings(selected, address, secret, "");
                if (digits.isEmpty() || selected == LeaderboardSettings.OFF) {
                    finish(dialog, status, changed, proposed, activity);
                } else {
                    bind(dialog, status, changed, proposed, digits, null, activity);
                }
            } catch (IllegalArgumentException invalid) {
                status.setText(R.string.leaderboard_invalid);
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
                        status.setText("HTTP 409".equals(error.getMessage()) ? R.string.leaderboard_conflict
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
