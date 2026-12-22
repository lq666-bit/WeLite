package com.welite.module;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Full anti-recall support mirroring WeKit's AntiMessageRecall + WeChatMessageViewApi:
 * 1) Incoming / cross-device revokes via XmlParser (revokemsg sysmsg)
 * 2) Local self-sent revokes via NetSceneRevokeMsg ctor + onGYNetEnd
 * 3) Visual dim + "已撤回" pill badge on intercepted message bubbles, persisted in RecallStore
 */
final class AntiRecallHook {
    private static final String KEY_XML_PARSER = "core_xml_parser";
    private static final String KEY_REVOKE_SCENE = "ar_revoke_scene";
    private static final String KEY_REVOKE_ON_END = "ar_revoke_on_end";
    private static final String KEY_CHAT_ADAPTER = "ar_chat_adapter";
    private static final String KEY_ITEM_ON_BIND = "ar_item_on_bind";
    private static final String KEY_ITEM_RECYCLED = "ar_item_recycled";

    private static final String TYPE_KEY = ".sysmsg.$type";
    private static final String NEW_MSG_ID_KEY = ".sysmsg.revokemsg.newmsgid";
    private static final String REPLACE_MSG_KEY = ".sysmsg.revokemsg.replacemsg";

    private static final String REVOKE_INVOKE_MESSAGE_XML =
            "<sysmsg type=\"invokeMessage\"><invokeMessage><text><![CDATA[%s]]></text><timestamp><![CDATA[%s]]></timestamp><link><text><![CDATA[%s]]></text></link><preContent><![CDATA[%s]]></preContent><type><![CDATA[%s]]></type><msgSource><![CDATA[%s]]></msgSource></invokeMessage></sysmsg>";

    private static final float RECALL_BUBBLE_ALPHA = 0.45f;
    private static final float RECALL_BADGE_ALPHA = 0.88f;
    private static final int BADGE_H_PAD_DP = 6;
    private static final int BADGE_V_PAD_DP = 2;
    private static final int BADGE_GAP_DP = 4;

    private static final int BADGE_TEXT_LIGHT = Color.parseColor("#C62828");
    private static final int BADGE_BG_LIGHT = Color.parseColor("#FFCDD2");
    private static final int BADGE_TEXT_DARK = Color.parseColor("#EF9A9A");
    private static final int BADGE_BG_DARK = Color.parseColor("#3E1C1C");

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static final Map<Object, PendingSelfRecall> PENDING_SELF_RECALLS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, BoundInfo> BOUND_ROWS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, View> DIMMED_VIEWS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, RecallBadge> BADGES =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static volatile boolean loggedUnsupportedContainer = false;

    // Cached reflection lookups for fast scrolling inside WeChat chats
    private static final Object MISSING_REFLECT = new Object();
    private static final ConcurrentHashMap<Class<?>, Object> HOLDER_VIEW_FIELD_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Object> MAIN_CONTAINER_METHOD_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Object> GET_ITEM_METHOD_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Object> MSG_SVRID_FIELD_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Object> MSG_ISSEND_FIELD_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Object> ADAPTER_FIELD_CACHE = new ConcurrentHashMap<>();

    private static final class PendingSelfRecall {
        final String msgSvrId;
        final boolean isSelf;

        PendingSelfRecall(String msgSvrId, boolean isSelf) {
            this.msgSvrId = msgSvrId;
            this.isSelf = isSelf;
        }
    }

    private static final class BoundInfo {
        final String msgSvrId;
        final boolean isSelf;
        final Object holder;

        BoundInfo(String msgSvrId, boolean isSelf, Object holder) {
            this.msgSvrId = msgSvrId;
            this.isSelf = isSelf;
            this.holder = holder;
        }
    }

    private static final class RecallBadge {
        final View badgeView;
        final boolean isSelf;
        final Object holder;
        View anchor;
        final ViewTreeObserver.OnPreDrawListener preDrawListener;
        final int[] rowLocation = new int[2];
        final int[] anchorLocation = new int[2];

