package com.oxflow.android;

import android.animation.*;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.provider.Settings;
import android.provider.DocumentsContract;
import android.database.Cursor;
import android.text.*;
import android.view.*;
import android.widget.*;
import android.webkit.*;
import android.net.http.SslError;
import com.yausername.youtubedl_android.*;
import com.yausername.youtubedl_android.mapper.*;
import com.yausername.ffmpeg.FFmpeg;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * OxFlow Android v1.1.6 — minimal, Seal-inspired restraint (layout idea only).
 * Home: title + one link box + parse button. Queue on home, history/settings
 * behind top icons. No cover image, no promo copy, no login flow: public
 * content downloads directly; failures show one readable line.
 */
public class MainActivity extends Activity {
    boolean dark, en;
    int bg, card, ink, sub, line, accent, accentFill, onAccent = 0xFFFFFFFF, danger;
    AmbientView ambient;
    FrameLayout fmtWrap; View fmtIndicator; boolean fmtPlaced, fmtAnimating, homeEntered;
    LinearLayout homeCol;
    TextView motionValue;
    SharedPreferences sp;
    EditText urlBox;
    TextView status, titleView, metaView, clearBtn;
    ProgressBar spinner;
    Button parseBtn;
    LinearLayout resultBox, formatsBox, queueBox, queueHead, historyBox, fmtRow;
    TextView queueClearBtn, queueHint, historyClearBtn;
    String actualTier = "";
    Button downloadBtn;
    static final int[] FMT_CAPS = {0, 1080, 720, 480, -1}; // 0=best, -1=audio
    int homeFmt() {
        if (sp.contains("homeFmt")) return sp.getInt("homeFmt", 0);
        int d = sp.getInt("defFmt", 0); // migrate v1.0.3 default-format pref
        return d == 1 ? 2 : d == 2 ? 4 : 0;
    }
    String fmtLabel(int i) {
        switch (i) {
            case 1: return "1080p";
            case 2: return "720p";
            case 3: return "480p";
            case 4: return t("声音 MP3", "MP3");
            default: return t("最高", "Best");
        }
    }
    View homePage, historyPage, settingsPage, loginPage;
    TextView ytLoginValue;
    WebView loginWeb; String loginReturnUrl = "";
    VideoInfo info; String currentUrl = ""; String parseClient = null;
    // YouTube bot-check rotation: clients that answer without login when
    // the default chain is refused (verified 2026-12-28 on Shorts link).
    static final String[] YT_CLIENTS = {null, "tv_embedded", "android_testsuite",
            "visionos", "android_vr", "android_creator", "ios_creator", "android_music"};
    // Signed in: web clients first (they honour the login cookies).
    static final String[] YT_CLIENTS_LOGIN = {null, "web_safari", "mweb",
            "tv_embedded", "android_testsuite", "visionos"};
    ExecutorService pool = Executors.newFixedThreadPool(3);
    volatile int engineState = 0; // 0 preparing, 1 ready, 2 failed
    volatile boolean parsing = false;
    List<Task> tasks = Collections.synchronizedList(new ArrayList<Task>());
    int taskSeq = 0;
    final Handler statsHandler = new Handler(Looper.getMainLooper());
    /** Anonymous heartbeat tick: foreground only, every 5 minutes. */
    final Runnable statsTicker = new Runnable() {
        @Override public void run() {
            sendAnonymousHeartbeat();
            statsHandler.postDelayed(this, AnonymousStats.HEARTBEAT_INTERVAL_MS);
        }
    };

    static class Task {
        int id; String title, url, format, label; boolean audio; int cap; boolean hlsTried;
        String client; int clientIdx;
        volatile float pct = -1; volatile long eta = -1;
        volatile String state = "queued", msg = "", speed = "";
        TextView rowMeta, rowPct; ProgressBar bar; Button btn; Uri savedUri;
        View rowWrap; volatile boolean removed; String sizeLabel = "";
        int shownPct = -1; ValueAnimator pctAnim;
    }

