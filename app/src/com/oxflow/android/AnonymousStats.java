package com.oxflow.android;

import java.util.Locale;

/**
 * Anonymous usage heartbeat (pure logic, unit-testable): random device id
 * + app id + version + platform + emulator boolean only. No account, no
 * location, no model, no usage content. Foreground heartbeat every
 * 5 minutes; the server aggregates by last-seen / first-seen day.
 * The author's own device is excluded (see MainActivity) and there is
 * no visible UI entry for this.
 */
final class AnonymousStats {
    private AnonymousStats() {}

    static final String APP_ID = "oxflow-android";
    static final String HEARTBEAT_URL =
            "https://asharechart-sync-gnw9jn.tianweiry.workers.dev/stats/heartbeat";

    /** Foreground heartbeat interval: every 5 minutes. */
    static final long HEARTBEAT_INTERVAL_MS = 5L * 60L * 1000L;

    /** Due to send: not excluded and 5 minutes since last success (first: now). */
    static boolean shouldSend(boolean excluded, long lastSentMs, long nowMs) {
        if (excluded) return false;
        if (lastSentMs <= 0) return true;
        return nowMs - lastSentMs >= HEARTBEAT_INTERVAL_MS;
    }

    /** Failure retry throttle: no retry within 1 minute of last attempt. */
    static boolean retryThrottled(long lastAttemptMs, long nowMs) {
        return lastAttemptMs > 0 && nowMs >= lastAttemptMs
                && nowMs - lastAttemptMs < 60L * 1000L;
    }

    static boolean validDeviceId(String id) {
        return id != null && id.matches("[A-Za-z0-9-]{16,64}");
    }

    static boolean validVersion(String v) {
        return v != null && v.matches("[0-9]+\\.[0-9]+\\.[0-9]+");
    }

    /**
     * Whether this device is excluded (pure logic): an author marker
     * (dashboard: owner password set / logged in; OxFlow: none, the
     * hidden long-press switch stores the choice) excludes by default
     * unless explicitly opted back in. Stored choice wins otherwise.
     */
    static boolean resolveExcluded(boolean authorMarker,
                                   boolean includeOptIn,
                                   boolean hasStored,
                                   boolean storedExcluded) {
        if (authorMarker && !includeOptIn) return true;
        if (hasStored) return storedExcluded;
        return false;
    }

    /**
     * Emulator boolean from Build traits (only the boolean is sent,
     * never model/brand). Review emulators are counted separately
     * from real devices server-side.
     */
    static boolean isEmulator(String fingerprint, String model,
                              String manufacturer, String brand,
                              String device, String product,
                              String hardware) {
        String fp = lower(fingerprint), mo = lower(model), mf = lower(manufacturer);
        String br = lower(brand), dv = lower(device), pr = lower(product);
        String hw = lower(hardware);
        if (fp.startsWith("generic") || fp.startsWith("unknown")
                || fp.contains("emulator") || fp.contains("sdk_gphone")) return true;
        if (mo.contains("google_sdk") || mo.contains("emulator")
                || mo.contains("android sdk built for")) return true;
        if (mf.contains("genymotion")) return true;
        if (br.startsWith("generic") && dv.startsWith("generic")) return true;
        if (pr.equals("sdk") || pr.equals("google_sdk") || pr.equals("sdk_x86")
                || pr.equals("sdk_google") || pr.equals("vbox86p")
                || pr.contains("emulator")) return true;
        return hw.equals("goldfish") || hw.equals("ranchu") || hw.contains("vbox");
    }

    private static String lower(String v) {
        return v == null ? "" : v.toLowerCase(Locale.US);
    }

    /**
     * Exact heartbeat payload: device_id / app / version / platform /
     * emulator, nothing else. Inputs are strictly validated first, so
     * plain concatenation cannot inject extra fields. Null = do not send.
     */
    static String payload(String deviceId, String version, boolean emulator) {
        if (!validDeviceId(deviceId) || !validVersion(version)) return null;
        return "{\"device_id\":\"" + deviceId
                + "\",\"app\":\"" + APP_ID
                + "\",\"version\":\"" + version
                + "\",\"platform\":\"android\""
                + ",\"emulator\":" + emulator + "}";
    }
}
