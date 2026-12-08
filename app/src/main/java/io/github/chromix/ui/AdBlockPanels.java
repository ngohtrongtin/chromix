// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.ui;







import io.github.chromix.Vi;
import io.github.chromix.script.UserScript;
import io.github.chromix.adblock.AdBlockPickerPresentation;
import io.github.chromix.adblock.AdBlockSession;
import io.github.chromix.host.ChromeHost;
import io.github.chromix.host.HostReflection;
import io.github.chromix.core.ModuleLog;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/** Dedicated AdBlock bottom sheet and floating element picker extracted from NativeScriptUi. */
final class AdBlockPanels {
    private AdBlockPanels() { }

    static void showPanel(NativeScriptUi ui, Activity activity) {
        Object tab = ui.activeTab(activity);
        if (tab == null) { ui.pages.open(activity, "adblock"); return; }
        Dialog dialog = ui.dialog(activity, "当前页面广告拦截", true);
        Context ctx = dialog.getContext();
        ScriptPanelLayout sheet = new ScriptPanelLayout(ctx);
        NativeScriptUi.PanelHost host = new NativeScriptUi.PanelHost() {
            @Override public boolean isShowing() { return dialog.isShowing(); }
            @Override public void dismiss() { if (dialog.isShowing()) dialog.dismiss(); }
            @Override public void notifyChanged(String message, Runnable reloadAction) {
                NativeUi.snackbar(sheet, message, "立即刷新", reloadAction);
            }
        };
        NativeScriptUi.PanelSession session = buildPanelContent(ui, activity, ctx, sheet.content, host);
        dialog.setOnDismissListener(ignored -> session.cleanup().run());
        sheet.show(dialog);
        session.start().run();
    }

