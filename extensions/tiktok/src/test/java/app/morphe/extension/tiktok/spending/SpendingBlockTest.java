/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.spending;

import java.util.Arrays;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.net.Uri;
import android.app.Activity;
import android.content.Intent;
import android.content.IntentSender;
import android.os.Bundle;

import com.bytedance.android.livesdk.model.message.RoomMessage;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.tiktok.SettingsContextRule;

/** Block gifts and coin purchases: which requests are refused, and which must go out. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SpendingBlockTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    public static final class Request {
        private final String path;

        Request(String path) {
            this.path = path;
        }

        public String getPath() {
            return path;
        }
    }

    public static final class Interceptor {
        final Request mOriginalRequest;

        Interceptor(String path) {
            mOriginalRequest = new Request(path);
        }
    }

    /** Stands in for ProxyBillingActivity: its public result handler and what launched it. */
    public static class BillingScreen extends Activity {
        final List<String> results = new ArrayList<>();
        int launches;

        @Override public void onActivityResult(int requestCode, int resultCode, Intent data) {
            results.add(requestCode + " " + resultCode + " " + data.getIntExtra("RESPONSE_CODE", -1));
        }

        @Override public void startIntentSenderForResult(IntentSender sender, int requestCode,
                Intent fillIn, int mask, int values, int flags, Bundle options) {
            launches++;
        }
    }

    @Test public void playsSheetIsNeverLaunchedAndTheScreenHearsItWasCancelled() {
        BillingScreen screen = Robolectric.buildActivity(BillingScreen.class,
                new Intent().putExtra("BUY_INTENT", "pending")).get();
        SpendingBlock.launchPlaySheet(screen, null, 100, new Intent(), 0, 0, 0, null);
        assertEquals(0, screen.launches);
        assertEquals(Collections.singletonList("100 0 1"), screen.results);
    }

    @Test public void aLaunchThatCannotBeReadIsStillHeld() {
        BillingScreen screen = Robolectric.buildActivity(BillingScreen.class).get();
        SpendingBlock.launchPlaySheet(screen, null, 100, null, 0, 0, 0, null);
        assertEquals(0, screen.launches);
    }

    @Test public void playsOwnMessageIsHeldToo() {
        BillingScreen screen = Robolectric.buildActivity(BillingScreen.class,
                new Intent().putExtra("IN_APP_MESSAGE_INTENT", "pending")).get();
        SpendingBlock.launchPlaySheet(screen, null, 101, null, 0, 0, 0, null);
        assertEquals(0, screen.launches);
    }

    @Test public void requestsThatSpendAreRefused() {
        for (String path : new String[]{
                "/webcast/gift/send/", "/webcast/gift/send", "/tiktok/v1/gift/send/",
                "/webcast/envelope/send/", "/webcast/sub/gift/batch_send/",
                "/webcast/sub/gift/contract_create/", "/webcast/wallet_api/diamond_buy/",
                "/webcast/wallet_api/diamond_buy_external/", "//WEBCAST/gift/send/?room_id=1",
                "/webcast/goody_bag/send/", "/webcast/portal/send/",
                "/webcast/privilege/star_comment/purchase/",
        }) {
            assertTrue(path, SpendingBlock.isBlocked(path));
            IOException refused = assertThrows(path, IOException.class,
                    () -> SpendingBlock.check(new Interceptor(path), null));
            assertEquals(SpendingBlock.MESSAGE, refused.getMessage());
        }
    }

    /** Above all the calls after a store has charged: refusing one strands a paid purchase. */
    @Test public void everythingElseGoesOut() throws IOException {
        for (String path : new String[]{
                "/api/v1/pay/upload_pay_info", "/webcast/wallet_api_tiktok/update_recharge_result",
                "/webcast/privilege/enigma/iap_receipt/", "/webcast/privilege/super_fan_purchase/",
                "/webcast/privilege/enigma/purchase_subscription/",
                "/webcast/privilege/star_comment/purchase_page/",
                "/webcast/wallet_api/diamond_exchange/",
                "/webcast/diamond/iap_list/", "/webcast/gift/list/", "/tiktok/v1/gift/list/",
                "/webcast/gift/send_history/", "/webcast/room/enter/", "/aweme/v1/feed/", "",
        }) {
            assertFalse(path, SpendingBlock.isBlocked(path));
            SpendingBlock.check(new Interceptor(path), null);
        }
        assertFalse(SpendingBlock.isBlocked(null));
    }

    @Test public void aRequestThatCannotBeReadGoesOut() throws IOException {
        SpendingBlock.check(new Object(), null);
        SpendingBlock.check(null, null);
    }

    private enum Button { SHARE, GIFT, FAST_GIFT, DUMMY_GIFT, DUMMY_FAST_GIFT, GIFT_GOAL }

    @Test
    public void onlyTheGiftButtonsAreLeftOut() {
        assertEquals(Arrays.asList(Button.SHARE, Button.GIFT_GOAL),
                SpendingBlock.withoutGiftButtons(Arrays.asList(Button.values())));
        List<Button> noGifts = Collections.singletonList(Button.SHARE);
        assertSame(noGifts, SpendingBlock.withoutGiftButtons(noGifts));
        assertNull(SpendingBlock.withoutGiftButtons(null));
    }

    @Test
    public void linksToTheCoinWebsiteAreFound() {
        for (String link : new String[] {
                "https://www.tiktok.com/coin",
                "https://tiktok.com/coin?enter_from=live",
                "https://www.tiktok.com/en/coin/",
                "HTTPS://WWW.TIKTOK.COM/Coin#top",
                "sslocal://webcast_webview?url=https%3A%2F%2Fwww.tiktok.com%2Fcoin%3Fa%3D1",
                "aweme://open?link=sslocal%3A%2F%2Fw%3Furl%3Dhttps%253A%252F%252Ftiktok.com%252Fcoin",
        }) {
            assertTrue(link, SpendingBlock.isCoinSite(link));
        }
        for (String link : new String[] {
                "https://www.tiktok.com/coin/superfan",
                "https://www.tiktok.com/coin/superfan-us?x=1",
                "https://www.tiktok.com/@coin",
                "https://www.tiktok.com/coins",
                "https://www.tiktok.com/@someone/video/1",
                "https://nottiktok.com/coin",
                "https://example.com/coin",
                "sslocal://webcast_room?room_id=1",
                "",
        }) {
            assertFalse(link, SpendingBlock.isCoinSite(link));
        }
        assertTrue(SpendingBlock.holdLink(Uri.parse("https://www.tiktok.com/coin")));
        assertFalse(SpendingBlock.holdLink(Uri.parse("https://www.tiktok.com/live")));
        assertFalse(SpendingBlock.holdLink(null));
    }

    @Test
    public void onlyTikToksOwnChatNoticesAreLeftOut() {
        RoomMessage notice = new RoomMessage();
        assertFalse(SpendingBlock.isSystemNotice(notice));
        notice.content = "Content warning: be kind";
        assertFalse(SpendingBlock.isSystemNotice(notice));
        notice.content = "LIVE Match has started! Cheer on your creator, like the match, and send Gifts.";
        assertTrue(SpendingBlock.isSystemNotice(notice));
        notice.scene = "match_start";
        assertTrue(SpendingBlock.isSystemNotice(notice));
        notice.scene = "play_together_pick_notice";
        assertFalse(SpendingBlock.isSystemNotice(notice));
        notice.scene = null;
        notice.isWelcome = true;
        assertFalse(SpendingBlock.isSystemNotice(notice));
        assertFalse(SpendingBlock.isSystemNotice("a chat message"));
        assertFalse(SpendingBlock.isSystemNotice(null));
    }
}
