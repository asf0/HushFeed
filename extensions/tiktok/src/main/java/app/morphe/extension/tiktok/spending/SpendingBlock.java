/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.spending;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentSender;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.settings.L10n;

/**
 * Block gifts and coin purchases. The requests that spend coins, and the ones that open a coin
 * order, fail on the phone as a connection that failed, before anything is sent.
 *
 * <p>This has no switch on purpose, and Pause Hushfeed doesn't lift it: it is for people who
 * don't trust themselves with a switch. Including the patch is the setting, and only patching
 * TikTok again without it takes the block away.
 *
 * <p>Buying is stopped where it can't be missed: the Google Play billing library's screen never
 * launches Play's sheet, and TikTok is told the payment was cancelled. That covers every purchase
 * through Google Play, subscriptions and paid series included, since the launch doesn't say what
 * is being bought. The patch also leaves out LIVE's rose and gift buttons and the recharge
 * sheet's way to TikTok's website, and LIVE's links there don't open. A purchase made on that
 * website in a browser isn't covered.
 *
 * <p>Only requests that start a spend are refused. Anything TikTok sends after a store has
 * charged (the pay SDK's uploads) goes out, or a purchase could be paid for and never credited.
 */
@SuppressWarnings("unused")
public final class SpendingBlock {
    private static final String HOOK_FAMILY = "spending block";
    static final String MESSAGE = "Hushfeed blocked this to protect your spending";
    /** TikTok can retry a failed send, and one notice covers the burst. */
    static final long NOTICE_GAP_MS = 4_000;

    /** Request paths on TikTok 48.0.4, lower case with no trailing slash. */
    private static final Set<String> BLOCKED = new HashSet<>(Arrays.asList(
            "/webcast/gift/send",                    // LIVE gifts
            "/tiktok/v1/gift/send",                  // video and comment gifts
            "/webcast/envelope/send",                // treasure boxes
            "/webcast/sub/gift/batch_send",          // gifted subscriptions
            "/webcast/sub/gift/contract_create",
            "/webcast/goody_bag/send",               // goody bags
            "/webcast/portal/send",                  // portals
            "/webcast/privilege/star_comment/purchase",
            "/webcast/wallet_api/diamond_buy",       // coin orders
            "/webcast/wallet_api/diamond_buy_external"));

    /** The billing library's response code for a sheet the person backed out of. */
    private static final int USER_CANCELED = 1;

    /** LIVE bottom bar buttons that send gifts, by their names in TikTok's list of buttons. */
    private static final Set<String> GIFT_BUTTONS = new HashSet<>(Arrays.asList(
            "GIFT", "FAST_GIFT", "DUMMY_GIFT", "DUMMY_FAST_GIFT"));

    /**
     * TikTok's coin website inside a link, itself or wrapped in an app link's parameter: a TikTok
     * host followed by {@code /coin}, with or without a language folder. The Super Fan pages under
     * it are a subscription, which this leaves alone.
     */
    private static final Pattern COIN_SITE = Pattern.compile(
            "(?:^|//|[=.])tiktokv?\\.(?:com|us|eu)(?::443)?/+(?:[a-z]{2}(?:-[a-z]{2,4})?/+)?"
                    + "coin(?!/+superfan)(?=$|[/?#&])",
            Pattern.CASE_INSENSITIVE);
    /** An app link wraps its page once or twice, and each wrapping encodes it again. */
    private static final int WRAPPINGS = 4;

    /** The class of TikTok's own lines in a LIVE chat, as opposed to anything a person wrote. */
    private static final String SYSTEM_MESSAGE =
            "com.bytedance.android.livesdk.model.message.RoomMessage";
    /** Kinds of those lines that other parts of the LIVE act on, which are left to arrive. */
    private static final Set<String> NEEDED_SCENES = new HashSet<>(Arrays.asList(
            "play_together_pick_notice", "tiktok_live_game_demand_2", "user_fans_upgrade",
            "user_join_fans", "team_challenge", "match_virtual_ticket_public_message",
            "living_post_highlight_guide", "trending_reward_notice", "cohost_user_suggestion",
            "share", "comment"));