    String t(String zh, String e) { return en ? e : zh; }
    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    void ui(Runnable r) { runOnUiThread(r); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences("oxflow", MODE_PRIVATE);
        // v1.0.3: login-cookie import removed; drop any previously imported file.
        try { new File(getFilesDir(), "cookies.txt").delete(); } catch (Throwable ignored) {}
        int mode = sp.getInt("themeMode", sp.contains("dark") ? (sp.getBoolean("dark", false) ? 2 : 1) : 0);
        dark = mode == 2 || (mode == 0 && (getResources().getConfiguration().uiMode & 0x30) == 0x20);
        en = sp.getBoolean("en", false);
        DownloadService.handler = (action, taskId) -> {
            for (Task tk : tasks) if (tk.id == taskId) {
                if (DownloadService.ACT_PAUSE.equals(action)) pauseTask(tk);
                else if (DownloadService.ACT_RESUME.equals(action)) runTask(tk);
                else if (DownloadService.ACT_CANCEL.equals(action)) cancelTask(tk);
                break;
            }
        };
        try { buildUi(); } catch (Throwable e) { showFatal(e); return; }
        initEngine();
        handleShare(getIntent());
        sendAnonymousHeartbeat();
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); handleShare(i); }
    void handleShare(Intent i) {
        if (i != null && Intent.ACTION_SEND.equals(i.getAction())) {
            String s = i.getStringExtra(Intent.EXTRA_TEXT);
            if (s != null && urlBox != null) { urlBox.setText(extractUrl(s)); parse(); }
        }
    }
    static String extractUrl(String s) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("https?://[^\\s，。；、）】」』]+").matcher(s);
            if (m.find()) return canonical(m.group().replaceAll("[.,;!?]+$", ""));
        } catch (Throwable ignored) {}
        return canonical(s.trim());
    }
    static String canonical(String u) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?:youtu\\.be/|youtube\\.com/(?:watch\\?v=|shorts/|live/))([A-Za-z0-9_-]{6,})")
                .matcher(u);
            if (m.find()) return "https://www.youtube.com/watch?v=" + m.group(1);
            // Overseas Xiaohongshu host is not recognised by the engine;
            // the same note path on the main host is.
            if (u.contains("rednote.com/explore/") || u.contains("rednote.com/discovery/item/"))
                return u.replace("://www.rednote.com/", "://www.xiaohongshu.com/")
                        .replace("://rednote.com/", "://www.xiaohongshu.com/");
        } catch (Throwable ignored) {}
        return u;
    }
    static boolean isXhsNote(String u) {
        return u.contains("xiaohongshu.com/explore/")
                || u.contains("xiaohongshu.com/discovery/item/");
    }
    /**
     * Xiaohongshu share links (xhslink.com) are not recognised by the
     * engine at all — it only matches the real note URL. Follow the
     * short link's redirect ourselves (keeping xsec_token) and hand the
     * engine the note URL. Stop as soon as we reach the note; never
     * follow onward into a login page. Runs on a background thread.
     */
    static String resolveShortLink(String url) {
        String host;
        try { host = new java.net.URL(url).getHost().toLowerCase(); }
        catch (Throwable e) { return url; }
        boolean xhsShort = host.contains("xhslink.");
        if (!xhsShort && isXhsNote(url)) return url;
        if (!xhsShort && !host.contains("xiaohongshu.com")
                && !host.contains("rednote.com")) return url;
        String cur = url;
        for (int hop = 0; hop < 5; hop++) {
            java.net.HttpURLConnection c = null;
            try {
                c = (java.net.HttpURLConnection) new java.net.URL(cur).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(8000); c.setReadTimeout(8000);
                c.setRequestProperty("User-Agent",
                        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 "
                        + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36");
                int code = c.getResponseCode();
                String loc = c.getHeaderField("Location");
                if (code < 300 || code >= 400 || loc == null) break;
                cur = new java.net.URL(new java.net.URL(cur), loc).toString();
                String fixed = canonical(cur);
                if (isXhsNote(fixed)) return fixed;
                if (cur.contains("/login") && cur.contains("redirectPath=")) {
                    String rp = cur.substring(cur.indexOf("redirectPath=") + 13);
                    int amp = rp.indexOf('&'); if (amp > 0) rp = rp.substring(0, amp);
                    String dec = java.net.URLDecoder.decode(rp, "UTF-8");
                    fixed = canonical(dec);
                    if (isXhsNote(fixed)) return fixed;
                    break;
                }
            } catch (Throwable e) {
                break;
            } finally {
                if (c != null) c.disconnect();
            }
        }
        String fixed = canonical(cur);
        return isXhsNote(fixed) ? fixed : url;
    }

    // ---------- palette / drawables (press feedback on everything) ----------
    void palette() {
        if (dark) { bg = 0xFF10151C; card = 0xFF1A212C; ink = 0xFFF2F5F8; sub = 0xFFA9BAC9;
            line = 0xFF2C3745; accent = 0xFF6FA8D8; accentFill = 0xFF35709F; danger = 0xFFFF8A7A; }
        else { bg = 0xFFF7F8FA; card = 0xFFFFFFFF; ink = 0xFF141C26; sub = 0xFF55677A;
            line = 0xFFD6DEE7; accent = 0xFF2E5E8C; accentFill = 0xFF2E5E8C; danger = 0xFFC0392B; }
    }
    /** Motion runs only when the in-app switch and the system both allow it. */
    boolean motionOn() {
        float scale = 1f;
        try {
            scale = Settings.Global.getFloat(getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        } catch (Throwable ignored) {}
        return MotionLogic.effectiveMotion(sp.getBoolean("motion", true), scale);
    }
    boolean systemMotionOff() {
        try {
            return Settings.Global.getFloat(getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
        } catch (Throwable e) { return false; }
    }
    /** Translucent glass surface: tint + hairline highlight, no refraction. */
    GradientDrawable glassBg(int r) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                dark ? new int[]{0xE62A3544, 0xD91A212C}
                     : new int[]{0xF2FFFFFF, 0xE6F2F6FA});
        g.setCornerRadius(dp(r));
        g.setStroke(dp(1), dark ? 0xFF3A4A5E : 0xFFD6DEE7);
        return g;
    }
    /** Press feedback: scale to 0.96, never on disabled views. */
    void addPressScale(View v) {
        v.setOnTouchListener((view, e) -> {
            if (!motionOn() || !view.isEnabled()) return false;
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN)
                view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(150)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            else if (e.getActionMasked() == MotionEvent.ACTION_UP
                    || e.getActionMasked() == MotionEvent.ACTION_CANCEL)
                view.animate().scaleX(1f).scaleY(1f).setDuration(150)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            return false;
        });
    }
    /**
     * Slow ambient light behind every page: two soft colour glows drifting
     * on an 18s loop. Only light moves — no blur or refraction passes, so
     * downloads never pay for it. Stops in background / reduced motion.
     */
    class AmbientView extends View {
        float phase = 0f; ValueAnimator anim;
        AmbientView() { super(MainActivity.this); }
        void start() {
            if (!motionOn()) { stop(); invalidate(); return; }
            if (anim != null && anim.isRunning()) return;
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(18000);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setRepeatMode(ValueAnimator.REVERSE);
            anim.setInterpolator(new android.view.animation.LinearInterpolator());
            anim.addUpdateListener(a -> { phase = (float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        }
        void stop() { if (anim != null) { anim.cancel(); anim = null; } }
        @Override protected void onDraw(Canvas c) {
            c.drawColor(bg);
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            float t = phase;
            glow(c, w * (0.18f + 0.22f * t), h * 0.10f, w * 0.85f,
                    dark ? 0x6635709F : 0x3D7FB2D9);
            glow(c, w * (0.92f - 0.20f * t), h * (0.42f + 0.10f * t), w * 0.75f,
                    dark ? 0x4D2E5E8C : 0x30B8D4EE);
            glow(c, w * 0.30f, h * (0.98f - 0.08f * t), w * 0.9f,
                    dark ? 0x331D2C3E : 0x24D8E8F4);
        }
        void glow(Canvas c, float cx, float cy, float r, int color) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(new RadialGradient(cx, cy, r,
                    new int[]{color, color & 0x00FFFFFF},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, p);
        }
    }
    @Override protected void onResume() {
        super.onResume();
        if (ambient != null) ambient.start();
        statsHandler.removeCallbacks(statsTicker);
        sendAnonymousHeartbeat();
        statsHandler.postDelayed(statsTicker,
                AnonymousStats.HEARTBEAT_INTERVAL_MS);
    }
    @Override protected void onPause() {
        if (ambient != null) ambient.stop();
        statsHandler.removeCallbacks(statsTicker);
        super.onPause();
    }

    // ---------- anonymous usage heartbeat (no visible UI entry) ----------
    // Random device id + app + version + platform + emulator boolean only;
    // no account/location/model/usage content. Silent on failure.
    // Author's own phone: long-press the OxFlow row in Settings > About
    // to exclude/include this device (hidden switch, toast confirms).
    boolean statsExcluded() {
        try {
            return AnonymousStats.resolveExcluded(false, false,
                    sp.contains("stats_excluded"),
                    sp.getBoolean("stats_excluded", false));
        } catch (Throwable e) { return false; }
    }
    void toggleStatsExcluded() {
        boolean next = !statsExcluded();
        sp.edit().putBoolean("stats_excluded", next).apply();
        toast(next ? t("本机已排除统计", "This device is excluded from stats")
                   : t("本机已计入统计", "This device is counted in stats"));
        if (!next) sendAnonymousHeartbeat();
    }
    void sendAnonymousHeartbeat() {
        try {
            if (sp == null) return;
            String version = appVersion().replaceFirst("^v", "");
            if (!AnonymousStats.validVersion(version)) return;
            long now = System.currentTimeMillis();
            long lastSent = 0, lastAttempt = 0;
            try { lastSent = sp.getLong("stats_last_heartbeat_ms", 0); }
            catch (Throwable ignored) {}
            if (!AnonymousStats.shouldSend(statsExcluded(), lastSent, now)) return;
            try { lastAttempt = sp.getLong("stats_last_attempt", 0); }
            catch (Throwable ignored) {}
            if (AnonymousStats.retryThrottled(lastAttempt, now)) return;
            String deviceId = "";
            try { deviceId = sp.getString("stats_device_id", ""); }
            catch (Throwable ignored) {}
            if (!AnonymousStats.validDeviceId(deviceId)) {
                deviceId = UUID.randomUUID().toString();
                sp.edit().putString("stats_device_id", deviceId).apply();
            }
            final String body = AnonymousStats.payload(deviceId, version,
                    AnonymousStats.isEmulator(Build.FINGERPRINT, Build.MODEL,
                            Build.MANUFACTURER, Build.BRAND, Build.DEVICE,
                            Build.PRODUCT, Build.HARDWARE));
            if (body == null) return;
            sp.edit().putLong("stats_last_attempt", now).apply();
            new Thread(() -> {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL(
                            AnonymousStats.HEARTBEAT_URL).openConnection();
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(8000);
                    c.setRequestMethod("POST");
                    c.setRequestProperty("Content-Type", "application/json");
                    c.setDoOutput(true);
                    byte[] bytes = body.getBytes("UTF-8");
                    c.setFixedLengthStreamingMode(bytes.length);
                    OutputStream out = c.getOutputStream();
                    out.write(bytes);
                    out.close();
                    if (c.getResponseCode() == 200) {
                        sp.edit().putLong("stats_last_heartbeat_ms", now).apply();
                    }
                } catch (Throwable ignored) {
                    // Silent: next foreground tick (5 min) retries.
                } finally {
                    if (c != null) c.disconnect();
                }
            }, "anon-stats").start();
        } catch (Throwable ignored) {}
    }
    static int shade(int c, float f) {
        return Color.rgb((int) (Color.red(c) * f), (int) (Color.green(c) * f), (int) (Color.blue(c) * f));
    }
    GradientDrawable round(int color, int r) {
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(r)); return g;
    }
    /** Background with visible pressed + disabled states. */
    StateListDrawable pressBg(int color, int r) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, round(shade(color, dark ? 1.35f : 0.82f), r));
        s.addState(new int[]{-android.R.attr.state_enabled}, round(dark ? 0xFF333D4A : 0xFFC7D2DE, r));
        s.addState(new int[]{}, round(color, r));
        return s;
    }
    StateListDrawable outlineBg(int r) {
        StateListDrawable s = new StateListDrawable();
        GradientDrawable pressed = round(dark ? 0xFF232D3A : 0xFFE7EDF4, r);
        pressed.setStroke(dp(1), accent);
        GradientDrawable normal = glassBg(r);
        s.addState(new int[]{android.R.attr.state_pressed}, pressed);
        s.addState(new int[]{}, normal);
        return s;
    }
    TextView tv(String s, int size, int color, boolean bold) {
        TextView v = new TextView(this); v.setText(s); v.setTextSize(size); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD); return v;
    }
    Button btn(String s, boolean primary) {
        Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setTextSize(15);
        if (primary) b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary ? onAccent : ink);
        b.setBackground(primary ? pressBg(accentFill, 14) : outlineBg(14));
        b.setStateListAnimator(null); b.setElevation(0);
        b.setMinHeight(dp(48)); b.setPadding(dp(12), 0, dp(12), 0);
        addPressScale(b);
        return b;
    }
    TextView iconBtn(String glyph) {
        TextView v = tv(glyph, 20, ink, false);
        v.setGravity(Gravity.CENTER); v.setClickable(true); v.setFocusable(true);
        v.setBackground(pressBg(dark ? 0xFF1A212C : 0xFFEDF1F6, 999));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        addPressScale(v);
        return v;
    }
    LinearLayout.LayoutParams lp(int w, int h, int mt) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h); p.topMargin = dp(mt); return p;
    }

    // ---------- UI ----------
    /** Status/nav bars follow the app theme instead of system black. */
    void applySystemBars() {
        try {
            android.view.Window w = getWindow();
            w.setStatusBarColor(bg); w.setNavigationBarColor(bg);
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(bg));
            int flags = w.getDecorView().getSystemUiVisibility();
            if (dark) flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            else flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            w.getDecorView().setSystemUiVisibility(flags);
        } catch (Throwable ignored) {}
    }
    /** Dialogs follow the app theme; destructive action reads red. */
    AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, dark
                ? android.R.style.Theme_Material_Dialog_Alert
                : android.R.style.Theme_Material_Light_Dialog_Alert);
    }
    void showDialog(AlertDialog.Builder b) {
        AlertDialog d = b.create(); d.show();
        try {
            Button pos = d.getButton(AlertDialog.BUTTON_POSITIVE);
            if (pos != null) pos.setTextColor(danger);
            Button neg = d.getButton(AlertDialog.BUTTON_NEGATIVE);
            if (neg != null) neg.setTextColor(accent);
        } catch (Throwable ignored) {}
    }
    void buildUi() {
        palette();
        applySystemBars();
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(bg);
        if (ambient != null) ambient.stop();
        ambient = new AmbientView();
        frame.addView(ambient, new FrameLayout.LayoutParams(-1, -1));
        homePage = buildHome(); historyPage = buildHistory(); settingsPage = buildSettings();
        loginPage = buildLogin();
        frame.addView(homePage, new FrameLayout.LayoutParams(-1, -1));
        frame.addView(historyPage, new FrameLayout.LayoutParams(-1, -1));
        frame.addView(settingsPage, new FrameLayout.LayoutParams(-1, -1));
        frame.addView(loginPage, new FrameLayout.LayoutParams(-1, -1));
        historyPage.setVisibility(View.GONE); settingsPage.setVisibility(View.GONE);
        loginPage.setVisibility(View.GONE);
        setContentView(frame);
        ambient.start();
        if (info != null) showInfo(info);
        refreshEngineStatus();
        staggerHomeOnce();
    }
    void rebuild() {
        String u = urlBox == null ? "" : urlBox.getText().toString();
        int page = settingsPage != null && settingsPage.getVisibility() == View.VISIBLE ? 2
                 : historyPage != null && historyPage.getVisibility() == View.VISIBLE ? 1 : 0;
        buildUi(); urlBox.setText(u);
        if (page == 1) showPage(historyPage); else if (page == 2) showPage(settingsPage);
    }
    void showPage(View p) {
        if (p == settingsPage) refreshYtLoginRow();
        homePage.setVisibility(p == homePage ? View.VISIBLE : View.GONE);
        historyPage.setVisibility(p == historyPage ? View.VISIBLE : View.GONE);
        settingsPage.setVisibility(p == settingsPage ? View.VISIBLE : View.GONE);
        if (loginPage != null) loginPage.setVisibility(p == loginPage ? View.VISIBLE : View.GONE);
    }

    /** First entry only: home blocks rise in semantic order, 70ms apart. */
    void staggerHomeOnce() {
        if (homeEntered || homeCol == null) return;
        homeEntered = true;
        if (!motionOn()) return;
        int step = 0;
        for (int i = 0; i < homeCol.getChildCount(); i++) {
            View v = homeCol.getChildAt(i);
            if (v.getVisibility() != View.VISIBLE) continue;
            v.setAlpha(0f); v.setTranslationY(dp(12));
            v.animate().alpha(1f).translationY(0).setDuration(300)
                    .setStartDelay(step++ * 70L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .start();
        }
    }
    ImageView bullIcon(int sizeDp) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(R.mipmap.ic_launcher);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xF2FFFFFF, 0xD9E8F0F7});
        g.setCornerRadius(dp(10)); g.setStroke(dp(1), line);
        iv.setBackground(g); iv.setClipToOutline(true);
        iv.setPadding(dp(2), dp(2), dp(2), dp(2));
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        iv.setContentDescription("OxFlow");
        return iv;
    }
    // swipe right / system back: subpage -> home first; home -> exit
    float touchX, touchY; boolean swipeTracking;
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        try {
            boolean onSub = homePage != null && homePage.getVisibility() != View.VISIBLE;
            if (onSub) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    touchX = e.getX(); touchY = e.getY(); swipeTracking = true;
                } else if (e.getAction() == MotionEvent.ACTION_MOVE && swipeTracking) {
                    float dx = e.getX() - touchX, dy = Math.abs(e.getY() - touchY);
                    if (dx > dp(72) && dx > dy * 1.6f) {
                        swipeTracking = false;
                        showPage(homePage);
                        if (homePage != null) {
                            homePage.setTranslationX(dp(28)); homePage.setAlpha(0.6f);
                            homePage.animate().translationX(0).alpha(1f).setDuration(180).start();
                        }
                        return true;
                    }
                } else if (e.getAction() == MotionEvent.ACTION_UP
                        || e.getAction() == MotionEvent.ACTION_CANCEL) swipeTracking = false;
            }
        } catch (Throwable ignored) {}
        return super.dispatchTouchEvent(e);
    }
    @Override public void onBackPressed() {
        if (homePage != null && homePage.getVisibility() != View.VISIBLE) showPage(homePage);
        else super.onBackPressed();
    }
    View buildHome() {
        LinearLayout shell = new LinearLayout(this); shell.setOrientation(LinearLayout.VERTICAL);
        // top icons: history / settings
        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(16), dp(14), dp(16), dp(4));
        top.addView(bullIcon(40));
        TextView appName = tv("OxFlow", 22, ink, true);
        LinearLayout.LayoutParams anp = new LinearLayout.LayoutParams(-2, -2); anp.leftMargin = dp(10);
        top.addView(appName, anp);
        top.addView(new View(this), new LinearLayout.LayoutParams(0, dp(44), 1));
        TextView hist = tv(t("历史", "History"), 14, ink, true);
        hist.setGravity(Gravity.CENTER); hist.setClickable(true); hist.setFocusable(true);
        hist.setBackground(pressBg(dark ? 0xFF1A212C : 0xFFEDF1F6, 999));
        hist.setPadding(dp(16), 0, dp(16), 0);
        hist.setContentDescription(t("历史记录", "History"));
        hist.setOnClickListener(v -> { renderHistory(); showPage(historyPage); });
        top.addView(hist, new LinearLayout.LayoutParams(-2, dp(44)));
        TextView gear = iconBtn("⚙"); gear.setContentDescription(t("设置", "Settings"));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(44), dp(44)); gp.leftMargin = dp(10);
        gear.setLayoutParams(gp);
        gear.setOnClickListener(v -> showPage(settingsPage));
        top.addView(gear);
        shell.addView(top);

        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(22), dp(22), dp(22), dp(20));
        homeCol = col;
        sv.addView(col);
        shell.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));

        // link box: input + clear + paste inside
        LinearLayout box = new LinearLayout(this); box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(outlineBg(14)); box.setPadding(dp(16), dp(4), dp(8), dp(4));
        urlBox = new EditText(this);
        urlBox.setHint(t("视频链接", "Video link"));
        urlBox.setTextColor(ink); urlBox.setHintTextColor(sub); urlBox.setTextSize(16);
        urlBox.setBackground(null); urlBox.setSingleLine(true);
        urlBox.setHighlightColor((accent & 0x00FFFFFF) | 0x55000000);
        urlBox.setMinHeight(dp(52)); urlBox.setPadding(0, dp(12), dp(6), dp(12));
        urlBox.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        urlBox.setOnEditorActionListener((v, a, e) -> { parse(); return true; });
        box.addView(urlBox, new LinearLayout.LayoutParams(0, -2, 1));
        clearBtn = tv("✕", 15, sub, false); clearBtn.setGravity(Gravity.CENTER);
        clearBtn.setContentDescription(t("清空链接", "Clear link"));
        clearBtn.setClickable(true); clearBtn.setBackground(pressBg(dark ? 0xFF232D3A : 0xFFEDF1F6, 999));
        clearBtn.setVisibility(View.GONE);
        clearBtn.setOnClickListener(v -> { urlBox.setText(""); hideResult(); });
        box.addView(clearBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));
        urlBox.addTextChangedListener(new TextWatcher() {
            public void afterTextChanged(Editable s) {
                clearBtn.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                String txt = s.toString().trim();
                if (resultBox != null && resultBox.getVisibility() == View.VISIBLE
                        && (txt.isEmpty() || !extractUrl(txt).equals(currentUrl)))
                    hideResult();
            }
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
        });
        TextView paste = tv(t("粘贴", "Paste"), 14, accent, true);
        paste.setGravity(Gravity.CENTER); paste.setClickable(true);
        paste.setBackground(pressBg(dark ? 0xFF1D2C3E : 0xFFE3EDF6, 999));
        paste.setPadding(dp(16), 0, dp(16), 0);
        paste.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence s = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                if (s != null && s.length() > 0) {
                    hideResult();
                    urlBox.setText(extractUrl(s.toString()));
                    urlBox.setSelection(urlBox.getText().length());
                    setStatus("", sub);
                } else setStatus(t("剪贴板是空的", "Clipboard is empty"), danger);
            } else setStatus(t("剪贴板是空的", "Clipboard is empty"), danger);
        });
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-2, dp(44)); pp.leftMargin = dp(6);
        box.addView(paste, pp);
        col.addView(box, lp(-1, -2, 6));

        // format choice on home, before parsing; remembered.
        // A pill indicator slides under the chips to the selected format.
        fmtWrap = new FrameLayout(this);
        fmtIndicator = new View(this);
        fmtIndicator.setBackground(round(accentFill, 999));
        fmtPlaced = false;
        fmtWrap.addView(fmtIndicator, new FrameLayout.LayoutParams(0, dp(44)));
        fmtRow = new LinearLayout(this);
        fmtWrap.addView(fmtRow, new FrameLayout.LayoutParams(-1, dp(44)));
        buildFmtRow();
        col.addView(fmtWrap, lp(-1, dp(44), 12));

        // status line: spinner + one short line, fixed height so nothing jumps
        LinearLayout stRow = new LinearLayout(this); stRow.setGravity(Gravity.CENTER_VERTICAL);
        spinner = new ProgressBar(this); spinner.setVisibility(View.GONE);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(accent));
        stRow.addView(spinner, new LinearLayout.LayoutParams(dp(18), dp(18)));
        status = tv("", 13, sub, false);
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(0, -2, 1); stp.leftMargin = dp(8);
        stRow.addView(status, stp);
        col.addView(stRow, lp(-1, dp(28), 6));

        // result: title + meta + quality/audio choices (no cover image)
        resultBox = new LinearLayout(this); resultBox.setOrientation(LinearLayout.VERTICAL);
        resultBox.setVisibility(View.GONE);
        titleView = tv("", 16, ink, true); titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        resultBox.addView(titleView);
        metaView = tv("", 13, sub, false);
        resultBox.addView(metaView, lp(-1, -2, 4));
        formatsBox = new LinearLayout(this); formatsBox.setOrientation(LinearLayout.VERTICAL);
        resultBox.addView(formatsBox, lp(-1, -2, 10));
        col.addView(resultBox, lp(-1, -2, 8));

        // queue (only when there are tasks)
        queueHead = new LinearLayout(this); queueHead.setGravity(Gravity.CENTER_VERTICAL);
        queueHead.addView(tv(t("下载队列", "Downloads"), 16, ink, true));
        queueHead.addView(new View(this), new LinearLayout.LayoutParams(0, dp(40), 1));
        queueClearBtn = tv(t("清空", "Clear"), 14, accent, true);
        queueClearBtn.setGravity(Gravity.CENTER); queueClearBtn.setClickable(true);
        queueClearBtn.setBackground(pressBg(dark ? 0xFF1D2C3E : 0xFFE3EDF6, 999));
        queueClearBtn.setPadding(dp(16), 0, dp(16), 0);
        queueClearBtn.setContentDescription(t("清空已完成和失败记录", "Clear finished records"));
        queueClearBtn.setOnClickListener(v -> confirmClearQueue());
        queueHead.addView(queueClearBtn, new LinearLayout.LayoutParams(-2, dp(44)));
        queueHead.setVisibility(tasks.isEmpty() ? View.GONE : View.VISIBLE);
        col.addView(queueHead, lp(-1, -2, 26));
        queueHint = tv(t("拖 ⋮⋮ 排序 · 左划删除记录 · 删除记录不删已下载文件",
                "Drag ⋮⋮ to reorder · swipe left to delete · files are kept"), 12, sub, false);
        queueHint.setVisibility(tasks.isEmpty() ? View.GONE : View.VISIBLE);
        col.addView(queueHint, lp(-1, -2, 2));
        queueBox = new LinearLayout(this); queueBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(queueBox, lp(-1, -2, 8));
        for (Task tk : tasks) addTaskRow(tk, false);

        // bottom parse button: big, state always visible
        LinearLayout bottom = new LinearLayout(this);
        bottom.setPadding(dp(22), dp(10), dp(22), dp(22));
        parseBtn = btn(t("解析", "Parse"), true); parseBtn.setTextSize(17);
        parseBtn.setOnClickListener(v -> parse());
        bottom.addView(parseBtn, new LinearLayout.LayoutParams(-1, dp(56)));
        shell.addView(bottom);
        return shell;
    }

    /** One strongest action per screen: download when a result is shown,
     *  parse otherwise. */
    void setParsePrimary(boolean primary) {
        if (parseBtn == null) return;
        parseBtn.setBackground(primary ? pressBg(accentFill, 14) : outlineBg(14));
        parseBtn.setTextColor(primary ? onAccent : ink);
    }
    void hideResult() {
        actualTier = "";
        if (resultBox != null) resultBox.setVisibility(View.GONE);
        setParsePrimary(true);
        buildFmtRow();
    }
    /** Strip hashtag spam so titles read once, short. */
    static String cleanTitle(String title) {
        if (title == null) return "";
        String c = title.replaceAll("#[^\\s#]+", " ").replaceAll("\\s+", " ").trim();
        return c.isEmpty() ? title.trim() : c;
    }
    void buildFmtRow() { buildFmtRow(false); }
    void buildFmtRow(boolean animate) {
        if (fmtRow == null) return;
        fmtRow.removeAllViews();
        int sel = homeFmt();
        for (int i = 0; i < FMT_CAPS.length; i++) {
            final int idx = i;
            // Actual tier alone fits the chip; "最高·1920p" clipped on
            // narrow screens. The download button repeats the tier.
            String capText = (i == sel && !actualTier.isEmpty())
                    ? actualTier : fmtLabel(i);
            TextView c = tv(capText, capText.length() >= 6 ? 12 : 14,
                    i == sel ? onAccent : ink, i == sel);
            c.setSingleLine(true); c.setEllipsize(TextUtils.TruncateAt.END);
            c.setPadding(dp(2), 0, dp(2), 0);
            c.setGravity(Gravity.CENTER); c.setClickable(true); c.setFocusable(true);
            c.setBackground(i == sel ? null : outlineBg(999));
            c.setOnClickListener(v -> {
                actualTier = "";
                sp.edit().putInt("homeFmt", idx).apply();
                buildFmtRow(true);
                if (info != null && resultBox.getVisibility() == View.VISIBLE) showInfo(info);
            });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(44), 1);
            if (i > 0) cp.leftMargin = dp(8);
            fmtRow.addView(c, cp);
        }
        placeFmtIndicator(sel, animate);
    }
    void placeFmtIndicator(int sel, boolean animate) {
        if (fmtWrap == null || fmtIndicator == null || fmtRow == null) return;
        fmtWrap.post(() -> {
            if (sel < 0 || sel >= fmtRow.getChildCount()) return;
            View chip = fmtRow.getChildAt(sel);
            int x = chip.getLeft(), w = chip.getWidth();
            if (w <= 0) return;
            FrameLayout.LayoutParams ip =
                    (FrameLayout.LayoutParams) fmtIndicator.getLayoutParams();
            if (!animate && fmtAnimating) return; // let the slide finish
            if (!fmtPlaced || !motionOn() || !animate) {
                ip.width = w; ip.leftMargin = x;
                fmtIndicator.setLayoutParams(ip);
                fmtIndicator.setTranslationX(0);
                fmtPlaced = true;
                return;
            }
            int fromX = ip.leftMargin, fromW = ip.width;
            fmtAnimating = true;
            ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
            a.setDuration(300);
            a.setInterpolator(new android.view.animation.DecelerateInterpolator());
            a.addUpdateListener(an -> {
                float f = (float) an.getAnimatedValue();
                ip.leftMargin = Math.round(fromX + (x - fromX) * f);
                ip.width = Math.round(fromW + (w - fromW) * f);
                fmtIndicator.setLayoutParams(ip);
            });
            a.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator an) { fmtAnimating = false; }
                @Override public void onAnimationCancel(Animator an) { fmtAnimating = false; }
            });
            a.start();
        });
    }
    LinearLayout subPage(String title, View right) {
        LinearLayout shell = new LinearLayout(this); shell.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(16), dp(14), dp(16), dp(4));
        TextView back = iconBtn("←"); back.setContentDescription(t("返回", "Back"));
        back.setOnClickListener(v -> showPage(homePage));
        top.addView(back);
        LinearLayout.LayoutParams bip = new LinearLayout.LayoutParams(dp(32), dp(32));
        bip.leftMargin = dp(10);
        ImageView bull = bullIcon(32); bull.setLayoutParams(bip); top.addView(bull);
        TextView nm = tv("OxFlow", 17, ink, true);
        LinearLayout.LayoutParams nmp = new LinearLayout.LayoutParams(-2, -2); nmp.leftMargin = dp(8);
        top.addView(nm, nmp);
        if (right != null) {
            top.addView(new View(this), new LinearLayout.LayoutParams(0, dp(44), 1));
            top.addView(right);
        }
        shell.addView(top);
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(22), dp(16), dp(22), dp(24));
        col.addView(tv(title, 30, ink, true));
        sv.addView(col);
        shell.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        shell.setTag(col);
        return shell;
    }
    View buildHistory() {
        TextView clear = tv(t("清空", "Clear"), 14, accent, true);
        clear.setGravity(Gravity.CENTER); clear.setClickable(true);
        clear.setBackground(pressBg(dark ? 0xFF1D2C3E : 0xFFE3EDF6, 999));
        clear.setPadding(dp(16), 0, dp(16), 0);
        clear.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(44)));
        clear.setOnClickListener(v -> confirmClearHistory());
        historyClearBtn = clear;
        LinearLayout shell = subPage(t("历史", "History"), clear);
        LinearLayout col = (LinearLayout) shell.getTag();
        historyBox = new LinearLayout(this); historyBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(historyBox, lp(-1, -2, 14));
        renderHistory();
        return shell;
    }
    void renderHistory() {
        if (historyBox == null) return;
        historyBox.removeAllViews();
        String h = sp.getString("history", "");
        if (historyClearBtn != null)
            historyClearBtn.setVisibility(h.isEmpty() ? View.GONE : View.VISIBLE);
        if (h.isEmpty()) { historyBox.addView(tv(t("暂无记录", "No history yet"), 14, sub, false)); return; }
        historyBox.addView(tv(t("左划删除单条 · 删除记录不删已下载文件",
                "Swipe left to delete · files are kept"), 12, sub, false), lp(-1, -2, 0));
        for (String hline : h.split("\n")) {
            final String lineText = hline;
            LinearLayout fg = new LinearLayout(this); fg.setOrientation(LinearLayout.VERTICAL);
            fg.setBackground(round(dark ? 0xFF161E29 : 0xFFF2F6FA, 12));
            TextView v = tv(cleanTitle(hline), 15, ink, false);
            v.setMaxLines(2); v.setEllipsize(TextUtils.TruncateAt.END);
            v.setPadding(dp(14), dp(12), dp(14), dp(12));
            fg.addView(v);
            View d = new View(this); d.setBackgroundColor(line);
            fg.addView(d, new LinearLayout.LayoutParams(-1, dp(1)));
            FrameLayout wrap = swipeWrap(fg);
            attachSwipeLeft(fg, wrap, () -> deleteHistoryLine(lineText, wrap));
            historyBox.addView(wrap, lp(-1, -2, 0));
        }
    }

    View buildSettings() {
        LinearLayout shell = subPage(t("设置", "Settings"), null);
        LinearLayout col = (LinearLayout) shell.getTag();

        col.addView(groupLabel(t("下载", "Downloads")), lp(-1, -2, 18));
        LinearLayout g1 = groupCard();
        g1.addView(settingRow(t("下载目录", "Save to"), saveValue(), v -> chooseDir()));
        g1.addView(divider());
        g1.addView(settingRow(t("更新引擎", "Update engine"), "", v -> updateEngine()));
        g1.addView(divider());
        View ytRow = settingRow(t("YouTube 登录", "YouTube sign-in"),
                ytLoginLabel(), v -> ytLoginRow());
        ytLoginValue = (TextView) ((LinearLayout) ytRow).getChildAt(1);
        g1.addView(ytRow);
        col.addView(g1, lp(-1, -2, 8));

        col.addView(groupLabel(t("外观", "Appearance")), lp(-1, -2, 22));
        LinearLayout g2 = groupCard();
        g2.addView(settingRow(t("主题", "Theme"), themeValue(), v -> {
            sp.edit().putInt("themeMode", (sp.getInt("themeMode", 0) + 1) % 3).apply();
            int m = sp.getInt("themeMode", 0);
            dark = m == 2 || (m == 0 && (getResources().getConfiguration().uiMode & 0x30) == 0x20);
            rebuild();
        }));
        g2.addView(divider());
        g2.addView(settingRow(t("语言", "Language"), en ? "English" : "中文", v -> {
            en = !en; sp.edit().putBoolean("en", en).apply(); rebuild();
        }));
        g2.addView(divider());
        View motionRow = settingRow(t("动效", "Motion"), motionLabel(), v -> {
            if (systemMotionOff()) {
                toast(t("系统动画已关，动效跟随系统", "Motion follows the system setting"));
                return;
            }
            sp.edit().putBoolean("motion", !sp.getBoolean("motion", true)).apply();
            if (motionValue != null) motionValue.setText(motionLabel());
            if (ambient != null) { if (motionOn()) ambient.start(); else ambient.stop(); }
        });
        motionValue = (TextView) ((LinearLayout) motionRow).getChildAt(1);
        g2.addView(motionRow);
        col.addView(g2, lp(-1, -2, 8));

        col.addView(groupLabel(t("关于", "About")), lp(-1, -2, 22));
        LinearLayout g3 = groupCard();
        View aboutRow = settingRow("OxFlow", appVersion(), null);
        // Hidden author switch (no visible entry): long-press toggles
        // whether this device counts in anonymous stats.
        aboutRow.setLongClickable(true);
        aboutRow.setOnLongClickListener(v -> { toggleStatsExcluded(); return true; });
        g3.addView(aboutRow);
        col.addView(g3, lp(-1, -2, 8));
        return shell;
    }
    String motionLabel() {
        if (systemMotionOff()) return t("系统已关", "Off in system");
        return sp.getBoolean("motion", true) ? t("开", "On") : t("关", "Off");
    }
    TextView groupLabel(String s) { return tv(s, 13, sub, true); }
    LinearLayout groupCard() {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(glassBg(16)); c.setPadding(dp(16), dp(2), dp(16), dp(2));
        return c;
    }
    View divider() {
        View v = new View(this); v.setBackgroundColor(line);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(1))); return v;
    }
    View settingRow(String label, String value, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(56)); r.setPadding(dp(4), 0, dp(4), 0);
        if (click != null) {
            r.setClickable(true);
            StateListDrawable rowBg = new StateListDrawable();
            rowBg.addState(new int[]{android.R.attr.state_pressed},
                    round(dark ? 0xFF232D3A : 0xFFE7EDF4, 10));
            rowBg.addState(new int[]{}, round(0x00000000, 10));
            r.setBackground(rowBg); r.setOnClickListener(click); addPressScale(r);
        }
        TextView lb = tv(label, 16, ink, false);
        lb.setSingleLine(true); lb.setEllipsize(TextUtils.TruncateAt.END);
        r.addView(lb, new LinearLayout.LayoutParams(0, -2, 1));
        if (!value.isEmpty()) {
            TextView vv = tv(value, 14, sub, false);
            vv.setSingleLine(true); vv.setEllipsize(TextUtils.TruncateAt.END);
            vv.setMaxWidth(dp(170));
            r.addView(vv);
        }
        if (click != null) {
            TextView chev = tv("  ›", 18, sub, false); r.addView(chev);
        }
        return r;
    }
    String saveValue() {
        String name = sp.getString("saveDirName", "");
        return name.isEmpty() ? t("下载目录/OxFlow", "Download/OxFlow") : name;
    }
    // free choice of save folder (SAF); default is Download/OxFlow
    void chooseDir() {
        boolean custom = !sp.getString("saveDirUri", "").isEmpty();
        String[] items = custom
            ? new String[]{t("选择文件夹", "Choose folder"), t("恢复默认下载目录", "Reset to Download folder")}
            : new String[]{t("选择文件夹", "Choose folder")};
        dialog()
            .setTitle(t("下载目录", "Save to"))
            .setItems(items, (d, w) -> {
                if (w == 1) {
                    sp.edit().remove("saveDirUri").remove("saveDirName").apply(); rebuild();
                } else {
                    try {
                        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                        startActivityForResult(i, 42);
                    } catch (Throwable e) {
                        setStatus(t("打不开文件夹选择", "Can't open folder picker"), danger);
                        showPage(homePage);
                    }
                }
            }).create().show();
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != 42 || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri tree = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Throwable ignored) {}
        String name = treeName(tree);
        sp.edit().putString("saveDirUri", tree.toString())
                 .putString("saveDirName", name).apply();
        rebuild();
    }
    String treeName(Uri tree) {
        try {
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree,
                    DocumentsContract.getTreeDocumentId(tree));
            try (Cursor c = getContentResolver().query(doc,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
            }
        } catch (Throwable ignored) {}
        String id = DocumentsContract.getTreeDocumentId(tree);
        int slash = id.lastIndexOf('/');
        return slash >= 0 ? id.substring(slash + 1) : id;
    }
    String themeValue() {
        switch (sp.getInt("themeMode", 0)) {
            case 1: return t("浅色", "Light");
            case 2: return t("深色", "Dark");
            default: return t("跟随系统", "System");
        }
    }
    void updateEngine() {
        setStatus(t("正在更新引擎…", "Updating engine…"), sub);
        showPage(homePage);
        pool.execute(() -> {
            try {
                YoutubeDL.getInstance().updateYoutubeDL(this, YoutubeDL.UpdateChannel._NIGHTLY);
                ui(() -> setStatus(t("引擎已更新", "Engine updated"), sub));
            } catch (Throwable e) {
                ui(() -> setStatus(t("更新失败，继续使用", "Update failed, keep using current"), danger));
            }
        });
    }

    void setStatus(String msg, int color) {
        if (status != null) { status.setText(msg); status.setTextColor(color); }
    }
    void refreshEngineStatus() {
        if (parsing) return;
        if (engineState == 0) setStatus(t("正在准备…", "Preparing…"), sub);
        else if (engineState == 2) setStatus(t("准备失败，点解析重试", "Setup failed — tap Parse to retry"), danger);
        else setStatus("", sub);
    }
    void showFatal(Throwable e) {
        try {
            TextView v = new TextView(this);
            v.setText(t("OxFlow 启动遇到问题，请重试；仍不行请把这行字截图发回：\n",
                        "OxFlow hit a startup problem. Please retry; if it persists, screenshot this:\n")
                    + e.getClass().getSimpleName() + ": " + e.getMessage());
            v.setTextSize(16); v.setPadding(dp(24), dp(24), dp(24), dp(24));
            setContentView(v);
        } catch (Throwable ignored) {}
    }
    void askNotify() {
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0)
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        } catch (Throwable ignored) {}
    }

    // ---------- engine / parse ----------
    void initEngine() {
        engineState = 0; refreshEngineStatus();
        pool.execute(() -> {
            try {
                YoutubeDL.getInstance().init(this);
                FFmpeg.getInstance().init(this);
                engineState = 1;
                ui(this::refreshEngineStatus);
                // keep the engine current without asking: once a day, silent
                long last = sp.getLong("engineUpdatedAt", 0);
                if (System.currentTimeMillis() - last > 24L * 3600 * 1000) {
                    try {
                        YoutubeDL.getInstance().updateYoutubeDL(this, YoutubeDL.UpdateChannel._NIGHTLY);
                        sp.edit().putLong("engineUpdatedAt", System.currentTimeMillis()).apply();
                    } catch (Throwable ignored) {}
                }
            } catch (Throwable e) {
                engineState = 2;
                ui(this::refreshEngineStatus);
            }
        });
    }
    /** Immediate, unmistakable parse state: text + spinner + disabled look. */
    void setParsing(boolean on, String msg) {
        parsing = on;
        if (parseBtn != null) {
            parseBtn.setEnabled(!on);
            parseBtn.setText(on ? t("解析中…", "Parsing…") : t("解析", "Parse"));
            parseBtn.setTextColor(on ? (dark ? 0xFF8FA3B8 : 0xFF5B7186)
                    : (resultBox != null && resultBox.getVisibility() == View.VISIBLE
                       ? ink : onAccent));
        }
        if (spinner != null) spinner.setVisibility(on ? View.VISIBLE : View.GONE);
        if (msg != null) setStatus(msg, sub);
    }
    void parse() {
        if (parsing) return;
        String url = extractUrl(urlBox.getText().toString());
        if (!url.startsWith("http")) {
            setStatus(t("先粘贴一个链接", "Paste a link first"), danger);
            urlBox.requestFocus();
            return;
        }
        currentUrl = url;
        resultBox.setVisibility(View.GONE);
        setParsePrimary(true);
        // Feedback first, before any waiting: this is the fix for "no reaction".
        setParsing(true, engineState == 1 ? t("解析中…", "Parsing…")
                                          : t("正在准备，马上解析…", "Preparing, then parsing…"));
        if (engineState == 2) initEngine();
        pool.execute(() -> {
            long deadline = System.currentTimeMillis() + 60000;
            while (engineState == 0 && System.currentTimeMillis() < deadline) {
                try { Thread.sleep(200); } catch (InterruptedException ie) { break; }
            }
            if (engineState != 1) {
                ui(() -> { setParsing(false, null); showFailure(url,
                        t("准备失败，检查网络后重试", "Setup failed — check network and retry")); });
                return;
            }
            // Xiaohongshu short links must become the real note URL first,
            // otherwise the engine does not recognise them at all.
            if (url.contains("xhslink."))
                ui(() -> setStatus(t("正在打开小红书链接…", "Opening Xiaohongshu link…"), sub));
            final String target = resolveShortLink(url);
            if (!target.equals(url)) currentUrl = target;
            Throwable lastErr = null; Throwable botErr = null;
            boolean yt = target.contains("youtube.com") || target.contains("youtu.be");
            String[] clients = yt ? (hasYtLogin() ? YT_CLIENTS_LOGIN : YT_CLIENTS)
                    : new String[]{null, null};
            for (int attempt = 0; attempt < clients.length; attempt++) {
                if (attempt > 0) {
                    final int n = attempt + 1, total = clients.length;
                    ui(() -> setStatus(t("换个方式重试中（" + n + "/" + total + "）…",
                            "Retrying another way (" + n + "/" + total + ")…"), sub));
                }
                try {
                    YoutubeDLRequest req = new YoutubeDLRequest(target);
                    if (yt && hasYtLogin())
                        req.addOption("--cookies", ytCookieFile().getAbsolutePath());
                    req.addOption("--no-playlist");
                    req.addOption("--socket-timeout", "12");
                    req.addOption("--retries", "1");
                    req.addOption("--extractor-retries", "1");
                    if (clients[attempt] != null)
                        req.addOption("--extractor-args",
                                "youtube:player_client=" + clients[attempt]);
                    Future<VideoInfo> fut = pool.submit(() -> YoutubeDL.getInstance().getInfo(req));
                    VideoInfo vi;
                    try { vi = fut.get(attempt == 0 ? 40 : 25, TimeUnit.SECONDS); }
                    catch (TimeoutException te) {
                        fut.cancel(true);
                        throw new Exception("parse timeout");
                    }
                    if (vi == null || vi.getTitle() == null)
                        throw new Exception("empty info");
                    info = vi; parseClient = clients[attempt];
                    ui(() -> { setParsing(false, ""); showInfo(vi); });
                    return;
                } catch (Throwable e) {
                    lastErr = e.getCause() != null && e instanceof ExecutionException ? e.getCause() : e;
                    String em = lastErr.getMessage() == null ? ""
                            : lastErr.getMessage().toLowerCase();
                    if (em.contains("sign in to confirm") || em.contains("not a bot")
                            || em.contains("captcha")) botErr = lastErr;
                    // Definitive answers: rotating clients cannot help.
                    if (em.contains("private video") || em.contains("members-only")
                            || em.contains("video unavailable") || em.contains("removed")
                            || em.contains("unsupported url")) break;
                }
            }
            // Bot-block in ANY attempt outranks a later network error:
            // never misreport verification block as 网络不通.
            final Throwable err = botErr != null ? botErr : lastErr;
            final boolean bot = botErr != null;
            ui(() -> { setParsing(false, "");
                       showFailure(target, friendly(err == null ? null : err.getMessage()), bot); });
        });
    }
    void showFailure(String url, String msg) { showFailure(url, msg, false); }
    void showFailure(String url, String msg, boolean botBlocked) {
        resultBox.setVisibility(View.VISIBLE);
        setParsePrimary(false);
        titleView.setText(t("解析失败", "Parse failed"));
        metaView.setText(msg); metaView.setTextColor(danger);
        metaView.setVisibility(View.VISIBLE);
        formatsBox.removeAllViews();
        boolean yt = url.contains("youtube.com") || url.contains("youtu.be");
        if (yt && (botBlocked || hasYtLogin())) {
            Button login = btn(hasYtLogin()
                    ? t("重新登录 YouTube 后下载", "Sign in to YouTube again")
                    : t("登录 YouTube 后下载", "Sign in to YouTube to download"), true);
            login.setTextSize(16);
            login.setOnClickListener(v -> openYtLogin(url));
            formatsBox.addView(login, lp(-1, dp(54), 4));
            TextView note = tv(t("只在被拦时登一次，之后记住。账号只在你手机里，不上传",
                    "One sign-in, remembered. Your account stays on this phone"), 13, sub, false);
            formatsBox.addView(note, lp(-1, -2, 6));
        }
        if (url.startsWith("http")) {
            Button open = btn(t("在浏览器打开", "Open in browser"), false);
            open.setOnClickListener(v -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
                catch (Throwable ignored) {}
            });
            formatsBox.addView(open, lp(-1, dp(52), 4));
        }
        if (isDirectFile(url)) {
            Button d = btn(t("直接下载这个文件", "Download this file"), true);
            d.setOnClickListener(v -> startDirect(url));
            formatsBox.addView(d, lp(-1, dp(52), 4));
        }
    }
    boolean isDirectFile(String u) {
        String s = u.toLowerCase().split("\\?")[0];
        return s.matches(".*\\.(mp4|mov|mkv|webm|mp3|m4a|wav|zip|pdf|apk)$");
    }
    String friendly(String m) {
        if (m == null) return t("解析失败，换个链接试试", "Parse failed, try another link");
        String s = m.toLowerCase();
        if (s.contains("sign in to confirm") || s.contains("not a bot") || s.contains("captcha"))
            return t("YouTube 要确认不是机器人，登录一次就能下载",
                    "YouTube wants to confirm you're not a bot. Sign in once below to download");
        if (s.contains("private video") || s.contains("this video is private"))
            return t("这是私密视频，无法下载", "This is a private video");
        if (s.contains("age") && (s.contains("confirm") || s.contains("restrict")))
            return t("年龄限制内容，无法下载", "Age-restricted content");
        if (s.contains("members-only") || s.contains("join this channel"))
            return t("会员专属内容，无法下载", "Members-only content");
        if (s.contains("not available in your country") || s.contains("blocked it in your country")
                || s.contains("geo") || s.contains("region"))
            return t("该内容在当前地区不可用", "Not available in your region");
        if (s.contains("xiaohongshu") || s.contains("rednote") || s.contains("initial state"))
            return t("小红书没打开这个笔记，可能已删除或要登录，换个链接试试",
                    "Xiaohongshu did not open this note — it may be deleted or need sign-in");
        if (s.contains("video unavailable") || s.contains("removed") || s.contains("404")
                || s.contains("unsupported url") || s.contains("no video")
                || s.contains("does not exist"))
            return t("链接无效或内容不存在", "Invalid link or content not found");
        if (s.contains("403") || s.contains("forbidden"))
            return t("站点拒绝了这次请求，稍后再试", "Site refused this request — try again later");
        if (s.contains("parse timeout") || s.contains("timed out") || s.contains("timeout"))
            return t("连接超时，检查网络后重试", "Timed out — check network and retry");
        if (s.contains("network") || s.contains("connection") || s.contains("name or service")
                || s.contains("ssl") || s.contains("eof occurred"))
            return t("网络不通，检查网络后重试", "Network error — check connection and retry");
        String one = m.replaceAll("\\s+", " ").trim();
        return one.length() > 160 ? one.substring(0, 160) : one;
    }

    void showInfo(VideoInfo vi) {
        if (vi.getFormats() == null || vi.getFormats().isEmpty()) {
            showFailure(currentUrl, t("这个内容没有可下载的视频，可能是图文笔记",
                    "No downloadable video here — it may be a photo post"));
            return;
        }
        resultBox.setVisibility(View.VISIBLE);
        setParsePrimary(false);
        if (parseBtn != null && !parsing) {
            parseBtn.setText("\u2713 " + t("解析完成", "Parsed"));
            parseBtn.postDelayed(() -> {
                if (!parsing) parseBtn.setText(t("解析", "Parse"));
            }, 1400);
        }
        if (motionOn()) {
            resultBox.setAlpha(0f); resultBox.setTranslationY(dp(12));
            resultBox.animate().alpha(1f).translationY(0).setDuration(300)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
        String title = cleanTitle(vi.getTitle() != null ? vi.getTitle()
                : t("无标题", "Untitled"));
        titleView.setText(title);
        StringBuilder meta = new StringBuilder();
        if (vi.getUploader() != null) meta.append(vi.getUploader());
        if (vi.getDuration() > 0) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(fmtDur(vi.getDuration()));
        }
        metaView.setText(meta.toString()); metaView.setTextColor(sub);
        metaView.setVisibility(meta.length() == 0 ? View.GONE : View.VISIBLE);
        formatsBox.removeAllViews();
        TreeMap<Integer, VideoFormat> byH = new TreeMap<>(Collections.reverseOrder());
        if (vi.getFormats() != null) for (VideoFormat f : vi.getFormats()) {
            if (f.getVcodec() != null && !"none".equals(f.getVcodec()) && f.getHeight() > 0) {
                VideoFormat old = byH.get(f.getHeight());
                if (old == null || f.getTbr() > old.getTbr()) byH.put(f.getHeight(), f);
            }
        }
        int sel = homeFmt();
        boolean audio = FMT_CAPS[sel] < 0;
        String format, label;
        boolean yt = currentUrl.contains("youtube.com") || currentUrl.contains("youtu.be");
        if (audio) {
            format = yt ? "bestaudio[protocol*=m3u8]/bestaudio/best" : "bestaudio/best";
            label = "MP3";
        } else if (byH.isEmpty()) {
            int cap = FMT_CAPS[sel];
            format = cap == 0 ? "bestvideo[protocol*=m3u8]+bestaudio[protocol*=m3u8]/bestvideo+bestaudio/best"
                    : "bestvideo[protocol*=m3u8][height<=" + cap + "]+bestaudio[protocol*=m3u8]"
                      + "/bestvideo[height<=" + cap + "]+bestaudio/best[height<=" + cap + "]/best";
            label = fmtLabel(sel);
        } else {
            int cap = FMT_CAPS[sel], pick = -1;
            for (int h : byH.keySet()) if (cap == 0 || h <= cap) { pick = h; break; }
            if (pick < 0) for (int h : byH.keySet()) pick = h; // all above cap: smallest
            VideoFormat f = byH.get(pick);
            // Formats that already carry audio (e.g. Xiaohongshu) must not
            // be merged with +bestaudio: no audio-only stream exists, the
            // whole branch fails and it silently falls back to the
            // original file instead of the chosen quality.
            boolean muxed = f.getAcodec() != null && !"none".equals(f.getAcodec());
            format = yt ? "bestvideo[protocol*=m3u8][height<=" + pick + "]+bestaudio[protocol*=m3u8]"
                          + "/" + f.getFormatId() + "+bestaudio/best"
                        : muxed ? f.getFormatId() + "/best"
                        : f.getFormatId() + "+bestaudio/best";
            label = pick + "p" + (f.getFps() > 30 ? f.getFps() : "")
                    + (f.getFileSize() > 0 ? " \u00b7 " + fmtSize(f.getFileSize()) : "");
        }
        actualTier = audio ? "" : label.split(" ")[0];
        buildFmtRow();
        final String dlFormat = format, dlLabel = label;
        downloadBtn = btn(t("下载 ", "Download ") + label, true);
        downloadBtn.setTextSize(16);
        final int dlCap = FMT_CAPS[sel];
        downloadBtn.setOnClickListener(v -> startDownload(title, dlFormat, audio, dlLabel, dlCap));
        formatsBox.addView(downloadBtn, lp(-1, dp(54), 4));
    }
    static String fmtDur(int s) {
        return s >= 3600 ? (s / 3600) + ":" + String.format("%02d:%02d", s % 3600 / 60, s % 60)
                         : (s / 60) + ":" + String.format("%02d", s % 60);
    }
    static String fmtSize(long n) {
        if (n >= 1 << 30) return String.format("%.2f GB", n / 1073741824.0);
        if (n >= 1 << 20) return String.format("%.1f MB", n / 1048576.0);
        return (n >> 10) + " KB";
    }

    // ---------- download queue ----------
    File outDir() {
        File d = new File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "OxFlow");
        d.mkdirs(); return d;
    }
    void startDownload(String title, String format, boolean audio, String label, int cap) {
        askNotify();
        Task tk = new Task(); tk.id = ++taskSeq; tk.title = title; tk.url = currentUrl;
        tk.format = format; tk.audio = audio; tk.cap = cap;
        String[] lp2 = label.split(" · ", 2);
        tk.label = lp2[0]; tk.sizeLabel = lp2.length > 1 ? lp2[1] : "";
        tk.client = parseClient;
        tasks.add(0, tk); addTaskRow(tk, true); saveQueueOrder(); runTask(tk);
        setStatus("", sub);
    }
    void startDirect(String url) {
        askNotify();
        Task tk = new Task(); tk.id = ++taskSeq;
        tk.title = url.substring(url.lastIndexOf('/') + 1).split("\\?")[0];
        tk.url = url; tk.format = "direct"; tk.label = t("文件", "File");
        tasks.add(0, tk); addTaskRow(tk, true); saveQueueOrder(); runTask(tk);
    }
    String taskKey(Task tk) { return tk.url + "|" + tk.label + "|" + tk.title; }
    /** Queue order is persisted; tasks themselves stay session-scoped. */
    void saveQueueOrder() {
        StringBuilder sb = new StringBuilder();
        synchronized (tasks) {
            for (Task tk : tasks) {
                if (sb.length() > 0) sb.append("\n");
                sb.append(taskKey(tk));
            }
        }
        sp.edit().putString("queueOrder", sb.toString()).apply();
    }
    void addTaskRow(Task tk, boolean atTop) {
        LinearLayout r = new LinearLayout(this); r.setOrientation(LinearLayout.VERTICAL);
        r.setBackground(glassBg(16)); r.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout head = new LinearLayout(this); head.setGravity(Gravity.CENTER_VERTICAL);
        TextView tt = tv(cleanTitle(tk.title), 15, ink, true);
        tt.setMaxLines(1); tt.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(tt, new LinearLayout.LayoutParams(0, -2, 1));
        TextView badge = tv(tk.label, 12, accent, true);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(round(dark ? 0xFF1D2C3E : 0xFFE3EDF6, 999));
        badge.setPadding(dp(10), dp(3), dp(10), dp(3));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
        bp.leftMargin = dp(8);
        head.addView(badge, bp);
        TextView handle = tv("\u22ee\u22ee", 16, sub, true);
        handle.setGravity(Gravity.CENTER);
        handle.setContentDescription(t("拖动排序", "Drag to reorder"));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(44), dp(44));
        hp.leftMargin = dp(2);
        head.addView(handle, hp);
        r.addView(head);
        tk.bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        tk.bar.setMax(1000);
        tk.bar.getProgressDrawable().setColorFilter(accentFill, PorterDuff.Mode.SRC_IN);
        tk.bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(line));
        r.addView(tk.bar, lp(-1, dp(6), 8));
        LinearLayout br = new LinearLayout(this); br.setGravity(Gravity.CENTER_VERTICAL);
        tk.rowPct = tv("", 15, accent, true);
        tk.rowPct.setFontFeatureSettings("tnum");
        tk.rowPct.setMinWidth(dp(54));
        br.addView(tk.rowPct, new LinearLayout.LayoutParams(-2, -2));
        tk.rowMeta = tv("", 13, sub, false);
        tk.rowMeta.setFontFeatureSettings("tnum");
        tk.rowMeta.setMaxLines(3); tk.rowMeta.setEllipsize(TextUtils.TruncateAt.END);
        br.addView(tk.rowMeta, new LinearLayout.LayoutParams(0, -2, 1));
        tk.btn = btn(t("暂停", "Pause"), false);
        tk.btn.setTextSize(14);
        tk.btn.setOnClickListener(v -> toggleTask(tk));
        LinearLayout.LayoutParams btnp = new LinearLayout.LayoutParams(dp(84), dp(44));
        btnp.leftMargin = dp(8);
        br.addView(tk.btn, btnp);
        r.addView(br, lp(-1, -2, 4));
        FrameLayout wrap = swipeWrap(r);
        tk.rowWrap = wrap;
        attachSwipeLeft(r, wrap, () -> deleteTask(tk));
        attachDragHandle(handle, tk);
        if (atTop) queueBox.addView(wrap, 0, lp(-1, -2, 8));
        else queueBox.addView(wrap, lp(-1, -2, 8));
        if (atTop && motionOn()) {
            wrap.setAlpha(0f); wrap.setTranslationY(dp(12));
            wrap.animate().alpha(1f).translationY(0).setDuration(300)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
        refreshQueueHead();
        refreshRow(tk);
    }
    /**
     * Queue reorder by the handle only, so it never fights swipe-left
     * delete or swipe-right back. Neighbours yield as the row passes
     * half their height; release settles with no bounce. Reordering a
     * running task only moves its row — the download is untouched.
     */
    void attachDragHandle(View handle, Task tk) {
        final float[] downY = new float[1];
        final int[] startIdx = new int[1];
        final int[] targetIdx = new int[1];
        final int[] activePointer = new int[]{-1};
        handle.setOnTouchListener((v, e) -> {
            if (queueBox == null || tk.rowWrap == null) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    activePointer[0] = e.getPointerId(0);
                    downY[0] = e.getRawY();
                    synchronized (tasks) { startIdx[0] = tasks.indexOf(tk); }
                    targetIdx[0] = startIdx[0];
                    if (v.getParent() != null)
                        v.getParent().requestDisallowInterceptTouchEvent(true);
                    tk.rowWrap.setElevation(dp(6));
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (e.getPointerId(0) != activePointer[0]) return true;
                    float dy = e.getRawY() - downY[0];
                    int step = tk.rowWrap.getHeight() + dp(8);
                    int count;
                    synchronized (tasks) { count = tasks.size(); }
                    targetIdx[0] = MotionLogic.dragTargetIndex(startIdx[0], dy, step, count);
                    tk.rowWrap.setTranslationY(dy);
                    for (int i = 0; i < queueBox.getChildCount(); i++) {
                        View child = queueBox.getChildAt(i);
                        if (child == tk.rowWrap) continue;
                        float shift = 0;
                        if (startIdx[0] < targetIdx[0] && i > startIdx[0] && i <= targetIdx[0])
                            shift = -step;
                        else if (startIdx[0] > targetIdx[0] && i < startIdx[0] && i >= targetIdx[0])
                            shift = step;
                        if (motionOn())
                            child.animate().translationY(shift).setDuration(200)
                                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                                    .start();
                        else child.setTranslationY(shift);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    boolean commit = e.getActionMasked() == MotionEvent.ACTION_UP;
                    int from = startIdx[0], to = commit ? targetIdx[0] : from;
                    for (int i = 0; i < queueBox.getChildCount(); i++)
                        queueBox.getChildAt(i).animate().cancel();
                    if (from >= 0 && to >= 0 && from != to) {
                        synchronized (tasks) { MotionLogic.move(tasks, from, to); }
                        View wrap = tk.rowWrap;
                        queueBox.removeView(wrap);
                        queueBox.addView(wrap, to, lp(-1, -2, 8));
                        saveQueueOrder();
                        syncService(true);
                    }
                    for (int i = 0; i < queueBox.getChildCount(); i++) {
                        View child = queueBox.getChildAt(i);
                        if (motionOn())
                            child.animate().translationY(0).setDuration(220)
                                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                                    .start();
                        else child.setTranslationY(0);
                    }
                    tk.rowWrap.setElevation(0);
                    activePointer[0] = -1;
                    return true;
                }
            }
            return false;
        });
    }
    void refreshQueueHead() {
        boolean any = !tasks.isEmpty();
        if (queueHead != null) queueHead.setVisibility(any ? View.VISIBLE : View.GONE);
        if (queueHint != null) queueHint.setVisibility(any ? View.VISIBLE : View.GONE);
        boolean clearable = false;
        for (Task tk : tasks)
            if ("done".equals(tk.state) || "failed".equals(tk.state)
                    || "cancelled".equals(tk.state)) clearable = true;
        if (queueClearBtn != null)
            queueClearBtn.setVisibility(clearable ? View.VISIBLE : View.GONE);
    }
    // ---------- swipe-left delete (records only, files kept) ----------
    FrameLayout swipeWrap(View fg) {
        FrameLayout wrap = new FrameLayout(this);
        TextView del = tv(t("删除", "Delete"), 15, 0xFFFFFFFF, true);
        del.setGravity(Gravity.CENTER);
        del.setBackground(round(0xFFC0392B, 16));
        del.setPadding(0, 0, dp(22), 0);
        del.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        wrap.addView(del, new FrameLayout.LayoutParams(-1, -1));
        wrap.addView(fg, new FrameLayout.LayoutParams(-1, -2));
        return wrap;
    }
    void attachSwipeLeft(View fg, View wrap, Runnable onDelete) {
        final float[] down = new float[2];
        final boolean[] dragging = new boolean[1];
        fg.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getRawX(); down[1] = e.getRawY(); dragging[0] = false;
                    return false;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - down[0], dy = e.getRawY() - down[1];
                    if (!dragging[0] && dx < -dp(14) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        dragging[0] = true;
                        if (v.getParent() != null)
                            v.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    if (dragging[0]) {
                        fg.setTranslationX(Math.max(dx, -fg.getWidth() * 0.7f));
                        return true;
                    }
                    return false;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (!dragging[0]) return false;
                    dragging[0] = false;
                    float dx = e.getRawX() - down[0];
                    if (dx < -Math.max(dp(88), fg.getWidth() * 0.32f)) {
                        fg.animate().translationX(-fg.getWidth()).alpha(0.4f)
                          .setDuration(160).withEndAction(onDelete).start();
                    } else {
                        fg.animate().translationX(0).setDuration(160).start();
                    }
                    return true;
                }
            }
            return false;
        });
    }
    void toast(String msg) {
        try { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }
        catch (Throwable ignored) {}
    }
    void deleteTask(Task tk) {
        tk.removed = true;
        if ("running".equals(tk.state) || "queued".equals(tk.state)) {
            tk.state = "paused";
            try { YoutubeDL.getInstance().destroyProcessById("ox" + tk.id); }
            catch (Throwable ignored) {}
        }
        tasks.remove(tk);
        if (tk.rowWrap != null && queueBox != null) queueBox.removeView(tk.rowWrap);
        removeHistoryLine(cleanTitle(tk.title) + " · " + tk.label);
        removeHistoryLine(tk.title + " · " + tk.label);
        saveQueueOrder(); refreshQueueHead(); renderHistory(); syncService(true);
        toast(t("已删除记录，文件还在下载目录",
                "Record deleted. The file is still in Downloads"));
    }
    void confirmClearQueue() {
        showDialog(dialog()
            .setTitle(t("清空记录", "Clear records"))
            .setMessage(t("清空已完成和失败的记录？已下载文件不会删，下载中的保留。",
                    "Clear finished and failed records? Downloaded files are kept; active downloads stay."))
            .setPositiveButton(t("清空", "Clear"), (d, w) -> {
                java.util.List<Task> gone = new ArrayList<>();
                for (Task tk : tasks)
                    if ("done".equals(tk.state) || "failed".equals(tk.state)
                        || "cancelled".equals(tk.state)) gone.add(tk);
                for (Task tk : gone) {
                    tk.removed = true; tasks.remove(tk);
                    if (tk.rowWrap != null && queueBox != null)
                        queueBox.removeView(tk.rowWrap);
                    removeHistoryLine(cleanTitle(tk.title) + " · " + tk.label);
        removeHistoryLine(tk.title + " · " + tk.label);
                }
                refreshQueueHead(); renderHistory();
                toast(t("已清空记录，文件还在下载目录",
                        "Records cleared. Files are still in Downloads"));
            })
            .setNegativeButton(t("取消", "Cancel"), null));
    }
    void removeHistoryLine(String lineText) {
        String h = sp.getString("history", "");
        if (h.isEmpty()) return;
        StringBuilder sb = new StringBuilder(); boolean dropped = false;
        for (String l : h.split("\n")) {
            if (!dropped && l.equals(lineText)) { dropped = true; continue; }
            if (sb.length() > 0) sb.append("\n");
            sb.append(l);
        }
        if (dropped) sp.edit().putString("history", sb.toString()).commit();
    }
    void deleteHistoryLine(String lineText, View wrap) {
        removeHistoryLine(lineText);
        renderHistory();
        toast(t("已删除记录，文件还在下载目录",
                "Record deleted. The file is still in Downloads"));
    }
    void confirmClearHistory() {
        if (sp.getString("history", "").isEmpty()) return;
        showDialog(dialog()
            .setTitle(t("清空历史", "Clear history"))
            .setMessage(t("清空全部历史记录？已下载文件不会删。",
                    "Clear all history? Downloaded files are kept."))
            .setPositiveButton(t("清空", "Clear"), (d, w) -> {
                sp.edit().remove("history").commit();
                renderHistory();
                toast(t("已清空记录，文件还在下载目录",
                        "Records cleared. Files are still in Downloads"));
            })
            .setNegativeButton(t("取消", "Cancel"), null));
    }
    void pauseTask(Task tk) {
        if ("running".equals(tk.state) || "queued".equals(tk.state)) {
            tk.state = "paused";
            try { YoutubeDL.getInstance().destroyProcessById("ox" + tk.id); }
            catch (Throwable ignored) {}
            refreshRow(tk); syncService(true);
        }
    }
    void cancelTask(Task tk) {
        tk.state = "cancelled";
        try { YoutubeDL.getInstance().destroyProcessById("ox" + tk.id); }
        catch (Throwable ignored) {}
        refreshRow(tk); syncService(true);
    }
    long lastSync = 0;
    // Foreground service mirrors the first active task; stops when the
    // queue has nothing running/queued/paused, so it never idles.
    void syncService(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastSync < 1000) return;
        lastSync = now;
        Task cur = null; int active = 0;
        for (Task tk : tasks) {
            if ("running".equals(tk.state) || "queued".equals(tk.state)) {
                active++; if (cur == null) cur = tk;
            } else if ("paused".equals(tk.state) && cur == null) cur = tk;
        }
        if (cur == null) { DownloadService.stop(this); return; }
        boolean paused = "paused".equals(cur.state);
        String text = paused ? t("已暂停", "Paused")
            : (cur.pct < 0 ? t("下载中…", "Downloading…")
               : String.format("%.1f%%", cur.pct))
              + (cur.speed.isEmpty() ? "" : " · " + cur.speed)
              + (active > 1 ? " · " + active + t(" 个任务", " tasks") : "");
        try {
            DownloadService.update(this, cleanTitle(cur.title), text,
                    cur.pct < 0 ? -1 : (int) cur.pct, cur.id, paused, en);
        } catch (Throwable ignored) {}
    }
    void toggleTask(Task tk) {
        if ("running".equals(tk.state) || "queued".equals(tk.state)) {
            pauseTask(tk);
        } else if ("paused".equals(tk.state) || "failed".equals(tk.state)
                || "cancelled".equals(tk.state)) {
            runTask(tk);
        }
    }
    void refreshRow(Task tk) {
        ui(() -> {
            if (tk.bar == null || tk.removed) return;
            boolean active = "running".equals(tk.state) || "queued".equals(tk.state);
            tk.bar.setVisibility("failed".equals(tk.state) || "cancelled".equals(tk.state)
                    ? View.GONE : View.VISIBLE);
            int barVal = tk.pct < 0 ? 0 : (int) (tk.pct * 10);
            if (motionOn()) tk.bar.setProgress(barVal, true);
            else tk.bar.setProgress(barVal);
            // Percent rolls digit by digit on integer change; speed and
            // remaining time update instantly in tabular figures.
            int pctInt = MotionLogic.percentInt(tk.pct);
            if (tk.rowPct != null) {
                if (!active || pctInt < 0) {
                    if (tk.pctAnim != null) tk.pctAnim.cancel();
                    tk.shownPct = pctInt;
                    tk.rowPct.setText("");
                } else if (MotionLogic.shouldRollPercent(tk.shownPct, pctInt) && motionOn()) {
                    if (tk.pctAnim != null) tk.pctAnim.cancel();
                    final int from = tk.shownPct, to = pctInt;
                    tk.pctAnim = ValueAnimator.ofInt(from, to);
                    tk.pctAnim.setDuration(350);
                    tk.pctAnim.setInterpolator(
                            new android.view.animation.DecelerateInterpolator());
                    tk.pctAnim.addUpdateListener(a -> {
                        int v = (int) a.getAnimatedValue();
                        tk.shownPct = v;
                        if (tk.rowPct != null) tk.rowPct.setText(v + "%  ");
                    });
                    tk.pctAnim.start();
                } else {
                    tk.shownPct = pctInt;
                    tk.rowPct.setText(pctInt + "%  ");
                }
            }
            String s;
            switch (tk.state) {
                case "running": s = (tk.pct < 0 ? t("下载中…", "Downloading…")
                        : (tk.speed.isEmpty() ? "" : tk.speed)
                        + (tk.eta > 0 ? (tk.speed.isEmpty() ? "" : " · ")
                                + t("剩 ", "") + fmtDur((int) tk.eta) : "")); break;
                case "paused": s = t("已暂停", "Paused"); break;
                case "cancelled": s = t("已取消", "Cancelled"); break;
                case "done": s = "\u2713 " + t("完成", "Done")
                        + (tk.sizeLabel.isEmpty() ? "" : " · " + tk.sizeLabel)
                        + " · " + tk.msg; break;
                case "failed": s = t("失败：", "Failed: ") + tk.msg; break;
                default: s = t("排队中", "Queued");
            }
            tk.rowMeta.setText(s);
            tk.rowMeta.setTextColor("done".equals(tk.state)
                    ? (dark ? 0xFF7BD88F : 0xFF1E7B34)
                    : "failed".equals(tk.state) ? danger : sub);
            refreshQueueHead();
            tk.btn.setText("running".equals(tk.state) || "queued".equals(tk.state)
                    ? t("暂停", "Pause")
                    : "done".equals(tk.state) ? t("打开", "Open") : t("继续", "Resume"));
            if ("done".equals(tk.state)) tk.btn.setOnClickListener(v -> openSaved(tk));
            else tk.btn.setOnClickListener(v -> toggleTask(tk));
        });
    }
    void openSaved(Task tk) {
        if (tk.savedUri == null) return;
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(tk.savedUri, tk.audio ? "audio/*" : "video/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(i); }
        catch (Exception e) { setStatus(t("没有可打开的应用", "No app to open it"), danger); }
    }
    void runTask(Task tk) {
        tk.state = "running"; tk.msg = ""; refreshRow(tk); syncService(true);
        pool.execute(() -> {
            try {
                if ("direct".equals(tk.format)) { downloadDirect(tk); return; }
                YoutubeDLRequest req = new YoutubeDLRequest(tk.url);
                if ((tk.url.contains("youtube.com") || tk.url.contains("youtu.be"))
                        && hasYtLogin())
                    req.addOption("--cookies", ytCookieFile().getAbsolutePath());
                req.addOption("--no-playlist");
                req.addOption("--socket-timeout", "20");
                req.addOption("-f", tk.format);
                req.addOption("-o", new File(outDir(), "%(title).70s.%(ext)s").getAbsolutePath());
                req.addOption("--continue");
                req.addOption("--retries", "5");
                req.addOption("--fragment-retries", "5");
                req.addOption("--newline");
                if (tk.client != null)
                    req.addOption("--extractor-args", "youtube:player_client=" + tk.client);
                if (tk.audio) { req.addOption("-x"); req.addOption("--audio-format", "mp3"); }
                else req.addOption("--merge-output-format", "mp4");
                YoutubeDL.getInstance().execute(req, "ox" + tk.id, (pct, eta, line) -> {
                    tk.pct = pct; tk.eta = eta;
                    if (line != null && line.contains("/s"))
                        for (String w : line.split("\\s+")) if (w.endsWith("/s")) tk.speed = w;
                    refreshRow(tk); syncService(false);
                    return kotlin.Unit.INSTANCE;
                });
                finishTask(tk, newestFile());
            } catch (YoutubeDL.CanceledException e) {
                if (!"paused".equals(tk.state) && !"cancelled".equals(tk.state))
                    tk.state = "paused";
                refreshRow(tk); syncService(true);
            } catch (Throwable e) {
                if ("paused".equals(tk.state) || "cancelled".equals(tk.state)) { refreshRow(tk); syncService(true); return; }
                String em = e.getMessage() == null ? "" : e.getMessage().toLowerCase();
                boolean ytDl = tk.url.contains("youtube.com") || tk.url.contains("youtu.be");
                if (ytDl && tk.clientIdx < YT_CLIENTS.length - 1
                        && (em.contains("403") || em.contains("forbidden")
                        || em.contains("sign in to confirm") || em.contains("not a bot")
                        || em.contains("unable to download"))) {
                    // Advance to the next client that answers without login.
                    int cur = 0;
                    for (int i = 0; i < YT_CLIENTS.length; i++)
                        if (tk.client == null ? YT_CLIENTS[i] == null
                                : tk.client.equals(YT_CLIENTS[i])) cur = i;
                    tk.clientIdx = Math.max(tk.clientIdx, cur) + 1;
                    tk.client = YT_CLIENTS[tk.clientIdx];
                    if (!tk.hlsTried) {
                        tk.hlsTried = true;
                        int cap2 = tk.cap > 0 ? tk.cap : 2160;
                        tk.format = tk.audio ? "bestaudio[protocol*=m3u8]/bestaudio/best"
                            : "bestvideo[protocol*=m3u8][height<=" + cap2 + "]+bestaudio[protocol*=m3u8]"
                              + "/bestvideo[height<=" + cap2 + "]+bestaudio/best";
                    }
                    tk.msg = t("换个方式重试中…", "Retrying another way…");
                    refreshRow(tk); runTask(tk); return;
                }
                if (!tk.hlsTried && (em.contains("403") || em.contains("forbidden")
                        || em.contains("unable to download"))) {
                    tk.hlsTried = true;
                    int cap = tk.cap > 0 ? tk.cap : 2160;
                    tk.format = tk.audio ? "bestaudio[protocol*=m3u8]/bestaudio/best"
                        : "bestvideo[protocol*=m3u8][height<=" + cap + "]+bestaudio[protocol*=m3u8]"
                          + "/bestvideo[height<=" + cap + "]+bestaudio/best";
                    tk.msg = t("换个方式重试中…", "Retrying another way…");
                    refreshRow(tk); runTask(tk); return;
                }
                tk.state = "failed"; tk.msg = friendly(e.getMessage()); refreshRow(tk); syncService(true);
            }
        });
    }
    File newestFile() {
        File[] fs = outDir().listFiles((d, n) -> !n.endsWith(".part") && !n.endsWith(".ytdl"));
        if (fs == null || fs.length == 0) return null;
        Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return fs[0];
    }
    void downloadDirect(Task tk) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(tk.url).openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(30000);
        File f = new File(outDir(), tk.title);
        long have = f.exists() ? f.length() : 0;
        if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
        c.connect();
        boolean append = c.getResponseCode() == 206;
        long total = c.getContentLengthLong() + (append ? have : 0);
        try (InputStream in = c.getInputStream();
             OutputStream out = new FileOutputStream(f, append)) {
            byte[] buf = new byte[65536]; int n;
            long done = append ? have : 0, t0 = System.currentTimeMillis();
            while ((n = in.read(buf)) > 0) {
                if ("paused".equals(tk.state) || "cancelled".equals(tk.state)) return;
                out.write(buf, 0, n); done += n;
                if (total > 0) tk.pct = done * 100f / total;
                long dt = System.currentTimeMillis() - t0;
                if (dt > 500) {
                    tk.speed = fmtSize(done * 1000 / dt) + "/s";
                    tk.eta = total > done ? (total - done) * dt / Math.max(1, done) / 1000 : -1;
                }
                refreshRow(tk); syncService(false);
            }
        }
        finishTask(tk, f);
    }
    void finishTask(Task tk, File f) throws Exception {
        if (f == null || !f.exists()) throw new Exception(t("没找到下载文件", "Downloaded file not found"));
        String mime = tk.audio ? "audio/mpeg"
                : (f.getName().endsWith(".mp4") ? "video/mp4" : "application/octet-stream");
        Uri uri = null; String savedWhere = null; boolean fellBack = false;
        String treeStr = sp.getString("saveDirUri", "");
        if (!treeStr.isEmpty()) {
            try {
                Uri tree = Uri.parse(treeStr);
                Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree,
                        DocumentsContract.getTreeDocumentId(tree));
                uri = DocumentsContract.createDocument(getContentResolver(), parent, mime, f.getName());
                if (uri == null) throw new IOException("createDocument null");
                copyTo(f, uri);
                savedWhere = sp.getString("saveDirName", t("所选目录", "chosen folder"));
            } catch (Throwable e) { uri = null; fellBack = true; }
        }
        if (uri == null) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, f.getName());
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH,
                   Environment.DIRECTORY_DOWNLOADS + "/OxFlow");
            uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri != null) { copyTo(f, uri); savedWhere = t("下载目录/OxFlow", "Download/OxFlow"); }
        }
        if (uri != null) { tk.savedUri = uri; f.delete(); }
        tk.state = "done"; tk.pct = 100;
        if (tk.removed) return;
        tk.msg = savedWhere == null ? t("已下载", "Downloaded")
                : t("已存 ", "Saved to ") + savedWhere
                  + (fellBack ? t("（所选目录不可用）", " (chosen folder unavailable)") : "");
        addHistory(cleanTitle(tk.title) + " · " + tk.label);
        refreshRow(tk); notifyDone(tk); syncService(true);
    }
    void copyTo(File f, Uri uri) throws Exception {
        try (InputStream in = new FileInputStream(f);
             OutputStream out = getContentResolver().openOutputStream(uri)) {
            if (out == null) throw new IOException("no output stream");
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }
    void notifyDone(Task tk) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(new NotificationChannel(
                    "dl", "OxFlow", NotificationManager.IMPORTANCE_DEFAULT));
        Notification.Builder nb = new Notification.Builder(this, "dl")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(t("下载完成", "Download complete"))
            .setContentText(tk.title).setAutoCancel(true);
        if (tk.savedUri != null) {
            Intent open = new Intent(Intent.ACTION_VIEW);
            open.setDataAndType(tk.savedUri, tk.audio ? "audio/*" : "video/*");
            open.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            nb.setContentIntent(PendingIntent.getActivity(this, tk.id, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        }
        Notification n = nb.build();
        nm.notify(tk.id, n);
    }

    // ---------- YouTube in-app sign-in (only when bot-blocked) ----------
    File ytCookieFile() { return new File(getFilesDir(), "yt-login-cookies.txt"); }
    // Single source of truth for sign-in state: the persisted cookie file in
    // the app's private files dir (survives restart and overwrite install).
    // Row label, dialog and engine all read this one check.
    boolean hasYtLogin() {
        try {
            File f = ytCookieFile();
            if (!f.exists() || f.length() <= 50) return false;
            String body = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
            boolean ok = body.contains("\tSID\t") || body.contains("\tLOGIN_INFO\t")
                    || body.contains("\t__Secure-3PSID\t");
            if (!ok) { f.delete(); return false; } // stale/invalid: don't pretend
            return true;
        } catch (Throwable e) { return false; }
    }
    String appVersion() {
        try {
            return "v" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable e) { return ""; }
    }
    // Real device name, shown to the user and sent in the sign-in UA so
    // Google's security alert names this actual phone (e.g. Pixel 10 Pro),
    // not a hardcoded model. Never spoof another device.
    static String deviceName(String model, String device) {
        String m = model == null ? "" : model.trim();
        if (!m.isEmpty() && !"unknown".equalsIgnoreCase(m)) return m;
        String d = device == null ? "" : device.trim();
        return d.isEmpty() ? "Android" : d;
    }
    String deviceName() { return deviceName(Build.MODEL, Build.DEVICE); }
    // Chrome mobile UA built from the real device: Google refuses sign-in
    // from plain WebView UAs ("; wv"), so keep the Chrome shape but with the
    // true Android release and true model. Chrome version comes from the
    // system WebView's own default UA when present.
    static String buildLoginUa(String release, String model, String defaultUa) {
        String rel = release == null || release.trim().isEmpty() ? "14" : release.trim();
        String mdl = deviceName(model, null).replaceAll("[;()]", " ").replaceAll("\\s+", " ").trim();
        String chrome = "131.0.0.0";
        if (defaultUa != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("Chrome/([0-9][0-9.]*)").matcher(defaultUa);
            if (m.find()) chrome = m.group(1);
        }
        return "Mozilla/5.0 (Linux; Android " + rel + "; " + mdl + ") "
                + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + chrome
                + " Mobile Safari/537.36";
    }
    String ytLoginLabel() {
        return hasYtLogin()
                ? t("已登录 · ", "Signed in · ") + deviceName()
                : t("未登录", "Not signed in");
    }
    void refreshYtLoginRow() {
        if (ytLoginValue != null) ytLoginValue.setText(ytLoginLabel());
    }
    void ytLoginRow() {
        refreshYtLoginRow();
        if (!hasYtLogin()) { openYtLogin(""); return; }
        showDialog(dialog()
            .setTitle(t("YouTube 登录", "YouTube sign-in"))
            .setMessage(t("已登录（本机 " + deviceName() + "），下载被拦时自动用。清除后下次被拦要再登一次",
                    "Signed in on this " + deviceName() + ". Clearing means signing in again next time"))
            .setPositiveButton(t("清除登录", "Clear sign-in"), (d, w) -> {
                clearYtLogin(); refreshYtLoginRow(); rebuild();
                setStatus(t("已清除登录", "Sign-in cleared"), sub);
            })
            .setNegativeButton(t("取消", "Cancel"), null));
    }
    void clearYtLogin() {
        try { ytCookieFile().delete(); } catch (Throwable ignored) {}
        try {
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            cm.removeAllCookies(null); cm.flush();
        } catch (Throwable ignored) {}
    }
    View buildLogin() {
        LinearLayout shell = new LinearLayout(this); shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(bg);
        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(16), dp(14), dp(16), dp(4));
        TextView back = iconBtn("\u2190"); back.setContentDescription(t("返回", "Back"));
        back.setOnClickListener(v -> showPage(homePage));
        top.addView(back);
        TextView nm = tv(t("登录 YouTube", "Sign in to YouTube"), 19, ink, true);
        LinearLayout.LayoutParams nmp = new LinearLayout.LayoutParams(-2, -2); nmp.leftMargin = dp(10);
        top.addView(nm, nmp);
        shell.addView(top);
        TextView hint = tv(t("用你自己的账号登录，密码只输给 YouTube，软件不经手、不上传。"
                        + "这次登录在 Google 安全提醒里预计显示为 " + deviceName() + "（你的真机）",
                "Sign in with your own account. Your password goes only to YouTube. "
                        + "Google's security alert should name this device: " + deviceName()),
                13, sub, false);
        hint.setPadding(dp(22), dp(4), dp(22), dp(8));
        shell.addView(hint);
        loginWeb = new WebView(this);
        WebSettings ws = loginWeb.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        // Real-device Chrome UA (true model/Android release): Google refuses
        // plain WebView UAs, and a hardcoded model made its security alert
        // name the wrong phone. UA-CH model derives from the same device.
        ws.setUserAgentString(buildLoginUa(Build.VERSION.RELEASE, Build.MODEL,
                WebSettings.getDefaultUserAgent(this)));
        android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(loginWeb, true);
        loginWeb.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                try { android.webkit.CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
                if (url != null && (url.contains("youtube.com") || url.contains("youtu.be"))
                        && saveYtCookies()) finishYtLogin();
            }
        });
        shell.addView(loginWeb, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout bottom = new LinearLayout(this);
        bottom.setPadding(dp(22), dp(10), dp(22), dp(22));
        Button done = btn(t("登录好了", "I'm signed in"), true); done.setTextSize(16);
        done.setOnClickListener(v -> {
            if (saveYtCookies()) finishYtLogin();
            else toast(t("还没登录完成，登完再点", "Sign-in not finished yet"));
        });
        bottom.addView(done, new LinearLayout.LayoutParams(-1, dp(54)));
        shell.addView(bottom);
        return shell;
    }
    void openYtLogin(String returnUrl) {
        loginReturnUrl = returnUrl == null ? "" : returnUrl;
        showPage(loginPage);
        try {
            loginWeb.loadUrl("https://accounts.google.com/ServiceLogin?service=youtube"
                    + "&continue=https%3A%2F%2Fwww.youtube.com%2F");
        } catch (Throwable e) {
            showPage(homePage);
            setStatus(t("打不开登录页，检查网络", "Can't open sign-in page"), danger);
        }
    }
    /** Copy the WebView's YouTube/Google cookies to a private file for the engine. */
    boolean saveYtCookies() {
        try {
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            String[][] sites = {
                {"https://www.youtube.com", ".youtube.com"},
                {"https://m.youtube.com", ".youtube.com"},
                {"https://accounts.google.com", ".google.com"},
                {"https://www.google.com", ".google.com"}};
            StringBuilder sb = new StringBuilder("# Netscape HTTP Cookie File\n");
            java.util.Set<String> seen = new java.util.HashSet<>();
            boolean hasSid = false;
            // Permanent sign-in: far-future expiry, never auto-cleared.
            // Only the user's own 清除登录 removes it.
            long exp = System.currentTimeMillis() / 1000 + 3650L * 24 * 3600;
            for (String[] site : sites) {
                String raw = cm.getCookie(site[0]);
                if (raw == null) continue;
                for (String pair : raw.split(";")) {
                    String kv = pair.trim();
                    int eq = kv.indexOf('=');
                    if (eq <= 0) continue;
                    String name = kv.substring(0, eq).trim();
                    String val = kv.substring(eq + 1).trim();
                    if (name.isEmpty() || val.isEmpty()) continue;
                    if (name.equals("SID") || name.equals("LOGIN_INFO")
                            || name.equals("__Secure-3PSID")) hasSid = true;
                    if (!seen.add(site[1] + "|" + name)) continue;
                    sb.append(site[1]).append("\tTRUE\t/\tTRUE\t").append(exp)
                      .append("\t").append(name).append("\t").append(val).append("\n");
                }
            }
            if (!hasSid) return false;
            try (FileOutputStream out = new FileOutputStream(ytCookieFile())) {
                out.write(sb.toString().getBytes("UTF-8"));
            }
            return hasYtLogin();
        } catch (Throwable e) { return false; }
    }
    void finishYtLogin() {
        refreshYtLoginRow();
        if (loginReturnUrl.isEmpty() && (currentUrl == null || !currentUrl.startsWith("http"))) {
            showPage(settingsPage); // came from settings: go back, row now 已登录
            setStatus(t("已登录，下次被拦自动用，不用重复登录",
                    "Signed in. It will be used automatically"), sub);
            return;
        }
        showPage(homePage);
        setStatus(t("已登录，正在重新解析…", "Signed in, parsing again…"), sub);
        String u = !loginReturnUrl.isEmpty() ? loginReturnUrl : currentUrl;
        if (u != null && u.startsWith("http")) {
            urlBox.setText(u);
            parse();
        }
    }
    void addHistory(String s) {
        String h = sp.getString("history", "");
        String[] lines = h.isEmpty() ? new String[0] : h.split("\n");
        StringBuilder sb = new StringBuilder(s);
        for (int i = 0; i < Math.min(lines.length, 29); i++) sb.append("\n").append(lines[i]);
        sp.edit().putString("history", sb.toString()).apply();
        ui(this::renderHistory);
    }
}