        RecallBadge(View badgeView, boolean isSelf, Object holder, View anchor,
                    ViewTreeObserver.OnPreDrawListener preDrawListener) {
            this.badgeView = badgeView;
            this.isSelf = isSelf;
            this.holder = holder;
            this.anchor = anchor;
            this.preDrawListener = preDrawListener;
        }
    }

    private AntiRecallHook() {}

    static void installDexHooks(ClassLoader cl, DexCache cache, final Context appContext) {
        installXmlParserHook(cl, cache, appContext);
        installSelfRecallHooks(cl, cache, appContext);
        installMessageBadgeHooks(cl, cache);
    }

    // ── 1. Incoming / cross-device revokes (XmlParser) ─────────────────────────

    private static void installXmlParserHook(ClassLoader cl, DexCache cache, final Context appContext) {
        try {
            String desc = cache.resolveMethodDescriptor(KEY_XML_PARSER,
                    () -> FindMethod.create()
                            .searchPackages("com.tencent.mm.sdk.platformtools")
                            .matcher(MethodMatcher.create().usingEqStrings(
                                    "MicroMsg.SDK.XmlParser",
                                    "[ %s ]"
                            )));
            Method m = DexCache.loadMethod(cl, desc);
            if (m == null) {
                Logger.w("XmlParser method not found, skipping anti-recall hook");
                return;
            }
            XposedCompat.hookMethod(m, new XposedCompat.MethodHook() {
                @SuppressWarnings("unchecked")
                @Override
                protected void afterHookedMethod(XposedCompat.HookParam param) {
                    if (!Config.isAntiRecallEnabled()) return;
                    Object[] args = param.args;
                    if (args == null || args.length < 2) return;
                    if (!(args[0] instanceof String) || !(args[1] instanceof String)) return;
                    String xml = (String) args[0];
                    String rootTag = (String) args[1];
                    if (!"sysmsg".equals(rootTag) || !xml.contains("revokemsg")) return;

                    Object res = param.getResult();
                    if (!(res instanceof Map)) return;
                    Map<String, Object> map = (Map<String, Object>) res;
                    Object typeObj = map.get(TYPE_KEY);
                    if (!"revokemsg".equals(typeObj)) return;

                    String replaceMsg = map.get(REPLACE_MSG_KEY) instanceof String
                            ? (String) map.get(REPLACE_MSG_KEY)
                            : "";
                    boolean isSelf = isSelfRecallText(replaceMsg);
                    if (isSelf && !Config.isAntiRecallSelfEnabled()) {
                        return;
                    }

                    map.put(TYPE_KEY, null);
                    String msgSvrId = map.get(NEW_MSG_ID_KEY) instanceof String
                            ? ((String) map.get(NEW_MSG_ID_KEY)).trim()
                            : "";
                    Logger.i("blocked message recall: svrId=" + msgSvrId + " msg=" + replaceMsg);

                    if (!msgSvrId.isEmpty()) {
                        RecallStore.markRecalled(msgSvrId);
                        refreshVisibleViews(msgSvrId);
                    }

                    if (Config.isAntiRecallToastEnabled()) {
                        showToast(appContext, buildNotice(replaceMsg));
                    }
                }
            });
            Logger.i("hooked XmlParser for anti-recall");
        } catch (Throwable t) {
            Logger.e("failed to hook XmlParser for anti-recall", t);
        }
    }

    // ── 2. Local self-sent revokes (NetSceneRevokeMsg) ─────────────────────────

