package com.oxflow.android;

/** Plain-main checks for the anonymous heartbeat logic (no JUnit here). */
public class AnonymousStatsTest {
    static int passed = 0;
    static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError("FAIL: " + name);
        passed++;
    }
    public static void main(String[] args) {
        long t0 = 1700000000000L;
        check(AnonymousStats.HEARTBEAT_INTERVAL_MS == 5L * 60 * 1000,
                "interval 5 min");
        check(AnonymousStats.shouldSend(false, 0, t0), "first send immediate");
        check(!AnonymousStats.shouldSend(false, t0, t0 + 4 * 60 * 1000L),
                "not due at 4 min");
        check(AnonymousStats.shouldSend(false, t0, t0 + 5 * 60 * 1000L),
                "due at 5 min");
        check(!AnonymousStats.shouldSend(true, 0, t0), "excluded never sends");
        check(AnonymousStats.retryThrottled(t0, t0 + 30 * 1000L),
                "retry throttled under 1 min");
        check(!AnonymousStats.retryThrottled(t0, t0 + 61 * 1000L),
                "retry allowed after 1 min");
        check(!AnonymousStats.retryThrottled(0, t0), "no attempt not throttled");
        // author exclusion resolution
        check(AnonymousStats.resolveExcluded(true, false, false, false),
                "author marker excludes");
        check(AnonymousStats.resolveExcluded(true, false, true, false),
                "author marker beats stored include");
        check(!AnonymousStats.resolveExcluded(true, true, true, false),
                "explicit opt-in counts again");
        check(AnonymousStats.resolveExcluded(false, false, true, true),
                "stored exclude honoured");
        check(!AnonymousStats.resolveExcluded(false, false, false, false),
                "default counted");
        // emulator boolean only
        check(AnonymousStats.isEmulator("generic/sdk_gphone64_arm64/emu64a:14",
                "sdk_gphone64_arm64", "Google", "google", "emu64a",
                "sdk_gphone64_arm64", "ranchu"), "sdk emulator detected");
        check(AnonymousStats.isEmulator("unknown", "Android SDK built for x86",
                "unknown", "generic", "generic_x86", "sdk_x86", "goldfish"),
                "generic emulator detected");
        check(!AnonymousStats.isEmulator(
                "google/husky/husky:14/AP1A/123:user/release-keys",
                "Pixel 8 Pro", "Google", "google", "husky", "husky", "zuma"),
                "real Pixel not emulator");
        check(!AnonymousStats.isEmulator(null, null, null, null, null, null,
                null), "null traits not emulator");
        // payload: exact fields, nothing else
        String id = "123e4567-e89b-12d3-a456-426614174000";
        String body = AnonymousStats.payload(id, "1.1.6", false);
        check(body != null && body.equals(
                "{\"device_id\":\"" + id + "\",\"app\":\"oxflow-android\""
                + ",\"version\":\"1.1.6\",\"platform\":\"android\""
                + ",\"emulator\":false}"), "payload exact fields");
        check(AnonymousStats.payload(id, "1.1.6", true)
                .endsWith("\"emulator\":true}"), "payload emulator true");
        check(AnonymousStats.payload("bad id!", "1.1.6", false) == null,
                "bad device id rejected");
        check(AnonymousStats.payload(id, "1.1", false) == null,
                "bad version rejected");
        check(AnonymousStats.payload(id, "1.1.6\",\"x\":1", false) == null,
                "injection version rejected");
        check(AnonymousStats.HEARTBEAT_URL.endsWith("/stats/heartbeat"),
                "heartbeat endpoint");
        System.out.println("AnonymousStatsTest (oxflow-android) "
                + passed + "/" + passed + " passed");
    }
}
