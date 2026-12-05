package com.mexo.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    /* ===== API KA URL - sirf yahi ek jagah hai. API badle to bas ye line badalna. ===== */
    static final String BASE_URL = "https://mexomusic.netlify.app";

    static class Song {
        String id, title, artists, image;
        int duration;

        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id); o.put("title", title); o.put("artists", artists);
            o.put("image", image); o.put("duration", duration);
            return o;
        }

        static Song fromJson(JSONObject o) {
            Song s = new Song();
            s.id = o.optString("id"); s.title = o.optString("title");
            s.artists = o.optString("artists"); s.image = o.optString("image");
            s.duration = o.optInt("duration");
            return s;
        }
    }

    /* List ki ek row - ya to section ka header, ya gaana */
    static class Row {
        boolean header;
        String headerText;
        Song song;
        static Row h(String t) { Row r = new Row(); r.header = true; r.headerText = t; return r; }
        static Row s(Song s) { Row r = new Row(); r.song = s; return r; }
    }

    private static final int MODE_HOME = 0, MODE_SEARCH = 1, MODE_HISTORY = 2, MODE_PLAYLIST = 3, MODE_CHIP = 4;

    private EditText searchBox;
    private ListView listView;
    private View tabHome, tabHistory, tabPlaylist;
    private TextView tabHomeLabel, tabHistoryLabel, tabPlaylistLabel;
    private Button clearBtn, searchBtn;
    private View searchRow, listPanel, playerPanel, nextStrip;
    private LinearLayout chipsBox;
    private ImageView pArt, pArt2, nextArt;
    private TextView pTitle, pArtist, pTitle2, pArtist2, curTime, durTime;
    private TextView playBtn, playBtn2, pSave, shuffleBtn, repeatBtn, nextTitle, nextSub;
    private ProgressBar miniProg;
    private SeekBar seek2;
    private boolean seekDragging = false;

    private final List<Row> rows = new ArrayList<>();
    private RowAdapter adapter;
    private List<Song> history = new ArrayList<>();
    private List<Song> playlist = new ArrayList<>();
    private List<Song> queue = new ArrayList<>();
    private int queuePos = -1;
    private Song nowPlaying;
    private int mode = MODE_HOME;
    private boolean shuffle = false;
    private boolean repeatOne = false;
    private final Random rnd = new Random();
    private String activeChip = "All";
    private final List<TextView> chipViews = new ArrayList<>();

    private MediaPlayer mp;
    private int playToken = 0;
    /* Player taiyaar (prepared) hai ya nahi - taiyaar hone se pehle player
       se position/duration puchna MediaPlayer ko -38 error deta hai. */
    private boolean playerReady = false;
    /* Ek gaane par ek baar fresh-link retry ka flag */
    private boolean retriedFresh = false;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newCachedThreadPool();
    private final LruCache<String, Bitmap> imgCache = new LruCache<>(60);

    /* Stream URL cache: ek baar nikla YouTube link ~6 ghante chalta hai.
       Cache se dobara wahi gaana turant bajta hai, aur agla gaana pehle
       se resolve karke rakhte hain (prefetch) - late play ka fix. */
    private final Map<String, String> urlCache = new HashMap<>();
    private final Map<String, Long> urlCacheTime = new HashMap<>();
    private final Set<String> resolving = new HashSet<>();
    private static final long URL_TTL = 4L * 60 * 60 * 1000;

    private final Runnable updater = new Runnable() {
        @Override public void run() {
            if (mp != null && nowPlaying != null && playerReady) {
                try {
                    int pos = mp.getCurrentPosition();
                    int dur = mp.getDuration();
                    curTime.setText(fmt(pos / 1000));
                    if (dur > 0) {
                        miniProg.setProgress((int) (pos * 1000L / dur));
                        if (!seekDragging) seek2.setProgress(pos / 1000);
                    }
                } catch (Exception ignored) {}
            }
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        prefs = getSharedPreferences("mexo", MODE_PRIVATE);
        history = loadList("history");
        playlist = loadList("playlist");
        loadUrlCache();

        searchBox = findViewById(R.id.searchBox);
        listView = findViewById(R.id.list);
        tabHome = findViewById(R.id.tabHome);
        tabHistory = findViewById(R.id.tabHistory);
        tabPlaylist = findViewById(R.id.tabPlaylist);
        tabHomeLabel = findViewById(R.id.tabHomeLabel);
        tabHistoryLabel = findViewById(R.id.tabHistoryLabel);
        tabPlaylistLabel = findViewById(R.id.tabPlaylistLabel);
        clearBtn = findViewById(R.id.clearBtn);
        searchBtn = findViewById(R.id.searchBtn);
        searchRow = findViewById(R.id.searchRow);
        listPanel = findViewById(R.id.listPanel);
        playerPanel = findViewById(R.id.playerPanel);
        nextStrip = findViewById(R.id.nextStrip);
        chipsBox = findViewById(R.id.chipsBox);
        pArt = findViewById(R.id.pArt);
        pArt2 = findViewById(R.id.pArt2);
        nextArt = findViewById(R.id.nextArt);
        pTitle = findViewById(R.id.pTitle);
        pArtist = findViewById(R.id.pArtist);
        pTitle2 = findViewById(R.id.pTitle2);
        pArtist2 = findViewById(R.id.pArtist2);
        curTime = findViewById(R.id.curTime);
        durTime = findViewById(R.id.durTime);
        miniProg = findViewById(R.id.miniProg);
        seek2 = findViewById(R.id.seek2);
        playBtn = findViewById(R.id.playBtn);
        playBtn2 = findViewById(R.id.playBtn2);
        pSave = findViewById(R.id.pSave);
        shuffleBtn = findViewById(R.id.shuffleBtn);
        repeatBtn = findViewById(R.id.repeatBtn);
        nextTitle = findViewById(R.id.nextTitle);
        nextSub = findViewById(R.id.nextSub);

        adapter = new RowAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            Row r = rows.get(position);
            if (!r.header) onSongTapped(r.song);
        });

        findViewById(R.id.searchToggle).setOnClickListener(v -> {
            boolean show = searchRow.getVisibility() != View.VISIBLE;
            searchRow.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) searchBox.requestFocus();
        });

        View.OnClickListener doSearch = v -> {
            String q = searchBox.getText().toString().trim();
            if (!q.isEmpty()) doSearch(q);
        };
        searchBtn.setOnClickListener(doSearch);
        searchBox.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                doSearch.onClick(v);
                return true;
            }
            return false;
        });

        tabHome.setOnClickListener(v -> showHome());
        tabHistory.setOnClickListener(v -> showHistory());
        tabPlaylist.setOnClickListener(v -> showPlaylist());
        clearBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("History saaf kar dein?")
                .setMessage("Saare sune hue gaano ki history mit jayegi.")
                .setPositiveButton("Haan, saaf karo", (d, w) -> {
                    history.clear();
                    saveList("history", history);
                    showHistory();
                    toast("History saaf ho gayi 🧹");
                })
                .setNegativeButton("Nahi", null)
                .show());

        playBtn.setOnClickListener(v -> togglePlay());
        playBtn2.setOnClickListener(v -> togglePlay());
        findViewById(R.id.nextBtn).setOnClickListener(v -> next());
        findViewById(R.id.nextBtn2).setOnClickListener(v -> next());
        findViewById(R.id.prevBtn2).setOnClickListener(v -> prev());
        findViewById(R.id.miniText).setOnClickListener(v -> openPlayer());
        pArt.setOnClickListener(v -> openPlayer());
        findViewById(R.id.backBtn).setOnClickListener(v -> closePlayer());
        nextStrip.setOnClickListener(v -> next());
        pSave.setOnClickListener(v -> { if (nowPlaying != null) toggleSave(nowPlaying); });
        findViewById(R.id.videoPill).setOnClickListener(v ->
                toast("Video mode is app me nahi hai — sirf audio bajta hai 🎵"));
        shuffleBtn.setOnClickListener(v -> {
            shuffle = !shuffle;
            shuffleBtn.setBackgroundResource(shuffle ? R.drawable.panel_bg : 0);
            toast(shuffle ? "Shuffle ON 🔀" : "Shuffle OFF");
        });
        repeatBtn.setOnClickListener(v -> {
            repeatOne = !repeatOne;
            repeatBtn.setText(repeatOne ? "🔂" : "🔁");
            repeatBtn.setBackgroundResource(repeatOne ? R.drawable.panel_bg : 0);
            toast(repeatOne ? "Repeat One ON 🔂" : "Repeat: Queue");
        });
        seek2.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && mp != null && nowPlaying != null && playerReady) {
                    try { mp.seekTo(progress * 1000); } catch (Exception ignored) {}
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { seekDragging = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) { seekDragging = false; }
        });

        mp = new MediaPlayer();
        mp.setOnPreparedListener(m -> {
            playerReady = true;
            seek2.setMax(m.getDuration() / 1000);
            durTime.setText(fmt(m.getDuration() / 1000));
            m.start();
            setPlayIcon("⏸");
            prefetchNext();
        });
        mp.setOnCompletionListener(m -> {
            if (repeatOne && nowPlaying != null) play(nowPlaying);
            else next();
        });
        mp.setOnErrorListener((m, what, extra) -> {
            /* Pehli error par ek baar khud retry - cached link purana ya
               IP badalne se mar sakta hai, isliye cache hata kar fresh
               link nikaal ke dobara bajao. Dusri baar bhi fail ho tabhi
               toast (loading wala hourglass hamesha clear hoga). */
            if (!retriedFresh && nowPlaying != null) {
                retriedFresh = true;
                playerReady = false;
                final Song s = nowPlaying;
                final int token = playToken;
                evictUrl(s.id);
                setPlayIcon("⏳");
                exec.execute(() -> {
                    String url = null;
                    try { url = YtStreamResolver.resolve(s.id); } catch (Exception ignored) {}
                    if (url != null && !url.isEmpty()) cacheUrl(s.id, url);
                    final String fresh = url;
                    runOnUiThread(() -> {
                        if (token != playToken || nowPlaying == null || !nowPlaying.id.equals(s.id)) return;
                        if (fresh == null || fresh.isEmpty()) playFailed("player " + what + "/" + extra);
                        else startStream(fresh);
                    });
                });
            } else {
                playFailed("player " + what + "/" + extra);
            }
            return true;
        });

        handler.post(updater);
        showHome();
    }

    /* ================= Screens ================= */

    private void setMode(int m) {
        mode = m;
        styleNavLabel(tabHomeLabel, m == MODE_HOME || m == MODE_SEARCH || m == MODE_CHIP);
        styleNavLabel(tabHistoryLabel, m == MODE_HISTORY);
        styleNavLabel(tabPlaylistLabel, m == MODE_PLAYLIST);
        clearBtn.setVisibility(m == MODE_HISTORY && !history.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void styleNavLabel(TextView t, boolean active) {
        t.setTextColor(active ? 0xFFFFFFFF : 0xFFAAAAAA);
        t.setTypeface(null, active ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
    }

    private void setRows(List<Row> newRows) {
        rows.clear();
        rows.addAll(newRows);
        adapter.notifyDataSetChanged();
        listView.setSelection(0);
    }

    private void showHome() {
        setMode(MODE_HOME);
        activeChip = "All";
        buildChips();
        List<Row> loading = new ArrayList<>();
        loading.add(Row.h("🏠 Tumhare liye gaane la raha hai..."));
        setRows(loading);
        exec.execute(() -> {
            List<Row> out = new ArrayList<>();
            List<String> seeds = new ArrayList<>();
            Set<String> seenArtists = new HashSet<>();
            for (Song s : history) {
                String a = firstArtist(s.artists);
                if (!a.isEmpty() && seenArtists.add(a.toLowerCase())) seeds.add(a);
                if (seeds.size() >= 3) break;
            }
            if (seeds.isEmpty()) {
                seeds.add("Arijit Singh");
                seeds.add("Atif Aslam");
                seeds.add("Pritam");
                out.add(Row.h("Quick picks"));
            } else {
                out.add(Row.h("Listen again"));
            }
            Set<String> seenIds = new HashSet<>();
            for (String seed : seeds) {
                try {
                    List<Song> found = apiSearch(seed, 8);
                    List<Song> fresh = new ArrayList<>();
                    for (Song s : found) if (seenIds.add(s.id)) fresh.add(s);
                    if (!fresh.isEmpty()) {
                        out.add(Row.h("🎤 " + seed));
                        for (Song s : fresh) out.add(Row.s(s));
                    }
                } catch (Exception ignored) {}
            }
            if (out.size() <= 1) out.add(Row.h("Net nahi chal raha lagta hai — search karke try karo"));
            runOnUiThread(() -> { if (mode == MODE_HOME) setRows(out); });
        });
    }

    /* ---- YouTube Music jaisi filter chips ---- */

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void buildChips() {
        chipsBox.removeAllViews();
        chipViews.clear();
        List<String> labels = new ArrayList<>();
        labels.add("All");
        Set<String> seen = new HashSet<>();
        seen.add("all");
        for (Song s : history) {
            String a = firstArtist(s.artists);
            if (!a.isEmpty() && seen.add(a.toLowerCase())) labels.add(a);
            if (labels.size() >= 5) break;
        }
        for (String d : new String[]{"Arijit Singh", "Atif Aslam", "Pritam", "Neha Kakkar"}) {
            if (seen.add(d.toLowerCase())) labels.add(d);
        }
        for (String label : labels) {
            TextView c = new TextView(this);
            c.setText(label);
            c.setTextSize(13);
            c.setPadding(dp(14), dp(7), dp(14), dp(7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, dp(8), 0);
            c.setLayoutParams(lp);
            c.setOnClickListener(v -> selectChip(label));
            chipsBox.addView(c);
            chipViews.add(c);
            styleChip(c, label.equals(activeChip));
        }
    }

    private void styleChip(TextView c, boolean on) {
        c.setBackgroundResource(on ? R.drawable.chip_bg_on : R.drawable.chip_bg);
        c.setTextColor(on ? 0xFF000000 : 0xFFFFFFFF);
    }

    private void selectChip(String label) {
        if (label.equals("All")) { showHome(); return; }
        activeChip = label;
        for (TextView c : chipViews) styleChip(c, c.getText().toString().equals(label));
        setMode(MODE_CHIP);
        List<Row> loading = new ArrayList<>();
        loading.add(Row.h("🎤 " + label + " ke gaane la raha hai..."));
        setRows(loading);
        exec.execute(() -> {
            List<Row> out = new ArrayList<>();
            try {
                List<Song> found = apiSearch(label, 30);
                out.add(Row.h("🎤 " + label));
                for (Song s : found) out.add(Row.s(s));
                if (found.isEmpty()) out.add(Row.h("Koi gaana nahi mila 😕"));
            } catch (Exception e) {
                out.add(Row.h("Net fail — dobara try karo"));
            }
            runOnUiThread(() -> { if (mode == MODE_CHIP && label.equals(activeChip)) setRows(out); });
        });
    }

    private void doSearch(String query) {
        setMode(MODE_SEARCH);
        toast("Dhundh raha hai: " + query);
        exec.execute(() -> {
            try {
                List<Song> results = apiSearch(query, 30);
                List<Row> out = new ArrayList<>();
                out.add(Row.h("🔍 \"" + query + "\" ke results"));
                Set<String> seenIds = new HashSet<>();
                for (Song s : results) { seenIds.add(s.id); out.add(Row.s(s)); }
                if (results.isEmpty()) out.add(Row.h("Koi gaana nahi mila 😕 naam check karo"));
                /* Isi type ke aur gaane - pehle result ke singer ke aur gaane */
                if (!results.isEmpty()) {
                    String artist = firstArtist(results.get(0).artists);
                    if (!artist.isEmpty()) {
                        try {
                            List<Song> more = apiSearch(artist, 15);
                            List<Song> fresh = new ArrayList<>();
                            for (Song s : more) if (seenIds.add(s.id)) fresh.add(s);
                            if (!fresh.isEmpty()) {
                                out.add(Row.h("✨ Isi type ke aur gaane — " + artist));
                                for (Song s : fresh) out.add(Row.s(s));
                            }
                        } catch (Exception ignored) {}
                    }
                }
                runOnUiThread(() -> { if (mode == MODE_SEARCH) setRows(out); });
            } catch (Exception e) {
                runOnUiThread(() -> toast("Search fail — net check karo"));
            }
        });
    }

    private void showHistory() {
        setMode(MODE_HISTORY);
        List<Row> out = new ArrayList<>();
        if (history.isEmpty()) {
            out.add(Row.h("🕘 Abhi koi history nahi hai"));
            out.add(Row.h("Jo gaana sunoge, wo yahan apne aap save hota jayega"));
        } else {
            out.add(Row.h("🕘 Tumhari History (" + history.size() + ")"));
            for (Song s : history) out.add(Row.s(s));
        }
        setRows(out);
    }

    private void showPlaylist() {
        setMode(MODE_PLAYLIST);
        List<Row> out = new ArrayList<>();
        if (playlist.isEmpty()) {
            out.add(Row.h("💚 Meri Playlist abhi khali hai"));
            out.add(Row.h("Kisi gaane ke aage ＋ dabao, wo yahan save ho jayega"));
        } else {
            out.add(Row.h("💚 Meri Playlist (" + playlist.size() + ")"));
            for (Song s : playlist) out.add(Row.s(s));
        }
        setRows(out);
    }

    /* ================= Player screen ================= */

    private void openPlayer() {
        if (nowPlaying == null) { toast("Pehle koi gaana chuno"); return; }
        listPanel.setVisibility(View.GONE);
        playerPanel.setVisibility(View.VISIBLE);
    }

    private void closePlayer() {
        playerPanel.setVisibility(View.GONE);
        listPanel.setVisibility(View.VISIBLE);
    }

    @Override
    public void onBackPressed() {
        if (playerPanel.getVisibility() == View.VISIBLE) closePlayer();
        else super.onBackPressed();
    }

    private void setPlayIcon(String t) {
        playBtn.setText(t);
        playBtn2.setText(t);
    }

    private void updateSaveIcon() {
        if (nowPlaying == null) return;
        boolean saved = isSaved(nowPlaying.id);
        pSave.setText(saved ? "✓" : "＋");
        pSave.setTextColor(saved ? 0xFFFF0000 : 0xFFFFFFFF);
    }

    private void updateNextStrip() {
        if (queue.size() > 1 && queuePos >= 0) {
            Song nx = queue.get((queuePos + 1) % queue.size());
            nextStrip.setVisibility(View.VISIBLE);
            nextTitle.setText(nx.title);
            nextSub.setText(nx.artists + "  •  " + fmt(nx.duration));
            loadImage(nx.image, nextArt);
        } else {
            nextStrip.setVisibility(View.GONE);
        }
    }

    /* ================= Player ================= */

    private void onSongTapped(Song s) {
        List<Song> q = new ArrayList<>();
        int pos = -1;
        for (Row row : rows) {
            if (!row.header) {
                if (row.song.id.equals(s.id) && pos < 0) pos = q.size();
                q.add(row.song);
            }
        }
        queue = q;
        queuePos = pos;
        play(s);
    }

    private void play(Song s) {
        nowPlaying = s;
        playerReady = false;
        retriedFresh = false;
        addHistory(s);
        pTitle.setText(s.title);
        pArtist.setText(s.artists);
        pTitle2.setText(s.title);
        pArtist2.setText(s.artists);
        loadImage(s.image, pArt);
        loadImage(s.image, pArt2);
        setPlayIcon("⏳");
        curTime.setText("0:00");
        seek2.setProgress(0);
        miniProg.setProgress(0);
        if (s.duration > 0) {
            seek2.setMax(s.duration);
            durTime.setText(fmt(s.duration));
        } else {
            durTime.setText("0:00");
        }
        updateSaveIcon();
        updateNextStrip();
        adapter.notifyDataSetChanged();
        /* Pehle cache dekho - link pehle se nikla hua hai to seedha bajao,
           extractor ka wait hi khatm. Cache na ho tabhi YtStreamResolver
           se link nikalo (phone ke apne net se, kyunki YouTube hosted
           server ko link nahi deta), phir cache kar lo. */
        final int token = ++playToken;
        String hit = cachedUrl(s.id);
        if (hit != null) {
            startStream(hit);
            return;
        }
        exec.execute(() -> {
            String url = null;
            String failReason = null;
            try {
                url = YtStreamResolver.resolve(s.id);
            } catch (Exception e) {
                failReason = shortReason(e);
            }
            if (url != null && !url.isEmpty()) cacheUrl(s.id, url);
            final String streamUrl = url;
            final String reason = failReason;
            runOnUiThread(() -> {
                if (token != playToken || nowPlaying == null || !nowPlaying.id.equals(s.id)) return;
                if (streamUrl == null || streamUrl.isEmpty()) {
                    playFailed(reason != null ? reason : "link nahi mila");
                    return;
                }
                startStream(streamUrl);
            });
        });
    }

    private void startStream(String url) {
        try {
            mp.reset();
            mp.setDataSource(url);
            mp.prepareAsync();
        } catch (Exception e) {
            playFailed(shortReason(e));
        }
    }

    /* Agle gaane ka link pehle se nikaal kar cache me rakho,
       taaki Next dabane par (ya gaana khatm hone par) wait na ho. */
    private void prefetchNext() {
        if (queue.size() <= 1 || queuePos < 0) return;
        Song nx = queue.get((queuePos + 1) % queue.size());
        if (nx == null || cachedUrl(nx.id) != null) return;
        synchronized (resolving) {
            if (!resolving.add(nx.id)) return;
        }
        exec.execute(() -> {
            try {
                String u = YtStreamResolver.resolve(nx.id);
                if (u != null && !u.isEmpty()) cacheUrl(nx.id, u);
            } catch (Exception ignored) {
            } finally {
                synchronized (resolving) { resolving.remove(nx.id); }
            }
        });
    }

    /* ================= Stream URL cache ================= */

    private String cachedUrl(String id) {
        Long t = urlCacheTime.get(id);
        if (t == null) return null;
        if (System.currentTimeMillis() - t > URL_TTL) {
            urlCache.remove(id);
            urlCacheTime.remove(id);
            return null;
        }
        return urlCache.get(id);
    }

    private void cacheUrl(String id, String url) {
        urlCache.put(id, url);
        urlCacheTime.put(id, System.currentTimeMillis());
        saveUrlCache();
    }

    /* Kharab/purana cached link hata do (error retry ke liye) */
    private void evictUrl(String id) {
        urlCache.remove(id);
        urlCacheTime.remove(id);
        saveUrlCache();
    }

    private void loadUrlCache() {
        try {
            JSONObject root = new JSONObject(prefs.getString("urlcache", "{}"));
            Iterator<String> keys = root.keys();
            long now = System.currentTimeMillis();
            while (keys.hasNext()) {
                String id = keys.next();
                JSONObject e = root.getJSONObject(id);
                long t = e.optLong("t");
                if (now - t <= URL_TTL) {
                    urlCache.put(id, e.optString("u"));
                    urlCacheTime.put(id, t);
                }
            }
        } catch (Exception ignored) {}
    }

    private void saveUrlCache() {
        try {
            /* Cache zyada bada na ho - sabse purane hata kar max 80 rakho */
            while (urlCache.size() > 80) {
                String oldest = null;
                long ot = Long.MAX_VALUE;
                for (Map.Entry<String, Long> e : urlCacheTime.entrySet()) {
                    if (e.getValue() < ot) { ot = e.getValue(); oldest = e.getKey(); }
                }
                if (oldest == null) break;
                urlCache.remove(oldest);
                urlCacheTime.remove(oldest);
            }
            JSONObject root = new JSONObject();
            for (Map.Entry<String, String> e : urlCache.entrySet()) {
                JSONObject o = new JSONObject();
                o.put("u", e.getValue());
                o.put("t", urlCacheTime.get(e.getKey()));
                root.put(e.getKey(), o);
            }
            prefs.edit().putString("urlcache", root.toString()).apply();
        } catch (Exception ignored) {}
    }

    /* Exception ki wajah ko chhota, padhne layak toast-text banao (max ~60 chars) */
    private static String shortReason(Exception e) {
        String m = e.getMessage();
        String s = e.getClass().getSimpleName() + (m != null && !m.isEmpty() ? ": " + m : "");
        if (s.length() > 60) s = s.substring(0, 60);
        return s;
    }

    /* Bajna fail ho jaye to loading wala hourglass hamesha clear + saaf message */
    private void playFailed(String why) {
        playerReady = false;
        setPlayIcon("▶");
        toast(why == null || why.isEmpty()
                ? "Ye gaana nahi baj paya, dusra try karo"
                : "Nahi baja: " + why);
    }

    private void togglePlay() {
        if (mp == null || nowPlaying == null || !playerReady) return;
        try {
            if (mp.isPlaying()) {
                mp.pause();
                setPlayIcon("▶");
            } else {
                mp.start();
                setPlayIcon("⏸");
            }
        } catch (Exception e) {
            /* Player taiyaar hi nahi hai (pichhla gaana fail hua tha) - button reset */
            setPlayIcon("▶");
        }
    }

    private void next() {
        if (queue.isEmpty() || queuePos < 0) return;
        if (shuffle && queue.size() > 1) {
            int n;
            do { n = rnd.nextInt(queue.size()); } while (n == queuePos);
            queuePos = n;
        } else {
            queuePos = (queuePos + 1) % queue.size();
        }
        play(queue.get(queuePos));
    }

    private void prev() {
        if (queue.isEmpty() || queuePos < 0) return;
        queuePos = (queuePos - 1 + queue.size()) % queue.size();
        play(queue.get(queuePos));
    }

    /* ================= History / Playlist ================= */

    private void addHistory(Song s) {
        for (int i = history.size() - 1; i >= 0; i--)
            if (history.get(i).id.equals(s.id)) history.remove(i);
        history.add(0, s);
        while (history.size() > 50) history.remove(history.size() - 1);
        saveList("history", history);
    }

    private boolean isSaved(String id) {
        for (Song s : playlist) if (s.id.equals(id)) return true;
        return false;
    }

    private void toggleSave(Song s) {
        if (isSaved(s.id)) {
            for (int i = playlist.size() - 1; i >= 0; i--)
                if (playlist.get(i).id.equals(s.id)) playlist.remove(i);
            toast("Playlist se hata diya");
        } else {
            playlist.add(0, s);
            toast("Meri Playlist me save ho gaya 💚");
        }
        saveList("playlist", playlist);
        updateSaveIcon();
        if (mode == MODE_PLAYLIST) showPlaylist();
        else adapter.notifyDataSetChanged();
    }

    private List<Song> loadList(String key) {
        List<Song> out = new ArrayList<>();
        try {
            String raw = prefs.getString(key, "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) out.add(Song.fromJson(arr.getJSONObject(i)));
        } catch (Exception ignored) {}
        return out;
    }

    private void saveList(String key, List<Song> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Song s : list) arr.put(s.toJson());
            prefs.edit().putString(key, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    /* ================= API / helpers ================= */

    private List<Song> apiSearch(String query, int limit) throws Exception {
        String url = BASE_URL + "/api/search?query=" + URLEncoder.encode(query, "UTF-8") + "&limit=" + limit;
        JSONObject root = getJson(url);
        JSONArray arr = root.getJSONArray("data");
        List<Song> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) out.add(Song.fromJson(arr.getJSONObject(i)));
        return out;
    }

    private JSONObject getJson(String urlStr) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", "MexoMusic/2.0");
        BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        return new JSONObject(sb.toString());
    }

    private String firstArtist(String artists) {
        if (artists == null) return "";
        int i = artists.indexOf(',');
        return (i > 0 ? artists.substring(0, i) : artists).trim();
    }

    /* Photos YouTube Music style - chaukor, halki si golai wale kone.
       Cache me wahi rounded bitmap rakha hai taaki har jagah mile. */
    private void loadImage(String url, ImageView iv) {
        if (url == null || url.isEmpty()) { iv.setImageBitmap(null); return; }
        iv.setTag(url);
        Bitmap cached = imgCache.get(url);
        if (cached != null) { iv.setImageBitmap(cached); return; }
        iv.setImageBitmap(null);
        exec.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                Bitmap raw = BitmapFactory.decodeStream(c.getInputStream());
                if (raw != null) {
                    Bitmap rounded = roundedCrop(raw);
                    imgCache.put(url, rounded);
                    runOnUiThread(() -> { if (url.equals(iv.getTag())) iv.setImageBitmap(rounded); });
                }
            } catch (Exception ignored) {}
        });
    }

    private static Bitmap roundedCrop(Bitmap b) {
        int size = Math.min(b.getWidth(), b.getHeight());
        int x = (b.getWidth() - size) / 2;
        int y = (b.getHeight() - size) / 2;
        Bitmap squared = Bitmap.createBitmap(b, x, y, size, size);
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new android.graphics.BitmapShader(squared,
                android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP));
        float r = size * 0.07f;
        Path path = new Path();
        path.addRoundRect(0, 0, size, size, r, r, Path.Direction.CW);
        cv.drawPath(path, p);
        return out;
    }

    private String fmt(int sec) {
        return (sec / 60) + ":" + String.format("%02d", sec % 60);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(updater);
        if (mp != null) { mp.release(); mp = null; }
        exec.shutdownNow();
        super.onDestroy();
    }

    /* ================= List adapter ================= */

    class RowAdapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int position) { return rows.get(position).header ? 0 : 1; }
        @Override public boolean isEnabled(int position) { return !rows.get(position).header; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Row r = rows.get(position);
            if (r.header) {
                View v = convertView;
                if (v == null || v.findViewById(R.id.headerTv) == null)
                    v = LayoutInflater.from(MainActivity.this).inflate(R.layout.row_header, parent, false);
                TextView tv = v.findViewById(R.id.headerTv);
                tv.setText(r.headerText);
                return v;
            }
            View v = convertView;
            if (v == null || v.findViewById(R.id.rowTitle) == null)
                v = LayoutInflater.from(MainActivity.this).inflate(R.layout.row_song, parent, false);
            Song s = r.song;
            ImageView img = v.findViewById(R.id.rowImg);
            TextView t = v.findViewById(R.id.rowTitle);
            TextView sub = v.findViewById(R.id.rowSub);
            Button saveBtn = v.findViewById(R.id.saveBtn);
            boolean playing = nowPlaying != null && nowPlaying.id.equals(s.id);
            t.setText((playing ? "▶ " : "") + s.title);
            t.setTextColor(0xFFFFFFFF);
            sub.setText(s.duration > 0 ? s.artists + "  •  " + fmt(s.duration) : s.artists);
            boolean saved = isSaved(s.id);
            saveBtn.setText(saved ? "✓" : "＋");
            saveBtn.setTextColor(saved ? 0xFFFF0000 : 0xFFFFFFFF);
            saveBtn.setOnClickListener(vv -> toggleSave(s));
            /* Row pe seedha click bhi - list ke click par bharosa nahi,
               kyunki row ke andar ka button kabhi-kabhi list ka tap rok deta hai */
            v.setOnClickListener(vv -> onSongTapped(s));
            loadImage(s.image, img);
            return v;
        }
    }
}
