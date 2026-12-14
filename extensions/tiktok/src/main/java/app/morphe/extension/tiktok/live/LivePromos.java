/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.live;

import android.view.View;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.settings.SettingsStatus;

/**
 * Part of Block gifts and coin purchases: keeps the parts of a LIVE that exist to prompt gifting
 * out of sight. They are the gift goals, the pop-ups for other people's gifts, and the match's
 * bonus bar with its x2 and x3 prompts and timed gift targets, and the match's Enigma offer.
 *
 * <p>A view is made invisible, not gone, so nothing around it moves, and it is checked before each
 * frame it would draw, since TikTok sets these visible again whenever their state changes. Pause
 * Hushfeed shows them again, which is how to tell whether one of these hides is what broke a
 * LIVE's layout. The spending block itself doesn't pause.
 */
public final class LivePromos {
    static final String HOOK_FAMILY = "LIVE promos";

    private static final Map<View, Watch> watched = Collections.synchronizedMap(new WeakHashMap<>());

    private LivePromos() {}

    static boolean hidden() {
        return SettingsStatus.blockSpendingEnabled && !Setting.isPaused();
    }

    /** Called at the end of a gift prompt widget's setup, with the widget. */
    public static void hideWidget(Object widget) {
        try {
            if (widget instanceof View) {
                hideView((View) widget);
                return;
            }
            Object view = Reflect.readField(widget, "contentView");
            if (view instanceof View) hideView((View) view);
        } catch (Throwable failure) {
            HookStatus.threw(HOOK_FAMILY, "widget", failure);
        }
    }

    /** Called with a view that only prompts gifting, as it is made. */
    public static void hideView(@Nullable View view) {
        if (view == null) return;
        try {
            Watch watch = watched.get(view);
            if (watch == null) {
                watch = new Watch(view);
                watched.put(view, watch);
                view.addOnAttachStateChangeListener(watch);
                if (view.isAttachedToWindow()) watch.observe(view);
            }
            watch.apply(view);
            HookStatus.bound(HOOK_FAMILY, "view");
        } catch (Throwable failure) {
            HookStatus.threw(HOOK_FAMILY, "view", failure);
        }
    }

    /** Called with the answer of the match Enigma banner's switch. */
    public static boolean enigmaBanner(boolean enabled) {
        HookStatus.bound(HOOK_FAMILY, "enigma banner");
        return enabled && !hidden();
    }

    /** Keeps one view invisible while it is attached to a window. */
    static final class Watch implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        private final WeakReference<View> target;
        @Nullable private ViewTreeObserver observer;
        private boolean hid;

        Watch(View view) {
            this.target = new WeakReference<>(view);
        }

        void observe(View view) {
            stop();
            observer = view.getViewTreeObserver();
            observer.addOnPreDrawListener(this);
        }

        private void stop() {
            ViewTreeObserver old = observer;
            observer = null;
            if (old != null && old.isAlive()) old.removeOnPreDrawListener(this);
        }

        void apply(View view) {
            if (hidden()) {
                if (view.getVisibility() == View.VISIBLE) {
                    view.setVisibility(View.INVISIBLE);
                    hid = true;
                }
            } else if (hid) {
                hid = false;
                if (view.getVisibility() == View.INVISIBLE) view.setVisibility(View.VISIBLE);
            }
        }

        @Override public boolean onPreDraw() {
            View view = target.get();
            if (view == null) {
                stop();
                return true;
            }
            try {
                apply(view);
            } catch (RuntimeException failure) {
                stop();
                HookStatus.threw(HOOK_FAMILY, "view", failure);
            }
            return true;
        }

        @Override public void onViewAttachedToWindow(View view) {
            observe(view);
            apply(view);
        }

        @Override public void onViewDetachedFromWindow(View view) {
            stop();
        }
    }
}