    private static void installSelfRecallHooks(ClassLoader cl, DexCache cache, final Context appContext) {
        try {
            String sceneName = cache.resolveClassName(KEY_REVOKE_SCENE,
                    () -> FindClass.create().matcher(
                            ClassMatcher.create().usingEqStrings(REVOKE_INVOKE_MESSAGE_XML)));
            if (sceneName == null) {
                cache.putCached(KEY_REVOKE_SCENE, null);
                sceneName = cache.resolveClassName(KEY_REVOKE_SCENE + "_fb",
                        () -> FindClass.create()
                                .searchPackages("com.tencent.mm.modelsimple")
                                .matcher(ClassMatcher.create().usingEqStrings("MicroMsg.NetSceneRevokeMsg")));
            }
            if (sceneName == null) {
                Logger.w("NetSceneRevokeMsg class not found, skipping self anti-recall hook");
                return;
            }
            final String resolvedSceneName = sceneName;
            Class<?> sceneClass = DexCache.loadClass(cl, resolvedSceneName);
            if (sceneClass == null) return;

            String onEndDesc = cache.resolveMethodDescriptor(KEY_REVOKE_ON_END,
                    () -> FindMethod.create().matcher(
                            MethodMatcher.create()
                                    .declaredClass(resolvedSceneName)
                                    .name("onGYNetEnd")
                                    .paramCount(6)));
            Method mOnEnd = DexCache.loadMethod(cl, onEndDesc);
            if (mOnEnd == null) {
                // Fallback via reflection on resolved class
                for (Method m : sceneClass.getDeclaredMethods()) {
                    if ("onGYNetEnd".equals(m.getName()) && m.getParameterTypes().length == 6) {
                        m.setAccessible(true);
                        mOnEnd = m;
                        break;
                    }
                }
            }
            if (mOnEnd == null) {
                Logger.w("NetSceneRevokeMsg.onGYNetEnd not found, skipping self anti-recall hook");
                return;
            }

            Constructor<?> targetCtor = null;
            for (Constructor<?> c : sceneClass.getDeclaredConstructors()) {
                if (c.getParameterTypes().length == 3) {
                    c.setAccessible(true);
                    targetCtor = c;
                    break;
                }
            }
            if (targetCtor == null) {
                Logger.w("NetSceneRevokeMsg 3-arg constructor not found");
                return;
            }

            XposedCompat.hookMethod(targetCtor, new XposedCompat.MethodHook() {
                @Override
                protected void beforeHookedMethod(XposedCompat.HookParam param) {
                    try {
                        if (param.args == null || param.args.length == 0 || param.args[0] == null) return;
                        Object msgInfo = param.args[0];
                        int isSend = getIntFieldInHierarchy(msgInfo, "field_isSend", 0);
                        long svrId = getLongFieldInHierarchy(msgInfo, "field_msgSvrId", 0L);
                        String svrIdStr = svrId > 0 ? String.valueOf(svrId) : "";
                        PENDING_SELF_RECALLS.put(param.thisObject, new PendingSelfRecall(svrIdStr, isSend != 0));
                    } catch (Throwable t) {
                        Logger.e("failed to capture NetSceneRevokeMsg target", t);
                    }
                }
            });

            XposedCompat.hookMethod(mOnEnd, new XposedCompat.MethodHook() {
                @Override
                protected void beforeHookedMethod(XposedCompat.HookParam param) {
                    PendingSelfRecall pending = PENDING_SELF_RECALLS.remove(param.thisObject);
                    if (!Config.isAntiRecallEnabled() || !Config.isAntiRecallSelfEnabled()) return;
                    if (pending == null || !pending.isSelf) return;
                    if (param.args == null || param.args.length < 4) return;

                    int errType = param.args[1] instanceof Integer ? (Integer) param.args[1] : -1;
                    int errCode = param.args[2] instanceof Integer ? (Integer) param.args[2] : -1;
                    // Recall rejected (e.g. > 2 minutes): keep WeChat's original failure path.
                    if (errType != 0 || errCode != 0) return;

                    if (!dispatchSceneEnd(param.thisObject, errType, errCode, param.args[3])) {
                        Logger.w("IOnSceneEnd wrapper not found, allowing default revoke path");
                        return;
                    }

                    param.setResult(null);
                    Logger.i("blocked local self recall: svrId=" + pending.msgSvrId);

                    if (!pending.msgSvrId.isEmpty()) {
                        RecallStore.markRecalled(pending.msgSvrId);
                        refreshVisibleViews(pending.msgSvrId);
                    }
                    if (Config.isAntiRecallToastEnabled()) {
                        showToast(appContext, "WeLite：已拦截本机撤回的消息");
                    }
                }
            });

            Logger.i("hooked NetSceneRevokeMsg for self anti-recall (" + resolvedSceneName + ")");
        } catch (Throwable t) {
            Logger.e("failed to hook NetSceneRevokeMsg for self anti-recall", t);
        }
    }