    static NativeScriptUi.PanelSession buildPanelContent(NativeScriptUi ui, Activity activity, Context ctx,
                                                         LinearLayout container, NativeScriptUi.PanelHost host) {
        Object tab = ui.activeTab(activity);
        if (tab == null) {
            TextView empty = ui.secondary(container, "当前没有打开的标签页");
            empty.setPadding(0, NativeUi.dp(ctx, 8), 0, NativeUi.dp(ctx, 12));
            Button settingsBtn = ui.material.compactOutlinedButton(ctx);
            settingsBtn.setText(Vi.t("广告拦截设置"));
            settingsBtn.setOnClickListener(v -> { host.dismiss(); ui.pages.open(activity, "adblock"); });
            container.addView(settingsBtn, new LinearLayout.LayoutParams(-2, -2));
            return new NativeScriptUi.PanelSession(() -> { }, () -> { });
        }
        Object contents = HostReflection.callMethod(tab, "getWebContents");
        String url = ChromeHost.urlSpec(HostReflection.callMethod(tab, "getUrl"));
        String site = UserScript.site(url);
        boolean privateTab = (Boolean) HostReflection.callMethod(tab, "isIncognito");
        boolean supported = !privateTab && !site.isEmpty();

        if (!host.embedded()) {
            LinearLayout header = ui.actions(container);
            TextView title = ui.text(header, "广告拦截", 18);
            title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            ui.iconAction(header, "设置", "广告拦截设置", () -> { host.dismiss(); ui.pages.open(activity, "adblock"); });
        }

        LinearLayout identity;
        TextView status;
        Button logBtn = null;
        if (supported) {
            LinearLayout statusCard = new LinearLayout(ctx);
            statusCard.setOrientation(LinearLayout.HORIZONTAL);
            statusCard.setGravity(Gravity.CENTER_VERTICAL);
            statusCard.setBackground(NativeUi.shape(ctx, NativeUi.surface(ctx), 20));
            statusCard.setClipToOutline(true);
            statusCard.setPaddingRelative(NativeUi.dp(ctx, 16), NativeUi.dp(ctx, 14),
                    NativeUi.dp(ctx, host.embedded() ? 4 : 12), NativeUi.dp(ctx, 14));
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
            cardLp.topMargin = NativeUi.dp(ctx, host.embedded() ? 0 : 6);
            container.addView(statusCard, cardLp);

            identity = new LinearLayout(ctx);
            identity.setOrientation(LinearLayout.VERTICAL);
            identity.setPaddingRelative(0, NativeUi.dp(ctx, 2), NativeUi.dp(ctx, 12), NativeUi.dp(ctx, 2));
            statusCard.addView(identity, new LinearLayout.LayoutParams(0, -2, 1));
            TextView hostText = ui.text(identity, site, 16);
            hostText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            hostText.setSingleLine(true); hostText.setEllipsize(TextUtils.TruncateAt.END);
            hostText.setIncludeFontPadding(false); hostText.setPadding(0, 0, 0, 0);
            hostText.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
            status = ui.secondary(identity, "");
            status.setTextSize(13);
            status.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
            status.setIncludeFontPadding(false);
            status.setPadding(0, NativeUi.dp(ctx, 4), 0, 0);

            try {
                ui.panelSwitch(statusCard, "本站启用广告过滤", ui.adblock.siteEnabled(site), value -> {
                    try {
                        ui.adblock.siteEnabled(site, value);
                        host.notifyChanged((value ? "已恢复" : "已暂停") + "本站广告拦截",
                                () -> ui.reloadTab(activity, tab, contents, host::dismiss));
                    } catch (Exception error) { ui.toast(activity, error.getMessage()); }
                });
            } catch (Exception error) { ui.toast(activity, error.getMessage()); }
            if (host.embedded()) {
                ui.iconAction(statusCard, "设置", "广告拦截设置", () -> { host.dismiss(); ui.pages.open(activity, "adblock"); });
            }

            LinearLayout quickActions = ui.actions(container);
            ((LinearLayout.LayoutParams) quickActions.getLayoutParams()).topMargin = NativeUi.dp(ctx, host.embedded() ? 8 : 12);

            Button pickBtn = ui.material.tonalButton(ctx);
            pickBtn.setText(Vi.t("手动标记元素"));
            pickBtn.setTextSize(13);
            pickBtn.setOnClickListener(v -> ui.attempt(activity, () -> {
                AdBlockSession session = ui.adblock.session(contents);
                if (session == null || !session.ready) {
                    host.notifyChanged("请先启用广告过滤，等待页面连接后重试", null);
                    return;
                }
                host.dismiss(); showPicker(ui, activity, tab, url, session);
            }));
            LinearLayout.LayoutParams pickLp = new LinearLayout.LayoutParams(0, -2, 1);
            pickLp.setMarginEnd(NativeUi.dp(ctx, 8));
            quickActions.addView(pickBtn, pickLp);

            logBtn = ui.material.outlinedButton(ctx);
            logBtn.setText(Vi.t("拦截记录"));
            logBtn.setTextSize(13);
            logBtn.setOnClickListener(v -> ui.attempt(activity, () -> {
                Bundle args = ChromeSettingsPages.args("adblock_requests");
                args.putInt("tab", ChromeHost.tabId(tab));
                args.putString("url", url);
                host.dismiss(); ui.pages.open(activity, args);
            }));
            quickActions.addView(logBtn, new LinearLayout.LayoutParams(0, -2, 1));
        } else {
            identity = null;
            if (host.embedded()) {
                LinearLayout row = ui.actions(container);
                status = ui.secondary(row, privateTab ? "无痕标签页不执行过滤" : "此页面不支持过滤");
                status.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                ui.iconAction(row, "设置", "广告拦截设置", () -> { host.dismiss(); ui.pages.open(activity, "adblock"); });
            } else {
                status = ui.secondary(container, privateTab ? "无痕标签页不执行过滤" : "此页面不支持过滤");
            }
        }

        final Button finalLogBtn = logBtn;
        Runnable update = () -> {
            if (!host.isShowing()) return;
            if (!ui.current(activity, tab, url)) { host.dismiss(); return; }
            if (identity != null) {
                String state = ui.adblock.tabStatus(contents, site);
                String count = ui.adblock.tabBlocked(contents, url);
                String label = Vi.t(state) + Vi.t(" · 本页已拦截 ") + count;
                if (!TextUtils.equals(status.getText(), label)) {
                    status.setText(label);
                    identity.setContentDescription(site + "，" + Vi.t(state) + "，" + Vi.t("本页拦截") + " " + count);
                }
                if (finalLogBtn != null) {
                    String btnLabel = Vi.t("拦截记录") + " (" + count + ")";
                    if (!TextUtils.equals(finalLogBtn.getText(), btnLabel)) finalLogBtn.setText(btnLabel);
                }
            }
        };
        Runnable observer = () -> ui.main.post(update);
        Runnable heartbeat = new Runnable() {
            @Override public void run() {
                if (!host.isShowing()) return;
                update.run();
                if (host.isShowing()) ui.main.postDelayed(this, 2500);
            }
        };
        ui.adblock.observeStatus(observer);
        return new NativeScriptUi.PanelSession(heartbeat, () -> {
            ui.adblock.removeStatusObserver(observer);
            ui.main.removeCallbacks(heartbeat);
        });
    }

