package com.neonet.mochi.homerestore;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsets.Type;
import android.view.ViewGroup;
import android.window.OnBackInvokedDispatcher;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;

public final class BackupDetailActivity extends Activity {
    static final String EXTRA_ID = "backupId";
    private static final int PAGE = 0xFF101418, PANEL = 0xFF1B252D, TILE = 0xFF304458;
    private static final int WHITE = 0xFFFFFFFF, MUTED = 0xFFC4D2DF;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private String id;
    private String original;
    private JSONObject backup;
    private EditText editor;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setDecorFitsSystemWindows(false);
        id = getIntent().getStringExtra(EXTRA_ID);
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::leavePage);
        try {
            if (id == null) throw new IllegalArgumentException("ไม่พบชุด Backup");
            original = state != null ? state.getString("original") : null;
            if (original == null) original = BackupStore.readText(this, id);
            backup = new JSONObject(original);
            String draft = state != null ? state.getString("draft") : null;
            if (draft == null) showPreview();
            else showEditor(draft);
        } catch (Exception e) {
            new AlertDialog.Builder(this).setTitle("เปิด Backup ไม่ได้")
                    .setMessage(e.getMessage()).setPositiveButton("ปิด", (d, w) -> finish())
                    .setOnCancelListener(d -> finish()).show();
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (editor != null) {
            out.putString("original", original);
            out.putString("draft", editor.getText().toString());
        }
    }

    private String name() {
        JSONObject meta = backup.optJSONObject("meta");
        return BackupStore.DEFAULT_ID.equals(id) ? "Default (ฝังในแอป)"
                : meta == null ? id : meta.optString("name", id);
    }

    private void showPreview() {
        editor = null;
        LinearLayout root = page();
        LinearLayout actions = bar(root, "กลับ", this::finish, name());
        if (!BackupStore.DEFAULT_ID.equals(id)) {
            actions.addView(action("แก้ JSON", () -> showEditor(original)));
            actions.addView(action("ลบ", this::confirmDelete));
        }

        ScrollView scroll = new ScrollView(this);
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        LinearLayout content = column();
        scroll.addView(content);

        int layout = backup.optInt("homeLayout");
        content.addView(text("ภาพจำลองจาก JSON · Layout ที่บันทึก: " + (layout > 0 ? layout : "ไม่ระบุ"), 16, MUTED));
        showLayouts(content);
        Map<String, JSONObject> splits = indexed(backup.optJSONArray("splitShortcuts"), "label");
        showDock(content, splits);
        showSplits(content, splits);

        JSONObject meta = backup.optJSONObject("meta");
        JSONArray warnings = meta == null ? null : meta.optJSONArray("warnings");
        if (warnings != null && warnings.length() > 0) {
            LinearLayout panel = panel(content, "คำเตือนจากการ Backup");
            for (int i = 0; i < warnings.length(); i++)
                panel.addView(text(warnings.optString(i), 14, MUTED));
        }

        setContentView(root);
    }

    private void showLayouts(LinearLayout content) {
        LinearLayout layout2 = panel(content, "การ์ด Layout 2");
        Map<String, JSONObject> cards2 = indexed(backup.optJSONArray("homeCards"), "id");
        LinearLayout l2 = row();
        layout2.addView(l2);
        LinearLayout first = cardColumn(l2);
        card(first, cards2, "card1", 148);
        LinearLayout second = cardColumn(l2);
        card(second, cards2, "card2Top", 72);
        card(second, cards2, "card2Bottom", 72);
        LinearLayout third = cardColumn(l2);
        card(third, cards2, "card3Top", 72);
        LinearLayout pair = row();
        third.addView(pair);
        card(cardColumn(pair), cards2, "card3Left", 72);
        card(cardColumn(pair), cards2, "card3Right", 72);
        card(cardColumn(l2), cards2, "card4", 148);

        LinearLayout layout3 = panel(content, "การ์ด Layout 3");
        Map<String, JSONObject> cards3 = indexed(backup.optJSONArray("homeCardsLayout3"), "id");
        LinearLayout l3 = row();
        layout3.addView(l3);
        tile(cardColumn(l3), "แผนที่ (Launcher)", "", 148);
        LinearLayout middle = cardColumn(l3);
        card(middle, cards3, "card5Top", 72);
        card(middle, cards3, "card5Bottom", 72);
        card(cardColumn(l3), cards3, "card6", 148);
    }

    private void showDock(LinearLayout content, Map<String, JSONObject> splits) {
        LinearLayout dockPanel = panel(content, "แถบล่าง");
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setFillViewport(true);
        dockPanel.addView(scroll);
        LinearLayout dock = row();
        scroll.addView(dock);
        Map<String, JSONObject> slots = indexed(backup.optJSONArray("bottomDock"), "slot");
        for (int i = 1; i <= 12; i++) {
            LinearLayout slot = column();
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(84), WRAP, 1);
            lp.setMargins(dp(2), 0, dp(2), 0);
            dock.addView(slot, lp);
            TextView number = text(String.valueOf(i), 13, MUTED);
            number.setGravity(Gravity.CENTER);
            slot.addView(number);
            JSONObject item = slots.get(String.valueOf(i));
            String split = item == null ? "" : item.optString("split");
            String title = !split.isEmpty() ? split : label(item);
            if (!split.isEmpty() && !splits.containsKey(split)) title += "\nไม่มีข้อมูลคู่";
            tile(slot, title, item == null ? "" : item.optString("app"), 72);
        }
    }

    private void showSplits(LinearLayout content, Map<String, JSONObject> splits) {
        LinearLayout panel = panel(content, "คู่ Split");
        if (splits.isEmpty()) panel.addView(text("ไม่มีข้อมูล", 14, MUTED));
        for (Map.Entry<String, JSONObject> entry : splits.entrySet()) {
            JSONObject split = entry.getValue();
            double ratio = split.optDouble("ratio");
            boolean valid = ratio > 0 && ratio < 1;
            int left = valid ? (int) Math.round(ratio * 100) : 50;
            String size = valid ? " · " + left + ":" + (100 - left) : "";
            panel.addView(text(entry.getKey() + size, 14, WHITE));
            LinearLayout pair = row();
            panel.addView(pair);
            String leftApp = split.optString("left"), rightApp = split.optString("right");
            tile(cardColumn(pair, left), label(split.optString("leftPickerLabel"), leftApp), leftApp, 50);
            tile(cardColumn(pair, 100 - left), label(split.optString("rightPickerLabel"), rightApp), rightApp, 50);
        }
    }

    private void showEditor(String json) {
        LinearLayout root = page();
        LinearLayout actions = bar(root, "ยกเลิก", this::leavePage, "แก้ JSON");
        actions.addView(action("บันทึก", this::save));
        editor = new EditText(this);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setTextSize(15);
        editor.setTextColor(WHITE);
        editor.setPadding(dp(8), dp(8), dp(8), dp(8));
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setHorizontallyScrolling(true);
        editor.setText(json);
        editor.setSelection(0);
        root.addView(editor, new LinearLayout.LayoutParams(MATCH, 0, 1));
        setContentView(root);
    }

    private void save() {
        try {
            String edited = editor.getText().toString();
            BackupStore.replaceJson(this, id, original, edited);
            original = edited;
            backup = new JSONObject(original);
            hideKeyboard();
            showPreview();
        } catch (Exception e) {
            error("บันทึก JSON ไม่ได้", e);
        }
    }

    private void leavePage() {
        if (editor == null) {
            finish();
        } else if (original.contentEquals(editor.getText())) {
            closeEditor();
        } else {
            new AlertDialog.Builder(this).setMessage("ออกโดยไม่บันทึกการแก้ไขหรือไม่?")
                    .setPositiveButton("ออก", (d, w) -> closeEditor())
                    .setNegativeButton("แก้ต่อ", null).show();
        }
    }

    private void closeEditor() {
        hideKeyboard();
        showPreview();
    }

    private void hideKeyboard() {
        WindowInsets insets = editor.getRootWindowInsets();
        if (insets != null && insets.isVisible(Type.ime()) && editor.getWindowInsetsController() != null)
            editor.getWindowInsetsController().hide(Type.ime());
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this).setTitle("ลบ Backup?")
                .setMessage(name())
                .setPositiveButton("ลบ", (d, w) -> {
                    try {
                        BackupStore.delete(this, id);
                        finish();
                    } catch (Exception e) {
                        error("ลบ Backup ไม่ได้", e);
                    }
                })
                .setNegativeButton("ยกเลิก", null).show();
    }

    private void error(String title, Exception e) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(e.getMessage())
                .setPositiveButton("ตกลง", null).show();
    }

    private static Map<String, JSONObject> indexed(JSONArray items, String key) {
        Map<String, JSONObject> map = new LinkedHashMap<>();
        if (items == null) return map;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null) map.putIfAbsent(item.optString(key), item);
        }
        return map;
    }

    private void card(LinearLayout column, Map<String, JSONObject> cards, String id, int height) {
        JSONObject data = cards.get(id);
        tile(column, label(data), data == null ? "" : data.optString("app"), height);
    }

    private String label(JSONObject data) {
        if (data == null) return "ไม่มีข้อมูล";
        JSONArray names = data.optJSONArray("pickerLabels");
        String picker = data.optString("pickerLabel", names == null ? "" : names.optString(0));
        return label(picker, data.optString("app"));
    }

    private String label(String picker, String app) {
        if (!picker.isEmpty()) return picker;
        if (app.isEmpty()) return "ไม่มีข้อมูล";
        String installed = BuildInfo.label(this, app);
        if (installed != null) return installed;
        ComponentName component = BuildInfo.parse(app);
        return component != null ? component.getPackageName() : app;
    }

    private Drawable icon(String app) {
        ComponentName component = BuildInfo.parse(app);
        if (component == null) return null;
        try {
            return getPackageManager().getActivityIcon(component).mutate();
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private void tile(LinearLayout parent, String label, String app, int height) {
        TextView view = text(label.replace('|', '\n'), 13, WHITE);
        view.setContentDescription(label);
        view.setGravity(Gravity.CENTER);
        view.setMaxLines(3);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setPadding(dp(3), dp(2), dp(3), dp(2));
        Drawable icon = icon(app);
        if (icon != null) {
            icon.setBounds(0, 0, dp(22), dp(22));
            view.setCompoundDrawables(null, icon, null, null);
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(TILE);
        bg.setCornerRadius(dp(8));
        view.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, dp(height));
        lp.bottomMargin = dp(4);
        parent.addView(view, lp);
    }

    private LinearLayout page() {
        LinearLayout page = column();
        page.setBackgroundColor(PAGE);
        page.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets safe = insets.getInsets(Type.systemBars() | Type.displayCutout() | Type.ime());
            v.setPadding(safe.left + dp(12), safe.top + dp(6), safe.right + dp(12), safe.bottom + dp(6));
            return insets;
        });
        return page;
    }

    private LinearLayout bar(LinearLayout parent, String back, Runnable onBack, String title) {
        LinearLayout bar = row();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(bar);
        bar.addView(action(back, onBack));
        TextView text = text(title, 18, WHITE);
        text.setMaxLines(2);
        text.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(text, new LinearLayout.LayoutParams(0, WRAP, 1));
        return bar;
    }

    private Button action(String title, Runnable run) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(title);
        button.setOnClickListener(v -> run.run());
        return button;
    }

    private LinearLayout panel(LinearLayout parent, String title) {
        LinearLayout panel = column();
        panel.setBackgroundColor(PANEL);
        panel.setPadding(dp(8), dp(4), dp(8), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(8);
        parent.addView(panel, lp);
        panel.addView(text(title, 16, WHITE));
        return panel;
    }

    private LinearLayout cardColumn(LinearLayout parent) {
        return cardColumn(parent, 1);
    }

    private LinearLayout cardColumn(LinearLayout parent, float weight) {
        LinearLayout column = column();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, WRAP, weight);
        lp.setMargins(dp(2), 0, dp(2), 0);
        parent.addView(column, lp);
        return column;
    }

    private LinearLayout row() {
        return new LinearLayout(this);
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(dp(4), dp(4), dp(4), dp(4));
        return view;
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }
}
