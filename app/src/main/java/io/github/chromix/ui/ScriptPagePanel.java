package io.github.chromix.ui;






import io.github.chromix.Vi;
import io.github.chromix.script.ScriptDomains;
import io.github.chromix.script.ScriptEngine;
import io.github.chromix.script.ScriptExclusions;
import io.github.chromix.script.ScriptStore;
import io.github.chromix.script.UserScript;
import io.github.chromix.host.ChromeHost;
import io.github.chromix.host.HostReflection;
import io.github.chromix.core.ChromixPolicy;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Current-page userscript floating panel and per-script exclusion rule editors. */
final class ScriptPagePanel {
    private ScriptPagePanel() {}

    static void show(NativeScriptUi ui, ScriptEngine engine, Activity activity) {
        Object tab = ui.activeTab(activity);
        if (tab == null) { ui.pages.openFromPanel(activity, "scripts"); return; }
        Dialog dialog = ui.dialog(activity, "当前页面脚本", true);
        Context context = dialog.getContext();
        ScriptPanelLayout sheet = new ScriptPanelLayout(context);
        NativeScriptUi.PanelHost host = new NativeScriptUi.PanelHost() {
            @Override public boolean isShowing() { return dialog.isShowing(); }
            @Override public void dismiss() { if (dialog.isShowing()) dialog.dismiss(); }
            @Override public void notifyChanged(String message, Runnable reloadAction) {
                NativeUi.snackbar(sheet, message, "立即刷新", reloadAction);
            }
            @Override public int scrollY() { return sheet.scroll.getScrollY(); }
            @Override public void scrollTo(int y) { sheet.scroll.post(() -> { if (dialog.isShowing()) sheet.scroll.scrollTo(0, y); }); }
        };
        NativeScriptUi.PanelSession session = buildContent(ui, engine, activity, context, sheet.content, host);
        dialog.setOnDismissListener(ignored -> session.cleanup().run());
        sheet.show(dialog);
        session.start().run();
    }

