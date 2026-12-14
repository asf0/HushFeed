package com.bytedance.android.livesdk.model.message;

/** A stand-in for TikTok's own line in a LIVE chat, with the fields Hushfeed reads. */
public class RoomMessage {
    public String scene;
    public String content;
    public boolean isWelcome;
}
