package io.github.chromix;



import io.github.chromix.ui.AboutPage;
import io.github.chromix.ui.NativeUi;
import io.github.chromix.core.ChromixPolicy;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.libxposed.service.HookedTarget;
import io.github.libxposed.service.XposedService;

public final class MainActivity extends Activity {
    enum HeroAction { NONE, ACTIVATE_MODULE, REQUEST_SCOPE, OPEN_CHROME }

    private static final String[] LSPOSED_PACKAGES = {
            "org.lsposed.manager",
            "io.github.lsposed.manager"
    };

    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private final Runnable refresh = this::refresh;
    private int generation;
    private HomeApplication app;
    private LinearLayout statusCard;
    private StatusBadgeView statusBadge;
    private TextView status, statusDetail;
    private Button openChromeBtn;
    private TextView chromeValue, chromeSub, frameworkValue, frameworkSub;
    private CompoundButton hideIconToggle;
    private boolean bindingHideIcon;
    private HeroAction heroAction = HeroAction.NONE;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        app = (HomeApplication) getApplication();

        int bg = getColor(R.color.home_background);
        int panel = getColor(R.color.home_panel);
        int accent = getColor(R.color.home_accent);
        int textPrimary = NativeUi.color(this, android.R.attr.textColorPrimary);
        int textSecondary = NativeUi.color(this, android.R.attr.textColorSecondary);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(bg);
        scroll.setFillViewport(true);
        NativeUi.applySystemBarInsets(scroll);
        LinearLayout page = column();
        page.setPadding(dp(20), dp(24), dp(20), dp(32));
        FrameLayout.LayoutParams pageLp = new FrameLayout.LayoutParams(
                NativeUi.readableWidth(this, 600), ViewGroup.LayoutParams.WRAP_CONTENT);
        pageLp.gravity = Gravity.CENTER_HORIZONTAL;
        scroll.addView(page, pageLp);

        LinearLayout titleBar = new LinearLayout(this);
        titleBar.setOrientation(LinearLayout.HORIZONTAL);
        titleBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams titleBarLp = matchWrap();
        titleBarLp.setMarginStart(dp(2));
        page.addView(titleBar, titleBarLp);

        ImageView brandIcon = new ImageView(this);
        try { brandIcon.setImageDrawable(getPackageManager().getApplicationIcon(BuildConfig.APPLICATION_ID)); }
        catch (Exception ignored) { }
        brandIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        brandIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams brandIconLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        brandIconLp.setMarginEnd(dp(12));
        titleBar.addView(brandIcon, brandIconLp);

        TextView heading = text("chromix", 28, false);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heading.setAccessibilityHeading(true);
        titleBar.addView(heading, matchWrap());

        // 1. Status hero card with circular vector status badge + explicit Filled CTA button.
        statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setPadding(dp(18), dp(20), dp(18), dp(18));
        statusCard.setBackground(AboutPage.heroCardBackground(this, panel, accent, NativeUi.dark(this), 24));
        statusCard.setClipToOutline(true);
        page.addView(statusCard, below(20));

        LinearLayout heroTop = new LinearLayout(this);
        heroTop.setOrientation(LinearLayout.HORIZONTAL);
        heroTop.setGravity(Gravity.CENTER_VERTICAL);
        statusCard.addView(heroTop, matchWrap());