    static NativeScriptUi.PanelSession buildContent(NativeScriptUi ui, ScriptEngine engine,
            Activity activity, Context context, LinearLayout container, NativeScriptUi.PanelHost host) {
        Object tab = ui.activeTab(activity);
        if (tab == null) {
            TextView empty = ui.secondary(container, "当前没有打开的标签页");
            empty.setPadding(0, NativeScriptUi.dp(context, 8), 0, NativeScriptUi.dp(context, 12));
            Button manage = ui.material.compactOutlinedButton(context);
            manage.setText(Vi.t("管理用户脚本"));
            manage.setOnClickListener(v -> { host.dismiss(); ui.pages.openFromPanel(activity, "scripts"); });
            container.addView(manage, new LinearLayout.LayoutParams(-2, -2));
            return new NativeScriptUi.PanelSession(() -> { }, () -> { });
        }
        Object contents = HostReflection.callMethod(tab, "getWebContents");
        String url = ChromeHost.urlSpec(HostReflection.callMethod(tab, "getUrl"));
        String site = UserScript.site(url);
        boolean privateTab = (Boolean) HostReflection.callMethod(tab, "isIncognito");
        Runnable[] request = new Runnable[1];
        Runnable changed = () -> {
            host.notifyChanged("刷新页面后生效；已运行脚本需刷新停止",
                    () -> ui.reloadTab(activity, tab, contents, host::dismiss));
            if (request[0] != null) request[0].run();
        };
        LinearLayout siteRow = ui.actions(container);
        if (host.embedded()) {
            siteRow.setBackground(NativeUi.shape(context, NativeUi.surface(context), 20));
            siteRow.setClipToOutline(true);
            siteRow.setPaddingRelative(NativeScriptUi.dp(context, 16), NativeScriptUi.dp(context, 4),
                    NativeScriptUi.dp(context, 4), NativeScriptUi.dp(context, 4));
        }
        TextView address = ui.text(siteRow, privateTab ? "无痕标签页不执行用户脚本" : site.isEmpty() ? "此页面不支持脚本" : site, 16);
        address.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        address.setAccessibilityHeading(true);
        address.setPaddingRelative(0, 0, NativeScriptUi.dp(context, 8), 0);
        address.setMaxLines(1); address.setEllipsize(TextUtils.TruncateAt.END);
        address.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (!site.isEmpty() && !privateTab) {
            address.setContentDescription("当前网站：" + site);
            ui.panelSwitch(siteRow, "本站启用用户脚本", ui.store.allowed("site:" + site), enabled -> {
                ui.store.policy("site:" + site, enabled); changed.run();
            });
            ui.iconAction(siteRow, "搜索", "查找适用于本站的脚本", () -> {
                host.dismiss();
                activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
                        "https://greasyfork.org/scripts/by-site/" + Uri.encode(java.net.URI.create(url).getHost())))
                        .setPackage(ChromixPolicy.PACKAGE));
            });
        }
        ui.iconAction(siteRow, "设置", "用户脚本设置", () -> { host.dismiss(); ui.pages.openFromPanel(activity, "scripts"); });
        TextView summary = ui.secondary(container, "正在读取脚本状态…");
        summary.setPaddingRelative(NativeScriptUi.dp(context, host.embedded() ? 16 : 0), NativeScriptUi.dp(context, 8),
                NativeScriptUi.dp(context, host.embedded() ? 16 : 0), NativeScriptUi.dp(context, host.embedded() ? 4 : 8));
        LinearLayout list = new LinearLayout(context); list.setOrientation(LinearLayout.VERTICAL);
        container.addView(list, new LinearLayout.LayoutParams(-1, -2));
        int cardBg = NativeUi.surface(context);
        class PanelRefresh implements Runnable {
            boolean fetching;
            View activeEditor;
            String previous = "";
            final Set<String> expanded = new HashSet<>();
            @Override public void run() {
                ui.main.removeCallbacks(this);
                if (!host.isShowing()) return;
                if (!ui.current(activity, tab, url)) { host.dismiss(); return; }
                if (fetching) return;
                ScriptEngine.Session candidate = contents == null ? null : engine.session(contents);
                ScriptEngine.Session session = candidate != null
                        && candidate.url.split("#", 2)[0].equals(url.split("#", 2)[0]) ? candidate : null;
                fetching = true;
                Consumer<JSONObject> received = snapshot -> {
                    fetching = false;
                    if (!host.isShowing()) return;
                    if (!ui.current(activity, tab, url)) { host.dismiss(); return; }
                    ui.attempt(context, () -> render(snapshot, session));
                    if (host.isShowing()) ui.main.postDelayed(this, 2500);
                };
                if (session == null || privateTab) received.accept(null);
                else engine.snapshot(session, received);
            }
            private void render(JSONObject snapshot, ScriptEngine.Session session) {
                // Keep the actual EditText and its selection/IME while the user types.
                if (activeEditor != null) return;
                List<ScriptStore.Entry> entries = new ArrayList<>();
                StringBuilder fingerprint = new StringBuilder().append(snapshot).append(ui.store.allowed("global"))
                        .append(ui.store.allowed("site:" + site)).append(session == null ? "" : session.failure);
                for (ScriptStore.Entry entry : ui.store.all()) {
                    boolean started = session != null && session.sources.containsKey(entry.id);
                    if (!entry.script.matches(url) && !started) continue;
                    entries.add(entry);
                    fingerprint.append(entry.id).append(entry.enabled).append(entry.updatedAt).append(entry.sourceUrl)
                            .append(entry.script.source.hashCode()).append(started)
                            .append(ui.store.excluded(entry.id, url));
                }
                String next = fingerprint.toString();
                if (next.equals(previous)) return;
                previous = next;
                int scrollY = host.scrollY();
                list.removeAllViews(); int running = 0;
                JSONArray states = snapshot == null ? null : snapshot.optJSONArray("scripts");
                for (int index = 0; index < entries.size(); index++) {
                    ScriptStore.Entry e = entries.get(index);
                    boolean started = session != null && session.sources.containsKey(e.id);
                    boolean sameSource = !started || e.script.source.equals(session.sources.get(e.id));
                    JSONObject state = null;
                    if (states != null) for (int i = 0; i < states.length(); i++) {
                        JSONObject candidate = states.optJSONObject(i);
                        if (candidate != null && e.id.equals(candidate.optString("id"))) state = candidate;
                    }
                    String status = session != null && session.failure != null ? session.failure : "尚未注入，请刷新页面";
                    String brief = session != null && session.failure != null ? "注入失败" : "待刷新";
                    if (state != null) {
                        String phase = state.optString("status");
                        if ("injected".equals(phase)) running++;
                        status = "injected".equals(phase) ? "已加载" : "error".equals(phase)
                                ? "脚本异常：" + state.optString("error") : "等待执行";
                        brief = "injected".equals(phase) ? "已加载" : "error".equals(phase) ? "异常" : "等待";
                    }
                    boolean excluded = ui.store.excluded(e.id, url)
                            || started && ui.store.excluded(e.id, session.initialUrl);
                    boolean frameRunnable = state != null && state.optBoolean("runnable");
                    boolean runnable = !privateTab && (frameRunnable || !excluded && ui.store.runnable(e, started ? session.initialUrl : url));
                    if (state != null && state.optInt("instances") > 1) status += " · " + state.optInt("instances") + " 个框架";
                    if (runnable && state != null && !e.script.matches(url)) status += " · 随当前文档继续运行";
                    if (!runnable) {
                        status = privateTab ? "无痕模式不运行" : !ui.store.allowed("global") ? "用户脚本总开关已关闭"
                                : !e.enabled ? "脚本已停用" : !ui.store.allowed("site:" + site) ? "本站已停用用户脚本"
                                : excluded ? "此脚本已被排除规则停用"
                                : !e.script.limitations.isEmpty() ? "暂不支持：" + String.join("、", e.script.limitations) : "已停用";
                        brief = privateTab ? "无痕停用" : !ui.store.allowed("global") || !e.enabled ? "已停用"
                                : !ui.store.allowed("site:" + site) ? "本站停用"
                                : excluded ? "已排除"
                                : !e.script.limitations.isEmpty() ? "不支持" : "已停用";
                        if (state != null) status += " · 刷新后停止";
                    }
                    if (!sameSource) { status = "源码已修改，请刷新页面"; brief = "待刷新"; }
                    LinearLayout entry = new LinearLayout(context); entry.setOrientation(LinearLayout.VERTICAL);
                    entry.setBackground(NativeUi.groupedItemShape(context, cardBg, index, entries.size()));
                    entry.setClipToOutline(true);
                    entry.setPaddingRelative(NativeScriptUi.dp(context, 16), 0, NativeScriptUi.dp(context, 12), 0);
                    LinearLayout.LayoutParams entryLp = new LinearLayout.LayoutParams(-1, -2);
                    entryLp.topMargin = NativeScriptUi.dp(context, index == 0 ? 0 : 2);
                    list.addView(entry, entryLp);
                    LinearLayout row = ui.actions(entry);
                    row.setMinimumHeight(NativeScriptUi.dp(context, 56));
                    LinearLayout trigger = ui.actions(row);
                    trigger.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                    trigger.setMinimumHeight(NativeScriptUi.dp(context, 56));
                    ImageView icon = ui.scriptIcon(trigger, 20);
                    LinearLayout.LayoutParams iconParams = (LinearLayout.LayoutParams) icon.getLayoutParams();
                    iconParams.gravity = Gravity.CENTER_VERTICAL; iconParams.topMargin = 0;
                    iconParams.setMarginEnd(NativeScriptUi.dp(context, 8));
                    ui.icons.bind(icon, e.script, e.sourceUrl);
                    TextView name = ui.text(trigger, e.script.name, 15);
                    name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                    name.setSingleLine(true); name.setEllipsize(TextUtils.TruncateAt.END);
                    name.setPadding(0, 0, NativeScriptUi.dp(context, 8), 0);
                    name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                    TextView statusView = ui.secondary(trigger, brief); statusView.setTextSize(12);
                    statusView.setSingleLine(true); statusView.setEllipsize(TextUtils.TruncateAt.END);
                    statusView.setMaxWidth(NativeScriptUi.dp(context, 64)); statusView.setPadding(0, 0, 0, 0);
                    ImageView disclosure = new ImageView(context);
                    ChromeUiIcon chevron = new ChromeUiIcon(context, "展开"); chevron.setTintList(statusView.getTextColors());
                    disclosure.setImageDrawable(chevron);
                    disclosure.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    LinearLayout.LayoutParams disclosureParams = new LinearLayout.LayoutParams(
                            NativeScriptUi.dp(context, 16), NativeScriptUi.dp(context, 16));
                    disclosureParams.setMarginStart(NativeScriptUi.dp(context, 4));
                    disclosureParams.setMarginEnd(NativeScriptUi.dp(context, 8));
                    trigger.addView(disclosure, disclosureParams);
                    ui.panelSwitch(row, "启用脚本 " + e.script.name, e.enabled, enabled -> {
                        ui.store.enable(e.id, enabled); changed.run();
                    });
                    LinearLayout rules = new LinearLayout(context); rules.setOrientation(LinearLayout.VERTICAL);
                    rules.setPadding(NativeScriptUi.dp(context, 8), 0, NativeScriptUi.dp(context, 8), NativeScriptUi.dp(context, 12));
                    entry.addView(rules, new LinearLayout.LayoutParams(-1, -2)); rules.setVisibility(View.GONE);
                    LinearLayout commands = new LinearLayout(context); commands.setOrientation(LinearLayout.VERTICAL);
                    commands.setPadding(NativeScriptUi.dp(context, 12), 0, NativeScriptUi.dp(context, 8), NativeScriptUi.dp(context, 8));
                    entry.addView(commands, new LinearLayout.LayoutParams(-1, -2));
                    if (!status.equals(brief)) {
                        TextView detail = ui.secondary(commands, status);
                        detail.setPadding(0, NativeScriptUi.dp(context, 4), 0, NativeScriptUi.dp(context, 8));
                    }
                    ScriptCommandLayout commandItems = new ScriptCommandLayout(context);
                    commands.addView(commandItems, new LinearLayout.LayoutParams(-1, -2));
                    int commandCount = 0;
                    if (runnable && sameSource && state != null && session != null) {
                        JSONArray menus = state.optJSONArray("menus");
                        if (menus != null) for (int i = 0; i < menus.length(); i++) {
                            JSONObject command = menus.optJSONObject(i); if (command == null) continue;
                            commandCount++;
                            TextView item = ui.text(commandItems, command.optString("title"), 14);
                            item.setPadding(NativeScriptUi.dp(context, 8), NativeScriptUi.dp(context, 8),
                                    NativeScriptUi.dp(context, 8), NativeScriptUi.dp(context, 8));
                            item.setMinHeight(NativeScriptUi.dp(context, 48)); item.setGravity(Gravity.CENTER_VERTICAL);
                            item.setMinWidth(NativeScriptUi.dp(context, 48));
                            item.setLayoutParams(new ViewGroup.LayoutParams(-2, -2));
                            ChromeUiIcon arrow = new ChromeUiIcon(context, "命令");
                            arrow.setTintList(item.getTextColors());
                            arrow.setBounds(0, 0, NativeScriptUi.dp(context, 18), NativeScriptUi.dp(context, 18));
                            item.setCompoundDrawablesRelative(arrow, null, null, null);
                            item.setCompoundDrawablePadding(NativeScriptUi.dp(context, 12));
                            ui.icons.bind(item, command.optString("icon"), arrow);
                            String hint = command.optString("hint");
                            item.setTooltipText(hint.isEmpty() ? command.optString("title") : hint);
                            if (!hint.isEmpty()) item.setContentDescription(command.optString("title") + "，" + hint);
                            ui.selectable(item);
                            item.setOnClickListener(view -> ui.attempt(context, () -> {
                                if (!ui.current(activity, tab, url)) { host.dismiss(); return; }
                                engine.command(session, e.id, command.optString("id"), command.optString("frame"), ok -> {
                                    if (ok) {
                                        if (command.optBoolean("autoClose", true)) host.dismiss();
                                        else run();
                                    } else ui.toast(context, Vi.t("命令未执行：页面已变化、脚本已停用或回调异常"));
                                });
                            }));
                        }
                    }
                    if (commandCount == 0) ui.secondary(commands, runnable && sameSource && state != null
                            ? "此脚本未注册命令" : "当前没有可用命令");
                    String description = e.script.name + "，" + status + "，" + commandCount + " 个命令";
                    Runnable showCommands = () -> {
                        boolean open = expanded.contains(e.id);
                        commands.setVisibility(open ? View.VISIBLE : View.GONE);
                        disclosure.setRotation(open ? 180 : 0);
                        trigger.setContentDescription(description + (open ? "，收起命令" : "，展开命令"));
                    };
                    if (!site.isEmpty()) trigger.setOnLongClickListener(view -> {
                        ui.attempt(context, () -> {
                            if (!ui.current(activity, tab, url)) { host.dismiss(); return; }
                            if (activeEditor == rules) return;
                            if (activeEditor != null) { ui.hideKeyboard(activeEditor); activeEditor.setVisibility(View.GONE); }
                            activeEditor = rules;
                            boolean restoreCommands = expanded.contains(e.id);
                            expanded.remove(e.id); showCommands.run();
                            rules.removeAllViews(); rules.setVisibility(View.VISIBLE);
                            Runnable close = () -> {
                                ui.hideKeyboard(rules); rules.setVisibility(View.GONE); activeEditor = null;
                                if (restoreCommands) expanded.add(e.id);
                                showCommands.run(); previous = ""; run();
                            };
                            EditText input = exclusionEditor(ui, rules, e.id, url, changed, close);
                            input.requestFocus();
                            input.post(() -> input.requestRectangleOnScreen(new android.graphics.Rect(0, 0, input.getWidth(), input.getHeight())));
                        });
                        // View performs the standard long-press haptic after this gesture is consumed.
                        return true;
                    });
                    if (!site.isEmpty()) trigger.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                        @Override public void onInitializeAccessibilityNodeInfo(View hostView,
                                android.view.accessibility.AccessibilityNodeInfo info) {
                            super.onInitializeAccessibilityNodeInfo(hostView, info);
                            info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                                    android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK, "排除"));
                        }
                    });
                    ui.selectable(trigger);
                    trigger.setOnClickListener(view -> {
                        if (activeEditor == rules) {
                            ui.hideKeyboard(rules); rules.setVisibility(View.GONE); activeEditor = null; previous = "";
                        }
                        if (!expanded.remove(e.id)) expanded.add(e.id);
                        showCommands.run();
                    });
                    showCommands.run();
                }
                summary.setText(entries.isEmpty() ? "当前网址没有匹配的脚本" : "匹配脚本 " + entries.size() + " · 已加载 " + running);
                if (!ui.store.allowed("global")) summary.append(" · 总开关已关闭");
                if (host.embedded()) {
                    summary.setPaddingRelative(NativeScriptUi.dp(context, 16), NativeScriptUi.dp(context, 8),
                            NativeScriptUi.dp(context, 16), NativeScriptUi.dp(context, entries.isEmpty() ? 2 : 8));
                }
                host.scrollTo(scrollY);
            }
        }
        PanelRefresh refresh = new PanelRefresh(); request[0] = refresh;
        return new NativeScriptUi.PanelSession(refresh, () -> ui.main.removeCallbacks(refresh));
    }

    static void editExclusion(NativeScriptUi ui, Activity activity, String id, String previous, Runnable saved) {
        String title = previous == null ? "添加排除规则" : "编辑排除规则";
        Dialog dialog = ui.dialog(activity, title, false);
        dialog.setCanceledOnTouchOutside(false);
        Context ctx = dialog.getContext();
        LinearLayout layout = NativeUi.dialogContainer(ctx);
        layout.addView(NativeUi.dialogTitle(ctx, title, false), new LinearLayout.LayoutParams(-1, -2));
        TextView hint = NativeUi.dialogBody(ctx, Vi.t("匹配的网页将跳过运行此脚本，保存后刷新网页生效"), false);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(-1, -2);
        hintLp.topMargin = NativeScriptUi.dp(ctx, 4);
        layout.addView(hint, hintLp);

        final NativeUi.OutlinedField[] fieldRef = new NativeUi.OutlinedField[1];
        NativeUi.OutlinedField field = ui.material.outlinedField(
                ctx,
                "排除规则",
                "*://example.com/* 或 /regex/",
                "支持 URL 通配规则，或 /正则表达式/（不区分大小写）",
                true,
                "粘贴",
                () -> NativeUi.pasteToField(activity, fieldRef[0], false));
        fieldRef[0] = field;
        EditText input = field.input;
        input.setSelectAllOnFocus(false);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setText(previous == null ? "" : previous);
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(-1, -2);
        inputLp.topMargin = NativeScriptUi.dp(ctx, 16);
        layout.addView(field.root, inputLp);

        Runnable save = () -> {
            try {
                ui.store.replaceExclusion(id, previous, input.getText().toString());
            } catch (RuntimeException failure) {
                field.setError(failure.getMessage()); input.requestFocus(); return;
            }
            ui.hideKeyboard(input); dialog.dismiss(); saved.run();
        };
        LinearLayout buttons = ui.actions(layout);
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        ((LinearLayout.LayoutParams) buttons.getLayoutParams()).topMargin = NativeScriptUi.dp(ctx, 20);
        Button cancel = ui.material.tonalButton(ctx); cancel.setText(Vi.t("取消"));
        cancel.setOnClickListener(v -> { ui.hideKeyboard(input); dialog.dismiss(); });
        buttons.addView(cancel, new LinearLayout.LayoutParams(-2, -2));
        Button saveBtn = ui.material.button(ctx, true); saveBtn.setText(previous == null ? "添加" : "保存");
        saveBtn.setOnClickListener(v -> save.run());
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(-2, -2);
        saveLp.setMarginStart(NativeScriptUi.dp(ctx, 8));
        buttons.addView(saveBtn, saveLp);
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            save.run(); return true;
        });
        NativeUi.presentDialog(activity, dialog, layout, 420);
        input.requestFocus(); input.setSelection(input.length());
    }

    static void exclusionRules(NativeScriptUi ui, LinearLayout parent, String id, Consumer<String> edit, Runnable changed) {
        Context context = parent.getContext();
        List<String> rules = ui.store.exclusions(id).rules;
        List<String> legacy = ui.store.legacyExcludedSites(id);
        if (rules.isEmpty() && legacy.isEmpty()) ui.secondary(parent, "暂无自定义排除规则");
        for (String rule : rules) {
            LinearLayout row = ui.actions(parent);
            TextView text = ui.text(row, rule, 13); text.setMaxLines(2); text.setEllipsize(TextUtils.TruncateAt.END);
            text.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            text.setMinHeight(NativeScriptUi.dp(context, 48)); text.setGravity(Gravity.CENTER_VERTICAL);
            text.setTooltipText(rule); text.setContentDescription("编辑排除规则 " + rule); ui.selectable(text);
            text.setOnClickListener(view -> ui.attempt(context, () -> edit.accept(rule)));
            ui.iconAction(row, "删除", "删除排除规则 " + rule, () -> {
                ui.store.removeExclusion(id, rule); changed.run();
            });
        }
        for (String host : legacy) {
            LinearLayout row = ui.actions(parent);
            TextView text = ui.text(row, host + " · 旧版整站排除", 13);
            text.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            ui.iconAction(row, "删除", "取消旧版排除 " + host, () -> {
                ui.store.policy("script:" + id + ":" + host, true); changed.run();
            });
        }
    }

    /** Shared native editor; opening it never changes a rule. Shortcut buttons save immediately. */
    private static EditText exclusionEditor(NativeScriptUi ui, LinearLayout parent, String id, String url,
            Runnable saved, Runnable cancelled) {
        Context context = parent.getContext();
        TextView label = ui.text(parent, "排除规则", 14); label.setAccessibilityHeading(true);
        ui.secondary(parent, url == null ? "输入地址、路径或 /正则表达式/，刷新网页后生效"
                : "选择站点范围或编辑路径，刷新网页后生效");
        LinearLayout shortcuts = ui.actions(parent);
        NativeUi.OutlinedField field = ui.material.outlinedField(
                context, "自定义规则", "*://example.com/* 或 /regex/", "", true, null, null);
        EditText input = field.input;
        input.setTextSize(14);
        input.setSelectAllOnFocus(false);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        LinearLayout.LayoutParams fieldLp = new LinearLayout.LayoutParams(-1, -2);
        fieldLp.topMargin = NativeScriptUi.dp(context, 8);
        parent.addView(field.root, fieldLp);
        LinearLayout list = new LinearLayout(context); list.setOrientation(LinearLayout.VERTICAL);
        class RuleEditor {
            String editing;
            Button submit;
            void reset() {
                editing = null; input.setText(""); field.setError(null); submit.setText(Vi.t("添加"));
            }
            void edit(String rule) {
                editing = rule; input.setText(rule); field.setError(null); submit.setText(Vi.t("保存修改"));
                input.requestFocus(); input.setSelection(input.length());
                input.post(() -> input.requestRectangleOnScreen(
                        new android.graphics.Rect(0, 0, input.getWidth(), input.getHeight())));
            }
            void refresh() {
                list.removeAllViews();
                if (ui.store.exclusions(id).rules.isEmpty() && ui.store.legacyExcludedSites(id).isEmpty()) return;
                ui.secondary(list, "已保存 · 点击规则编辑");
                exclusionRules(ui, list, id, this::edit, () -> {
                    if (editing != null && !ui.store.exclusions(id).rules.contains(editing)) reset();
                    refresh(); saved.run();
                });
            }
            void save(String value) {
                try { ui.store.replaceExclusion(id, editing, value); }
                catch (RuntimeException failure) {
                    field.setError(failure.getMessage()); input.requestFocus(); return;
                }
                ui.hideKeyboard(input); reset(); refresh(); saved.run();
            }
        }
        RuleEditor editor = new RuleEditor();
        if (url != null) {
            try { input.setText(ScriptExclusions.defaultRule(url)); }
            catch (IllegalArgumentException invalid) { field.setError(Vi.t("当前网址过长或格式特殊，请填写需要排除的路径")); }
            String host = UserScript.site(url), domain = ScriptDomains.registrable(host);
            List<String> hosts = new ArrayList<>(); hosts.add(host);
            if (!domain.isEmpty()) hosts.add("*." + domain);
            for (String target : hosts) {
                Button shortcut = ui.material.button(context);
                shortcut.setText(target); shortcut.setTextSize(12); shortcut.setAllCaps(false);
                shortcut.setMaxLines(2); shortcut.setEllipsize(TextUtils.TruncateAt.END);
                shortcut.setMinWidth(0); shortcut.setMinimumWidth(0);
                shortcut.setMinHeight(NativeScriptUi.dp(context, 48));
                shortcut.setPadding(NativeScriptUi.dp(context, 10), NativeScriptUi.dp(context, 6),
                        NativeScriptUi.dp(context, 10), NativeScriptUi.dp(context, 6));
                String rule = "*://" + target + "/*";
                shortcut.setContentDescription("排除 " + rule); shortcut.setTooltipText(rule);
                shortcut.setOnClickListener(view -> editor.save(rule));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
                params.setMarginEnd(NativeScriptUi.dp(context, 4)); shortcuts.addView(shortcut, params);
            }
        } else shortcuts.setVisibility(View.GONE);
        LinearLayout buttons = ui.actions(parent);
        editor.submit = ui.button(buttons, "添加", true, () -> editor.save(input.getText().toString()));
        ui.button(buttons, "关闭", () -> { ui.hideKeyboard(input); cancelled.run(); });
        input.setOnEditorActionListener((view, action, event) -> {
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                editor.save(input.getText().toString()); return true;
            }
            return false;
        });
        parent.addView(list, new LinearLayout.LayoutParams(-1, -2)); editor.refresh();
        return input;
    }
}
