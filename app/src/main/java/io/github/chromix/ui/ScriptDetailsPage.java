// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.ui;




import io.github.chromix.Vi;
import io.github.chromix.script.ScriptDetails;
import io.github.chromix.script.ScriptStore;
import io.github.chromix.script.UserScript;
import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.ref.WeakReference;

/** M3 Expressive script details page extracted from NativeScriptUi. */
final class ScriptDetailsPage {
    final View root;
    private final NativeScriptUi ui;

    ScriptDetailsPage(NativeScriptUi ui, ChromeSettingsPages.Page page) {
        this.ui = ui;
        Activity activity = page.activity;
        Context context = NativeUi.settingsContext(activity);

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setFocusableInTouchMode(true);
        scroll.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        scroll.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        scroll.setVerticalScrollbarPosition(View.SCROLLBAR_POSITION_RIGHT);
        scroll.setBackgroundColor(NativeUi.surface(context));

        LinearLayout contents = ui.column(context);
        scroll.addView(contents);

        // 1. Heading card (icon, title, author, description, Edit / Export)
        LinearLayout heading = ui.detailGroup(contents);
        LinearLayout titleRow = ui.actions(heading);
        ImageView icon = ui.scriptIcon(titleRow, 40);
        LinearLayout titleLabels = ui.column(context);
        titleLabels.setPadding(0, 0, 0, 0);
        titleRow.addView(titleLabels, new LinearLayout.LayoutParams(0, -2, 1));
        TextView name = ui.text(titleLabels, "", 18);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        TextView authorName = ui.secondary(titleLabels, "");
        ui.iconAction(titleRow, "编辑", "编辑脚本", () -> {
            ScriptStore.Entry entry = detailEntry(page);
            ui.openEditor(activity, entry, entry.script.source);
        });
        ui.iconAction(titleRow, "导出", "导出脚本", () ->
                ui.export(activity, detailEntry(page).script.source, "userscript.user.js", "text/javascript"));
        TextView description = ui.secondary(heading, "");
        description.setLineSpacing(0f, 1.35f);
        heading.setPadding(NativeUi.dp(context, 16), NativeUi.dp(context, 14),
                NativeUi.dp(context, 16), NativeUi.dp(context, 14));

        // 2. Version & Size
        LinearLayout info = ui.detailGroup(contents);
        TextView versionRow = detailRow(info, "版本", null);
        TextView updated = ui.secondary((LinearLayout) versionRow.getParent(), "");
        updated.setTextSize(12);
        updated.setPadding(0, NativeUi.dp(context, 2), 0, 0);
        TextView size = detailRow(info, "大小", null);

        // 3. Related Links
        LinearLayout related = ui.detailGroup(contents);
        related.setPadding(NativeUi.dp(context, 16), NativeUi.dp(context, 8),
                NativeUi.dp(context, 16), NativeUi.dp(context, 4));
        ui.text(related, "相关链接", 14);
        LinearLayout links = ui.column(context);
        links.setPadding(0, 0, 0, 0);
        related.addView(links);

        // 4. Custom Exclusions
        LinearLayout exclusions = ui.detailGroup(contents);
        exclusions.setPadding(NativeUi.dp(context, 16), NativeUi.dp(context, 4),
                NativeUi.dp(context, 8), NativeUi.dp(context, 12));
        LinearLayout exclusionHeader = ui.actions(exclusions);
        TextView exclusionCount = ui.text(exclusionHeader, "自定义排除规则", 14);
        exclusionCount.setAccessibilityHeading(true);
        exclusionCount.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        Runnable exclusionsChanged = () -> {
            page.refresh.run();
            NativeUi.snackbar(scroll, Vi.t("已保存，刷新网页后生效"), null, null);
        };
        ui.iconAction(exclusionHeader, "添加", "添加排除规则", () ->
                ui.editExclusion(activity, detailEntry(page).id, null, exclusionsChanged));
        ui.secondary(exclusions, "点击规则编辑，修改后刷新网页生效");
        LinearLayout exclusionList = new LinearLayout(context);
        exclusionList.setOrientation(LinearLayout.VERTICAL);
        exclusions.addView(exclusionList);

        // 5. Scope (Sites & Features)
        LinearLayout scope = ui.detailGroup(contents);
        TextView sites = detailRow(scope, "站点", null);
        TextView features = detailRow(scope, "特性", null);

        // 6. Update / Download URLs
        LinearLayout metadata = ui.detailGroup(contents);

        // 7. Script Permissions (GM_cookie HttpOnly)
        LinearLayout permissions = ui.detailGroup(contents);
        permissions.setPadding(NativeUi.dp(context, 16), NativeUi.dp(context, 8),
                NativeUi.dp(context, 12), NativeUi.dp(context, 12));
        ui.text(permissions, "脚本权限", 14);
        LinearLayout permissionRow = new LinearLayout(context);
        permissionRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView permissionLabel = ui.text(permissionRow, "允许此脚本访问 HttpOnly Cookie", 16);
        permissionLabel.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        CompoundButton httpOnly = ui.material.toggle(context);
        httpOnly.setContentDescription(Vi.t("允许此脚本访问 HttpOnly Cookie"));
        httpOnly.setMinHeight(NativeUi.dp(context, 48));
        permissionRow.addView(httpOnly);
        permissions.addView(permissionRow);
        TextView permissionHint = ui.secondary(permissions, "");
        permissionRow.setOnClickListener(view -> httpOnly.toggle());
        CompoundButton.OnCheckedChangeListener permissionChange = (view, enabled) -> {
            try {
                ScriptStore.Entry entry = detailEntry(page);
                ui.store.policy(ScriptStore.cookiePermission(entry.id), enabled);
            } catch (RuntimeException failure) {
                NativeUi.snackbar(scroll, Vi.t("设置保存失败"), null, null);
            }
            page.refresh.run();
        };

        page.refresh = () -> {
            ScriptStore.Entry entry = ui.store.find(page.args.getString("scriptId"));
            if (entry == null) {
                page.finish();
                return;
            }
            UserScript script = entry.script;
            permissions.setVisibility(script.values("grant").contains("GM_cookie")
                    || script.values("grant").contains("GM.cookie") ? View.VISIBLE : View.GONE);
            httpOnly.setOnCheckedChangeListener(null);
            httpOnly.setChecked(ui.store.optedIn(ScriptStore.cookiePermission(entry.id)));
            httpOnly.setOnCheckedChangeListener(permissionChange);
            permissionHint.setText(ui.store.optedIn(ScriptStore.COOKIE_HTTP_ONLY)
                    ? "允许读取和创建脚本匹配网站的 HttpOnly Cookie，后续调用生效。"
                    : "HttpOnly 权限总开关已关闭；请到模块设置 → 脚本设置中允许。");
            name.setText(script.name);
            ui.icons.bind(icon, script, entry.sourceUrl);
            links.removeAllViews();
            ui.scriptLinks(links, entry);
            related.setVisibility(links.getChildCount() == 0 ? View.GONE : View.VISIBLE);
            String author = String.join("、", script.values("author"));
            authorName.setText(author);
            authorName.setVisibility(author.isEmpty() ? View.GONE : View.VISIBLE);
            description.setText(script.description);
            description.setVisibility(description.length() == 0 ? View.GONE : View.VISIBLE);
            versionRow.setText(ui.version(script));
            size.setText(ScriptDetails.size(script));
            sites.setText(ScriptDetails.sites(script));
            features.setText(ScriptDetails.features(script));
            exclusionCount.setText("自定义排除规则 · "
                    + (ui.store.exclusions(entry.id).rules.size() + ui.store.legacyExcludedSites(entry.id).size()));
            exclusionList.removeAllViews();
            ui.exclusionRules(exclusionList, entry.id,
                    rule -> ui.editExclusion(activity, entry.id, rule, exclusionsChanged), exclusionsChanged);
            updated.setText("更新于 " + ui.updatedDate(entry.updatedAt));
            updated.setContentDescription("本地源码更新时间：" + ui.updatedDate(entry.updatedAt));
            metadata.removeAllViews();
            for (String[] field : new String[][]{{"updateURL", "检查更新地址"}, {"downloadURL", "下载更新地址"}}) {
                String value = String.join("\n", script.values(field[0]));
                if (!value.isEmpty()) {
                    TextView url = detailRow(metadata, field[1], null);
                    url.setText(value.startsWith("data:") ? "内嵌图片（data URL）" : value);
                    url.setTextIsSelectable(true);
                    url.setFocusable(false);
                    url.setFocusableInTouchMode(false);
                }
            }
            metadata.setVisibility(metadata.getChildCount() == 0 ? View.GONE : View.VISIBLE);
        };

        ui.updateObservers.add(new WeakReference<>(page));
        page.saveState = () -> page.args.putInt("scrollY", scroll.getScrollY());
        scroll.post(() -> scroll.scrollTo(0, page.args.getInt("scrollY", 0)));
        page.refresh.run();
        scroll.requestFocus();
        this.root = NativeScriptUi.settingsFrame(context, scroll, (left, right) ->
                contents.setPadding(left, NativeUi.dp(context, 8), right, NativeUi.dp(context, 16)));
    }

    private ScriptStore.Entry detailEntry(ChromeSettingsPages.Page page) {
        ScriptStore.Entry entry = ui.store.find(page.args.getString("scriptId"));
        if (entry == null) throw new IllegalStateException("脚本已删除");
        return entry;
    }

    private TextView detailRow(LinearLayout group, String label, Runnable action) {
        Context context = group.getContext();
        if (group.getChildCount() > 0) {
            View divider = new View(context);
            divider.setBackgroundColor(NativeUi.surface(context));
            group.addView(divider, new LinearLayout.LayoutParams(-1, NativeUi.dp(context, 2)));
        }
        LinearLayout row = ui.column(context);
        row.setPadding(NativeUi.dp(context, 16), NativeUi.dp(context, 12),
                NativeUi.dp(context, 16), NativeUi.dp(context, 12));
        ui.text(row, label, 16);
        TextView value = ui.secondary(row, "");
        value.setTextSize(14);
        if (action != null) {
            NativeUi.selectable(row);
            row.setOnClickListener(view -> ui.attempt(context, action));
        }
        group.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return value;
    }
}