    static void showPicker(NativeScriptUi ui, Activity activity, Object tab, String url, AdBlockSession session) {
        Dialog dialog = ui.dialog(activity, "手动标记元素", true);
        Context context = dialog.getContext();
        AdBlockPickerWindow floating = new AdBlockPickerWindow(activity, dialog);
        AdBlockPickerPresentation presentation = new AdBlockPickerPresentation();
        LinearLayout layout = floating.content;
        LinearLayout handle = new LinearLayout(context); handle.setOrientation(LinearLayout.VERTICAL);
        handle.setGravity(Gravity.CENTER_VERTICAL); handle.setPaddingRelative(NativeUi.dp(context, 8), 0, 0, 0);
        floating.header.addView(handle, new LinearLayout.LayoutParams(0, NativeUi.dp(context, 48), 1));
        View grip = new View(context);
        grip.setBackground(NativeUi.shape(context, NativeUi.color(context, android.R.attr.textColorSecondary), 2));
        LinearLayout.LayoutParams gripParams = new LinearLayout.LayoutParams(NativeUi.dp(context, 24), NativeUi.dp(context, 3));
        gripParams.bottomMargin = NativeUi.dp(context, 6); handle.addView(grip, gripParams);
        TextView caption = ui.text(handle, "选择元素", 13); caption.setPadding(0, 0, 0, 0);
        caption.setMaxLines(1); caption.setEllipsize(TextUtils.TruncateAt.END);
        handle.setContentDescription(Vi.t("拖动移动，点击展开或收起元素选择器"));
        handle.setFocusable(true); NativeUi.selectable(handle, 16);
        TextView status = ui.secondary(layout, "点击网页元素选择隐藏区域");
        status.setMaxLines(3); status.setEllipsize(TextUtils.TruncateAt.END);
        EditText selector = ui.material.inputNoAutofill(context); selector.setHint(Vi.t("CSS 选择器"));
        selector.setMaxLines(2); selector.setTextSize(14);
        selector.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        LinearLayout.LayoutParams selectorParams = new LinearLayout.LayoutParams(-1, -2);
        selectorParams.topMargin = NativeUi.dp(context, 8); layout.addView(selector, selectorParams);
        class PickerControls {
            boolean busy, selected, updating, edited, previewing;
            String lastSelector = "";
            long notifications;
            Button reselect, parent, preview, save, unfold, undo, quickSave;

            void presentation(boolean newSelection) {
                if (!presentation.expanded) ui.hideKeyboard(selector);
                undo.setVisibility(previewing && !presentation.expanded ? View.VISIBLE : View.GONE);
                quickSave.setVisibility(selected && !presentation.expanded ? View.VISIBLE : View.GONE);
                NativeUi.centeredIcon(unfold, presentation.expanded ? "收起" : "展开");
                String label = Vi.t(presentation.expanded ? "收起选择器" : "展开选择器");
                unfold.setContentDescription(label); unfold.setTooltipText(label);
                floating.present(presentation.expanded, presentation.dockTop, newSelection);
            }
            void fold() { presentation.expanded = !presentation.expanded; presentation(false); }

            void enabled() {
                reselect.setEnabled(!busy);
                parent.setEnabled(!busy && selected);
                preview.setEnabled(!busy && selected);
                preview.setText(Vi.t(previewing ? "取消预览" : "预览"));
                save.setEnabled(!busy && selected);
                selector.setEnabled(!busy && selected);
                undo.setEnabled(!busy && previewing); quickSave.setEnabled(!busy && selected);
                presentation(false);
            }
            void render(JSONObject state) {
                if (!dialog.isShowing() || state == null || !state.has("state")) return;
                String name = state.optString("state");
                if ("cancelled".equals(name)) { dialog.dismiss(); return; }
                if ("saved".equals(name)) {
                    ui.toast(activity, Vi.t("已保存到自定义规则，正在加载新规则")); dialog.dismiss(); return;
                }
                selected = "selected".equals(name) || "preview".equals(name) || "saving".equals(name);
                previewing = "preview".equals(name) || "saving".equals(name);
                if (!state.has("error") && state.has("selector")) {
                    String value = state.optString("selector");
                    if (!edited || !value.equals(lastSelector)) {
                        updating = true;
                        if (!value.equals(selector.getText().toString())) selector.setText(value);
                        updating = false; edited = false; selector.setError(null);
                    }
                    lastSelector = value;
                }
                status.setText(state.has("error") ? pickerMessage(state.optString("error")) : switch (name) {
                    case "selected" -> Vi.t("已选中，可调整父级或编辑选择器");
                    case "preview" -> Vi.t("预览已应用 · 匹配 ") + state.optInt("count") + Vi.t(" 个元素");
                    case "saving" -> Vi.t("正在保存规则…");
                    default -> Vi.t("点击网页元素选择隐藏区域");
                });
                caption.setText(state.has("error") ? Vi.t("操作失败") : switch (name) {
                    case "selected" -> Vi.t("已选中");
                    case "preview" -> Vi.t("预览") + " · " + state.optInt("count") + Vi.t(" 项");
                    case "saving" -> Vi.t("正在保存");
                    default -> Vi.t("选择元素");
                });
                boolean newSelection = presentation.accept(name, state.optLong("selectionId", 0),
                        state.optDouble("anchorY", Double.NaN), state.has("error"));
                presentation(newSelection); enabled();
            }
            void action(String operation) {
                if (busy || !dialog.isShowing()) return;
                if (!ui.current(activity, tab, url)) { dialog.dismiss(); return; }
                boolean usesSelector = "preview".equals(operation) || "save".equals(operation);
                if (usesSelector && edited && selector.getText().toString().trim().isEmpty()) {
                    selector.setError(Vi.t("选择器不能为空")); status.setText(Vi.t("请输入 CSS 选择器，或点击重选"));
                    presentation.expanded = true; presentation(false); return;
                }
                String displayed = selector.getText().toString().trim();
                String value = "save".equals(operation) && !displayed.isEmpty() ? displayed
                        : (usesSelector && edited ? selector.getText().toString() : null);
                long observed = notifications;
                ui.hideKeyboard(selector); busy = true;
                if ("start".equals(operation) || "reselect".equals(operation) || "preview".equals(operation)
                        || "save".equals(operation)) presentation.expanded = false;
                enabled();
                session.picker(operation, value, state -> ui.main.post(() -> {
                    notifications++; render(state);
                })).whenComplete((result, error) -> ui.main.post(() -> {
                    busy = false;
                    if (!dialog.isShowing()) return;
                    if (error != null) {
                        Throwable reason = error;
                        while (reason.getCause() != null) reason = reason.getCause();
                        String message = pickerMessage(reason.getMessage());
                        status.setText(message); caption.setText(Vi.t("操作失败")); presentation.expanded = true;
                        ui.log.failure(ModuleLog.Source.ADBLOCK, "element_picker_" + operation,
                                "手动选择元素失败", message, reason);
                    } else if (observed == notifications) {
                        render(result);
                    }
                    enabled();
                }));
            }
        }
        PickerControls controls = new PickerControls();
        controls.undo = ui.iconAction(floating.header, "撤回", "取消预览", () -> controls.action("unpreview"));
        controls.quickSave = ui.iconAction(floating.header, "保存", "保存规则", () -> controls.action("save"));
        controls.unfold = ui.iconAction(floating.header, "展开", "展开选择器", controls::fold);
        ui.iconAction(floating.header, "关闭", "取消元素选择", dialog::dismiss);
        floating.draggable(handle, controls::fold, () -> ui.hideKeyboard(selector));
        selector.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!controls.updating) { controls.edited = true; selector.setError(null); }
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        LinearLayout adjust = ui.actions(layout);
        ((LinearLayout.LayoutParams) adjust.getLayoutParams()).topMargin = NativeUi.dp(context, 12);
        controls.reselect = ui.button(adjust, "重选", () -> controls.action("reselect"));
        controls.parent = ui.button(adjust, "父级", () -> controls.action("parent"));
        controls.preview = ui.button(adjust, "预览", () -> controls.action(controls.previewing ? "unpreview" : "preview"));
        LinearLayout finish = ui.actions(layout);
        ((LinearLayout.LayoutParams) finish.getLayoutParams()).topMargin = NativeUi.dp(context, 12);
        controls.save = ui.button(finish, "保存规则", true, () -> controls.action("save"));
        controls.enabled();
        Runnable watch = new Runnable() {
            @Override public void run() {
                if (!dialog.isShowing()) return;
                if (!ui.current(activity, tab, url) || session.closed) { dialog.dismiss(); return; }
                ui.main.postDelayed(this, 500);
            }
        };
        dialog.setOnDismissListener(ignored -> {
            ui.main.removeCallbacks(watch); floating.dispose(); session.cancelPicker();
        });
        floating.show(); controls.action("start"); watch.run();
    }

    static String pickerMessage(String message) {
        if (message == null) return Vi.t("元素操作失败，请重试");
        if (message.contains("Empty selector")) return Vi.t("选择器为空，请重新选择元素");
        if (message.contains("Invalid selector")) return Vi.t("CSS 选择器无效，请修改或重新选择元素");
        if (message.contains("Selector is too long")) return Vi.t("选择器过长，请选择更具体的元素");
        if (message.contains("does not match any elements")) return Vi.t("没有匹配的元素，请重新选择");
        if (message.contains("would hide the document or picker")) return Vi.t("不能隐藏整个页面，请选择更具体的元素");
        if (message.contains("Select an element") || message.contains("Picker is not active")) return Vi.t("请先点击网页选择一个元素");
        if (message.contains("Could not build a bounded selector")) return Vi.t("无法生成有效选择器，请选择其他元素");
        if (message.contains("Preview was cancelled")) return Vi.t("预览已取消，请重试");
        if (message.contains("Document URL changed")) return Vi.t("网页已变化，请重新选择元素");
        String firstLine = message.split("[\r\n]", 2)[0];
        if (firstLine.startsWith("当前页面") || firstLine.startsWith("元素") || firstLine.startsWith("Chrome 未提供")) {
            return Vi.t(firstLine.substring(0, Math.min(80, firstLine.length())));
        }
        return Vi.t("元素操作失败，请重试；详情见模块日志");
    }
}
