package com.oxflow.android;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import com.yausername.youtubedl_android.*;
import com.yausername.youtubedl_android.mapper.*;
import com.yausername.ffmpeg.FFmpeg;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    // OxFlow blue-gray glass palette (Mac v2.3.5)
    boolean dark, en;
    int bg, card, ink, sub, accent = 0xFF2E5E8C, deep = 0xFF1D4066, line;
    int glass, glassStroke, chipBg, orange = 0xFFE86A17;
    View[] pages = new View[4]; TextView[] tabBtns = new TextView[4];
    View statusDot; int curTab = 0; LinearLayout previewCard;
    SharedPreferences sp;
    EditText urlBox; TextView status, titleView, metaView;
    ImageView cover; LinearLayout formatsBox, queueBox, historyBox, root;
    Button parseBtn;
    VideoInfo info; String currentUrl = "";
    ExecutorService pool = Executors.newFixedThreadPool(3);
    volatile boolean engineReady = false;
    List<Task> tasks = Collections.synchronizedList(new ArrayList<Task>());
    int taskSeq = 0;

    static class Task {
        int id; String title, url, format, label; boolean audio;
        volatile float pct = -1; volatile long eta = -1; volatile String state = "queued", msg = "";
        volatile long lastBytes = 0, lastTime = 0; volatile String speed = "";
        View row; TextView rowTitle, rowMeta; ProgressBar bar; Button btn;
    }

    String t(String zh, String e) { return en ? e : zh; }
    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences("oxflow", MODE_PRIVATE);
        dark = sp.getBoolean("dark", (getResources().getConfiguration().uiMode & 0x30) == 0x20);
        en = sp.getBoolean("en", false);
        try { buildUi(); } catch (Throwable e) { showFatal(e); return; }
        initEngine();
        handleShare(getIntent());
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); handleShare(i); }
    void handleShare(Intent i) {
        if (i != null && Intent.ACTION_SEND.equals(i.getAction())) {
            String s = i.getStringExtra(Intent.EXTRA_TEXT);
            if (s != null) { urlBox.setText(extractUrl(s)); parse(); }
        }
    }
    static String extractUrl(String s) {
        for (String p : s.split("\\s+")) if (p.startsWith("http")) return p.trim();
        return s.trim();
    }

    void palette() {
        if (dark) { bg = 0xFF0B1220; card = 0xFF1B2530; ink = 0xFFF2F5F8; sub = 0xFFB9C9D8; line = 0xFF2C3A47;
            glass = 0x1FFFFFFF; glassStroke = 0x33FFFFFF; chipBg = 0x26FFFFFF; }
        else { bg = 0xFFE8EFF6; card = 0xFFFFFFFF; ink = 0xFF12202E; sub = 0xFF40566B; line = 0xFFC9D6E2;
            glass = 0xD9FFFFFF; glassStroke = 0xFFFFFFFF; chipBg = 0x1A2E5E8C; }
    }
    GradientDrawable glassCard(int r) {
        GradientDrawable g = new GradientDrawable(); g.setColor(glass);
        g.setCornerRadius(dp(r)); g.setStroke(dp(1), glassStroke); return g;
    }
    GradientDrawable primaryBg(int r) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{deep, accent}); g.setCornerRadius(dp(r)); return g;
    }
    void setStatus(String msg, int dotColor) {
        if (status != null) status.setText(msg);
        if (statusDot != null) statusDot.setBackground(round(dotColor, 999));
    }
    GradientDrawable round(int color, int r) {
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(r)); return g;
    }
    TextView tv(String s, int size, int color, boolean bold) {
        TextView v = new TextView(this); v.setText(s); v.setTextSize(size); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD); return v;
    }
    Button btn(String s, boolean primary) {
        Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setTextSize(15);
        if (primary) b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary ? Color.WHITE : ink);
        b.setBackground(primary ? primaryBg(14) : glassCard(14));
        b.setStateListAnimator(null); b.setElevation(0);
        b.setMinHeight(dp(48)); b.setPadding(dp(12), 0, dp(12), 0); return b;
    }
    TextView capsule(String s, boolean filled) {
        TextView v = tv(s, 13, filled ? Color.WHITE : ink, filled);
        v.setGravity(Gravity.CENTER); v.setPadding(dp(14), dp(9), dp(14), dp(9));
        v.setBackground(filled ? primaryBg(999) : round(chipBg, 999));
        v.setMinHeight(dp(40)); return v;
    }
    LinearLayout.LayoutParams lp(int w, int h, int mt) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h); p.topMargin = dp(mt); return p;
    }

    void buildUi() {
        palette();
        FrameLayout frame = new FrameLayout(this);
        GradientDrawable bgGrad = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            dark ? new int[]{0xFF0B1220, 0xFF16283A, 0xFF0E1A2A}
                 : new int[]{0xFFD7E6F2, 0xFFF2F6FA, 0xFFE3EDF6});
        frame.setBackground(bgGrad);
        LinearLayout shell = new LinearLayout(this); shell.setOrientation(LinearLayout.VERTICAL);
        frame.addView(shell, new FrameLayout.LayoutParams(-1, -1));

        // header
        LinearLayout head = new LinearLayout(this); head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(18), dp(16), dp(18), dp(6));
        FrameLayout tile = new FrameLayout(this); tile.setBackground(round(Color.WHITE, 14));
        ImageView bull = new ImageView(this); bull.setImageResource(R.mipmap.ic_launcher);
        bull.setScaleType(ImageView.ScaleType.FIT_CENTER); bull.setPadding(dp(3), dp(3), dp(3), dp(3));
        tile.addView(bull, new FrameLayout.LayoutParams(-1, -1));
        head.addView(tile, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout ht = new LinearLayout(this); ht.setOrientation(LinearLayout.VERTICAL);
        ht.setPadding(dp(12), 0, 0, 0);
        ht.addView(tv("OxFlow", 24, ink, true));
        ht.addView(tv(t("纯净 · 无广告 · 装上就能用", "Clean · No ads · Ready to use"), 13, sub, false));
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1));
        TextView theme = capsule(dark ? "☀" : "☾", false);
        theme.setOnClickListener(v -> { dark = !dark; sp.edit().putBoolean("dark", dark).apply(); buildUiKeep(); });
        head.addView(theme, new LinearLayout.LayoutParams(dp(44), dp(40)));
        TextView lang = capsule(en ? "中文" : "EN", false);
        lang.setOnClickListener(v -> { en = !en; sp.edit().putBoolean("en", en).apply(); buildUiKeep(); });
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(56), dp(40)); llp.leftMargin = dp(8);
        head.addView(lang, llp);
        shell.addView(head);

        // engine status
        LinearLayout stRow = new LinearLayout(this); stRow.setGravity(Gravity.CENTER_VERTICAL);
        stRow.setPadding(dp(20), dp(2), dp(18), dp(4));
        statusDot = new View(this);
        statusDot.setBackground(round(engineReady ? 0xFF1FA855 : 0xFFF0A020, 999));
        stRow.addView(statusDot, new LinearLayout.LayoutParams(dp(9), dp(9)));
        status = tv(engineReady ? t("引擎就绪", "Engine ready")
                                : t("正在准备下载引擎…", "Preparing engine…"), 13, sub, false);
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(0, -2, 1); stp.leftMargin = dp(8);
        stRow.addView(status, stp);
        shell.addView(stRow);

        // pages
        FrameLayout pageHost = new FrameLayout(this);
        shell.addView(pageHost, new LinearLayout.LayoutParams(-1, 0, 1));
        String[] tabNames = {t("下载", "Download"), t("队列", "Queue"), t("历史", "History"), t("设置", "Settings")};
        String[] tabIcons = {"⬇", "≡", "↺", "⚙"};

        // ---- page 0: download ----
        ScrollView sv0 = new ScrollView(this);
        LinearLayout p0 = pageCol(); sv0.addView(p0);
        // input card
        LinearLayout inCard = new LinearLayout(this); inCard.setOrientation(LinearLayout.VERTICAL);
        inCard.setBackground(glassCard(20)); inCard.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout urlRow = new LinearLayout(this); urlRow.setGravity(Gravity.CENTER_VERTICAL);
        urlRow.addView(tv("🔗", 16, sub, false));
        urlBox = new EditText(this);
        urlBox.setHint(t("粘贴视频链接", "Paste a video link"));
        urlBox.setTextColor(ink); urlBox.setHintTextColor(sub); urlBox.setTextSize(16);
        urlBox.setBackground(null); urlBox.setSingleLine(true);
        urlBox.setPadding(dp(10), dp(10), dp(6), dp(10)); urlBox.setMinHeight(dp(48));
        urlRow.addView(urlBox, new LinearLayout.LayoutParams(0, -2, 1));
        TextView clear = capsule("✕", false);
        clear.setOnClickListener(v -> urlBox.setText(""));
        urlRow.addView(clear, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView paste = capsule(t("粘贴", "Paste"), false);
        paste.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence s = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                if (s != null) urlBox.setText(extractUrl(s.toString()));
            }
        });
        LinearLayout.LayoutParams pap = new LinearLayout.LayoutParams(dp(64), dp(40)); pap.leftMargin = dp(8);
        urlRow.addView(paste, pap);
        inCard.addView(urlRow);
        // site chips
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        for (String site : new String[]{"YouTube", "X", "Instagram", "TikTok", "Bilibili", "抖音"}) {
            TextView c = capsule(site, false); c.setTextSize(12);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, dp(34));
            cp.rightMargin = dp(8); chips.addView(c, cp);
        }
        hsv.addView(chips);
        inCard.addView(hsv, lp(-1, -2, 10));
        parseBtn = btn(t("解析链接", "Parse link"), true); parseBtn.setTextSize(17);
        parseBtn.setOnClickListener(v -> parse());
        inCard.addView(parseBtn, lp(-1, dp(54), 14));
        p0.addView(inCard);

        // preview / empty card (compact)
        previewCard = new LinearLayout(this); previewCard.setOrientation(LinearLayout.VERTICAL);
        previewCard.setBackground(glassCard(20)); previewCard.setPadding(dp(16), dp(16), dp(16), dp(16));
        cover = new ImageView(this); cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setVisibility(View.GONE);
        previewCard.addView(cover, new LinearLayout.LayoutParams(-1, dp(176)));
        titleView = tv(t("还没有解析内容", "Nothing parsed yet"), 17, ink, true);
        previewCard.addView(titleView, lp(-1, -2, 2));
        metaView = tv(t("粘贴链接点解析，或在其他 App 里分享到 OxFlow。画质与 MP3 解析后在这里选。",
                        "Paste a link and parse, or share to OxFlow. Quality and MP3 choices appear here."), 13, sub, false);
        previewCard.addView(metaView, lp(-1, -2, 4));
        formatsBox = new LinearLayout(this); formatsBox.setOrientation(LinearLayout.VERTICAL);
        previewCard.addView(formatsBox, lp(-1, -2, 8));
        p0.addView(previewCard, lp(-1, -2, 14));

        // queue summary on home
        LinearLayout qHead = new LinearLayout(this); qHead.setGravity(Gravity.CENTER_VERTICAL);
        qHead.addView(tv(t("下载队列", "Downloads"), 18, ink, true),
                      new LinearLayout.LayoutParams(0, -2, 1));
        TextView qAll = capsule(t("全部 ›", "All ›"), false);
        qAll.setOnClickListener(v -> showTab(1));
        qHead.addView(qAll, new LinearLayout.LayoutParams(dp(72), dp(40)));
        p0.addView(qHead, lp(-1, -2, 20));
        queueBox = new LinearLayout(this); queueBox.setOrientation(LinearLayout.VERTICAL);
        p0.addView(queueBox, lp(-1, -2, 8));
        if (tasks.isEmpty()) queueBox.addView(emptyRow(t("暂无任务，解析后点画质即可下载", "No tasks yet — parse a link to start")));
        for (Task tk : tasks) addTaskRow(tk);
        pages[0] = sv0; pageHost.addView(sv0, new FrameLayout.LayoutParams(-1, -1));

        // ---- page 1: queue (mirror note; rows live on home, this page jumps there) ----
        ScrollView sv1 = new ScrollView(this);
        LinearLayout p1 = pageCol(); sv1.addView(p1);
        p1.addView(tv(t("下载队列", "Downloads"), 22, ink, true));
        p1.addView(tv(tasks.isEmpty() ? t("暂无任务。去下载页粘贴链接解析，选画质或 MP3 即开始。",
                                          "No tasks yet. Parse a link on the Download tab.")
                                      : t("任务在下载页队列区实时显示进度，点下面回去看。",
                                          "Progress shows live on the Download tab."), 14, sub, false), lp(-1, -2, 8));
        Button goDl = btn(t("去下载页", "Go to Download"), true);
        goDl.setOnClickListener(v -> showTab(0));
        p1.addView(goDl, lp(-1, dp(52), 16));
        pages[1] = sv1; pageHost.addView(sv1, new FrameLayout.LayoutParams(-1, -1));

        // ---- page 2: history ----
        ScrollView sv2 = new ScrollView(this);
        LinearLayout p2 = pageCol(); sv2.addView(p2);
        p2.addView(tv(t("历史记录", "History"), 22, ink, true));
        historyBox = new LinearLayout(this); historyBox.setOrientation(LinearLayout.VERTICAL);
        historyBox.setBackground(glassCard(20)); historyBox.setPadding(dp(16), dp(12), dp(16), dp(12));
        p2.addView(historyBox, lp(-1, -2, 12));
        renderHistory();
        pages[2] = sv2; pageHost.addView(sv2, new FrameLayout.LayoutParams(-1, -1));

        // ---- page 3: settings ----
        ScrollView sv3 = new ScrollView(this);
        LinearLayout p3 = pageCol(); sv3.addView(p3);
        p3.addView(tv(t("设置", "Settings"), 22, ink, true));
        LinearLayout setCard = new LinearLayout(this); setCard.setOrientation(LinearLayout.VERTICAL);
        setCard.setBackground(glassCard(20)); setCard.setPadding(dp(16), dp(6), dp(16), dp(6));
        setCard.addView(settingRow(saveLabel(), v -> {
            boolean gal = sp.getBoolean("gallery", true);
            sp.edit().putBoolean("gallery", !gal).apply(); buildUiKeep();
        }));
        setCard.addView(divider());
        setCard.addView(settingRow(cookieLabel(), v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*");
            startActivityForResult(i, 7);
        }));
        setCard.addView(divider());
        setCard.addView(settingRow(t("更新下载引擎", "Update engine"), v -> pool.execute(() -> {
            try { YoutubeDL.getInstance().updateYoutubeDL(this, YoutubeDL.UpdateChannel._STABLE);
                  ui(() -> setStatus(t("引擎已是最新", "Engine up to date"), 0xFF1FA855)); }
            catch (Throwable e) { ui(() -> setStatus(t("更新失败，继续用内置引擎", "Update failed, using built-in engine"), 0xFFF0A020)); }
        })));
        p3.addView(setCard, lp(-1, -2, 12));
        p3.addView(tv(t("X / Instagram 等需登录的内容：在电脑浏览器导出 cookies.txt 后在上面导入，本机保存、不上传；软件不收集账号密码。付费/加密内容不下载。",
                        "For login-only X / Instagram content, export cookies.txt from a desktop browser and import above. Stored on-device only; no passwords collected."),
                      13, sub, false), lp(-1, -2, 12));
        p3.addView(tv("OxFlow Android v1.0.2", 12, sub, false), lp(-1, -2, 16));
        pages[3] = sv3; pageHost.addView(sv3, new FrameLayout.LayoutParams(-1, -1));

        // bottom tab bar
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setBackground(glassCard(0)); tabBar.setPadding(dp(12), dp(8), dp(12), dp(14));
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView tb = tv(tabIcons[i] + "  " + tabNames[i], 14, sub, false);
            tb.setGravity(Gravity.CENTER); tb.setMinHeight(dp(48));
            tb.setOnClickListener(v -> showTab(idx));
            tabBtns[i] = tb;
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, dp(48), 1);
            if (i > 0) tp.leftMargin = dp(6);
            tabBar.addView(tb, tp);
        }
        shell.addView(tabBar);
        setContentView(frame);
        showTab(curTab);
        if (info != null) showInfo(info);
    }
    LinearLayout pageCol() {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(18), dp(8), dp(18), dp(24)); return c;
    }
    View emptyRow(String s) {
        TextView v = tv(s, 13, sub, false); v.setGravity(Gravity.CENTER);
        v.setBackground(glassCard(16)); v.setPadding(dp(16), dp(18), dp(16), dp(18));
        return v;
    }
    View divider() { View v = new View(this); v.setBackgroundColor(line);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(1))); return v; }
    View settingRow(String label, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(56)); r.setOnClickListener(click);
        TextView l = tv(label, 15, ink, false);
        r.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(tv("›", 20, sub, false));
        return r;
    }
    void showTab(int idx) {
        curTab = idx;
        for (int i = 0; i < 4; i++) {
            if (pages[i] != null) pages[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            if (tabBtns[i] != null) {
                tabBtns[i].setTextColor(i == idx ? Color.WHITE : sub);
                tabBtns[i].setTypeface(i == idx ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                tabBtns[i].setBackground(i == idx ? primaryBg(999) : null);
            }
        }
    }
    String saveLabel() {
        return t("保存位置：", "Save to: ") + (sp.getBoolean("gallery", true)
            ? t("相册（Movies/OxFlow）", "Gallery (Movies/OxFlow)")
            : t("下载（Download/OxFlow）", "Downloads (Download/OxFlow)"));
    }
    File cookieFile() { return new File(getFilesDir(), "cookies.txt"); }
    String cookieLabel() {
        return cookieFile().exists() ? t("登录 Cookie：已导入（点按更换）", "Login cookies: imported (tap to replace)")
                                     : t("导入登录 Cookie（cookies.txt）", "Import login cookies (cookies.txt)");
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == 7 && res == RESULT_OK && data != null && data.getData() != null) {
            try (InputStream in = getContentResolver().openInputStream(data.getData());
                 OutputStream out = new FileOutputStream(cookieFile())) {
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                status.setText(t("Cookie 已导入，再解析一次试试", "Cookies imported, parse again"));
                buildUiKeep();
            } catch (Exception e) { status.setText(t("导入失败：", "Import failed: ") + e.getMessage()); }
        }
    }
    void buildUiKeep() { String u = urlBox.getText().toString(); buildUi(); urlBox.setText(u); }
    void ui(Runnable r) { runOnUiThread(r); }
    void askNotify() {
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0)
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        } catch (Throwable ignored) {}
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

    void initEngine() {
        pool.execute(() -> {
            try {
                YoutubeDL.getInstance().init(this);
                FFmpeg.getInstance().init(this);
                engineReady = true;
                ui(() -> setStatus(t("引擎就绪", "Engine ready"), 0xFF1FA855));
            } catch (Throwable e) {
                engineReady = false;
                ui(() -> {
                    setStatus(t("引擎初始化失败，点下面重试", "Engine init failed — tap retry below"), 0xFFD33A2C); cover.setVisibility(View.GONE);
                    titleView.setText(t("引擎没准备好", "Engine not ready"));
                    metaView.setText(e.getClass().getSimpleName() + ": " + e.getMessage());
                    formatsBox.removeAllViews();
                    Button r = btn(t("重试准备引擎", "Retry engine setup"), true);
                    r.setOnClickListener(v -> { setStatus(t("正在准备下载引擎…", "Preparing engine…"), 0xFFF0A020); initEngine(); });
                    formatsBox.addView(r, lp(-1, dp(52), 6));
                });
            }
        });
    }

    void parse() {
        String url = extractUrl(urlBox.getText().toString());
        if (!url.startsWith("http")) { status.setText(t("先粘贴一个链接", "Paste a link first")); return; }
        currentUrl = url;
        parseBtn.setEnabled(false);
        setStatus(t("解析中…", "Parsing…"), 0xFFF0A020);
        pool.execute(() -> {
            long deadline = System.currentTimeMillis() + 60000;
            while (!engineReady && System.currentTimeMillis() < deadline) {
                try { Thread.sleep(300); } catch (InterruptedException ie) { break; }
            }
            try {
                YoutubeDLRequest req = new YoutubeDLRequest(url);
                if (cookieFile().exists()) req.addOption("--cookies", cookieFile().getAbsolutePath());
                req.addOption("--no-playlist");
                VideoInfo vi = YoutubeDL.getInstance().getInfo(req);
                info = vi;
                ui(() -> showInfo(vi));
            } catch (Throwable e) {
                ui(() -> {
                    parseBtn.setEnabled(true);
                    titleView.setText(t("解析失败", "Parse failed"));
                    metaView.setText(friendly(e.getMessage()));
                    formatsBox.removeAllViews();
                    if (isDirectFile(url)) {
                        Button d = btn(t("这是直链文件，直接下载", "Direct file link — download it"), true);
                        d.setOnClickListener(v -> startDirect(url));
                        formatsBox.addView(d, lp(-1, dp(52), 6));
                    }
                    status.setText("");
                });
            }
        });
    }
    boolean isDirectFile(String u) {
        String s = u.toLowerCase().split("\\?")[0];
        return s.matches(".*\\.(mp4|mov|mkv|webm|mp3|m4a|wav|zip|pdf|apk)$");
    }
    String friendly(String m) {
        if (m == null) return t("未知错误，换个链接试试", "Unknown error");
        String s = m.toLowerCase();
        if (s.contains("sign in") || s.contains("login") || s.contains("cookies") || s.contains("private"))
            return t("这个内容需要登录。导入 Cookie（设置里）后再解析。", "Login required. Import cookies in Settings, then parse again.");
        if (s.contains("not available") || s.contains("removed") || s.contains("404"))
            return t("内容不存在或已删除，核对链接。", "Content not found or removed.");
        if (s.contains("network") || s.contains("timed out") || s.contains("unable to download"))
            return t("网络不通，检查网络后重试。", "Network error, check connection and retry.");
        return m.length() > 220 ? m.substring(0, 220) : m;
    }

    void showInfo(VideoInfo vi) {
        parseBtn.setEnabled(true); setStatus(t("解析完成，选画质或 MP3 下载", "Parsed — pick quality or MP3"), 0xFF1FA855); cover.setVisibility(View.VISIBLE);
        String title = vi.getTitle() != null ? vi.getTitle() : t("无标题", "Untitled");
        titleView.setText(title);
        StringBuilder meta = new StringBuilder();
        if (vi.getUploader() != null) meta.append(vi.getUploader()).append("  ");
        if (vi.getDuration() > 0) meta.append(fmtDur(vi.getDuration())).append("  ");
        if (vi.getExtractorKey() != null) meta.append(vi.getExtractorKey());
        metaView.setText(meta.toString());
        if (vi.getThumbnail() != null) loadCover(vi.getThumbnail());
        formatsBox.removeAllViews();
        // video qualities: best format per height
        TreeMap<Integer, VideoFormat> byH = new TreeMap<>(Collections.reverseOrder());
        VideoFormat bestAudio = null;
        if (vi.getFormats() != null) for (VideoFormat f : vi.getFormats()) {
            if (f.getVcodec() != null && !"none".equals(f.getVcodec()) && f.getHeight() > 0) {
                VideoFormat old = byH.get(f.getHeight());
                if (old == null || f.getTbr() > old.getTbr()) byH.put(f.getHeight(), f);
            }
            if ((f.getVcodec() == null || "none".equals(f.getVcodec()))
                    && f.getAcodec() != null && !"none".equals(f.getAcodec())) {
                if (bestAudio == null || f.getAbr() > bestAudio.getAbr()) bestAudio = f;
            }
        }
        formatsBox.addView(tv(t("选择画质下载", "Choose quality"), 14, sub, true), lp(-1, -2, 6));
        if (byH.isEmpty()) {
            Button d = btn(t("下载视频（最佳画质）", "Download video (best)"), true);
            d.setOnClickListener(v -> startDownload(title, "bestvideo+bestaudio/best", false, t("最佳画质", "Best")));
            formatsBox.addView(d, lp(-1, dp(52), 8));
        } else {
            LinearLayout rowL = null; int col = 0;
            for (Map.Entry<Integer, VideoFormat> e : byH.entrySet()) {
                VideoFormat f = e.getValue();
                String label = e.getKey() + "p" + (f.getFps() > 30 ? f.getFps() : "")
                    + (f.getFileSize() > 0 ? " · " + fmtSize(f.getFileSize()) : "")
                    + (f.getExt() != null ? " · " + f.getExt().toUpperCase() : "");
                if (col % 2 == 0) { rowL = new LinearLayout(this); formatsBox.addView(rowL, lp(-1, -2, 8)); }
                Button d = btn("⬇ " + label, e.getKey() >= 720);
                String fid = f.getFormatId();
                d.setOnClickListener(v -> startDownload(title, fid + "+bestaudio/best", false, label));
                LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(0, dp(50), 1);
                if (col % 2 == 1) dp2.leftMargin = dp(8);
                rowL.addView(d, dp2); col++;
            }
        }
        Button a = btn(t("🎵 只下载声音（MP3）", "🎵 Audio only (MP3)"), false);
        a.setOnClickListener(v -> startDownload(title, "bestaudio/best", true, "MP3"));
        formatsBox.addView(a, lp(-1, dp(52), 10));
    }
    void loadCover(String url) {
        pool.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000); c.setReadTimeout(10000);
                Bitmap bmp = BitmapFactory.decodeStream(c.getInputStream());
                if (bmp != null) ui(() -> cover.setImageBitmap(bmp));
            } catch (Throwable ignored) {}
        });
    }
    static String fmtDur(int s) { return s >= 3600 ? (s/3600) + ":" + String.format("%02d:%02d", s%3600/60, s%60)
                                                    : (s/60) + ":" + String.format("%02d", s%60); }
    static String fmtSize(long n) {
        if (n >= 1<<30) return String.format("%.2f GB", n / 1073741824.0);
        if (n >= 1<<20) return String.format("%.1f MB", n / 1048576.0);
        return (n >> 10) + " KB";
    }

    File outDir() {
        File d = new File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "OxFlow");
        d.mkdirs(); return d;
    }
    void startDownload(String title, String format, boolean audio, String label) {
        askNotify();
        Task tk = new Task(); tk.id = ++taskSeq; tk.title = title; tk.url = currentUrl;
        tk.format = format; tk.audio = audio; tk.label = label;
        tasks.add(0, tk); addTaskRow(tk); runTask(tk);
        status.setText(t("已加入下载队列", "Added to queue"));
    }
    void startDirect(String url) {
        askNotify();
        Task tk = new Task(); tk.id = ++taskSeq; tk.title = url.substring(url.lastIndexOf('/') + 1);
        tk.url = url; tk.format = "direct"; tk.label = t("直链", "Direct");
        tasks.add(0, tk); addTaskRow(tk); runTask(tk);
    }
    void addTaskRow(Task tk) {
        if (tasks.size() == 1 && queueBox.getChildCount() == 1
                && queueBox.getChildAt(0) instanceof TextView) queueBox.removeAllViews();
        LinearLayout r = new LinearLayout(this); r.setOrientation(LinearLayout.VERTICAL);
        r.setBackground(glassCard(16)); r.setPadding(dp(16), dp(14), dp(16), dp(14));
        tk.rowTitle = tv(tk.title + " · " + tk.label, 15, ink, true);
        tk.rowTitle.setMaxLines(2); tk.rowTitle.setEllipsize(TextUtils.TruncateAt.END);
        r.addView(tk.rowTitle);
        tk.bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        tk.bar.setMax(1000); tk.bar.getProgressDrawable().setColorFilter(accent, PorterDuff.Mode.SRC_IN); r.addView(tk.bar, lp(-1, dp(8), 8));
        LinearLayout br = new LinearLayout(this); br.setGravity(Gravity.CENTER_VERTICAL);
        tk.rowMeta = tv("", 13, sub, false);
        br.addView(tk.rowMeta, new LinearLayout.LayoutParams(0, -2, 1));
        tk.btn = btn(t("暂停", "Pause"), false);
        tk.btn.setOnClickListener(v -> toggleTask(tk));
        br.addView(tk.btn, new LinearLayout.LayoutParams(dp(96), dp(48)));
        r.addView(br, lp(-1, -2, 6));
        tk.row = r;
        queueBox.addView(r, 0, lp(-1, -2, 8));
        refreshRow(tk);
    }
    void toggleTask(Task tk) {
        if ("running".equals(tk.state) || "queued".equals(tk.state)) {
            tk.state = "paused";
            YoutubeDL.getInstance().destroyProcessById("ox" + tk.id);
            refreshRow(tk);
        } else if ("paused".equals(tk.state) || "failed".equals(tk.state)) {
            runTask(tk);
        }
    }
    void refreshRow(Task tk) {
        ui(() -> {
            if (tk.bar == null) return;
            tk.bar.setProgress(tk.pct < 0 ? 0 : (int) (tk.pct * 10));
            String s;
            switch (tk.state) {
                case "running": s = (tk.pct < 0 ? t("下载中…", "Downloading…")
                        : String.format("%.1f%%", tk.pct))
                        + (tk.speed.isEmpty() ? "" : " · " + tk.speed)
                        + (tk.eta > 0 ? " · " + t("剩 ", "") + fmtDur((int) tk.eta) : ""); break;
                case "paused": s = t("已暂停，点继续断点续传", "Paused — resume continues"); break;
                case "done": s = t("完成 · ", "Done · ") + tk.msg; break;
                case "failed": s = t("失败：", "Failed: ") + tk.msg; break;
                default: s = t("排队中", "Queued");
            }
            tk.rowMeta.setText(s);
            tk.btn.setText("running".equals(tk.state) || "queued".equals(tk.state)
                    ? t("暂停", "Pause")
                    : "done".equals(tk.state) ? t("打开", "Open") : t("继续", "Resume"));
            if ("done".equals(tk.state)) tk.btn.setOnClickListener(v -> openSaved(tk));
        });
    }
    Uri savedUri;
    void openSaved(Task tk) {
        if (savedUri == null) return;
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(savedUri, tk.audio ? "audio/*" : "video/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(i); } catch (Exception e) { status.setText(t("没有可打开的应用", "No app to open it")); }
    }

    void runTask(Task tk) {
        tk.state = "running"; tk.msg = ""; refreshRow(tk);
        pool.execute(() -> {
            try {
                if ("direct".equals(tk.format)) { downloadDirect(tk); return; }
                YoutubeDLRequest req = new YoutubeDLRequest(tk.url);
                if (cookieFile().exists()) req.addOption("--cookies", cookieFile().getAbsolutePath());
                req.addOption("--no-playlist");
                req.addOption("-f", tk.format);
                req.addOption("-o", new File(outDir(), "%(title).70s.%(ext)s").getAbsolutePath());
                req.addOption("--continue");
                req.addOption("--newline");
                if (tk.audio) { req.addOption("-x"); req.addOption("--audio-format", "mp3"); }
                else req.addOption("--merge-output-format", "mp4");
                YoutubeDL.getInstance().execute(req, "ox" + tk.id, (pct, eta, line) -> {
                    tk.pct = pct; tk.eta = eta;
                    long now = System.currentTimeMillis();
                    if (line != null && line.contains("/s")) {
                        for (String w : line.split("\\s+")) if (w.endsWith("/s")) tk.speed = w;
                    }
                    refreshRow(tk);
                    return kotlin.Unit.INSTANCE;
                });
                File f = newestFile();
                finishTask(tk, f);
            } catch (YoutubeDL.CanceledException e) {
                if (!"paused".equals(tk.state)) tk.state = "paused";
                refreshRow(tk);
            } catch (Throwable e) {
                if ("paused".equals(tk.state)) { refreshRow(tk); return; }
                tk.state = "failed"; tk.msg = friendly(e.getMessage()); refreshRow(tk);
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
        File f = new File(outDir(), tk.title.split("\\?")[0]);
        long have = f.exists() ? f.length() : 0;
        if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
        c.connect();
        boolean append = c.getResponseCode() == 206;
        long total = c.getContentLengthLong() + (append ? have : 0);
        try (InputStream in = c.getInputStream();
             OutputStream out = new FileOutputStream(f, append)) {
            byte[] buf = new byte[65536]; int n; long done = append ? have : 0, t0 = System.currentTimeMillis();
            while ((n = in.read(buf)) > 0) {
                if ("paused".equals(tk.state)) return;
                out.write(buf, 0, n); done += n;
                if (total > 0) tk.pct = done * 100f / total;
                long dt = System.currentTimeMillis() - t0;
                if (dt > 500) { tk.speed = fmtSize(done * 1000 / dt) + "/s";
                    tk.eta = total > done ? (total - done) * dt / Math.max(1, done) / 1000 : -1; }
                refreshRow(tk);
            }
        }
        finishTask(tk, f);
    }
    void finishTask(Task tk, File f) throws Exception {
        if (f == null || !f.exists()) throw new Exception(t("没找到下载文件", "Downloaded file not found"));
        boolean gallery = sp.getBoolean("gallery", true);
        String mime = tk.audio ? "audio/mpeg" : (f.getName().endsWith(".mp4") ? "video/mp4" : "application/octet-stream");
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, f.getName());
        cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        cv.put(MediaStore.MediaColumns.RELATIVE_PATH,
               (gallery ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_DOWNLOADS) + "/OxFlow");
        Uri uri = getContentResolver().insert(
            gallery ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
        if (uri != null) {
            try (InputStream in = new FileInputStream(f);
                 OutputStream out = getContentResolver().openOutputStream(uri)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            savedUri = uri; f.delete();
        }
        tk.state = "done"; tk.pct = 100;
        tk.msg = (gallery ? t("已存相册 Movies/OxFlow", "Saved to Movies/OxFlow")
                          : t("已存 Download/OxFlow", "Saved to Download/OxFlow"));
        addHistory(tk.title + " · " + tk.label);
        refreshRow(tk); notifyDone(tk);
    }
    void notifyDone(Task tk) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(new NotificationChannel("dl", "OxFlow", NotificationManager.IMPORTANCE_DEFAULT));
        Notification n = new Notification.Builder(this, "dl")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(t("下载完成", "Download complete"))
            .setContentText(tk.title).setAutoCancel(true).build();
        nm.notify(tk.id, n);
    }
    void addHistory(String s) {
        String h = sp.getString("history", "");
        String[] lines = h.isEmpty() ? new String[0] : h.split("\n");
        StringBuilder sb = new StringBuilder(s);
        for (int i = 0; i < Math.min(lines.length, 29); i++) sb.append("\n").append(lines[i]);
        sp.edit().putString("history", sb.toString()).apply();
        ui(this::renderHistory);
    }
    void renderHistory() {
        if (historyBox == null) return;
        historyBox.removeAllViews();
        String h = sp.getString("history", "");
        if (h.isEmpty()) { historyBox.addView(tv(t("暂无记录", "No history yet"), 13, sub, false)); return; }
        for (String line : h.split("\n")) {
            TextView v = tv("· " + line, 14, ink, false);
            v.setMaxLines(1); v.setEllipsize(TextUtils.TruncateAt.END);
            historyBox.addView(v, lp(-1, -2, 4));
        }
    }
}