        statusBadge = new StatusBadgeView(this);
        statusBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(46), dp(46));
        badgeLp.setMarginEnd(dp(16));
        heroTop.addView(statusBadge, badgeLp);

        LinearLayout summary = column();
        heroTop.addView(summary, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        status = text("正在检测", 19, false);
        status.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        status.setTextColor(getColor(R.color.home_on_status));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        summary.addView(status, matchWrap());

        statusDetail = text("正在连接 Xposed 框架…", 13.5f, false);
        statusDetail.setTextColor(getColor(R.color.home_on_status));
        statusDetail.setAlpha(0.86f);
        summary.addView(statusDetail, below(3));

        NativeUi nativeUi = new NativeUi();
        openChromeBtn = nativeUi.button(this, true);
        openChromeBtn.setText("打开 Chrome");
        openChromeBtn.setVisibility(View.GONE);
        openChromeBtn.setOnClickListener(v -> performHeroAction());
        statusCard.addView(openChromeBtn, below(16));

        // 2. Environment 2x2 Bento grid
        page.addView(sectionHeader("运行环境", accent), sectionParams());

        LinearLayout row1 = horizontalRow();
        String channel = BuildConfig.DEBUG ? "测试版" : "正式版";
        row1.addView(bentoTile(panel, "模块", BuildConfig.VERSION_NAME, channel + " · " + BuildConfig.VERSION_CODE),
                bentoParams(true));
        TileRefs chromeTile = bentoTileRefs(panel, "Chrome", "读取中", "目标宿主");
        chromeValue = chromeTile.value;
        chromeSub = chromeTile.sub;
        row1.addView(chromeTile.card, bentoParams(false));
        page.addView(row1, matchWrap());

        LinearLayout row2 = horizontalRow();
        TileRefs xposedTile = bentoTileRefs(panel, "Xposed", "—", "API —");
        frameworkValue = xposedTile.value;
        frameworkSub = xposedTile.sub;
        row2.addView(xposedTile.card, bentoParams(true));
        row2.addView(bentoTile(panel, "Android", "Android " + Build.VERSION.RELEASE, "API " + Build.VERSION.SDK_INT),
                bentoParams(false));
        page.addView(row2, below(10));

        // 3. M3 Expressive grouped Settings list (Hide launcher icon + About chromix)
        page.addView(sectionHeader("设置", accent), sectionParams());

        LinearLayout settings = column();
        page.addView(settings, matchWrap());

        LinearLayout hideRow = new LinearLayout(this);
        hideRow.setOrientation(LinearLayout.HORIZONTAL);
        hideRow.setGravity(Gravity.CENTER_VERTICAL);
        hideRow.setMinimumHeight(dp(64));
        hideRow.setPadding(dp(18), dp(14), dp(16), dp(14));
        hideRow.setBackground(NativeUi.groupedItemShape(this, panel, 0, 2));
        hideRow.setClipToOutline(true);
        hideRow.setClickable(true);
        hideRow.setFocusable(true);
        NativeUi.selectable(hideRow, 0);
        settings.addView(hideRow, matchWrap());

        LinearLayout hideLabels = column();
        hideRow.addView(hideLabels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        hideLabels.addView(text("隐藏桌面图标", 16, false), matchWrap());
        TextView hideHint = text("隐藏后仍可在 LSPosed 管理器中打开", 13, true);
        hideLabels.addView(hideHint, below(2));

        hideIconToggle = nativeUi.toggle(this);
        hideIconToggle.setContentDescription("隐藏桌面图标");
        hideIconToggle.setOnCheckedChangeListener((button, checked) -> {
            if (bindingHideIcon) return;
            boolean actual = setLauncherHidden(checked);
            if (actual != checked) {
                bindingHideIcon = true;
                try { hideIconToggle.setChecked(actual); } finally { bindingHideIcon = false; }
            }
            NativeUi.snackbar(scroll, actual ? "已隐藏桌面图标" : "已显示桌面图标", null, null);
        });
        hideRow.setOnClickListener(v -> hideIconToggle.toggle());
        LinearLayout.LayoutParams switchParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        switchParams.setMarginStart(dp(12));
        hideRow.addView(hideIconToggle, switchParams);
        syncHideIconToggle();

        LinearLayout aboutRow = new LinearLayout(this);
        aboutRow.setOrientation(LinearLayout.HORIZONTAL);
        aboutRow.setGravity(Gravity.CENTER_VERTICAL);
        aboutRow.setMinimumHeight(dp(58));
        aboutRow.setPadding(dp(18), dp(14), dp(16), dp(14));
        aboutRow.setBackground(NativeUi.groupedItemShape(this, panel, 1, 2));
        aboutRow.setClipToOutline(true);
        aboutRow.setClickable(true);
        aboutRow.setFocusable(true);
        NativeUi.selectable(aboutRow, 0);
        aboutRow.setOnClickListener(v -> startActivity(new Intent(this, AboutActivity.class)));

        TextView aboutLabel = new TextView(this);
        aboutLabel.setText("关于 chromix");
        aboutLabel.setTextSize(16);
        aboutLabel.setTextColor(textPrimary);
        aboutRow.addView(aboutLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View chevron = AboutPage.chevronView(this, textSecondary);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams chevLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        chevLp.setMarginStart(dp(10));
        aboutRow.addView(chevron, chevLp);
        settings.addView(aboutRow, below(2));

        applyStatusTone(2);
        setContentView(scroll);
    }

    @Override protected void onResume() {
        super.onResume();
        syncHideIconToggle();
        app.onFrameworkChanged = refresh;
        refresh();
    }

    @Override protected void onPause() {
        if (app.onFrameworkChanged == refresh) app.onFrameworkChanged = null;
        status.removeCallbacks(refresh);
        generation++;
        super.onPause();
    }

    @Override protected void onDestroy() {
        reader.shutdownNow();
        super.onDestroy();
    }

    private void refresh() {
        status.removeCallbacks(refresh);
        int request = ++generation;
        XposedService service = app.framework;
        reader.execute(() -> {
            String browser;
            boolean chromeInstalled;
            try {
                browser = getPackageManager().getPackageInfo(ChromixPolicy.PACKAGE, 0).versionName;
                chromeInstalled = true;
            } catch (PackageManager.NameNotFoundException e) {
                browser = "未安装";
                chromeInstalled = false;
            }
            String name = "未连接", level = "API —";
            String headline = "模块未激活";
            String detail = "请在 LSPosed 管理器中激活模块并勾选 Chrome";
            int tone = 0; // 0 = inactive (red), 1 = warning (amber), 2 = active & ready (green/accent)
            HeroAction nextAction = HeroAction.ACTIVATE_MODULE;
            long bindGraceRemainingMs = 0L;
            if (service != null) {
                try {
                    name = service.getFrameworkName() + " " + service.getFrameworkVersion();
                    level = "API " + service.getApiVersion();
                    headline = "模块已激活";
                    ChromeStatus chromeStatus = chromeStatus(service);
                    detail = chromeStatus.detail;
                    tone = chromeStatus.tone;
                    nextAction = resolveHeroAction(true, chromeInstalled, chromeStatus.hasScope);
                } catch (RuntimeException unavailable) {
                    headline = "模块状态异常";
                    detail = "Xposed 服务暂不可用";
                    tone = 1;
                    nextAction = HeroAction.ACTIVATE_MODULE;
                }
            } else if (!app.everBound) {
                long elapsed = android.os.SystemClock.elapsedRealtime() - app.startedAt;
                if (elapsed < 800L) {
                    bindGraceRemainingMs = Math.max(100L, 800L - elapsed);
                    name = "检测中";
                    headline = "正在检测";
                    detail = "正在连接 Xposed 框架…";
                    tone = 2;
                    nextAction = HeroAction.NONE;
                }
            }
            String version = browser, chromeHint = chromeInstalled ? "目标宿主" : "请先安装 Chrome";
            String frameworkName = name, apiLabel = level;
            String currentHeadline = headline, currentDetail = detail;
            int currentTone = tone;
            long nextDelayMs = bindGraceRemainingMs > 0L ? bindGraceRemainingMs : (service != null ? 5000L : 2000L);
            HeroAction finalAction = nextAction;
            runOnUiThread(() -> {
                if (generation != request) return;
                chromeValue.setText(version);
                chromeSub.setText(chromeHint);
                frameworkValue.setText(frameworkName);
                frameworkSub.setText(apiLabel);
                if (!currentHeadline.contentEquals(status.getText())) status.setText(currentHeadline);
                if (!currentDetail.contentEquals(statusDetail.getText())) statusDetail.setText(currentDetail);
                heroAction = finalAction;
                updateHeroButton(finalAction);
                applyStatusTone(currentTone);
                status.postDelayed(refresh, nextDelayMs);
            });
        });
    }

    static HeroAction resolveHeroAction(boolean serviceBound, boolean chromeInstalled, boolean hasScope) {
        if (!serviceBound) return HeroAction.ACTIVATE_MODULE;
        if (!chromeInstalled) return HeroAction.NONE;
        return hasScope ? HeroAction.OPEN_CHROME : HeroAction.REQUEST_SCOPE;
    }

    static String moduleDeepLink(String packageName, int uid) {
        int userId = Math.max(0, uid / 100000);
        return "module://" + packageName + ":" + userId;
    }

    private void updateHeroButton(HeroAction action) {
        switch (action) {
            case ACTIVATE_MODULE -> {
                openChromeBtn.setText("前往 LSPosed 激活");
                openChromeBtn.setVisibility(View.VISIBLE);
            }
            case REQUEST_SCOPE -> {
                openChromeBtn.setText("前往 LSPosed 勾选作用域");
                openChromeBtn.setVisibility(View.VISIBLE);
            }
            case OPEN_CHROME -> {
                openChromeBtn.setText("打开 Chrome");
                openChromeBtn.setVisibility(View.VISIBLE);
            }
            case NONE -> openChromeBtn.setVisibility(View.GONE);
        }
    }

    private void performHeroAction() {
        switch (heroAction) {
            case OPEN_CHROME -> openChrome();
            case ACTIVATE_MODULE -> {
                if (!openLsposedModulePage()) {
                    NativeUi.snackbar(openChromeBtn,
                            "未检测到独立 LSPosed 管理器，请从通知栏或 Root 管理器打开 LSPosed 并激活 chromix",
                            null, null);
                }
            }
            case REQUEST_SCOPE -> {
                if (openLsposedModulePage()) return;
                XposedService service = app.framework;
                if (service != null && requestChromeScope(service)) return;
                NativeUi.snackbar(openChromeBtn,
                        "未检测到独立 LSPosed 管理器，请从通知栏或 Root 管理器打开 LSPosed 并勾选 Chrome",
                        null, null);
            }
            case NONE -> { }
        }
    }

    private boolean openLsposedModulePage() {
        PackageManager pm = getPackageManager();
        Uri moduleUri = Uri.parse(moduleDeepLink(BuildConfig.APPLICATION_ID, Process.myUid()));
        List<Intent> candidates = new ArrayList<>();

        Intent viewModule = new Intent(Intent.ACTION_VIEW, moduleUri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        android.content.pm.ResolveInfo resolved = pm.resolveActivity(viewModule, PackageManager.MATCH_DEFAULT_ONLY);
        if (resolved != null && resolved.activityInfo != null
                && !BuildConfig.APPLICATION_ID.equals(resolved.activityInfo.packageName)) {
            candidates.add(viewModule);
        }
        for (String pkg : LSPOSED_PACKAGES) {
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch == null) continue;
            candidates.add(new Intent(launch)
                    .setAction(Intent.ACTION_VIEW)
                    .setData(moduleUri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            candidates.add(new Intent(launch).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }

        for (Intent intent : candidates) {
            try {
                startActivity(intent);
                return true;
            } catch (RuntimeException ignored) {
            }
        }
        return false;
    }

    private boolean requestChromeScope(XposedService service) {
        try {
            service.requestScope(Collections.singletonList(ChromixPolicy.PACKAGE),
                    new XposedService.OnScopeEventListener() {
                        @Override public void onScopeRequestApproved(List<String> approved) {
                            runOnUiThread(() -> {
                                NativeUi.snackbar(openChromeBtn, "已授权 Chrome 作用域", null, null);
                                refresh();
                            });
                        }

                        @Override public void onScopeRequestFailed(String message) {
                            runOnUiThread(() -> {
                                String hint = message == null || message.isEmpty()
                                        ? "请在 LSPosed 管理器中为 chromix 勾选 Chrome 作用域"
                                        : "作用域请求失败（" + message + "），请在 LSPosed 中手动勾选 Chrome";
                                NativeUi.snackbar(openChromeBtn, hint, null, null);
                            });
                        }
                    });
            NativeUi.snackbar(openChromeBtn, "已在 LSPosed 发起 Chrome 作用域授权请求", null, null);
            return true;
        } catch (RuntimeException failure) {
            return false;
        }
    }

    private void openChrome() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(ChromixPolicy.PACKAGE);
        if (launch == null) {
            NativeUi.snackbar(openChromeBtn, "未找到 Chrome 启动入口", null, null);
            return;
        }
        try {
            startActivity(launch);
        } catch (RuntimeException failure) {
            NativeUi.snackbar(openChromeBtn, "无法打开 Chrome", null, null);
        }
    }

    private void applyStatusTone(int tone) {
        boolean dark = NativeUi.dark(this);
        int panel = getColor(R.color.home_panel);
        int fg, badgeBg;
        if (tone == 2) {
            int accent = getColor(R.color.home_accent);
            fg = getColor(R.color.home_on_status);
            badgeBg = blendAlpha(accent, dark ? 0x33 : 0x26);
            statusCard.setBackground(AboutPage.heroCardBackground(this, panel, accent, dark, 24));
        } else if (tone == 1) {
            int warn = NativeUi.warning(this);
            fg = warn;
            badgeBg = blendAlpha(fg, dark ? 0x2B : 0x24);
            statusCard.setBackground(AboutPage.heroCardBackground(this, panel, warn, dark, 24));
        } else {
            int err = NativeUi.error(this);
            fg = NativeUi.onErrorContainer(this);
            badgeBg = blendAlpha(fg, dark ? 0x2B : 0x22);
            statusCard.setBackground(AboutPage.heroCardBackground(this, panel, err, dark, 24));
        }
        status.setTextColor(fg);
        statusDetail.setTextColor(fg);
        statusBadge.update(tone, badgeBg, fg);
    }

    private static int blendAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private record ChromeStatus(String detail, int tone, boolean hasScope) { }

    private ChromeStatus chromeStatus(XposedService service) {
        for (HookedTarget target : service.getRunningTargets()) {
            if (!ChromixPolicy.PACKAGE.equals(target.getProcessName())) continue;
            return switch (target.getState()) {
                case UP_TO_DATE -> new ChromeStatus("Chrome 已加载 · 引擎与桥接就绪", 2, true);
                case STALE -> new ChromeStatus("Chrome 正在运行旧版模块，请重启 Chrome", 1, true);
                case RELOADING -> new ChromeStatus("Chrome 正在重载模块", 1, true);
                case FAILED -> new ChromeStatus("Chrome 重载失败，请重启 Chrome", 1, true);
            };
        }
        return service.getScope().contains(ChromixPolicy.PACKAGE)
                ? new ChromeStatus("已勾选 Chrome 作用域 · 引擎就绪", 2, true)
                : new ChromeStatus("未勾选 Chrome 作用域，请在 LSPosed 中启用", 1, false);
    }

    private record TileRefs(LinearLayout card, TextView value, TextView sub) { }

    private LinearLayout bentoTile(int panelColor, String label, String value, String sub) {
        return bentoTileRefs(panelColor, label, value, sub).card;
    }

    private TileRefs bentoTileRefs(int panelColor, String label, String value, String sub) {
        LinearLayout card = column();
        card.setBackground(NativeUi.shape(this, panelColor, 20));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setMinimumHeight(dp(92));

        TextView labelView = text(label, 12, true);
        card.addView(labelView, matchWrap());

        TextView valueView = text(value, 15.5f, false);
        valueView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        valueView.setMaxLines(2);
        valueView.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(valueView, below(8));

        TextView subView = text(sub, 12, true);
        subView.setMaxLines(2);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(subView, below(2));

        return new TileRefs(card, valueView, subView);
    }

    private LinearLayout horizontalRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private LinearLayout.LayoutParams bentoParams(boolean left) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (left) lp.setMarginEnd(dp(5));
        else lp.setMarginStart(dp(5));
        return lp;
    }

    private TextView sectionHeader(String title, int accent) {
        TextView view = new TextView(this);
        view.setText(title);
        view.setTextSize(14);
        view.setTextColor(accent);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setAccessibilityHeading(true);
        return view;
    }

    private LinearLayout.LayoutParams sectionParams() {
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(24);
        lp.bottomMargin = dp(10);
        lp.setMarginStart(dp(12));
        return lp;
    }

    private TextView text(String value, float size, boolean secondary) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(NativeUi.color(this, secondary ? android.R.attr.textColorSecondary : android.R.attr.textColorPrimary));
        return view;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams below(int space) {
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(space);
        return params;
    }

    private int dp(int size) { return NativeUi.dp(this, size); }

    private ComponentName launcherAlias() {
        return new ComponentName(this, MainActivity.class.getPackage().getName() + ".LauncherAlias");
    }

    private boolean isLauncherHidden() {
        return getPackageManager().getComponentEnabledSetting(launcherAlias())
                == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
    }

    private boolean setLauncherHidden(boolean hide) {
        int next = hide ? PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                : PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
        getPackageManager().setComponentEnabledSetting(launcherAlias(), next, PackageManager.DONT_KILL_APP);
        return isLauncherHidden();
    }

    private void syncHideIconToggle() {
        if (hideIconToggle == null) return;
        bindingHideIcon = true;
        try { hideIconToggle.setChecked(isLauncherHidden()); }
        finally { bindingHideIcon = false; }
    }

    /** Circular Material status badge: checkmark (ok), exclamation (warn), cross (inactive). */
    private static final class StatusBadgeView extends View {
        private int tone = 2;
        private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        StatusBadgeView(Context context) {
            super(context);
            circlePaint.setStyle(Paint.Style.FILL);
            glyphPaint.setStyle(Paint.Style.STROKE);
            glyphPaint.setStrokeCap(Paint.Cap.ROUND);
            glyphPaint.setStrokeJoin(Paint.Join.ROUND);
            dotPaint.setStyle(Paint.Style.FILL);
        }

        void update(int tone, int bgColor, int fgColor) {
            this.tone = tone;
            circlePaint.setColor(bgColor);
            glyphPaint.setColor(fgColor);
            dotPaint.setColor(fgColor);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float s = Math.min(w, h);
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            canvas.drawCircle(cx, cy, s * 0.48f, circlePaint);

            glyphPaint.setStrokeWidth(s * 0.068f);
            path.reset();
            if (tone == 2) {
                // Checkmark
                path.moveTo(w * 0.30f, h * 0.51f);
                path.lineTo(w * 0.44f, h * 0.65f);
                path.lineTo(w * 0.71f, h * 0.37f);
                canvas.drawPath(path, glyphPaint);
            } else if (tone == 1) {
                // Exclamation mark
                path.moveTo(cx, h * 0.30f);
                path.lineTo(cx, h * 0.55f);
                canvas.drawPath(path, glyphPaint);
                canvas.drawCircle(cx, h * 0.68f, s * 0.042f, dotPaint);
            } else {
                // Cross
                path.moveTo(w * 0.35f, h * 0.35f);
                path.lineTo(w * 0.65f, h * 0.65f);
                path.moveTo(w * 0.65f, h * 0.35f);
                path.lineTo(w * 0.35f, h * 0.65f);
                canvas.drawPath(path, glyphPaint);
            }
        }
    }
}
