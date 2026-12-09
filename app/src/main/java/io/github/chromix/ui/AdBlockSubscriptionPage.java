// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.ui;




import io.github.chromix.Vi;
import io.github.chromix.adblock.AdBlockLists;
import io.github.chromix.adblock.AdBlockPresets;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** AdBlock preset & custom subscription management screen extracted from NativeScriptUi. */
final class AdBlockSubscriptionPage {
    private final NativeScriptUi ui;
    final ChromeSettingsPages.Page page;
    final LinearLayout list;
    final ScriptRefreshLayout pull;
    final TextView summary;
    final Button updateAll;
    final View root;
    final List<Runnable> cardStates = new ArrayList<>();
    final java.util.Set<String> collapsedGroups = new java.util.HashSet<>();
    long rendered = -1, configVersion = -1;
    boolean globalEnabled;
    int enabledCount;
    final List<String> enabledUrls = new ArrayList<>();

    AdBlockSubscriptionPage(NativeScriptUi ui, ChromeSettingsPages.Page page) {
        this.ui = ui;
        this.page = page;
        collapsedGroups.addAll(AdBlockPresets.PRESET_GROUPS);
        collapsedGroups.add(AdBlockPresets.GROUP_CUSTOM);

        LinearLayout layout = ui.pageLayout(page.activity);
        Context context = layout.getContext();
        NativeUi.focusPageOnAttach(layout);
        layout.setPadding(0, NativeUi.dp(context, 4), 0, 0);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.VERTICAL);
        layout.addView(header, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout topRow = ui.actions(header);
        topRow.setPadding(NativeUi.dp(context, 4), NativeUi.dp(context, 2), 0, NativeUi.dp(context, 2));
        summary = ui.text(topRow, "", 14);
        summary.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        summary.setMaxLines(1);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        ((LinearLayout.LayoutParams) summary.getLayoutParams()).width = 0;
        ((LinearLayout.LayoutParams) summary.getLayoutParams()).weight = 1;

        ui.iconAction(topRow, "+", "添加订阅", () -> editAdblockSubscription(page, null));
        updateAll = ui.iconAction(topRow, "更新", "更新全部已启用的订阅", () -> ui.adblock.updateSubscriptions(null));

        pull = new ScriptRefreshLayout(context, NativeUi.accent(context));
        pull.canRefresh = true;
        pull.onRefresh = () -> {
            if (ui.adblock.preparing()) { pull.refreshing(false); return; }
            if (enabledCount == 0) {
                pull.refreshing(false);
                ui.toast(page.activity, Vi.t("请先启用至少一个订阅后再更新"));
                return;
            }
            ui.adblock.updateSubscriptions(null);
        };
        layout.addView(pull, new LinearLayout.LayoutParams(-1, 0, 1));

        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        pull.scroll.addView(list);

        root = NativeScriptUi.settingsFrame(context, layout, (left, right) -> {
            header.setPadding(left, 0, right, 0);
            list.setPadding(left, NativeUi.dp(context, 4), right, NativeUi.dp(context, 16));
        });

        page.refresh = this::refresh;
        // The service ticks every second. Rebind only when attached and subscription state changes.
        Runnable observer = () -> { if (page.active) refresh(); };
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                ui.adblock.observeStatus(observer);
                refresh();
            }
            @Override public void onViewDetachedFromWindow(View v) {
                ui.adblock.removeStatusObserver(observer);
            }
        });
        refresh();
    }

    private void refresh() {
        long version = ui.adblock.subscriptionVersion();
        if (rendered == version) return;
        if (configVersion != ui.adblock.configVersion()) {
            JSONObject config = ui.adblockConfig();
            JSONArray sources = config.optJSONArray("subscriptions");
            globalEnabled = config.optBoolean("enabled");
            enabledUrls.clear();
            enabledUrls.addAll(AdBlockLists.enabledSources(config));
            enabledCount = enabledUrls.size();
            list.removeAllViews();
            cardStates.clear();

            Map<String, JSONObject> savedByUrl = new java.util.LinkedHashMap<>();
            List<JSONObject> customSources = new ArrayList<>();
            for (int i = 0; sources != null && i < sources.length(); i++) {
                JSONObject source = sources.optJSONObject(i);
                if (source == null) continue;
                String url = source.optString("url");
                if (AdBlockPresets.isPreset(url)) savedByUrl.put(url, source);
                else customSources.add(source);
            }

            for (String group : AdBlockPresets.PRESET_GROUPS) {
                List<AdBlockPresets.Preset> allInGroup = AdBlockPresets.byGroup(group);
                int groupEnabledCount = 0;
                for (AdBlockPresets.Preset preset : allInGroup) {
                    JSONObject saved = savedByUrl.get(preset.url());
                    if (saved != null && saved.optBoolean("enabled")) groupEnabledCount++;
                }
                LinearLayout rows = groupContainer(group, "已选 " + groupEnabledCount + "/" + allInGroup.size());
                for (AdBlockPresets.Preset preset : allInGroup) {
                    addPresetRow(rows, preset, savedByUrl.get(preset.url()));
                }
            }

            int customEnabledCount = 0;
            for (JSONObject source : customSources) {
                if (source.optBoolean("enabled")) customEnabledCount++;
            }
            String customBadge = customSources.isEmpty() ? "0 项" : "已选 " + customEnabledCount + "/" + customSources.size();
            LinearLayout customRows = groupContainer(AdBlockPresets.GROUP_CUSTOM, customBadge);
            if (customSources.isEmpty()) {
                addRowDivider(customRows);
                TextView empty = ui.secondary(customRows, "点击右上角「+」添加自定义规则订阅网址");
                empty.setPadding(NativeUi.dp(customRows.getContext(), 16), NativeUi.dp(customRows.getContext(), 14),
                        NativeUi.dp(customRows.getContext(), 16), NativeUi.dp(customRows.getContext(), 14));
            } else {
                for (JSONObject source : customSources) {
                    addCustomRow(customRows, source, source.optString("title"), source.optString("url"));
                }
            }
            configVersion = ui.adblock.configVersion();
        }
        rendered = version;
        boolean preparing = ui.adblock.preparing();
        pull.refreshing(preparing);
        updateAll.setEnabled(enabledCount > 0 && !preparing);
        updateAll.setAlpha(enabledCount > 0 && !preparing ? 1f : 0.45f);
        bindSummary(preparing);
        for (Runnable bind : cardStates) bind.run();
    }

    private void bindSummary(boolean preparing) {
        long liveRules = ui.adblock.ruleCount();
        long cachedRules = ui.adblock.cachedRuleCount();
        int failedCount = 0;
        for (String url : enabledUrls) if (!ui.adblock.sourceNote(url).isEmpty()) failedCount++;
        if (preparing) {
            summary.setText(ui.adblock.preparingLabel());
        } else if (!globalEnabled) {
            summary.setText(cachedRules > 0
                    ? String.format(Locale.US, "总开关未开启 · 已缓存 %,d 条", cachedRules)
                    : "总开关未开启");
        } else if (liveRules >= 0) {
            String base = String.format(Locale.US, "共 %,d 条生效规则", liveRules);
            summary.setText(failedCount > 0 ? base + " · " + failedCount + " 个失败" : base);
        } else {
            summary.setText(failedCount > 0 ? failedCount + " 个订阅更新失败" : "规则尚未加载");
        }
    }

    private LinearLayout groupContainer(String groupTitle, String countText) {
        Context context = list.getContext();
        LinearLayout container = ui.detailGroup(list);
        ((LinearLayout.LayoutParams) container.getLayoutParams()).bottomMargin = NativeUi.dp(context, 12);
        boolean expanded = !collapsedGroups.contains(groupTitle);

        LinearLayout header = ui.actions(container);
        header.setPadding(NativeUi.dp(context, 16), NativeUi.dp(context, 8), NativeUi.dp(context, 14), NativeUi.dp(context, 8));
        header.setMinimumHeight(NativeUi.dp(context, 48));
        NativeUi.selectable(header);

        TextView heading = ui.text(header, groupTitle, 14);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heading.setTextColor(NativeUi.accent(context));
        heading.setAccessibilityHeading(true);
        ((LinearLayout.LayoutParams) heading.getLayoutParams()).weight = 1;
        ((LinearLayout.LayoutParams) heading.getLayoutParams()).width = 0;

        TextView count = ui.secondary(header, countText);
        count.setTextSize(12);
        ((LinearLayout.LayoutParams) count.getLayoutParams()).setMarginEnd(NativeUi.dp(context, 6));

        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setVisibility(expanded ? View.VISIBLE : View.GONE);

        android.widget.ImageView chevron = new android.widget.ImageView(context);
        Runnable bindChevron = () -> {
            ChromeUiIcon icon = new ChromeUiIcon(context, rows.getVisibility() == View.VISIBLE ? "收起" : "展开");
            icon.setTintList(count.getTextColors());
            chevron.setImageDrawable(icon);
        };
        header.addView(chevron, new LinearLayout.LayoutParams(NativeUi.dp(context, 20), NativeUi.dp(context, 20)));
        container.addView(rows, new LinearLayout.LayoutParams(-1, -2));
        bindChevron.run();

        Runnable syncLabel = () -> header.setContentDescription(groupTitle + "，" + countText
                + (rows.getVisibility() == View.VISIBLE ? "，点击收起" : "，点击展开"));
        syncLabel.run();
        header.setOnClickListener(v -> {
            boolean next = rows.getVisibility() != View.VISIBLE;
            if (next) collapsedGroups.remove(groupTitle);
            else collapsedGroups.add(groupTitle);
            rows.setVisibility(next ? View.VISIBLE : View.GONE);
            bindChevron.run();
            syncLabel.run();
        });
        return rows;
    }

    private void addRowDivider(LinearLayout parent) {
        Context context = parent.getContext();
        View line = new View(context);
        line.setBackgroundColor(NativeUi.surface(context));
        parent.addView(line, new LinearLayout.LayoutParams(-1, NativeUi.dp(context, 1)));
    }

    private void addPresetRow(LinearLayout groupRows, AdBlockPresets.Preset preset, JSONObject saved) {
        addRowDivider(groupRows);
        Context context = groupRows.getContext();
        LinearLayout row = ui.actions(groupRows);
        row.setPadding(NativeUi.dp(context, 4), NativeUi.dp(context, 4), NativeUi.dp(context, 12), NativeUi.dp(context, 4));

        LinearLayout info = new LinearLayout(context);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(NativeUi.dp(context, 12), NativeUi.dp(context, 8), NativeUi.dp(context, 8), NativeUi.dp(context, 8));
        info.setMinimumHeight(NativeUi.dp(context, 48));
        NativeUi.selectable(info);
        info.setOnClickListener(v -> ui.attempt(context, () -> showPresetDetails(page, preset, saved)));
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout titleLine = new LinearLayout(context);
        titleLine.setOrientation(LinearLayout.HORIZONTAL);
        titleLine.setGravity(Gravity.CENTER_VERTICAL);
        info.addView(titleLine, new LinearLayout.LayoutParams(-1, -2));

        TextView label = ui.text(titleLine, preset.title(), 15);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setMaxLines(2); label.setEllipsize(TextUtils.TruncateAt.END);
        ((LinearLayout.LayoutParams) label.getLayoutParams()).width = 0;
        ((LinearLayout.LayoutParams) label.getLayoutParams()).weight = 1;

        if (preset.trusted()) {
            TextView badge = ui.text(titleLine, "官方信任", 11);
            badge.setTextColor(NativeUi.accent(context));
            badge.setPadding(NativeUi.dp(context, 6), NativeUi.dp(context, 2), NativeUi.dp(context, 6), NativeUi.dp(context, 2));
            badge.setBackground(NativeUi.shape(context, (NativeUi.accent(context) & 0x00ffffff) | 0x1A000000, 6));
            ((LinearLayout.LayoutParams) badge.getLayoutParams()).setMarginStart(NativeUi.dp(context, 6));
        }

        TextView summaryText = ui.secondary(info, preset.summary());
        summaryText.setTextSize(13);
        summaryText.setMaxLines(1); summaryText.setEllipsize(TextUtils.TruncateAt.END);

        TextView meta = ui.secondary(info, "");
        meta.setTextSize(12);
        meta.setMaxLines(2); meta.setEllipsize(TextUtils.TruncateAt.END);

        Button update = ui.iconAction(row, "更新", "更新 " + preset.title(),
                () -> ui.adblock.updateSubscriptions(preset.url()));

        CompoundButton toggle = ui.material.toggle(context);
        boolean subEnabled = saved != null && saved.optBoolean("enabled");
        toggle.setChecked(subEnabled);
        toggle.setContentDescription("启用订阅 " + preset.title());
        row.addView(toggle);
        toggle.setOnCheckedChangeListener((button, value) -> {
            try {
                savePresetToggle(preset, value);
            } catch (Exception error) {
                button.setOnCheckedChangeListener(null);
                configVersion = rendered = -1;
                refresh();
                ui.fileError(page.activity, "保存失败", error.getMessage());
            }
        });

        int defaultMetaColor = meta.getCurrentTextColor();
        cardStates.add(() -> bindRowMeta(meta, defaultMetaColor, update, preset.url(), subEnabled));
    }

    private void addCustomRow(LinearLayout groupRows, JSONObject source, String title, String url) {
        addRowDivider(groupRows);
        Context context = groupRows.getContext();
        LinearLayout row = ui.actions(groupRows);
        row.setPadding(NativeUi.dp(context, 4), NativeUi.dp(context, 4), NativeUi.dp(context, 12), NativeUi.dp(context, 4));

        String name = title.isEmpty() ? conciseUrl(url) : title;
        LinearLayout info = new LinearLayout(context);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(NativeUi.dp(context, 12), NativeUi.dp(context, 8), NativeUi.dp(context, 8), NativeUi.dp(context, 8));
        info.setMinimumHeight(NativeUi.dp(context, 48));
        NativeUi.selectable(info);
        info.setOnClickListener(v -> ui.attempt(context, () -> editAdblockSubscription(page, source)));
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        TextView label = ui.text(info, name, 15);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setMaxLines(2); label.setEllipsize(TextUtils.TruncateAt.END);

        TextView address = ui.secondary(info, conciseUrl(url));
        address.setTextSize(13);
        address.setMaxLines(1); address.setEllipsize(TextUtils.TruncateAt.END);

        TextView meta = ui.secondary(info, "");
        meta.setTextSize(12);
        meta.setMaxLines(2); meta.setEllipsize(TextUtils.TruncateAt.END);

        Button update = ui.iconAction(row, "更新", "更新 " + name,
                () -> ui.adblock.updateSubscriptions(url));

        boolean subEnabled = source.optBoolean("enabled");
        CompoundButton toggle = ui.material.toggle(context);
        toggle.setChecked(subEnabled);
        toggle.setContentDescription("启用订阅 " + name);
        row.addView(toggle);
        toggle.setOnCheckedChangeListener((button, value) -> {
            try {
                saveSubscription(source, new JSONObject(source.toString()).put("enabled", value));
            } catch (Exception error) {
                button.setOnCheckedChangeListener(null);
                configVersion = rendered = -1;
                refresh();
                ui.fileError(page.activity, "保存失败", error.getMessage());
            }
        });

        int defaultMetaColor = meta.getCurrentTextColor();
        cardStates.add(() -> bindRowMeta(meta, defaultMetaColor, update, url, subEnabled));
    }

    private void bindRowMeta(TextView meta, int defaultColor, Button update, String url, boolean subEnabled) {
        Context context = meta.getContext();
        boolean preparing = ui.adblock.preparing();
        boolean isUpdating = ui.adblock.updating(url);
        long updatedAt = ui.adblock.updatedAt(url);
        int ruleCount = ui.adblock.sourceRuleCount(url);
        String note = ui.adblock.sourceNote(url);
        if (isUpdating) {
            meta.setTextColor(NativeUi.accent(context));
            meta.setText(Vi.t("正在下载更新…"));
        } else if (!note.isEmpty()) {
            meta.setTextColor(NativeUi.error(context));
            meta.setText("更新失败：" + note);
        } else if (subEnabled && ruleCount >= 0 && updatedAt > 0) {
            meta.setTextColor(defaultColor);
            meta.setText(String.format(Locale.US, "%,d 条规则 · 上次更新 %s", ruleCount, ui.updatedDate(updatedAt)));
        } else if (updatedAt > 0) {
            meta.setTextColor(defaultColor);
            meta.setText((subEnabled ? "已缓存" : "已下载（未启用）") + " · 上次更新 " + ui.updatedDate(updatedAt));
        } else {
            meta.setTextColor(defaultColor);
            meta.setText(subEnabled ? "尚未下载（点右侧图标立即下载）" : "尚未下载");
        }
        update.setEnabled(!preparing);
        update.setAlpha(preparing ? 0.35f : 1f);
    }

    private static String conciseUrl(String raw) {
        Uri parsed = Uri.parse(raw);
        String host = parsed.getHost(), path = parsed.getPath();
        if (host == null || host.isEmpty()) return raw;
        if (path == null || path.isEmpty() || "/".equals(path)) return host;
        return host + path;
    }

    private void addModalField(LinearLayout parent, String labelText, String valueText) {
        Context context = parent.getContext();
        TextView label = ui.secondary(parent, labelText);
        label.setTextSize(12);
        TextView value = ui.text(parent, valueText, 14);
        ((LinearLayout.LayoutParams) value.getLayoutParams()).topMargin = NativeUi.dp(context, 2);
        ((LinearLayout.LayoutParams) value.getLayoutParams()).bottomMargin = NativeUi.dp(context, 10);
    }

    private void showPresetDetails(ChromeSettingsPages.Page page, AdBlockPresets.Preset preset, JSONObject saved) {
        Activity activity = page.activity;
        Dialog dialog = ui.dialog(activity, preset.title(), false);
        Context context = dialog.getContext();
        LinearLayout layout = NativeUi.dialogContainer(context);

        TextView title = NativeUi.dialogTitle(context, preset.title(), false);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        layout.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView subtitle = ui.secondary(layout, preset.group() + " · " + (preset.trusted() ? "官方受信任" : "第三方规则"));
        subtitle.setTextSize(12);
        if (preset.trusted()) subtitle.setTextColor(NativeUi.accent(context));
        ((LinearLayout.LayoutParams) subtitle.getLayoutParams()).topMargin = NativeUi.dp(context, 4);
        ((LinearLayout.LayoutParams) subtitle.getLayoutParams()).bottomMargin = NativeUi.dp(context, 14);

        ScrollView scroll = NativeUi.boundedScroll(context, .52f);
        LinearLayout contents = new LinearLayout(context);
        contents.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(contents);
        layout.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));

        addModalField(contents, "订阅说明", preset.summary());
        addModalField(contents, "信任策略", preset.trusted()
                ? "允许 uBO 官方 scriptlet 等特权规则"
                : "仅启用常规过滤，不授予特权");

        boolean subEnabled = saved != null && saved.optBoolean("enabled");
        int count = ui.adblock.sourceRuleCount(preset.url());
        long updatedAt = ui.adblock.updatedAt(preset.url());
        String note = ui.adblock.sourceNote(preset.url());
        addModalField(contents, "规则数量", subEnabled && count >= 0
                ? String.format(Locale.US, "%,d 条已编译规则", count)
                : "尚未统计");
        addModalField(contents, "更新状态", ui.adblock.updating(preset.url()) ? "正在下载更新…"
                : (!note.isEmpty() ? "更新失败：" + note
                : (updatedAt > 0 ? "上次更新 " + ui.updatedDate(updatedAt) : "尚未下载")));

        LinearLayout urlBox = ui.actions(contents);
        urlBox.setBackground(NativeUi.shape(context, NativeUi.surfaceHighest(context), 14));
        urlBox.setPadding(NativeUi.dp(context, 14), NativeUi.dp(context, 10), NativeUi.dp(context, 6), NativeUi.dp(context, 10));
        ((LinearLayout.LayoutParams) urlBox.getLayoutParams()).topMargin = NativeUi.dp(context, 4);
        NativeUi.selectable(urlBox, 14);
        Runnable copyUrl = () -> NativeUi.copyText(activity, urlBox, "订阅链接", preset.url(), "已复制订阅链接");
        urlBox.setOnClickListener(v -> ui.attempt(context, copyUrl));

        LinearLayout urlLabels = new LinearLayout(context);
        urlLabels.setOrientation(LinearLayout.VERTICAL);
        urlBox.addView(urlLabels, new LinearLayout.LayoutParams(0, -2, 1));
        TextView urlTitle = ui.secondary(urlLabels, "订阅链接");
        urlTitle.setTextSize(12);
        TextView urlText = ui.text(urlLabels, preset.url(), 12);
        urlText.setMaxLines(4);
        urlText.setEllipsize(TextUtils.TruncateAt.END);
        ((LinearLayout.LayoutParams) urlText.getLayoutParams()).topMargin = NativeUi.dp(context, 2);

        TextView copyAction = ui.text(urlBox, "复制", 13);
        copyAction.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        copyAction.setTextColor(NativeUi.accent(context));
        copyAction.setSingleLine(true);
        copyAction.setGravity(Gravity.CENTER);
        copyAction.setMinHeight(NativeUi.dp(context, 48));
        copyAction.setPadding(NativeUi.dp(context, 12), 0, NativeUi.dp(context, 12), 0);
        copyAction.setOnClickListener(v -> ui.attempt(context, copyUrl));

        LinearLayout buttons = ui.actions(layout);
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        ((LinearLayout.LayoutParams) buttons.getLayoutParams()).topMargin = NativeUi.dp(context, 18);
        Button updateNow = ui.material.tonalButton(context);
        updateNow.setText(Vi.t("立即更新"));
        updateNow.setSingleLine(true);
        updateNow.setMaxLines(1);
        updateNow.setEnabled(!ui.adblock.preparing());
        updateNow.setOnClickListener(v -> {
            ui.adblock.updateSubscriptions(preset.url());
            dialog.dismiss();
        });
        buttons.addView(updateNow, new LinearLayout.LayoutParams(-2, -2));

        Button closeBtn = ui.material.button(context, true);
        closeBtn.setText(Vi.t("关闭"));
        closeBtn.setSingleLine(true);
        closeBtn.setMaxLines(1);
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(-2, -2);
        closeLp.setMarginStart(NativeUi.dp(context, 8));
        buttons.addView(closeBtn, closeLp);

        NativeUi.presentDialog(activity, dialog, layout, 440);
    }

    private void savePresetToggle(AdBlockPresets.Preset preset, boolean value) throws Exception {
        ui.adblock.togglePresetSubscription(preset, value);
    }

    private void saveSubscription(JSONObject previous, JSONObject replacement) throws Exception {
        ui.adblock.saveCustomSubscription(previous, replacement);
    }

    private void editAdblockSubscription(ChromeSettingsPages.Page page, JSONObject previous) {
        Activity activity = page.activity;
        boolean editing = previous != null;
        String heading = editing ? "编辑订阅" : "添加订阅";
        Dialog dialog = ui.dialog(activity, heading, false);
        dialog.setCanceledOnTouchOutside(false);
        Context ctx = dialog.getContext();

        LinearLayout layout = NativeUi.dialogContainer(ctx);
        layout.addView(NativeUi.dialogTitle(ctx, heading, false), new LinearLayout.LayoutParams(-1, -2));

        TextView subtitle = NativeUi.dialogBody(ctx,
                editing ? "修改规则列表链接、显示名称或启用状态"
                        : "添加兼容 uBlock Origin / AdGuard 语法的过滤规则列表", false);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
        subLp.topMargin = NativeUi.dp(ctx, 4);
        layout.addView(subtitle, subLp);

        ScrollView formScroll = NativeUi.boundedScroll(ctx, .55f);
        LinearLayout form = new LinearLayout(ctx);
        form.setOrientation(LinearLayout.VERTICAL);
        formScroll.addView(form, new ScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(-1, -2);
        scrollLp.topMargin = NativeUi.dp(ctx, 16);
        layout.addView(formScroll, scrollLp);

        // 1. Primary required field: Subscription URL + one-tap Paste
        final NativeUi.OutlinedField[] urlFieldRef = new NativeUi.OutlinedField[1];
        NativeUi.OutlinedField urlField = ui.material.outlinedField(
                ctx,
                "订阅链接（必填）",
                "https://easylist.to/easylist/easylist.txt",
                "仅支持 HTTPS / HTTP 规则直链",
                true,
                "粘贴",
                () -> NativeUi.pasteToField(activity, urlFieldRef[0], false));
        urlFieldRef[0] = urlField;
        EditText url = urlField.input;
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_URI
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        url.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        if (editing) url.setText(previous.optString("url"));
        form.addView(urlField.root, new LinearLayout.LayoutParams(-1, -2));

        // 2. Optional field: Display Name
        NativeUi.OutlinedField titleField = ui.material.outlinedField(
                ctx,
                "订阅名称（选填）",
                "例如：自定义去广告规则",
                "留空时将自动使用链接地址作为名称",
                true,
                null,
                null);
        EditText title = titleField.input;
        title.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        title.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        if (editing) title.setText(previous.optString("title"));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(-1, -2);
        titleLp.topMargin = NativeUi.dp(ctx, 14);
        form.addView(titleField.root, titleLp);

        // 3. M3 Expressive switch container row
        LinearLayout switchRow = new LinearLayout(ctx);
        switchRow.setOrientation(LinearLayout.HORIZONTAL);
        switchRow.setGravity(Gravity.CENTER_VERTICAL);
        switchRow.setMinimumHeight(NativeUi.dp(ctx, 60));
        switchRow.setPaddingRelative(NativeUi.dp(ctx, 16), NativeUi.dp(ctx, 10),
                NativeUi.dp(ctx, 12), NativeUi.dp(ctx, 10));
        switchRow.setBackground(NativeUi.shape(ctx, NativeUi.surface(ctx), 16));
        switchRow.setClipToOutline(true);
        NativeUi.selectable(switchRow, 16);

        LinearLayout switchCopy = new LinearLayout(ctx);
        switchCopy.setOrientation(LinearLayout.VERTICAL);
        TextView swTitle = ui.text(switchCopy, "启用此订阅", 15);
        swTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        swTitle.setPadding(0, 0, 0, 0);
        TextView swSub = ui.secondary(switchCopy, editing ? "停用后保留链接但不再参与拦截" : "保存后自动下载并编译规则");
        swSub.setTextSize(12);
        swSub.setPadding(0, NativeUi.dp(ctx, 2), 0, 0);
        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(0, -2, 1);
        copyLp.setMarginEnd(NativeUi.dp(ctx, 12));
        switchRow.addView(switchCopy, copyLp);

        CompoundButton enabled = ui.material.toggle(ctx);
        enabled.setContentDescription(Vi.t("启用此订阅"));
        enabled.setChecked(!editing || previous.optBoolean("enabled"));
        switchRow.addView(enabled, new LinearLayout.LayoutParams(-2, -2));
        switchRow.setOnClickListener(v -> enabled.toggle());

        LinearLayout.LayoutParams enLp = new LinearLayout.LayoutParams(-1, -2);
        enLp.topMargin = NativeUi.dp(ctx, 16);
        form.addView(switchRow, enLp);

        Runnable submit = () -> {
            try {
                String rawUrl = url.getText().toString().trim();
                if (rawUrl.isEmpty()) {
                    throw new IllegalArgumentException("请输入订阅链接");
                }
                String cleanUrl = io.github.chromix.core.RemoteUrls.httpUrl(rawUrl);
                if (!editing && AdBlockPresets.isPreset(cleanUrl)) {
                    throw new IllegalArgumentException("该链接已是内置预置订阅，请在上方预置分组中直接启用");
                }
                JSONObject source = new JSONObject().put("url", cleanUrl)
                        .put("title", title.getText().toString().trim()).put("enabled", enabled.isChecked());
                if (editing && previous.optBoolean("trusted")
                        && cleanUrl.toLowerCase(Locale.ROOT).startsWith("https://")) {
                    source.put("trusted", true);
                }
                saveSubscription(previous, source);
                ui.hideKeyboard(url);
                dialog.dismiss();
                page.refresh.run();
                NativeUi.snackbar(root, editing ? "已保存订阅修改" : "已添加订阅", null, null);
            } catch (Exception failure) {
                urlField.setError(failure.getMessage());
                url.requestFocus();
            }
        };

        url.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_NEXT) {
                title.requestFocus();
                return true;
            }
            return false;
        });
        title.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                submit.run();
                return true;
            }
            return false;
        });

        // 4. Unified M3 Action Bar
        LinearLayout buttons = ui.actions(layout);
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        ((LinearLayout.LayoutParams) buttons.getLayoutParams()).topMargin = NativeUi.dp(ctx, 20);
        if (editing) {
            String display = previous.optString("title").isEmpty() ? previous.optString("url") : previous.optString("title");
            Button delete = ui.material.compactDangerButton(ctx);
            delete.setText(Vi.t("删除"));
            delete.setSingleLine(true);
            delete.setMaxLines(1);
            delete.setOnClickListener(v -> ui.confirmDanger(activity, "删除订阅？", display, "删除", "取消", () -> {
                try {
                    saveSubscription(previous, null);
                    ui.hideKeyboard(url);
                    dialog.dismiss();
                    page.refresh.run();
                    NativeUi.snackbar(root, Vi.t("已删除订阅"), null, null);
                } catch (Exception error) {
                    ui.fileError(activity, "删除失败", error.getMessage());
                }
            }));
            buttons.addView(delete, new LinearLayout.LayoutParams(-2, -2));
            buttons.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1));

            Button cancel = ui.material.compactNeutralButton(ctx);
            cancel.setText(Vi.t("取消"));
            cancel.setSingleLine(true);
            cancel.setMaxLines(1);
            cancel.setOnClickListener(v -> { ui.hideKeyboard(url); dialog.dismiss(); });
            buttons.addView(cancel, new LinearLayout.LayoutParams(-2, -2));

            Button save = ui.material.compactPrimaryButton(ctx);
            save.setText(Vi.t("保存"));
            save.setSingleLine(true);
            save.setMaxLines(1);
            save.setOnClickListener(v -> submit.run());
            LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(-2, -2);
            saveLp.setMarginStart(NativeUi.dp(ctx, 8));
            buttons.addView(save, saveLp);
        } else {
            Button cancel = ui.material.tonalButton(ctx);
            cancel.setText(Vi.t("取消"));
            cancel.setSingleLine(true);
            cancel.setMaxLines(1);
            cancel.setOnClickListener(v -> { ui.hideKeyboard(url); dialog.dismiss(); });
            buttons.addView(cancel, new LinearLayout.LayoutParams(-2, -2));

            Button save = ui.material.button(ctx, true);
            save.setText(Vi.t("添加"));
            save.setSingleLine(true);
            save.setMaxLines(1);
            save.setOnClickListener(v -> submit.run());
            LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(-2, -2);
            saveLp.setMarginStart(NativeUi.dp(ctx, 8));
            buttons.addView(save, saveLp);
        }

        NativeUi.presentDialog(activity, dialog, layout, 440);
    }
}
