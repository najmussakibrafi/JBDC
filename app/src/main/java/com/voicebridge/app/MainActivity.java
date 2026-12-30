package com.voicebridge.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.text.TextUtils;
import android.util.Log;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.voicebridge.app.data.VoiceBridgeRepository;
import com.voicebridge.app.data.model.CustomPhrase;
import com.voicebridge.app.data.model.FavoriteTile;
import com.voicebridge.app.data.model.SpeechHistoryEntry;
import com.voicebridge.app.data.model.SyncConfig;
import com.voicebridge.app.data.model.UserProfile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * VOICEBRIDGE — flagship picture-first Bangla AAC app.
 * Pure Java, offline-first SQLite + REST API sync, +14dB LoudnessEnhancer vocal boost,
 * bespoke anti-aliased vector Canvas icons & luxury dark glassmorphism UI.
 */
public class MainActivity extends Activity implements TextToSpeech.OnInitListener {

    private static final String TAG_AUDIO = "VoiceBridgeAudio";
    private static final int BOOST_GAIN_MB = 1400; // +14 dB clean dynamic-limited vocal boost
    private static final int BG_DARK = Color.parseColor("#060A13");
    private static final int CARD_BG = Color.parseColor("#0D1526");
    private static final int CARD_BORDER = Color.parseColor("#1E2E4A");
    private static final int INPUT_BG = Color.parseColor("#121E34");
    private static final int TEXT_MUTED = Color.parseColor("#94A3B8");
    private final LruCache<String, Bitmap> thumbCache = new LruCache<String, Bitmap>(16 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };

    static class Tile { String label, sentence, photo; }
    static class Board { String id, label; List<Tile> tiles = new ArrayList<>(); }

