package com.welite.module;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/**
 * Lightweight companion screen showing LSPosed activation status, WeChat version,
 * and how to access WeLite settings embedded inside WeChat Settings.
 */
public class MainActivity extends Activity {
    private static final String WECHAT_PKG = "com.tencent.mm";
    private static final int WECHAT_GREEN = Color.parseColor("#07C160");
    private TextView statusTitleView;
    private volatile boolean serviceBound = false;
    private volatile String frameworkInfo = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        boolean dark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int bgColor = dark ? Color.parseColor("#111111") : Color.parseColor("#F5F6F8");
        int cardColor = dark ? Color.parseColor("#1E1E1E") : Color.WHITE;
        int textColor = dark ? Color.parseColor("#F0F0F0") : Color.parseColor("#181818");
        int subColor = dark ? Color.parseColor("#9E9E9E") : Color.parseColor("#666666");

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(bgColor);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(48), dp(20), dp(24));
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("WeLite");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(textColor);
        root.addView(title);

        TextView tagline = new TextView(this);
        tagline.setText("微信轻量增强模块 v1.1.1 · API 102");
        tagline.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tagline.setTextColor(subColor);
        tagline.setPadding(0, dp(4), 0, dp(20));
        root.addView(tagline);

        // Status card
        LinearLayout statusCard = makeCard(cardColor);
        statusTitleView = new TextView(this);
        statusTitleView.setText("正在连接 LSPosed 服务…");
        statusTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        statusTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        statusTitleView.setTextColor(Color.parseColor("#E53935"));
        statusCard.addView(statusTitleView);

        registerXposedService();

        TextView wxInfo = new TextView(this);
        wxInfo.setText("微信版本：" + getWeChatVersion());
        wxInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        wxInfo.setTextColor(subColor);
        wxInfo.setPadding(0, dp(6), 0, 0);
        statusCard.addView(wxInfo);
        root.addView(statusCard);

        // Usage card
        LinearLayout guideCard = makeCard(cardColor);
        TextView guideTitle = new TextView(this);
        guideTitle.setText("使用与开关位置");
        guideTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        guideTitle.setTypeface(Typeface.DEFAULT_BOLD);
        guideTitle.setTextColor(textColor);
        guideCard.addView(guideTitle);

        TextView guideBody = new TextView(this);
        guideBody.setText(
                "1. 在 LSPosed 中启用 WeLite，作用域勾选「微信」。\n"
                + "2. 强行停止并重新打开微信（首次启动会用 DexKit 自动适配并缓存特征）。\n"
                + "3. 打开微信 →「我」→「设置」→「WeLite 模块设置」，即可自由开关各项功能。\n\n"
                + "包含功能：\n"
                + "• 移除所有小程序开屏广告\n"
                + "• 跳过小程序加载页（实验性，默认关闭）\n"
                + "• 拦截朋友圈广告\n"
                + "• 消息防撤回（含 Toast 提示与自撤回选项）"
        );
        guideBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        guideBody.setTextColor(subColor);
        guideBody.setLineSpacing(dp(4), 1f);
        guideBody.setPadding(0, dp(8), 0, 0);
        guideCard.addView(guideBody);
        root.addView(guideCard);

        // Open WeChat button
        Button openBtn = new Button(this);
        openBtn.setText("打开微信");
        openBtn.setTextColor(Color.WHITE);
        openBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        openBtn.setAllCaps(false);
        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(WECHAT_GREEN);
        btnBg.setCornerRadius(dp(12));
        openBtn.setBackground(btnBg);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
        btnLp.topMargin = dp(12);
        openBtn.setLayoutParams(btnLp);
        openBtn.setOnClickListener(v -> {
            Intent launch = getPackageManager().getLaunchIntentForPackage(WECHAT_PKG);
            if (launch != null) {
                startActivity(launch);
            } else {
                Toast.makeText(this, "未检测到已安装的微信", Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(openBtn);

        TextView warn = new TextView(this);
        warn.setText("提示：微信用户协议禁止第三方 Hook 插件，使用存在账号风控风险，请自行评估。");
        warn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        warn.setTextColor(subColor);
        warn.setGravity(Gravity.CENTER);
        warn.setPadding(0, dp(16), 0, 0);
        root.addView(warn);

        setContentView(scroll);
    }

    private LinearLayout makeCard(int color) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(14));
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        card.setLayoutParams(lp);
        return card;
    }

    private void registerXposedService() {
        try {
            XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
                @Override
                public void onServiceBind(final XposedService service) {
                    serviceBound = true;
                    frameworkInfo = service.getFrameworkName() + " " + service.getFrameworkVersion()
                            + " · API " + service.getApiVersion();
                    runOnUiThread(() -> updateStatusText());
                }

                @Override
                public void onServiceDied(XposedService service) {
                    serviceBound = false;
                    runOnUiThread(() -> updateStatusText());
                }
            });
            updateStatusText();
        } catch (Throwable ignored) {
            updateStatusText();
        }
    }

    private void updateStatusText() {
        if (statusTitleView == null) return;
        if (serviceBound) {
            statusTitleView.setText("模块已激活（" + frameworkInfo + "）");
            statusTitleView.setTextColor(WECHAT_GREEN);
        } else {
            statusTitleView.setText("未在 LSPosed 激活（API 102）");
            statusTitleView.setTextColor(Color.parseColor("#E53935"));
        }
    }

    private String getWeChatVersion() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(WECHAT_PKG, 0);
            return pi.versionName + " (" + pi.versionCode + ")";
        } catch (Throwable ignored) {
            return "未安装";
        }
    }

    private int dp(float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}
