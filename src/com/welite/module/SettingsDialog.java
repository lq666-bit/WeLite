package com.welite.module;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Clean native AlertDialog rendered directly inside WeChat's Settings Activity.
 * Zero host-manifest Activity stubs required; follows system/WeChat light & dark mode.
 */
final class SettingsDialog {
    private static final int WECHAT_GREEN = Color.parseColor("#07C160");

    private SettingsDialog() {}

    static void show(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        activity.runOnUiThread(() -> {
            try {
                boolean dark = isDarkMode(activity);
                int bgColor = dark ? Color.parseColor("#1E1E1E") : Color.WHITE;
                int titleColor = dark ? Color.parseColor("#F0F0F0") : Color.parseColor("#181818");
                int subColor = dark ? Color.parseColor("#9E9E9E") : Color.parseColor("#757575");
                int dividerColor = dark ? Color.parseColor("#2E2E2E") : Color.parseColor("#ECECEC");

                ScrollView scroll = new ScrollView(activity);
                LinearLayout root = new LinearLayout(activity);
                root.setOrientation(LinearLayout.VERTICAL);
                root.setBackgroundColor(bgColor);
                int padH = dp(activity, 20);
                int padV = dp(activity, 12);
                root.setPadding(padH, padV, padH, dp(activity, 8));
                scroll.addView(root);

                TextView header = new TextView(activity);
                header.setText("WeLite 模块设置");
                header.setTextColor(titleColor);
                header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
                header.setTypeface(Typeface.DEFAULT_BOLD);
                root.addView(header);

                TextView subtitle = new TextView(activity);
                subtitle.setText("开关即时保存，小程序广告设置对新打开的小程序生效");
                subtitle.setTextColor(subColor);
                subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                subtitle.setPadding(0, dp(activity, 4), 0, dp(activity, 12));
                root.addView(subtitle);

                addDivider(activity, root, dividerColor);
                addSwitchRow(activity, root, titleColor, subColor,
                        "移除小程序开屏广告",
                        "拦截所有小程序冷/热启动开屏广告及 AppBrandAdUI",
                        Config.KEY_MINIAPP_AD, true);

                addDivider(activity, root, dividerColor);
                addSwitchRow(activity, root, titleColor, subColor,
                        "跳过小程序加载页（实验性）",
                        "隐藏小程序启动时的 Loading 页面",
                        Config.KEY_MINIAPP_SKIP_SPLASH, false);

                addDivider(activity, root, dividerColor);
                addSwitchRow(activity, root, titleColor, subColor,
                        "拦截朋友圈广告",
                        "阻断朋友圈 ADInfo 解析，屏蔽广告动态",
                        Config.KEY_MOMENTS_AD, true);

                addDivider(activity, root, dividerColor);
                addSwitchRow(activity, root, titleColor, subColor,
                        "消息防撤回",
                        "阻止对方撤回的消息被删除或替换",
                        Config.KEY_ANTI_RECALL, true);

                addDivider(activity, root, dividerColor);
                addSwitchRow(activity, root, titleColor, subColor,
                        "标记已撤回消息",
                        "被拦截的消息气泡半透明并显示「已撤回」角标",
                        Config.KEY_ANTI_RECALL_BADGE, true);

                addDivider(activity, root, dividerColor);
                addSwitchRow(activity, root, titleColor, subColor,
                        "防撤回 Toast 提示",
                        "拦截到撤回事件时在屏幕底部弹出简短提示",
                        Config.KEY_ANTI_RECALL_TOAST, true);

                addDivider(activity, root, dividerColor);
                addSwitchRow(activity, root, titleColor, subColor,
                        "拦截自己撤回的消息",
                        "默认关闭，避免影响自己撤回发错的消息",
                        Config.KEY_ANTI_RECALL_SELF, false);

                addDivider(activity, root, dividerColor);

                TextView footer = new TextView(activity);
                footer.setText("v1.1.1 (API 102)  ·  参考 Ujhhgtg/WeKit 架构");
                footer.setTextColor(subColor);
                footer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                footer.setGravity(Gravity.CENTER);
                footer.setPadding(0, dp(activity, 12), 0, dp(activity, 4));
                root.addView(footer);

                int theme = dark
                        ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;

                AlertDialog dialog = new AlertDialog.Builder(activity, theme)
                        .setView(scroll)
                        .setPositiveButton("完成", null)
                        .create();
                dialog.show();

                if (dialog.getWindow() != null) {
                    GradientDrawable bg = new GradientDrawable();
                    bg.setColor(bgColor);
                    bg.setCornerRadius(dp(activity, 14));
                    dialog.getWindow().setBackgroundDrawable(bg);
                }
            } catch (Throwable t) {
                Logger.e("failed to show SettingsDialog", t);
            }
        });
    }

    private static void addSwitchRow(
            Context ctx,
            LinearLayout parent,
            int titleColor,
            int subColor,
            String title,
            String desc,
            final String key,
            boolean defaultValue
    ) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(ctx, 12), 0, dp(ctx, 12));

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        textLp.setMarginEnd(dp(ctx, 12));
        textCol.setLayoutParams(textLp);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextColor(titleColor);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        textCol.addView(tvTitle);

        TextView tvDesc = new TextView(ctx);
        tvDesc.setText(desc);
        tvDesc.setTextColor(subColor);
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvDesc.setPadding(0, dp(ctx, 2), 0, 0);
        textCol.addView(tvDesc);

        final Switch sw = new Switch(ctx);
        sw.setChecked(Config.getBoolean(key, defaultValue));
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        sw.setThumbTintList(new ColorStateList(states, new int[]{
                Color.WHITE,
                Color.parseColor("#FAFAFA")
        }));
        sw.setTrackTintList(new ColorStateList(states, new int[]{
                WECHAT_GREEN,
                Color.parseColor("#9E9E9E")
        }));
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> Config.setBoolean(key, isChecked));

        row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        row.addView(textCol);
        row.addView(sw);
        parent.addView(row);
    }

    private static void addDivider(Context ctx, LinearLayout parent, int color) {
        View line = new View(ctx);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 0.5f)));
        line.setLayoutParams(lp);
        line.setBackgroundColor(color);
        parent.addView(line);
    }

    private static boolean isDarkMode(Context ctx) {
        int night = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES;
    }

    private static int dp(Context ctx, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()));
    }
}