    private final List<Board> boards = new ArrayList<>();
    private final Map<String, String> audioBySentence = new HashMap<>();
    private VoiceBridgeRepository repo;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private boolean loudBoost = true;
    private String lastSentence = "";
    private String activeTab = "home";
    private MediaPlayer player;
    private LoudnessEnhancer loudnessEnhancer;
    private LinearLayout root;
    private TextView displayText;
    private ImageView displayImg;
    private TextView translateResult;
    private WebView activeWebView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        ensureLoudMediaVolume();
        repo = VoiceBridgeRepository.getInstance(this);
        repo.setSyncListener(res -> {
            WebView w = activeWebView;
            if (w != null && !isFinishing()) {
                String js = "if (window.onVoiceBridgeSync) window.onVoiceBridgeSync("
                        + res.toJson().toString() + ", " + repo.buildWebSnapshotJson() + ");";
                w.evaluateJavascript(js, null);
            }
        });
        loadData();
        tts = new TextToSpeech(this, this);
        showHome();
    }

    /** Ensure AAC communication voice is never whisper-quiet by default. */
    private void ensureLoudMediaVolume() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null) {
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                if (cur < (int) (max * 0.85f)) {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, max, 0);
                    Log.i(TAG_AUDIO, "Raised STREAM_MUSIC from " + cur + " to " + max);
                }
            }
        } catch (Exception ignored) { }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (repo != null && repo.getSyncConfig().autoSync && repo.getSyncConfig().isConfigured()) {
            repo.syncNow(res -> {
                WebView w = activeWebView;
                if (w != null) {
                    String js = "if (window.onVoiceBridgeSync) window.onVoiceBridgeSync("
                            + res.toJson().toString() + ", " + repo.buildWebSnapshotJson() + ");";
                    w.evaluateJavascript(js, null);
                }
            });
        }
    }

    @Override
    public void onInit(int status) {
        Log.i(TAG_AUDIO, "TTS onInit status=" + status);
        if (status == TextToSpeech.SUCCESS) {
            tts.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            int r = tts.setLanguage(new Locale("bn", "BD"));
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                r = tts.setLanguage(new Locale("bn", "IN"));
            }
            float savedRate = repo != null ? repo.getProfile().speechRate : 0.92f;
            tts.setSpeechRate(savedRate > 0f ? savedRate : 0.92f);
            tts.setPitch(1.03f);
            try {
                Voice bestOffline = null;
                Voice bestOnline = null;
                for (Voice v : tts.getVoices()) {
                    if (v.getLocale() != null && "bn".equals(v.getLocale().getLanguage())) {
                        if (!v.isNetworkConnectionRequired()) {
                            if (bestOffline == null || v.getQuality() > bestOffline.getQuality()) bestOffline = v;
                        } else {
                            if (bestOnline == null || v.getQuality() > bestOnline.getQuality()) bestOnline = v;
                        }
                    }
                }
                Voice chosen = bestOffline != null ? bestOffline : bestOnline;
                if (chosen != null) {
                    tts.setVoice(chosen);
                    Log.i(TAG_AUDIO, "TTS selected Bangla voice: " + chosen.getName());
                } else {
                    Log.w(TAG_AUDIO, "No Bangla voice found; langResult=" + r);
                }
            } catch (Exception e) {
                Log.w(TAG_AUDIO, "TTS voice selection error: " + e.getMessage());
            }
            ttsReady = true;
        }
    }

    private void loadData() {
        try {
            InputStream in = getAssets().open("data.json");
            byte[] buf = new byte[in.available()];
            //noinspection ResultOfMethodCallIgnored
            in.read(buf);
            in.close();
            JSONObject rootJson = new JSONObject(new String(buf, StandardCharsets.UTF_8));
            JSONArray cats = rootJson.getJSONArray("categories");
            for (int i = 0; i < cats.length(); i++) {
                JSONObject c = cats.getJSONObject(i);
                Board b = new Board();
                b.id = c.getString("id");
                b.label = c.getString("label");
                JSONArray tiles = c.getJSONArray("tiles");
                for (int j = 0; j < tiles.length(); j++) {
                    JSONArray t = tiles.getJSONArray(j);
                    Tile tile = new Tile();
                    tile.label = t.getString(0);
                    tile.sentence = t.getString(1);
                    tile.photo = String.format(Locale.US, "photos/%s_%02d.jpg", b.id, j);
                    audioBySentence.put(tile.sentence,
                            String.format(Locale.US, "audio/%s_%02d.mp3", b.id, j));
                    b.tiles.add(tile);
                }
                boards.add(b);
            }
        } catch (Exception ignored) { }
    }

    private Bitmap photo(String path) {
        if (path == null || path.isEmpty()) return null;
        Bitmap cached = thumbCache.get(path);
        if (cached != null && !cached.isRecycled()) return cached;
        try (InputStream in = getAssets().open(path)) {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = 2;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bmp = BitmapFactory.decodeStream(in, null, opts);
            if (bmp != null) thumbCache.put(path, bmp);
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int color, int radiusDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) g.setStroke(dp(1), strokeColor);
        return g;
    }

    private GradientDrawable gradient(int[] colors, int radiusDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors);
        g.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) g.setStroke(dp(1), strokeColor);
        return g;
    }

    private TextView text(String s, float sizeSp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /** Crisp anti-aliased vector Canvas icons so the bottom dock & headers look flagship-grade. */
    static class VectorIconView extends View {
        static final int ICON_HOME = 1;
        static final int ICON_GLOBE = 2;
        static final int ICON_MIC = 3;
        static final int ICON_GRID = 4;
        static final int ICON_USER = 5;
        static final int ICON_WAVE = 6;

        private final int type;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        VectorIconView(Context ctx, int type, int color, float strokeDp) {
            super(ctx);
            this.type = type;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(strokeDp * ctx.getResources().getDisplayMetrics().density);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            float s = Math.min(w, h);
            float cx = w / 2f;
            float cy = h / 2f;
            float p = s * 0.16f;
            float r = s / 2f - p;

            switch (type) {
                case ICON_HOME: {
                    Path path = new Path();
                    path.moveTo(cx - r, cy - r * 0.05f);
                    path.lineTo(cx, cy - r);
                    path.lineTo(cx + r, cy - r * 0.05f);
                    c.drawPath(path, paint);
                    Path body = new Path();
                    body.moveTo(cx - r * 0.72f, cy - r * 0.22f);
                    body.lineTo(cx - r * 0.72f, cy + r * 0.88f);
                    body.lineTo(cx + r * 0.72f, cy + r * 0.88f);
                    body.lineTo(cx + r * 0.72f, cy - r * 0.22f);
                    c.drawPath(body, paint);
                    break;
                }
                case ICON_GLOBE: {
                    c.drawCircle(cx, cy, r * 0.92f, paint);
                    c.drawLine(cx - r * 0.92f, cy, cx + r * 0.92f, cy, paint);
                    RectF oval = new RectF(cx - r * 0.44f, cy - r * 0.92f, cx + r * 0.44f, cy + r * 0.92f);
                    c.drawOval(oval, paint);
                    break;
                }
                case ICON_MIC: {
                    RectF cap = new RectF(cx - r * 0.36f, cy - r * 0.95f, cx + r * 0.36f, cy + r * 0.18f);
                    c.drawRoundRect(cap, r * 0.36f, r * 0.36f, paint);
                    RectF arc = new RectF(cx - r * 0.68f, cy - r * 0.35f, cx + r * 0.68f, cy + r * 0.56f);
                    c.drawArc(arc, 0, 180, false, paint);
                    c.drawLine(cx, cy + r * 0.56f, cx, cy + r * 0.94f, paint);
                    c.drawLine(cx - r * 0.38f, cy + r * 0.94f, cx + r * 0.38f, cy + r * 0.94f, paint);
                    break;
                }
                case ICON_GRID: {
                    float g = r * 0.18f;
                    float box = r * 0.76f;
                    float cr = r * 0.24f;
                    c.drawRoundRect(new RectF(cx - g - box, cy - g - box, cx - g, cy - g), cr, cr, paint);
                    c.drawRoundRect(new RectF(cx + g, cy - g - box, cx + g + box, cy - g), cr, cr, paint);
                    c.drawRoundRect(new RectF(cx - g - box, cy + g, cx - g, cy + g + box), cr, cr, paint);
                    c.drawRoundRect(new RectF(cx + g, cy + g, cx + g + box, cy + g + box), cr, cr, paint);
                    break;
                }
                case ICON_USER: {
                    c.drawCircle(cx, cy - r * 0.36f, r * 0.40f, paint);
                    RectF sh = new RectF(cx - r * 0.78f, cy + r * 0.22f, cx + r * 0.78f, cy + r * 1.48f);
                    c.drawArc(sh, 180, 180, false, paint);
                    break;
                }
                case ICON_WAVE: {
                    float step = r * 0.45f;
                    c.drawLine(cx - step * 2, cy - r * 0.2f, cx - step * 2, cy + r * 0.2f, paint);
                    c.drawLine(cx - step, cy - r * 0.55f, cx - step, cy + r * 0.55f, paint);
                    c.drawLine(cx, cy - r * 0.88f, cx, cy + r * 0.88f, paint);
                    c.drawLine(cx + step, cy - r * 0.55f, cx + step, cy + r * 0.55f, paint);
                    c.drawLine(cx + step * 2, cy - r * 0.2f, cx + step * 2, cy + r * 0.2f, paint);
                    break;
                }
            }
        }
    }

    /** Sleek 1-row top bar + optional compact spoken stage. */
    private LinearLayout pageShell(String title, boolean showVoiceBar) {
        activeWebView = null;
        translateResult = null;
        displayText = null;
        displayImg = null;

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackground(gradient(new int[]{
                Color.parseColor("#060A13"), Color.parseColor("#0A1526"),
                Color.parseColor("#060B16")}, 0, 0));
        page.setPadding(dp(16), dp(14), dp(16), dp(16));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout mark = new FrameLayout(this);
        mark.setBackground(gradient(new int[]{
                Color.parseColor("#14B8A6"), Color.parseColor("#0EA5E9"),
                Color.parseColor("#2563EB")}, 13, Color.parseColor("#55FFFFFF")));
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(dp(40), dp(40));
        mp.rightMargin = dp(12);
        mark.setLayoutParams(mp);
        VectorIconView waveMark = new VectorIconView(this, VectorIconView.ICON_WAVE, Color.WHITE, 2.2f);
        FrameLayout.LayoutParams wmp = new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER);
        mark.addView(waveMark, wmp);
        top.addView(mark);

        TextView titleView = text(title, 22, Color.WHITE, true);
        titleView.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(titleView);

        SyncConfig cfg = repo.getSyncConfig();
        boolean online = cfg.lastSyncStatus != null
                && (cfg.lastSyncStatus.contains("সফল") || cfg.lastSyncStatus.contains("কানেক্ট হয়েছে"));
        TextView badge = text(online ? "● MySQL" : "● অফলাইন", 12,
                online ? Color.parseColor("#6EE7B7") : Color.parseColor("#FDE68A"), true);
        badge.setPadding(dp(11), dp(6), dp(11), dp(6));
        badge.setBackground(rounded(
                online ? Color.parseColor("#092A20") : Color.parseColor("#2A1F0B"), 999,
                online ? Color.parseColor("#10B981") : Color.parseColor("#D97706")));
        top.addView(badge);
        page.addView(top);

        if (showVoiceBar) {
            LinearLayout panel = new LinearLayout(this);
            panel.setOrientation(LinearLayout.HORIZONTAL);
            panel.setGravity(Gravity.CENTER_VERTICAL);
            panel.setPadding(dp(12), dp(12), dp(12), dp(12));
            panel.setBackground(gradient(new int[]{
                    Color.parseColor("#0E182B"), Color.parseColor("#0B1A2E")},
                    22, Color.parseColor("#14B8A6")));
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pp.topMargin = dp(12);
            panel.setLayoutParams(pp);

            displayImg = new ImageView(this);
            displayImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            displayImg.setVisibility(View.GONE);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(50), dp(50));
            ip.rightMargin = dp(12);
            displayImg.setLayoutParams(ip);
            panel.addView(displayImg);

            displayText = text(lastSentence.isEmpty() ? "ছবিতে চাপ দিন" : lastSentence,
                    18, Color.WHITE, true);
            displayText.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            panel.addView(displayText);

            Button replay = new Button(this);
            replay.setText("↻");
            replay.setTextSize(18);
            replay.setTextColor(Color.WHITE);
            replay.setBackground(gradient(new int[]{
                    Color.parseColor("#0D9488"), Color.parseColor("#0284C7")}, 14, 0));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(dp(42), dp(42));
            rp.leftMargin = dp(8);
            replay.setLayoutParams(rp);
            replay.setOnClickListener(v -> {
                if (!lastSentence.isEmpty()) speak(null, "", lastSentence, "replay", false);
            });
            panel.addView(replay);
            page.addView(panel);
        }

        return page;
    }

    private LinearLayout glassCard(String title) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(rounded(CARD_BG, 22, CARD_BORDER));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        card.setLayoutParams(lp);
        if (title != null && !title.isEmpty()) {
            TextView t = text(title, 15, Color.parseColor("#E2E8F0"), true);
            t.setPadding(dp(2), 0, 0, dp(8));
            card.addView(t);
        }
        return card;
    }

    /** Flagship floating frosted-glass bottom dock with crisp custom vector Canvas icons. */
    private View bottomBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(6), dp(8), dp(6));
        bar.setBackground(gradient(new int[]{
                Color.parseColor("#0B1324"), Color.parseColor("#0E1A30")},
                28, Color.parseColor("#1F3554")));

        bar.addView(navButton(VectorIconView.ICON_HOME, "হোম", "home".equals(activeTab), v -> showHome()));
        bar.addView(navButton(VectorIconView.ICON_GLOBE, "অনুবাদ", "translate".equals(activeTab), v -> showTranslate()));

        // Centerpiece raised 3D luminous Arctic Teal -> Sky -> Cobalt Mic orb
        FrameLayout micOuter = new FrameLayout(this);
        micOuter.setBackground(rounded(Color.parseColor("#0F2740"), 999, Color.parseColor("#38BDF8")));
        LinearLayout.LayoutParams mop = new LinearLayout.LayoutParams(dp(64), dp(64));
        mop.setMargins(dp(4), 0, dp(4), 0);
        micOuter.setLayoutParams(mop);

        FrameLayout micHalo = new FrameLayout(this);
        micHalo.setBackground(gradient(new int[]{
                Color.parseColor("#14B8A6"), Color.parseColor("#0EA5E9"),
                Color.parseColor("#2563EB")},
                999, Color.parseColor("#BBFFFFFF")));
        VectorIconView micIcon = new VectorIconView(this, VectorIconView.ICON_MIC, Color.WHITE, 2.3f);
        micHalo.addView(micIcon, new FrameLayout.LayoutParams(dp(25), dp(25), Gravity.CENTER));
        micOuter.addView(micHalo, new FrameLayout.LayoutParams(dp(54), dp(54), Gravity.CENTER));
        micOuter.setOnClickListener(v -> startListening());
        bar.addView(micOuter);

        bar.addView(navButton(VectorIconView.ICON_GRID, "বোর্ড", "boards".equals(activeTab), v -> showBoards()));
        bar.addView(navButton(VectorIconView.ICON_USER, "প্রোফাইল", "profile".equals(activeTab), v -> showProfile()));
        return bar;
    }

    private View navButton(int iconType, String label, boolean selected, View.OnClickListener click) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(dp(4), dp(6), dp(4), dp(6));
        if (selected) {
            item.setBackground(gradient(new int[]{
                    Color.parseColor("#102A43"), Color.parseColor("#13364D")},
                    18, Color.parseColor("#38BDF8")));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(52), 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        item.setLayoutParams(lp);

        VectorIconView iv = new VectorIconView(this, iconType,
                selected ? Color.parseColor("#E0F2FE") : Color.parseColor("#94A3B8"), selected ? 2.2f : 1.9f);
        LinearLayout.LayoutParams ivp = new LinearLayout.LayoutParams(dp(22), dp(22));
        iv.setLayoutParams(ivp);
        item.addView(iv);

        TextView lbl = text(label, 11, selected ? Color.parseColor("#F0F9FF") : TEXT_MUTED, selected);
        lbl.setGravity(Gravity.CENTER);
        lbl.setPadding(0, dp(3), 0, 0);
        item.addView(lbl);
        item.setOnClickListener(click);
        return item;
    }

    private Button rowButton(String label, int c1, int c2, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(15);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setBackground(gradient(new int[]{c1, c2}, 16, Color.parseColor("#44FFFFFF")));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(click);
        return b;
    }

    private Button pillButton(String label, int c1, int c2, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(15);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setBackground(gradient(new int[]{c1, c2}, 16, Color.parseColor("#38FFFFFF")));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        lp.topMargin = dp(10);
        b.setLayoutParams(lp);
        b.setOnClickListener(click);
        return b;
    }

    private EditText glassInput(String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(TEXT_MUTED);
        e.setTextSize(15);
        e.setSingleLine(true);
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        e.setBackground(rounded(INPUT_BG, 16, Color.parseColor("#223656")));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        e.setLayoutParams(lp);
        return e;
    }

    /** অনুবাদ screen — glowing concentric Mic orb + sleek result stage. */
    private void showTranslate() {
        activeTab = "translate";
        root = pageShell("অনুবাদ", false);

        // Luminous centerpiece Mic orb (Ocean Teal -> Sky -> Cobalt)
        FrameLayout outerRing = new FrameLayout(this);
        outerRing.setBackground(rounded(Color.parseColor("#0D243C"), 999, Color.parseColor("#14B8A6")));
        LinearLayout.LayoutParams orp = new LinearLayout.LayoutParams(dp(118), dp(118));
        orp.gravity = Gravity.CENTER_HORIZONTAL;
        orp.topMargin = dp(18);
        outerRing.setLayoutParams(orp);

        FrameLayout innerOrb = new FrameLayout(this);
        innerOrb.setBackground(gradient(new int[]{
                Color.parseColor("#14B8A6"), Color.parseColor("#0EA5E9"),
                Color.parseColor("#2563EB")}, 999, Color.parseColor("#AAFFFFFF")));
        innerOrb.addView(new VectorIconView(this, VectorIconView.ICON_MIC, Color.WHITE, 2.6f),
                new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER));
        outerRing.addView(innerOrb, new FrameLayout.LayoutParams(dp(90), dp(90), Gravity.CENTER));
        outerRing.setOnClickListener(v -> startListening());
        root.addView(outerRing);

        LinearLayout outCard = glassCard(null);
        outCard.setPadding(dp(18), dp(20), dp(18), dp(20));
        final TextView result = text("বাংলা বলুন বা লিখুন", 20, Color.WHITE, true);
        result.setGravity(Gravity.CENTER);
        outCard.addView(result);
        root.addView(outCard);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams irp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        irp.topMargin = dp(12);
        inputRow.setLayoutParams(irp);

        final EditText input = glassInput("বাংলা লিখুন...", "");
        input.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button go = new Button(this);
        go.setText("→");
        go.setTextSize(20);
        go.setTextColor(Color.WHITE);
        go.setTypeface(Typeface.DEFAULT_BOLD);
        go.setBackground(gradient(new int[]{Color.parseColor("#0D9488"), Color.parseColor("#0284C7")}, 16, 0));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(52), dp(48));
        gp.leftMargin = dp(8);
        go.setLayoutParams(gp);
        go.setOnClickListener(v -> {
            String bn = input.getText().toString().trim();
            if (!bn.isEmpty()) translateAndSpeak(bn, result);
        });
        inputRow.addView(input);
        inputRow.addView(go);
        root.addView(inputRow);

        root.addView(yesNoRow());
        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(wrapWithBar(scroll));
        translateResult = result;
    }

    private void translateAndSpeak(String bn, TextView out) {
        String[][] dict = {
            {"আমার মাছটা কত দাম", "How much is this fish?"},
            {"আমি ভাত খেতে চাই", "I want to eat rice."},
            {"আমি পানি খেতে চাই", "I want to drink water."},
            {"আমাকে সাহায্য করুন", "Please help me."},
            {"আমার ব্যথা করছে", "I am in pain."},
            {"আমি বাসায় যেতে চাই", "I want to go home."},
            {"আমি নামাজ পড়তে চাই", "I want to pray."},
            {"ধন্যবাদ", "Thank you."},
            {"আসসালামু আলাইকুম", "Peace be upon you."},
            {"আপনি কেমন আছেন", "How are you?"}
        };
        String en = null;
        for (String[] p : dict) {
            if (bn.contains(p[0])) { en = p[1]; break; }
        }
        if (en != null) {
            deliverTranslation(bn, en, out);
            return;
        }
        if (out != null) out.setText(bn + "\n⏳ ...");
        repo.translateOnline(bn, onlineEn -> {
            String resolved = onlineEn;
            if (resolved == null || resolved.isEmpty()) {
                for (Board b : boards) {
                    for (Tile tile : b.tiles) {
                        if (bn.contains(tile.label)) { resolved = "I want " + tile.label + "."; break; }
                    }
                    if (resolved != null) break;
                }
            }
            if (resolved == null || resolved.isEmpty()) resolved = bn;
            deliverTranslation(bn, resolved, out);
        });
    }

    private void deliverTranslation(String bn, String en, TextView out) {
        if (out != null) out.setText(bn + "\n→ " + en);
        repo.recordSpeech("অনুবাদ", bn + " → " + en, "", "translate");
        if (ttsReady) {
            Bundle params = new Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);
            params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC);
            tts.setLanguage(Locale.US);
            tts.speak(en, TextToSpeech.QUEUE_FLUSH, params, "translate");
            tts.setLanguage(new Locale("bn", "BD"));
        }
    }

    /** বোর্ড screen — clean search + editorial full-bleed photo grid. */
    private void showBoards() {
        activeTab = "boards";
        root = pageShell("বোর্ড", false);

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srp.topMargin = dp(12);
        srp.bottomMargin = dp(10);
        searchRow.setLayoutParams(srp);

        final EditText search = glassInput("খুঁজুন...", "");
        search.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);

        Button go = new Button(this);
        go.setText("→");
        go.setTextSize(19);
        go.setTextColor(Color.WHITE);
        go.setBackground(gradient(new int[]{Color.parseColor("#0D9488"), Color.parseColor("#0284C7")}, 16, 0));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(50), dp(46));
        gp.leftMargin = dp(8);
        go.setLayoutParams(gp);
        go.setOnClickListener(v -> {
            results.removeAllViews();
            String q = search.getText().toString().trim();
            if (q.isEmpty()) return;
            int found = 0;
            for (Board b : boards) for (Tile tile : b.tiles) {
                if (tile.label.contains(q) && found < 15) {
                    found++;
                    final Tile ft = tile;
                    results.addView(pillButton(tile.label + " · " + tile.sentence,
                            Color.parseColor("#0E1D33"), Color.parseColor("#142947"),
                            vv -> speak(ft.photo, ft.label, ft.sentence, "tile", true)));
                }
            }
        });
        searchRow.addView(search);
        searchRow.addView(go);
        root.addView(searchRow);
        root.addView(results);

        GridView grid = new GridView(this);
        grid.setNumColumns(2);
        grid.setHorizontalSpacing(dp(12));
        grid.setVerticalSpacing(dp(12));
        grid.setPadding(dp(16), 0, dp(16), dp(16));
        grid.setAdapter(new CardAdapter(true, null));
        grid.setOnItemClickListener((parent, view, pos, id) -> showBoard(boards.get(pos)));

        ScrollView scroll = new ScrollView(this);
        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        holder.setBackgroundColor(BG_DARK);
        holder.addView(root);
        holder.addView(grid);
        scroll.addView(holder);
        setContentView(wrapWithBar(scroll));
        int h = (int) Math.ceil(boards.size() / 2.0) * dp(186) + dp(24);
        grid.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h));
    }

    /** প্রোফাইল screen — luxury avatar crest + colored metric bento + Loud Boost + SQLite/REST sync. */
    private void showProfile() {
        activeTab = "profile";
        UserProfile profile = repo.getProfile();
        SyncConfig syncCfg = repo.getSyncConfig();
        List<CustomPhrase> phrases = repo.getCustomPhrases();
        List<FavoriteTile> favorites = repo.getFavorites();
        List<SpeechHistoryEntry> history = repo.getRecentHistory(10);
        int pendingCount = repo.getPendingSyncCount();
        int totalHistory = repo.getHistoryCount();

        root = pageShell("প্রোফাইল", false);

        // 1. Luxury Avatar Crest Hero Card
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(dp(16), dp(14), dp(16), dp(14));
        hero.setBackground(gradient(new int[]{
                Color.parseColor("#0E1C34"), Color.parseColor("#0C2438")},
                24, Color.parseColor("#14B8A6")));
        LinearLayout.LayoutParams hlp0 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp0.topMargin = dp(12);
        hero.setLayoutParams(hlp0);

        FrameLayout avatar = new FrameLayout(this);
        avatar.setBackground(gradient(new int[]{
                Color.parseColor("#14B8A6"), Color.parseColor("#0EA5E9"),
                Color.parseColor("#2563EB")}, 999, Color.parseColor("#AAFFFFFF")));
        LinearLayout.LayoutParams avp = new LinearLayout.LayoutParams(dp(54), dp(54));
        avp.rightMargin = dp(14);
        avatar.setLayoutParams(avp);
        avatar.addView(new VectorIconView(this, VectorIconView.ICON_USER, Color.WHITE, 2.2f),
                new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER));
        hero.addView(avatar);

        LinearLayout heroText = new LinearLayout(this);
        heroText.setOrientation(LinearLayout.VERTICAL);
        heroText.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        String displayName = profile.name.isEmpty() ? "VOICEBRIDGE" : profile.name;
        heroText.addView(text(displayName, 19, Color.WHITE, true));
        String subLine = (profile.bloodGroup.isEmpty() ? "MySQL + SQLite" : "🩸 " + profile.bloodGroup)
                + (profile.emergencyPhone.isEmpty() ? "" : "  ·  " + profile.emergencyPhone);
        heroText.addView(text(subLine, 12, Color.parseColor("#C7D2FE"), false));
        hero.addView(heroText);
        root.addView(hero);

        // 2. Colored 3-metric Bento Strip
        LinearLayout statsRow = new LinearLayout(this);
        statsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stp.topMargin = dp(12);
        statsRow.setLayoutParams(stp);
        statsRow.addView(statTile(String.valueOf(phrases.size()), "বাক্য", Color.parseColor("#2DD4BF")));
        statsRow.addView(statTile(String.valueOf(favorites.size()), "পছন্দ", Color.parseColor("#FBBF24")));
        statsRow.addView(statTile(String.valueOf(totalHistory), "ইতিহাস", Color.parseColor("#38BDF8")));
        root.addView(statsRow);

        // 3. Loud Voice Boost Card (+14 dB)
        Button boostBtn = pillButton(
                loudBoost ? "🔊 ভয়েস বুস্ট: সর্বোচ্চ (+14dB চালু)" : "🔉 ভয়েস বুস্ট: সাধারণ",
                loudBoost ? Color.parseColor("#0D9488") : Color.parseColor("#1E293B"),
                loudBoost ? Color.parseColor("#0284C7") : Color.parseColor("#0F172A"),
                v -> {
                    loudBoost = !loudBoost;
                    if (loudBoost) ensureLoudMediaVolume();
                    Toast.makeText(this, loudBoost ? "🔊 সর্বোচ্চ ভয়েস বুস্ট চালু (+14dB)" : "ভয়েস বুস্ট বন্ধ",
                            Toast.LENGTH_SHORT).show();
                    showProfile();
                });
        root.addView(boostBtn);

        // 4. Identity Card
        LinearLayout profileCard = glassCard("পরিচয়");
        final EditText name = glassInput("নাম", profile.name);
        final EditText blood = glassInput("রক্তের গ্রুপ (B+)", profile.bloodGroup);
        final EditText health = glassInput("অ্যালার্জি / ওষুধ", profile.healthNotes);
        final EditText phone = glassInput("পরিবারের ফোন", profile.emergencyPhone);
        profileCard.addView(name);
        profileCard.addView(blood);
        profileCard.addView(health);
        profileCard.addView(phone);

        LinearLayout pActions = new LinearLayout(this);
        pActions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams pap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pap.topMargin = dp(12);
        pActions.setLayoutParams(pap);
        pActions.addView(rowButton("সেভ", Color.parseColor("#22C55E"), Color.parseColor("#059669"), v -> {
            repo.saveProfile(name.getText().toString(), blood.getText().toString(),
                    health.getText().toString(), phone.getText().toString(),
                    repo.getProfile().speechRate);
            Toast.makeText(this, "সেভ হয়েছে ✓", Toast.LENGTH_SHORT).show();
            showProfile();
        }));
        pActions.addView(rowButton("SOS", Color.parseColor("#F43F5E"), Color.parseColor("#BE123C"), v -> {
            UserProfile p = repo.getProfile();
            StringBuilder sos = new StringBuilder("সাহায্য করুন! আমি বিপদে আছি।");
            if (!p.name.isEmpty()) sos.append(" নাম ").append(p.name).append("।");
            if (!p.bloodGroup.isEmpty()) sos.append(" রক্ত ").append(p.bloodGroup).append("।");
            if (!p.emergencyPhone.isEmpty()) sos.append(" ফোন ").append(p.emergencyPhone).append("।");
            speak(null, "SOS", sos.toString(), "sos", true);
        }));
        profileCard.addView(pActions);
        root.addView(profileCard);

        // 5. Custom Phrases Card
        LinearLayout phraseCard = glassCard("নিজের বাক্য");
        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        final EditText phraseInput = glassInput("নতুন বাক্য...", "");
        phraseInput.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button addBtn = new Button(this);
        addBtn.setText("+");
        addBtn.setTextSize(20);
        addBtn.setTextColor(Color.WHITE);
        addBtn.setTypeface(Typeface.DEFAULT_BOLD);
        addBtn.setBackground(gradient(new int[]{Color.parseColor("#0D9488"), Color.parseColor("#0284C7")}, 16, 0));
        LinearLayout.LayoutParams abp = new LinearLayout.LayoutParams(dp(48), dp(46));
        abp.leftMargin = dp(8);
        addBtn.setLayoutParams(abp);
        addBtn.setOnClickListener(v -> {
            String s = phraseInput.getText().toString().trim();
            if (s.isEmpty()) return;
            repo.addCustomPhrase(s, s);
            speak(null, "বাক্য", s, "custom", true);
            showProfile();
        });
        addRow.addView(phraseInput);
        addRow.addView(addBtn);
        phraseCard.addView(addRow);

        for (CustomPhrase cp : phrases) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(8);
            row.setLayoutParams(rlp);

            Button speakBtn = new Button(this);
            speakBtn.setText(cp.sentence);
            speakBtn.setTextSize(14);
            speakBtn.setTextColor(Color.WHITE);
            speakBtn.setAllCaps(false);
            speakBtn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            speakBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
            speakBtn.setBackground(rounded(Color.parseColor("#0F1E36"), 16, Color.parseColor("#0EA5E9")));
            speakBtn.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            speakBtn.setOnClickListener(v -> speak(null, cp.label, cp.sentence, "custom", true));

            Button delBtn = new Button(this);
            delBtn.setText("✕");
            delBtn.setTextSize(14);
            delBtn.setTextColor(Color.parseColor("#FCA5A5"));
            delBtn.setBackground(rounded(Color.parseColor("#3B1520"), 14, 0));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(42), dp(42));
            dlp.leftMargin = dp(6);
            delBtn.setLayoutParams(dlp);
            delBtn.setOnClickListener(v -> { repo.deleteCustomPhrase(cp.clientId); showProfile(); });

            row.addView(speakBtn);
            row.addView(delBtn);
            phraseCard.addView(row);
        }
        root.addView(phraseCard);

        // 6. Favorites Card
        if (!favorites.isEmpty()) {
            LinearLayout favCard = glassCard("পছন্দ");
            for (FavoriteTile fav : favorites) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = dp(6);
                row.setLayoutParams(rlp);

                Button favBtn = new Button(this);
                favBtn.setText("★  " + fav.tileLabel);
                favBtn.setTextSize(14);
                favBtn.setTextColor(Color.WHITE);
                favBtn.setAllCaps(false);
                favBtn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                favBtn.setPadding(dp(12), dp(9), dp(12), dp(9));
                favBtn.setBackground(rounded(Color.parseColor("#1C1D2D"), 14, Color.parseColor("#F59E0B")));
                favBtn.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                favBtn.setOnClickListener(v -> speak(fav.photoPath, fav.tileLabel,
                        fav.sentence.isEmpty() ? fav.tileLabel : fav.sentence, "favorite", true));

                Button rmBtn = new Button(this);
                rmBtn.setText("✕");
                rmBtn.setTextSize(13);
                rmBtn.setTextColor(TEXT_MUTED);
                rmBtn.setBackground(rounded(Color.parseColor("#1E223A"), 12, 0));
                LinearLayout.LayoutParams rmp = new LinearLayout.LayoutParams(dp(40), dp(40));
                rmp.leftMargin = dp(6);
                rmBtn.setLayoutParams(rmp);
                rmBtn.setOnClickListener(v -> {
                    repo.toggleFavorite(fav.tileLabel, fav.sentence, fav.photoPath);
                    showProfile();
                });

                row.addView(favBtn);
                row.addView(rmBtn);
                favCard.addView(row);
            }
            root.addView(favCard);
        }

        // 7. Recent History Card
        if (!history.isEmpty()) {
            LinearLayout histCard = glassCard(null);
            LinearLayout hTop = new LinearLayout(this);
            hTop.setOrientation(LinearLayout.HORIZONTAL);
            hTop.setGravity(Gravity.CENTER_VERTICAL);
            TextView hTitle = text("সাম্প্রতিক", 15, Color.parseColor("#E2E8F0"), true);
            hTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button clearBtn = new Button(this);
            clearBtn.setText("মুছুন");
            clearBtn.setTextSize(12);
            clearBtn.setTextColor(TEXT_MUTED);
            clearBtn.setAllCaps(false);
            clearBtn.setBackground(rounded(Color.parseColor("#1E223A"), 12, 0));
            clearBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(56), dp(34)));
            clearBtn.setOnClickListener(v -> { repo.clearHistory(); showProfile(); });
            hTop.addView(hTitle);
            hTop.addView(clearBtn);
            histCard.addView(hTop);

            SimpleDateFormat tf = new SimpleDateFormat("hh:mm a", Locale.US);
            for (SpeechHistoryEntry entry : history) {
                String t = entry.spokenAt > 0 ? tf.format(new Date(entry.spokenAt)) : "";
                String mark = entry.syncStatus == 1 ? "● " : "○ ";
                Button hb = new Button(this);
                hb.setText(mark + entry.sentence + (t.isEmpty() ? "" : "  ·  " + t));
                hb.setTextSize(13);
                hb.setTextColor(Color.parseColor("#E2E8F0"));
                hb.setAllCaps(false);
                hb.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                hb.setPadding(dp(12), dp(9), dp(12), dp(9));
                hb.setBackground(rounded(Color.parseColor("#0F1B30"), 14, Color.parseColor("#1E3352")));
                LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                hlp.topMargin = dp(6);
                hb.setLayoutParams(hlp);
                hb.setOnClickListener(v -> speak(entry.photoPath, entry.label, entry.sentence, "history", false));
                histCard.addView(hb);
            }
            root.addView(histCard);
        }

        // 8. Database & REST Sync Card (MySQL 8.0 + SQLite)
        LinearLayout syncCard = glassCard("MySQL 8.0 ও সিঙ্ক");
        final TextView syncStatus = text(
                syncCfg.lastSyncStatus + "  ·  বাকি: " + pendingCount,
                13, Color.parseColor("#CBD5E1"), false);
        syncStatus.setPadding(dp(10), dp(8), dp(10), dp(8));
        syncStatus.setBackground(rounded(Color.parseColor("#0F1B30"), 12, Color.parseColor("#1F3554")));
        syncCard.addView(syncStatus);

        final EditText apiUrlInput = glassInput("API URL (http://10.0.2.2:8080)", syncCfg.baseUrl);
        syncCard.addView(apiUrlInput);

        LinearLayout sActions = new LinearLayout(this);
        sActions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams sap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sap.topMargin = dp(10);
        sActions.setLayoutParams(sap);

        sActions.addView(rowButton("টেস্ট", Color.parseColor("#0284C7"), Color.parseColor("#1D4ED8"), v -> {
            repo.saveSyncConfig(apiUrlInput.getText().toString(), syncCfg.apiToken, true);
            syncStatus.setText("⏳ ...");
            repo.testConnection(res -> {
                syncStatus.setText(res.message);
                Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show();
            });
        }));
        sActions.addView(rowButton("সিঙ্ক", Color.parseColor("#22C55E"), Color.parseColor("#059669"), v -> {
            repo.saveSyncConfig(apiUrlInput.getText().toString(), syncCfg.apiToken, true);
            syncStatus.setText("⏳ ...");
            repo.syncNow(res -> {
                Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show();
                showProfile();
            });
        }));
        syncCard.addView(sActions);
        root.addView(syncCard);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(wrapWithBar(scroll));
    }

    private LinearLayout statTile(String count, String label, int accentColor) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(8), dp(12), dp(8), dp(12));
        box.setBackground(rounded(CARD_BG, 18, CARD_BORDER));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        box.setLayoutParams(lp);
        TextView cv = text(count, 22, accentColor, true);
        cv.setGravity(Gravity.CENTER);
        TextView lv = text(label, 12, TEXT_MUTED, false);
        lv.setGravity(Gravity.CENTER);
        box.addView(cv);
        box.addView(lv);
        return box;
    }

    private View yesNoRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        row.setLayoutParams(lp);
        row.addView(rowButton("✓ হ্যাঁ", Color.parseColor("#22C55E"), Color.parseColor("#059669"),
                v -> speak(null, "হ্যাঁ", "হ্যাঁ।", "quick", true)));
        row.addView(rowButton("✕ না", Color.parseColor("#F43F5E"), Color.parseColor("#BE123C"),
                v -> speak(null, "না", "না।", "quick", true)));
        row.addView(rowButton("↻", Color.parseColor("#0D9488"), Color.parseColor("#0284C7"),
                v -> { if (!lastSentence.isEmpty()) speak(null, "", lastSentence, "replay", false); }));
        return row;
    }

    private void startListening() {
        try {
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD");
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "বাংলায় বলুন");
            startActivityForResult(intent, 1001);
        } catch (Exception e) {
            Toast.makeText(this, "মাইক পাওয়া যাচ্ছে না", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 1002 && resultCode == RESULT_OK) {
            speak(null, "স্ক্যান", "এটা কী? আমাকে বলুন। আমি এটা কিনতে চাই। দাম কত?", "scan", true);
        }
        if (requestCode == 1001 && resultCode == RESULT_OK && data != null) {
            ArrayList<String> heard = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (heard != null && !heard.isEmpty()) {
                String bn = heard.get(0);
                if (translateResult != null) translateAndSpeak(bn, translateResult);
                else speak(null, "ভয়েস", bn, "voice", true);
            }
        }
    }

    private void showHome() {
        activeTab = "home";
        translateResult = null;
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(BG_DARK);
        WebView web = new WebView(this);
        activeWebView = web;
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        web.setBackgroundColor(BG_DARK);
        web.addJavascriptInterface(new WebAppBridge(), "AndroidBridge");
        web.loadUrl("file:///android_asset/app.html");
        outer.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout barWrap = new LinearLayout(this);
        barWrap.setPadding(dp(12), dp(6), dp(12), dp(10));
        barWrap.setBackgroundColor(BG_DARK);
        barWrap.addView(bottomBar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        outer.addView(barWrap);
        setContentView(outer);
    }

    private class WebAppBridge {
        @JavascriptInterface
        public void speak(String sentence) {
            runOnUiThread(() -> MainActivity.this.speak(null, "", sentence, "web", false));
        }

        @JavascriptInterface
        public void speakWithMeta(String label, String sentence, String photoPath, String source, boolean logHistory) {
            if (logHistory && repo != null && sentence != null && !sentence.trim().isEmpty()) {
                repo.recordSpeech(label, sentence, photoPath, source);
            }
            runOnUiThread(() -> MainActivity.this.speak(photoPath, label, sentence, source, false));
        }

        @JavascriptInterface
        public void setLoudBoost(boolean enabled) {
            runOnUiThread(() -> {
                loudBoost = enabled;
                if (enabled) ensureLoudMediaVolume();
                Toast.makeText(MainActivity.this,
                        enabled ? "🔊 সর্বোচ্চ ভয়েস বুস্ট (+14dB)" : "ভয়েস বুস্ট সাধারণ",
                        Toast.LENGTH_SHORT).show();
            });
        }

        @JavascriptInterface
        public String getStateJson() {
            return repo.buildWebSnapshotJson();
        }

        @JavascriptInterface
        public String saveProfile(String name, String blood, String health, String phone, float rate) {
            repo.saveProfile(name, blood, health, phone, rate);
            runOnUiThread(() -> {
                if (ttsReady && rate >= 0.5f && rate <= 2.0f) tts.setSpeechRate(rate);
            });
            return repo.buildWebSnapshotJson();
        }

        @JavascriptInterface
        public void updateSpeechRate(float rate) {
            repo.updateSpeechRate(rate);
            runOnUiThread(() -> {
                if (ttsReady && rate >= 0.5f && rate <= 2.0f) tts.setSpeechRate(rate);
            });
        }

        @JavascriptInterface
        public String addCustomPhrase(String label, String sentence) {
            repo.addCustomPhrase(label, sentence);
            return repo.buildWebSnapshotJson();
        }

        @JavascriptInterface
        public String deleteCustomPhrase(String clientId) {
            repo.deleteCustomPhrase(clientId);
            return repo.buildWebSnapshotJson();
        }

        @JavascriptInterface
        public String toggleFavorite(String label, String sentence, String photoPath) {
            repo.toggleFavorite(label, sentence, photoPath);
            return repo.buildWebSnapshotJson();
        }

        @JavascriptInterface
        public String clearHistory() {
            repo.clearHistory();
            return repo.buildWebSnapshotJson();
        }

        @JavascriptInterface
        public void syncNow() {
            repo.syncNow(res -> {
                WebView w = activeWebView;
                if (w != null) {
                    String js = "if (window.onVoiceBridgeSync) window.onVoiceBridgeSync("
                            + res.toJson().toString() + ", " + repo.buildWebSnapshotJson() + ");";
                    w.evaluateJavascript(js, null);
                }
            });
        }
    }

    private void showBoard(Board board) {
        activeTab = "boards";
        root = pageShell(board.label, true);

        Button back = new Button(this);
        back.setText("← বোর্ড");
        back.setTextSize(14);
        back.setTextColor(Color.WHITE);
        back.setTypeface(Typeface.DEFAULT_BOLD);
        back.setAllCaps(false);
        back.setPadding(dp(16), 0, dp(16), 0);
        back.setBackground(rounded(Color.parseColor("#101D33"), 999, Color.parseColor("#2B4870")));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        bp.topMargin = dp(10);
        back.setLayoutParams(bp);
        back.setOnClickListener(v -> showBoards());
        root.addView(back);

        GridView grid = new GridView(this);
        grid.setNumColumns(2);
        grid.setHorizontalSpacing(dp(12));
        grid.setVerticalSpacing(dp(12));
        grid.setPadding(dp(16), 0, dp(16), dp(16));
        CardAdapter adapter = new CardAdapter(false, board);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, view, pos, id) -> {
            Tile t = board.tiles.get(pos);
            speak(t.photo, t.label, t.sentence, "tile", true);
        });
        grid.setOnItemLongClickListener((parent, view, pos, id) -> {
            Tile t = board.tiles.get(pos);
            boolean added = repo.toggleFavorite(t.label, t.sentence, t.photo);
            Toast.makeText(this, added ? "★ " + t.label : "☆ " + t.label, Toast.LENGTH_SHORT).show();
            adapter.notifyDataSetChanged();
            return true;
        });

        ScrollView scroll = new ScrollView(this);
        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        holder.setBackgroundColor(BG_DARK);
        holder.addView(root);
        holder.addView(grid);
        scroll.addView(holder);
        setContentView(wrapWithBar(scroll));
        int h = (int) Math.ceil(board.tiles.size() / 2.0) * dp(186) + dp(24);
        grid.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h));
    }

    private View wrapWithBar(View content) {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(BG_DARK);
        outer.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout barWrap = new LinearLayout(this);
        barWrap.setPadding(dp(12), dp(6), dp(12), dp(10));
        barWrap.setBackgroundColor(BG_DARK);
        barWrap.addView(bottomBar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        outer.addView(barWrap);
        return outer;
    }

    private void releasePlayer() {
        if (loudnessEnhancer != null) {
            try { loudnessEnhancer.release(); } catch (Exception ignored) { }
            loudnessEnhancer = null;
        }
        if (player != null) {
            try { if (player.isPlaying()) player.stop(); } catch (Exception ignored) { }
            try { player.reset(); player.release(); } catch (Exception ignored) { }
            player = null;
        }
    }

    private void requestSpeechAudioFocus() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build();
                am.requestAudioFocus(new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(attrs)
                        .build());
            } else {
                //noinspection deprecation
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
            }
        } catch (Exception ignored) { }
    }

    private void speakWithTts(String sentence) {
        if (ttsReady && tts != null) {
            requestSpeechAudioFocus();
            Bundle params = new Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);
            params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC);
            int res = tts.speak(sentence, TextToSpeech.QUEUE_FLUSH, params, "voicebridge");
            Log.i(TAG_AUDIO, "TTS speak result=" + res + " text=" + sentence);
        } else {
            Log.w(TAG_AUDIO, "TTS not ready for: " + sentence);
        }
    }

    private void speak(String photoPath, String label, String sentence, String source, boolean logHistory) {
        if (sentence == null || sentence.trim().isEmpty()) return;
        lastSentence = sentence;
        if (displayText != null) displayText.setText(sentence);
        if (displayImg != null && photoPath != null && !photoPath.isEmpty()) {
            Bitmap bmp = photo(photoPath);
            if (bmp != null) {
                displayImg.setImageBitmap(bmp);
                displayImg.setVisibility(View.VISIBLE);
            }
        }
        if (logHistory && repo != null) {
            repo.recordSpeech(label, sentence, photoPath, source);
        }
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null) {
                int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                if (loudBoost && cur < max) {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, max, 0);
                } else if (cur == 0) {
                    Toast.makeText(this, "🔇 ফোনের সাউন্ড বাড়ান", Toast.LENGTH_SHORT).show();
                }
            }
        } catch (Exception ignored) { }

        String audio = audioBySentence.get(sentence);
        if (audio == null && sentence.equals("হ্যাঁ।")) audio = "audio/yes.mp3";
        if (audio == null && sentence.equals("না।")) audio = "audio/no.mp3";
        if (audio != null) {
            try {
                releasePlayer();
                requestSpeechAudioFocus();
                MediaPlayer mp = new MediaPlayer();
                mp.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build());
                AssetFileDescriptor afd = getAssets().openFd(audio);
                mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                afd.close();
                mp.setVolume(1.0f, 1.0f);
                mp.setOnCompletionListener(finished -> releasePlayer());
                mp.setOnErrorListener((errMp, what, extra) -> {
                    Log.e(TAG_AUDIO, "MediaPlayer error what=" + what + " extra=" + extra);
                    releasePlayer();
                    speakWithTts(sentence);
                    return true;
                });
                mp.prepare();
                if (loudBoost) {
                    try {
                        LoudnessEnhancer le = new LoudnessEnhancer(mp.getAudioSessionId());
                        le.setTargetGain(BOOST_GAIN_MB);
                        le.setEnabled(true);
                        loudnessEnhancer = le;
                        Log.i(TAG_AUDIO, "LoudnessEnhancer enabled +" + (BOOST_GAIN_MB / 100) + "dB");
                    } catch (Exception leErr) {
                        Log.w(TAG_AUDIO, "LoudnessEnhancer unavailable: " + leErr.getMessage());
                    }
                }
                mp.start();
                player = mp;
                Log.i(TAG_AUDIO, "MediaPlayer playing asset=" + audio);
                return;
            } catch (Exception e) {
                Log.e(TAG_AUDIO, "MediaPlayer failed for " + audio + ": " + e.getMessage());
                releasePlayer();
            }
        }
        speakWithTts(sentence);
    }

    /** Smooth recycled full-bleed photo cards with LruCache thumbnails & frosted bottom pill caption. */
    class CardAdapter extends BaseAdapter {
        private final boolean home;
        private final Board board;

        CardAdapter(boolean home, Board board) {
            this.home = home;
            this.board = board;
        }

        @Override public int getCount() { return home ? boards.size() : board.tiles.size(); }
        @Override public Object getItem(int pos) { return pos; }
        @Override public long getItemId(int pos) { return pos; }

        class Holder {
            FrameLayout card;
            ImageView img;
            TextView tv;
        }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            String label;
            String photoPath;
            boolean isFav = false;
            if (home) {
                Board b = boards.get(pos);
                label = b.label;
                photoPath = b.tiles.isEmpty() ? null : b.tiles.get(0).photo;
            } else {
                Tile t = board.tiles.get(pos);
                label = t.label;
                photoPath = t.photo;
                isFav = repo != null && repo.isFavorite(t.label);
            }

            Holder h;
            if (convert == null) {
                FrameLayout card = new FrameLayout(MainActivity.this);
                card.setClipToOutline(true);

                ImageView img = new ImageView(MainActivity.this);
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                img.setLayoutParams(new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                card.addView(img);

                LinearLayout scrim = new LinearLayout(MainActivity.this);
                scrim.setOrientation(LinearLayout.VERTICAL);
                scrim.setGravity(Gravity.BOTTOM);
                scrim.setPadding(dp(10), dp(36), dp(10), dp(10));
                scrim.setBackground(gradient(new int[]{
                        Color.TRANSPARENT, Color.parseColor("#DA060A13")}, 22, 0));
                scrim.setLayoutParams(new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                TextView tv = text("", 15, Color.WHITE, true);
                tv.setMaxLines(1);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setGravity(Gravity.CENTER);
                tv.setPadding(dp(10), dp(6), dp(10), dp(6));
                tv.setBackground(rounded(Color.parseColor("#C808101F"), 13, Color.parseColor("#2AFFFFFF")));
                scrim.addView(tv);
                card.addView(scrim);
                card.setLayoutParams(new GridView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(174)));

                h = new Holder();
                h.card = card;
                h.img = img;
                h.tv = tv;
                card.setTag(h);
                convert = card;
            } else {
                h = (Holder) convert.getTag();
            }

            h.card.setBackground(rounded(CARD_BG, 22,
                    isFav ? Color.parseColor("#F59E0B") : Color.parseColor("#1F3554")));
            h.tv.setText((isFav ? "★ " : "") + label);
            Bitmap bmp = photoPath != null ? photo(photoPath) : null;
            h.img.setImageBitmap(bmp);
            return convert;
        }
    }

    @Override
    protected void onDestroy() {
        if (repo != null) repo.setSyncListener(null);
        releasePlayer();
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        super.onDestroy();
    }
}