    private static boolean dispatchSceneEnd(Object scene, int errType, int errCode, Object errMsg) {
        try {
            Field sceneEndField = null;
            Method onSceneEndMethod = null;
            for (Class<?> c = scene.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    Class<?> type = f.getType();
                    if (!type.isInterface()) continue;
                    for (Method m : type.getDeclaredMethods()) {
                        if ("onSceneEnd".equals(m.getName()) && m.getParameterTypes().length == 4) {
                            f.setAccessible(true);
                            m.setAccessible(true);
                            sceneEndField = f;
                            onSceneEndMethod = m;
                            break;
                        }
                    }
                    if (sceneEndField != null) break;
                }
                if (sceneEndField != null) break;
            }
            if (sceneEndField == null || onSceneEndMethod == null) return false;
            Object wrapper = sceneEndField.get(scene);
            if (wrapper == null) return false;
            onSceneEndMethod.invoke(wrapper, errType, errCode, errMsg, scene);
            return true;
        } catch (Throwable t) {
            Logger.e("failed to dispatch IOnSceneEnd.onSceneEnd", t);
            return false;
        }
    }

    // ── 3. Chat bubble dim + "已撤回" pill badge ───────────────────────────────

    private static void installMessageBadgeHooks(ClassLoader cl, DexCache cache) {
        try {
            String adapterClassName = cache.resolveClassName(KEY_CHAT_ADAPTER,
                    () -> FindClass.create().matcher(ClassMatcher.create().usingEqStrings(
                            "MicroMsg.ChattingDataAdapterV3",
                            "[handleMsgChange] isLockNotify:")));
            String onBindDesc = cache.resolveMethodDescriptor(KEY_ITEM_ON_BIND,
                    () -> FindMethod.create().matcher(MethodMatcher.create().usingStrings(
                            "MicroMsg.MvvmChattingItem",
                            "[onBindView]")));
            String recycledDesc = cache.resolveMethodDescriptor(KEY_ITEM_RECYCLED,
                    () -> FindMethod.create().matcher(MethodMatcher.create().usingStrings(
                            "rvnotify-test-onViewRecycled viewType=")));

            final Class<?> clsAdapter = DexCache.loadClass(cl, adapterClassName);
            Method mOnBind = DexCache.loadMethod(cl, onBindDesc);
            Method mRecycled = DexCache.loadMethod(cl, recycledDesc);

            if (clsAdapter == null || mOnBind == null) {
                Logger.w("chat badge hooks incomplete: adapter=" + clsAdapter
                        + " onBind=" + mOnBind + " recycled=" + mRecycled);
                return;
            }

            XposedCompat.hookMethod(mOnBind, new XposedCompat.MethodHook() {
                @Override
                protected void afterHookedMethod(XposedCompat.HookParam param) {
                    try {
                        if (param.args == null || param.args.length < 3 || param.args[0] == null) return;
                        Object holder = param.args[0];
                        View row = extractViewFromHolder(holder);
                        if (row == null) return;

                        Object adapter = findFieldByType(param.thisObject, clsAdapter);
                        if (adapter == null) return;
                        int pos = param.args[2] instanceof Integer ? (Integer) param.args[2] : -1;
                        if (pos < 0) return;

                        Method mGetItem = findMethodInHierarchy(adapter.getClass(), "getItem", 1);
                        if (mGetItem == null) return;
                        Object msgInfo = mGetItem.invoke(adapter, pos);
                        if (msgInfo == null) return;

                        long svrId = getLongFieldInHierarchy(msgInfo, "field_msgSvrId", 0L);
                        int isSend = getIntFieldInHierarchy(msgInfo, "field_isSend", 0);
                        String svrIdStr = svrId > 0 ? String.valueOf(svrId) : "";

                        BoundInfo info = new BoundInfo(svrIdStr, isSend != 0, holder);
                        BOUND_ROWS.put(row, info);

                        clearRecallStyle(row);
                        if (Config.isAntiRecallBadgeEnabled() && RecallStore.isRecalled(svrIdStr)) {
                            applyRecallStyle(row, info);
                        }
                    } catch (Throwable t) {
                        Logger.e("onBindView recall badge error", t);
                    }
                }
            });

            if (mRecycled != null) {
                XposedCompat.hookMethod(mRecycled, new XposedCompat.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(XposedCompat.HookParam param) {
                        try {
                            if (param.args == null || param.args.length == 0 || param.args[0] == null) return;
                            View row = extractViewFromHolder(param.args[0]);
                            if (row == null) return;
                            clearRecallStyle(row);
                            BOUND_ROWS.remove(row);
                        } catch (Throwable t) {
                            Logger.e("onViewRecycled recall badge error", t);
                        }
                    }
                });
            }

            Logger.i("hooked MvvmChattingItem onBindView/onViewRecycled for recall badge");
        } catch (Throwable t) {
            Logger.e("failed to install message badge hooks", t);
        }
    }

    private static void refreshVisibleViews(final String msgSvrId) {
        if (msgSvrId == null || msgSvrId.isEmpty() || !Config.isAntiRecallBadgeEnabled()) return;
        List<Map.Entry<View, BoundInfo>> snapshot;
        synchronized (BOUND_ROWS) {
            snapshot = new ArrayList<>();
            for (Map.Entry<View, BoundInfo> e : BOUND_ROWS.entrySet()) {
                if (msgSvrId.equals(e.getValue().msgSvrId)) {
                    snapshot.add(e);
                }
            }
        }
        for (Map.Entry<View, BoundInfo> entry : snapshot) {
            final View row = entry.getKey();
            final BoundInfo expected = entry.getValue();
            row.post(() -> {
                BoundInfo current = BOUND_ROWS.get(row);
                if (current == null || !msgSvrId.equals(current.msgSvrId)) return;
                if (!Config.isAntiRecallBadgeEnabled()) return;
                applyRecallStyle(row, current == expected ? expected : current);
            });
        }
    }

    private static void applyRecallStyle(View row, BoundInfo info) {
        View contentView = findMessageContent(row, info.holder);
        if (contentView == null) return;
        View previous = DIMMED_VIEWS.put(row, contentView);
        if (previous != null && previous != contentView) {
            previous.setAlpha(1f);
        }
        contentView.setAlpha(RECALL_BUBBLE_ALPHA);
        attachRecallBadge(row, info, contentView);
    }

    private static void clearRecallStyle(View row) {
        View prev = DIMMED_VIEWS.remove(row);
        if (prev != null) {
            prev.setAlpha(1f);
        }
        removeRecallBadge(row);
    }

    private static View findMessageContent(View row, Object holder) {
        try {
            if (holder != null) {
                Method m = findMethodInHierarchy(holder.getClass(), "getMainContainerView", 0);
                if (m != null) {
                    Object res = m.invoke(holder);
                    if (res instanceof View) return (View) res;
                }
            }
            Object rowTag = row.getTag();
            if (rowTag != null && rowTag != holder) {
                Method m = findMethodInHierarchy(rowTag.getClass(), "getMainContainerView", 0);
                if (m != null) {
                    Object res = m.invoke(rowTag);
                    if (res instanceof View) return (View) res;
                }
            }
        } catch (Throwable ignored) {}
        return findFirstTaggedBubble(row);
    }

    private static View findFirstTaggedBubble(View view) {
        if (view.getVisibility() == View.VISIBLE) {
            Object tag = view.getTag();
            if (tag != null && tag.getClass().getName().startsWith("com.tencent.mm.ui.chatting.viewitems")) {
                return view;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            int count = vg.getChildCount();
            for (int i = 0; i < count; i++) {
                View found = findFirstTaggedBubble(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void attachRecallBadge(final View row, BoundInfo info, View anchor) {
        if (BADGES.containsKey(row)) return;
        if (!(row instanceof ViewGroup)) return;
        ViewGroup rowGroup = (ViewGroup) row;

        ViewGroup.LayoutParams lp;
        if (rowGroup instanceof RelativeLayout) {
            lp = new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        } else if (rowGroup instanceof FrameLayout) {
            lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        } else {
            if (!loggedUnsupportedContainer) {
                loggedUnsupportedContainer = true;
                Logger.w("chat row root is not RelativeLayout/FrameLayout: " + rowGroup.getClass().getName());
            }
            return;
        }

        Context ctx = row.getContext();
        boolean dark = (ctx.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int textColor = dark ? BADGE_TEXT_DARK : BADGE_TEXT_LIGHT;
        int bgColor = dark ? BADGE_BG_DARK : BADGE_BG_LIGHT;

        TextView badge = new TextView(ctx);
        badge.setText("已撤回");
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        badge.setTextColor(textColor);
        badge.setIncludeFontPadding(false);
        int hPad = dp(ctx, BADGE_H_PAD_DP);
        int vPad = dp(ctx, BADGE_V_PAD_DP);
        badge.setPadding(hPad, vPad, hPad, vPad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(ctx, 9));
        badge.setBackground(bg);
        badge.setAlpha(RECALL_BADGE_ALPHA);

        rowGroup.addView(badge, lp);

        ViewTreeObserver.OnPreDrawListener listener = () -> {
            RecallBadge current = BADGES.get(row);
            if (current != null) {
                positionRecallBadge(row, current);
            }
            return true;
        };
        RecallBadge holder = new RecallBadge(badge, info.isSelf, info.holder, anchor, listener);
        BADGES.put(row, holder);
        row.getViewTreeObserver().addOnPreDrawListener(listener);
        positionRecallBadge(row, holder);
    }

    private static void removeRecallBadge(View row) {
        RecallBadge badge = BADGES.remove(row);
        if (badge == null) return;
        try {
            row.getViewTreeObserver().removeOnPreDrawListener(badge.preDrawListener);
        } catch (Throwable ignored) {}
        if (row instanceof ViewGroup) {
            ((ViewGroup) row).removeView(badge.badgeView);
        }
    }

    private static void positionRecallBadge(View row, RecallBadge badge) {
        if (!row.isAttachedToWindow() || row.getWidth() == 0) return;
        View anchor = badge.anchor;
        if (anchor == null || !anchor.isAttachedToWindow() || anchor.getWidth() == 0) {
            anchor = findMessageContent(row, badge.holder);
            if (anchor == null) return;
            badge.anchor = anchor;
        }
        View badgeView = badge.badgeView;
        int bw = badgeView.getMeasuredWidth();
        int bh = badgeView.getMeasuredHeight();
        if (bw == 0 || bh == 0) return;

        row.getLocationOnScreen(badge.rowLocation);
        anchor.getLocationOnScreen(badge.anchorLocation);
        float anchorLeft = badge.anchorLocation[0] - badge.rowLocation[0];
        float anchorRight = anchorLeft + anchor.getWidth();
        float anchorBottom = badge.anchorLocation[1] - badge.rowLocation[1] + anchor.getHeight();
        float gap = dp(row.getContext(), BADGE_GAP_DP);
        float maxX = Math.max(0f, row.getWidth() - bw);
        float maxY = Math.max(0f, row.getHeight() - bh);

        float targetX = badge.isSelf
                ? clamp(anchorLeft - gap - bw, 0f, maxX)
                : clamp(anchorRight + gap, 0f, maxX);
        float targetY = clamp(anchorBottom - bh, 0f, maxY);

        if (badgeView.getTranslationX() != targetX || badgeView.getTranslationY() != targetY) {
            badgeView.setTranslationX(targetX);
            badgeView.setTranslationY(targetY);
        }
    }

    // ── Reflection & UI helpers ────────────────────────────────────────────────

    private static View extractViewFromHolder(Object holder) {
        Class<?> cls = holder.getClass();
        Object cached = HOLDER_VIEW_FIELD_CACHE.get(cls);
        if (cached == MISSING_REFLECT) return null;
        if (cached instanceof Field) {
            try {
                Object v = ((Field) cached).get(holder);
                return v instanceof View ? (View) v : null;
            } catch (Throwable ignored) {
                return null;
            }
        }
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getType() == View.class) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(holder);
                        if (v instanceof View) {
                            HOLDER_VIEW_FIELD_CACHE.put(cls, f);
                            return (View) v;
                        }
                    } catch (Throwable ignored) {}
                }
            }
        }
        HOLDER_VIEW_FIELD_CACHE.put(cls, MISSING_REFLECT);
        return null;
    }

    private static Object findFieldByType(Object target, Class<?> expectedType) {
        if (target == null || expectedType == null) return null;
        String cacheKey = target.getClass().getName() + "#" + expectedType.getName();
        Object cached = ADAPTER_FIELD_CACHE.get(cacheKey);
        if (cached == MISSING_REFLECT) return null;
        if (cached instanceof Field) {
            try {
                return ((Field) cached).get(target);
            } catch (Throwable ignored) {
                return null;
            }
        }
        for (Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (expectedType.isAssignableFrom(f.getType())) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(target);
                        if (v != null) {
                            ADAPTER_FIELD_CACHE.put(cacheKey, f);
                            return v;
                        }
                    } catch (Throwable ignored) {}
                }
            }
        }
        ADAPTER_FIELD_CACHE.put(cacheKey, MISSING_REFLECT);
        return null;
    }

    private static Method findMethodInHierarchy(Class<?> cls, String name, int paramCount) {
        ConcurrentHashMap<Class<?>, Object> cache = null;
        if ("getMainContainerView".equals(name) && paramCount == 0) {
            cache = MAIN_CONTAINER_METHOD_CACHE;
        } else if ("getItem".equals(name) && paramCount == 1) {
            cache = GET_ITEM_METHOD_CACHE;
        }
        if (cache != null) {
            Object cached = cache.get(cls);
            if (cached == MISSING_REFLECT) return null;
            if (cached instanceof Method) return (Method) cached;
        }
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (name.equals(m.getName()) && m.getParameterTypes().length == paramCount) {
                    m.setAccessible(true);
                    if (cache != null) cache.put(cls, m);
                    return m;
                }
            }
        }
        if (cache != null) cache.put(cls, MISSING_REFLECT);
        return null;
    }

    private static Field findFieldCached(Class<?> cls, String fieldName) {
        ConcurrentHashMap<Class<?>, Object> cache = null;
        if ("field_msgSvrId".equals(fieldName)) {
            cache = MSG_SVRID_FIELD_CACHE;
        } else if ("field_isSend".equals(fieldName)) {
            cache = MSG_ISSEND_FIELD_CACHE;
        }
        if (cache != null) {
            Object cached = cache.get(cls);
            if (cached == MISSING_REFLECT) return null;
            if (cached instanceof Field) return (Field) cached;
        }
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(fieldName);
                f.setAccessible(true);
                if (cache != null) cache.put(cls, f);
                return f;
            } catch (NoSuchFieldException ignored) {}
        }
        if (cache != null) cache.put(cls, MISSING_REFLECT);
        return null;
    }

    private static int getIntFieldInHierarchy(Object obj, String fieldName, int defVal) {
        try {
            Field f = findFieldCached(obj.getClass(), fieldName);
            return f != null ? f.getInt(obj) : defVal;
        } catch (Throwable t) {
            return defVal;
        }
    }

    private static long getLongFieldInHierarchy(Object obj, String fieldName, long defVal) {
        try {
            Field f = findFieldCached(obj.getClass(), fieldName);
            return f != null ? f.getLong(obj) : defVal;
        } catch (Throwable t) {
            return defVal;
        }
    }

    private static float clamp(float val, float min, float max) {
        if (val < min) return min;
        if (val > max) return max;
        return val;
    }

    private static int dp(Context ctx, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()));
    }

    private static boolean isSelfRecallText(String text) {
        if (text == null || text.isEmpty()) return false;
        String trimmed = text.trim();
        return trimmed.startsWith("你")
                || trimmed.startsWith("You ")
                || trimmed.startsWith("you ");
    }

    private static String buildNotice(String replaceMsg) {
        if (replaceMsg == null || replaceMsg.isEmpty()) {
            return "WeLite：已拦截一条撤回消息";
        }
        String clean = replaceMsg.trim();
        if (clean.length() > 36) {
            clean = clean.substring(0, 36) + "…";
        }
        return "WeLite 已拦截：" + clean;
    }

    private static void showToast(final Context context, final String message) {
        if (context == null) return;
        try {
            MAIN_HANDLER.post(() -> {
                try {
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }
}
