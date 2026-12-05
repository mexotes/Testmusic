package com.mexo.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.BitmapShader;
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
import android.widget.ListView;
import android.widget.ProgressBar;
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

    private static final int MODE_HOME = 0, MODE_SEARCH = 1, MODE_HISTORY = 2, MODE_PLAYLIST = 3;

    private EditText searchBox;
    private ListView listView;
    private TextView tabHome, tabHistory, tabPlaylist, bigTitle;
    private Button clearBtn, searchBtn;
    private View searchRow, listPanel, playerPanel, nextStrip;
    private ImageView pArt, nextArt;
    private TextView pTitle, pArtist, pTitle2, pArtist2, curTime, durTime;
    private TextView playBtn, playBtn2, pSave, shuffleBtn, repeatBtn, nextTitle, nextSub;
    private ProgressBar miniProg;
    private DiscView disc;
    private float discAngle = 0f;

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

    private MediaPlayer mp;
    private int playToken = 0;
    /* Player taiyaar (prepared) hai ya nahi - v4.1: taiyaar hone se pehle
       player se position/duration puchna hi -38 error ki jad thi. */
    private boolean playerReady = false;
    /* Ek gaane par ek baar fresh-link retry ka flag (v4.1) */
    private boolean retriedFresh = false;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newCachedThreadPool();
    private final LruCache<String, Bitmap> imgCache = new LruCache<>(60);

    /* v4 - SPEED FIX: resolved stream URL ka cache.
       Gaana bajne me der isliye hoti thi kyunki har tap par YouTube ka
       link naye sire se nikaalna padta tha (extractor = kai network
       calls + JS decipher, 2-6 second). Ek baar nikla link ~6 ghante
       chalta hai, isliye use cache kar liya: dobara wahi gaana tap ho
       to bina wait ke bajta hai. Saath me agla gaana pehle se resolve
       karke rakh lete hain (prefetch), taaki Next dabate hi baje. */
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
                        float f = pos / (float) dur;
                        disc.setProgress(f);
                        miniProg.setProgress((int) (f * 1000));
                    }
                    if (mp.isPlaying()) {
                        discAngle = (discAngle + 2.2f) % 360f;
                        disc.setRotation(discAngle);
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
        bigTitle = findViewById(R.id.bigTitle);
        clearBtn = findViewById(R.id.clearBtn);
        searchBtn = findViewById(R.id.searchBtn);
        searchRow = findViewById(R.id.searchRow);
        listPanel = findViewById(R.id.listPanel);
        playerPanel = findViewById(R.id.playerPanel);
        nextStrip = findViewById(R.id.nextStrip);
        pArt = findViewById(R.id.pArt);
        nextArt = findViewById(R.id.nextArt);
        pTitle = findViewById(R.id.pTitle);
        pArtist = findViewById(R.id.pArtist);
        pTitle2 = findViewById(R.id.pTitle2);
        pArtist2 = findViewById(R.id.pArtist2);
        curTime = findViewById(R.id.curTime);
        durTime = findViewById(R.id.durTime);
        miniProg = findViewById(R.id.miniProg);
        disc = findViewById(R.id.disc);
        playBtn = findViewById(R.id.playBtn);
        playBtn2 = findViewById(R.id.playBtn2);
        pSave = findViewById(R.id.pSave);
        shuffleBtn = findViewById(R.id.shuffleBtn);
        repeatBtn = findViewById(R.id.repeatBtn);
        nextTitle = findViewById(R.id.nextTitle);
        nextSub = findViewById(R.id.nextSub);
        TextView prevBtn = findViewById(R.id.prevBtn);
        TextView nextBtn = findViewById(R.id.nextBtn);
        TextView prevBtn2 = findViewById(R.id.prevBtn2);
        TextView nextBtn2 = findViewById(R.id.nextBtn2);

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
        findViewById(R.id.topPlaylist).setOnClickListener(v -> showPlaylist());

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
        prevBtn.setOnClickListener(v -> prev());
        prevBtn2.setOnClickListener(v -> prev());
        nextBtn.setOnClickListener(v -> next());
        nextBtn2.setOnClickListener(v -> next());
        findViewById(R.id.miniText).setOnClickListener(v -> openPlayer());
        pArt.setOnClickListener(v -> openPlayer());
        findViewById(R.id.backBtn).setOnClickListener(v -> closePlayer());
        nextStrip.setOnClickListener(v -> next());
        pSave.setOnClickListener(v -> { if (nowPlaying != null) toggleSave(nowPlaying); });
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
        disc.setListener(new DiscView.Listener() {
            @Override public void onSeek(float frac) {
                if (mp != null && nowPlaying != null) {
                    try {
                        int dur = mp.getDuration();
                        if (dur > 0) mp.seekTo((int) (frac * dur));
                    } catch (Exception ignored) {}
                }
            }
            @Override public void onTap() { togglePlay(); }
        });

        mp = new MediaPlayer();
        mp.setOnPreparedListener(m -> {
            playerReady = true;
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
            /* v4.1: pehli error par ek baar khud retry - cached link
               purana/IP badalne se mar sakta hai, isliye cache hata kar
               fresh link nikaal ke dobara bajao. Dusri baar bhi fail ho
               tabhi toast dikhao (hourglass hamesha clear hoga). */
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
        styleTab(tabHome, m == MODE_HOME || m == MODE_SEARCH);
        styleTab(tabHistory, m == MODE_HISTORY);
        styleTab(tabPlaylist, m == MODE_PLAYLIST);
        bigTitle.setText(m == MODE_HISTORY ? "History"
                : m == MODE_PLAYLIST ? "Playlist"
                : m == MODE_SEARCH ? "Search" : "Home");
        clearBtn.setVisibility(m == MODE_HISTORY && !history.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void styleTab(TextView t, boolean active) {
        t.setTextColor(active ? 0xFFFFFFFF : 0xFFFFD3E4);
        t.setTypeface(null, active ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        t.setTextSize(active ? 17 : 16);
    }

    private void setRows(List<Row> newRows) {
        rows.clear();
        rows.addAll(newRows);
        adapter.notifyDataSetChanged();
        listView.setSelection(0);
    }

    private void showHome() {
        setMode(MODE_HOME);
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
                out.add(Row.h("✨ Tumhare liye — kuch suno, phir app tumhari pasand seekh jayega"));
            } else {
                out.add(Row.h("✨ Tumhari pasand ke hisaab se"));
            }
            Set<String> seenIds = new HashSet<>();
            for (String seed : seeds) {
                try {
                    List<Song> found = apiSearch(seed, 8);
                    List<Song> fresh = new ArrayList<>();
                    for (Song s : found) if (seenIds.add(s.id)) fresh.add(s);
                    if (!fresh.isEmpty()) {
                        out.add(Row.h("🎤 " + seed + " ke gaane"));
                        for (Song s : fresh) out.add(Row.s(s));
                    }
                } catch (Exception ignored) {}
            }
            if (out.size() <= 1) out.add(Row.h("Net nahi chal raha lagta hai — search karke try karo"));
            runOnUiThread(() -> { if (mode == MODE_HOME) setRows(out); });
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
        pSave.setTextColor(saved ? 0xFFE91E63 : 0xFFFFFFFF);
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
        loadDiscImage(s.image);
        setPlayIcon("⏳");
        curTime.setText("0:00");
        disc.setProgress(0);
        miniProg.setProgress(0);
        if (s.duration > 0) durTime.setText(fmt(s.duration));
        else durTime.setText("0:00");
        updateSaveIcon();
        updateNextStrip();
        adapter.notifyDataSetChanged();
        /* v4 SPEED: pehle cache dekho - link pehle se nikla hua hai to
           seedha bajao, extractor ka wait hi khatm. Cache na ho tabhi
           YtStreamResolver se link nikalo (phone ke apne net se, kyunki
           YouTube hosted server ko link nahi deta), phir cache kar lo. */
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

    /* Kharab/purana cached link hata do (v4.1 retry ke liye) */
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

    /* v4: saari photos gol (circle) dikhti hain - reference app jaisa.
       Cache me gol wala bitmap hi rakha hai taaki har jagah wahi mile. */
    private void loadImage(String url, ImageView iv) {
        if (url == null || url.isEmpty()) { iv.setImageBitmap(null); return; }
        iv.setTag(url);
        Bitmap cached = imgCache.get(url);
        if (cached != null) { iv.setImageBitmap(cached); return; }
        iv.setImageBitmap(null);
        fetchImage(url, bmp -> runOnUiThread(() -> { if (url.equals(iv.getTag())) iv.setImageBitmap(bmp); }));
    }

    private void loadDiscImage(String url) {
        if (url == null || url.isEmpty()) { disc.setBitmap(null); return; }
        disc.setTag(url);
        Bitmap cached = imgCache.get(url);
        if (cached != null) { disc.setBitmap(cached); return; }
        fetchImage(url, bmp -> runOnUiThread(() -> { if (url.equals(disc.getTag())) disc.setBitmap(bmp); }));
    }

    private interface BmpCb { void onBmp(Bitmap b); }

    private void fetchImage(String url, BmpCb cb) {
        exec.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                Bitmap raw = BitmapFactory.decodeStream(c.getInputStream());
                if (raw != null) {
                    Bitmap circ = circleCrop(raw);
                    imgCache.put(url, circ);
                    cb.onBmp(circ);
                }
            } catch (Exception ignored) {}
        });
    }

    private static Bitmap circleCrop(Bitmap b) {
        int size = Math.min(b.getWidth(), b.getHeight());
        int x = (b.getWidth() - size) / 2;
        int y = (b.getHeight() - size) / 2;
        Bitmap squared = Bitmap.createBitmap(b, x, y, size, size);
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new BitmapShader(squared, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        cv.drawCircle(size / 2f, size / 2f, size / 2f, p);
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
            TextView dur = v.findViewById(R.id.rowDur);
            Button saveBtn = v.findViewById(R.id.saveBtn);
            boolean playing = nowPlaying != null && nowPlaying.id.equals(s.id);
            t.setText((playing ? "▶ " : "") + s.title);
            t.setTextColor(playing ? 0xFF4FB3F7 : 0xFFFFFFFF);
            sub.setText(s.artists);
            dur.setText(fmt(s.duration));
            boolean saved = isSaved(s.id);
            saveBtn.setText(saved ? "✓" : "＋");
            saveBtn.setTextColor(saved ? 0xFFE91E63 : 0xFFFFFFFF);
            saveBtn.setOnClickListener(vv -> toggleSave(s));
            /* Row pe seedha click bhi - list ke click par bharosa nahi,
               kyunki row ke andar ka button kabhi-kabhi list ka tap rok deta hai */
            v.setOnClickListener(vv -> onSongTapped(s));
            loadImage(s.image, img);
            return v;
        }
    }
}