    private static final java.util.regex.Pattern PUSHES_SPENDING =
            java.util.regex.Pattern.compile("\\b(gift|coins?|diamonds?|roses?|recharge)", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static long noticedAt = -NOTICE_GAP_MS;

    private SpendingBlock() {
    }

    /** Whether a request path, with or without its query, is one that is refused. */
    static boolean isBlocked(String path) {
        if (path == null) return false;
        int query = path.indexOf('?');
        String bare = (query < 0 ? path : path.substring(0, query)).toLowerCase(Locale.ROOT);
        // Asked of every request TikTok sends, so no regex unless there is something to fold.
        if (bare.contains("//")) bare = bare.replaceAll("/{2,}", "/");
        while (bare.endsWith("/")) bare = bare.substring(0, bare.length() - 1);
        if (!bare.startsWith("/")) bare = "/" + bare;
        return BLOCKED.contains(bare);
    }

    /**
     * Called by TikTok's network interceptor right before it sends a request. Throws for a
     * request that spends, which TikTok handles as a connection that failed, and returns for
     * everything else. A request whose path can't be read goes out: refusing those would cut
     * TikTok off from its servers altogether.
     */
    public static void check(Object interceptor, Object chain) throws IOException {
        try {
            Object request = Reflect.requiredField(interceptor, "mOriginalRequest", HOOK_FAMILY);
            Object path = Reflect.required(request, "getPath", HOOK_FAMILY);
            if (!(path instanceof String) || !isBlocked((String) path)) return;
        } catch (Throwable unreadable) {
            HookStatus.threw(HOOK_FAMILY, "send", unreadable);
            return;
        }
        try {
            tell();
        } catch (Throwable noNotice) {
            // The notice is a courtesy. Failing to show it must not let the request out.
            HookStatus.threw(HOOK_FAMILY, "notice", noNotice);
        }
        throw new IOException(MESSAGE);
    }

    /**
     * Called with each list of buttons TikTok is about to build a LIVE's bottom bar from. Returns
     * it without the rose and gift buttons, which are then never made.
     */
    public static List<?> withoutGiftButtons(List<?> buttons) {
        HookStatus.bound(HOOK_FAMILY, "gift button");
        if (buttons == null) return null;
        List<Object> kept = new ArrayList<>(buttons.size());
        for (Object button : buttons) {
            if (!(button instanceof Enum) || !GIFT_BUTTONS.contains(((Enum<?>) button).name())) {
                kept.add(button);
            }
        }
        return kept.size() == buttons.size() ? buttons : kept;
    }

    /** Whether a link leads to TikTok's coin website. */
    static boolean isCoinSite(String link) {
        if (link == null) return false;
        String read = link;
        for (int depth = 0; depth <= WRAPPINGS; depth++) {
            if (COIN_SITE.matcher(read).find()) return true;
            String decoded = Uri.decode(read);
            if (decoded.equals(read)) break;
            read = decoded;
        }
        return false;
    }

    /**
     * Called first by LIVE's link openers. True for a link to the coin website, which is then not
     * opened. A link that can't be read opens as it would have.
     */
    public static boolean holdLink(Uri link) {
        try {
            HookStatus.bound(HOOK_FAMILY, "link");
            if (link == null || !isCoinSite(link.toString())) return false;
        } catch (Throwable unreadable) {
            HookStatus.threw(HOOK_FAMILY, "link", unreadable);
            return false;
        }
        try {
            tell();
        } catch (Throwable noNotice) {
            HookStatus.threw(HOOK_FAMILY, "notice", noNotice);
        }
        return true;
    }

    /** Everything a notice says or links to: its text, its link and its display text. */
    private static String noticeText(Object message) {
        StringBuilder all = new StringBuilder();
        Object content = Reflect.readField(message, "content");
        if (content instanceof String) all.append(content).append(' ');
        Object schema = Reflect.readField(message, "schema");
        if (schema instanceof String) all.append(schema).append(' ');
        Object display = Reflect.readField(Reflect.readField(message, "baseMessage"), "displayText");
        Object pattern = Reflect.readField(display, "defaultPattern");
        if (pattern instanceof String) all.append(pattern);
        return all.toString();
    }

    /**
     * Called first with every message a LIVE receives. True for one of TikTok's own chat notices,
     * which push gifts and coin offers, and which is then not handed on. The room's welcome line
     * and the kinds another part of the LIVE acts on are kept, as is anything that can't be read.
     */
    public static boolean isSystemNotice(Object message) {
        try {
            if (message == null || !SYSTEM_MESSAGE.equals(message.getClass().getName())) return false;
            HookStatus.bound(HOOK_FAMILY, "chat notice");
            if (Boolean.TRUE.equals(Reflect.readField(message, "isWelcome"))) return false;
            Object scene = Reflect.readField(message, "scene");
            if (scene instanceof String && NEEDED_SCENES.contains(scene)) return false;
            // Only lines that push gifts or coins: warnings and app-made lines stay.
            String text = noticeText(message);
            if (!PUSHES_SPENDING.matcher(text).find()) {
                Logger.printInfo(() -> "Kept a LIVE chat notice, scene " + scene + ": " + text);
                return false;
            }
            Logger.printInfo(() -> "Left out a LIVE chat notice, scene " + scene);
            return true;
        } catch (Throwable unreadable) {
            HookStatus.threw(HOOK_FAMILY, "chat notice", unreadable);
            return false;
        }
    }

    /**
     * Called by the billing library's ProxyBillingActivity in place of its launch of Google
     * Play's sheet, with the launch's own arguments. The sheet is never launched; the screen is
     * handed the result of backing out of it, which closes it and reports a cancelled payment.
     * Play's own in-app messages come through the same launch and are held too: one that asks to
     * fix a declined payment can charge the card.
     */
    public static void launchPlaySheet(Activity activity, IntentSender sender, int requestCode,
            Intent fillIn, int flagsMask, int flagsValues, int extraFlags, Bundle options) {
        try {
            tell();
        } catch (Throwable noNotice) {
            HookStatus.threw(HOOK_FAMILY, "notice", noNotice);
        }
        try {
            Intent cancelled = new Intent()
                    .putExtra("RESPONSE_CODE", USER_CANCELED)
                    .putExtra("DEBUG_MESSAGE", MESSAGE);
            // The library's own handler, which is public on this class.
            activity.getClass()
                    .getMethod("onActivityResult", int.class, int.class, Intent.class)
                    .invoke(activity, requestCode, Activity.RESULT_CANCELED, cancelled);
        } catch (Throwable unreported) {
            // Closing the screen is what's left. Nothing was launched, so nothing can be paid.
            activity.finish();
            HookStatus.threw(HOOK_FAMILY, "play sheet", unreported);
        }
    }

    private static synchronized void tell() {
        long now = SystemClock.elapsedRealtime();
        if (now - noticedAt < NOTICE_GAP_MS) return;
        noticedAt = now;
        Logger.printInfo(() -> "Blocked a request that spends coins");
        Utils.showToastShort(L10n.t("Hushfeed blocked this to protect your spending"));
    }
}
