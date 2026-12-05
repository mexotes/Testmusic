package com.mexo.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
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

    /* ===== API URL - the only place it lives. Change this line if the API moves. ===== */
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

    /* One list row - either a section header or a song */
    static class Row {
        boolean header;
        String headerText;
        Song song;
        static Row h(String t) { Row r = new Row(); r.header = true; r.headerText = t; return r; }
        static Row s(Song s) { Row r = new Row(); r.song = s; return r; }
    }

    /* One search suggestion row - either a recent song or a search query */
    static class SugItem {
        String label;
        Song song;
        String query;
    }

    private static final int MODE_HOME = 0, MODE_SEARCH = 1, MODE_HISTORY = 2, MODE_PLAYLIST = 3, MODE_CHIP = 4;
    private static final int REQ_VOICE = 9001;

    private EditText searchBox;
    private ListView listView, suggestList;
    private View tabHome, tabHistory, tabPlaylist;
    private TextView tabHomeLabel, tabHistoryLabel, tabPlaylistLabel;
    private Button clearBtn;
    private View listPanel, playerPanel, searchPanel, nextStrip;
    private LinearLayout chipsBox;
    private ImageView pArt, pArt2, nextArt;
    private TextView pTitle, pArtist, pTitle2, pArtist2, curTime, durTime;
    private TextView playBtn, playBtn2, pSave, shuffleBtn, repeatBtn, nextTitle, nextSub;
    private ProgressBar miniProg;
    private SeekBar seek2;
    private boolean seekDragging = false;

    private final List<Row> rows = new ArrayList<>();
    private RowAdapter adapter;
    private final List<SugItem> sugItems = new ArrayList<>();
    private SugAdapter sugAdapter;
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
    private boolean loadingMore = false;
    private boolean pendingAdvance = false;
    private boolean askedNotif = false;

    private MediaPlayer mp;
    private int playToken = 0;
    /* True only after onPrepared - asking the player for position/duration
       before that is what caused the MediaPlayer -38 error. */
    private boolean playerReady = false;
    /* One fresh-link retry per song on player error */
    private boolean retriedFresh = false;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newCachedThreadPool();
    private final LruCache<String, Bitmap> imgCache = new LruCache<>(60);
    private Runnable sugPending;

    /* Stream URL cache: a resolved YouTube link stays valid ~6 hours.
       Cached links make repeat taps instant, and the next song is
       resolved ahead of time (prefetch) - the late-play fix. */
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
        suggestList = findViewById(R.id.suggestList);
        tabHome = findViewById(R.id.tabHome);
        tabHistory = findViewById(R.id.tabHistory);
        tabPlaylist = findViewById(R.id.tabPlaylist);
        tabHomeLabel = findViewById(R.id.tabHomeLabel);
        tabHistoryLabel = findViewById(R.id.tabHistoryLabel);
        tabPlaylistLabel = findViewById(R.id.tabPlaylistLabel);
        clearBtn = findViewById(R.id.clearBtn);
        listPanel = findViewById(R.id.listPanel);
        playerPanel = findViewById(R.id.playerPanel);
        searchPanel = findViewById(R.id.searchPanel);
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
        sugAdapter = new SugAdapter();
        suggestList.setAdapter(sugAdapter);
        suggestList.setOnItemClickListener((parent, view, position, id) -> {
            SugItem it = sugItems.get(position);
            if (it.song != null) {
                closeSearch();
                List<Song> q = new ArrayList<>(history);
                int pos = -1;
                for (int i = 0; i < q.size(); i++) if (q.get(i).id.equals(it.song.id)) { pos = i; break; }
                if (pos < 0) { q.add(0, it.song); pos = 0; }
                queue = q;
                queuePos = pos;
                play(it.song);
            } else if (it.query != null) {
                String q = it.query;
                closeSearch();
                doSearch(q);
            }
        });

        findViewById(R.id.searchToggle).setOnClickListener(v -> openSearch());
        findViewById(R.id.backSearch).setOnClickListener(v -> closeSearch());
        findViewById(R.id.micBtn).setOnClickListener(v -> voiceSearch());
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                showSuggestions(s.toString().trim());
            }
        });
        searchBox.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                String q = searchBox.getText().toString().trim();
                if (!q.isEmpty()) { closeSearch(); doSearch(q); }
                return true;
            }
            return false;
        });

        tabHome.setOnClickListener(v -> showHome());
        tabHistory.setOnClickListener(v -> showHistory());
        tabPlaylist.setOnClickListener(v -> showPlaylist());
        clearBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Clear history?")
                .setMessage("All your listening history will be deleted.")
                .setPositiveButton("Yes, clear it", (d, w) -> {
                    history.clear();
                    saveList("history", history);
                    showHistory();
                    toast("History cleared 🧹");
                })
                .setNegativeButton("No", null)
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
                toast("Video mode is not in this app — audio only 🎵"));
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

        NotifReceiver.listener = new NotifReceiver.Listener() {
            @Override public void onToggle() { togglePlay(); }
            @Override public void onNext() { next(); }
            @Override public void onPrev() { prev(); }
        };

        mp = new MediaPlayer();
        mp.setOnPreparedListener(m -> {
            playerReady = true;
            seek2.setMax(m.getDuration() / 1000);
            durTime.setText(fmt(m.getDuration() / 1000));
            m.start();
            setPlayIcon("⏸");
            if (nowPlaying != null) MusicService.show(this, nowPlaying.title, nowPlaying.artists, true);
            prefetchNext();
            /* YouTube Music autoplay: keep the radio going - load more
               similar songs before the queue runs out */
            if (!shuffle && queuePos >= queue.size() - 2) fetchMore(false);
        });
        mp.setOnCompletionListener(m -> {
            if (repeatOne && nowPlaying != null) play(nowPlaying);
            else next();
        });
        mp.setOnErrorListener((m, what, extra) -> {
            /* On the first error, retry once by itself - a cached link can
               die (old / IP changed), so drop it and resolve a fresh one.
               Only if that also fails, show the toast. */
            if (!retriedFresh && nowPlaying != null) {
                retriedFresh = true;
                playerReady = false;
                final Song s = nowPlaying;
                final int token = playToken;
                evictUrl(s.id);
                setPlayIcon("⏳");
                exec.execute(() -> {
                    String url = resolveQuiet(s.id);
                    if (url != null) cacheUrl(s.id, url);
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
        prefetchTop(newRows);
    }

    private void showHome() {
        setMode(MODE_HOME);
        activeChip = "All";
        buildChips();
        List<Row> loading = new ArrayList<>();
        loading.add(Row.h("Loading songs for you..."));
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
            if (out.size() <= 1) out.add(Row.h("Looks like the net is off — try a search"));
            runOnUiThread(() -> { if (mode == MODE_HOME) setRows(out); });
        });
    }

    /* ---- Filter chips (YouTube Music home style) ---- */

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
        loading.add(Row.h("Loading " + label + " songs..."));
        setRows(loading);
        exec.execute(() -> {
            List<Row> out = new ArrayList<>();
            try {
                List<Song> found = apiSearch(label, 30);
                out.add(Row.h("🎤 " + label));
                for (Song s : found) out.add(Row.s(s));
                if (found.isEmpty()) out.add(Row.h("No songs found 😕"));
            } catch (Exception e) {
                out.add(Row.h("Network failed — try again"));
            }
            runOnUiThread(() -> { if (mode == MODE_CHIP && label.equals(activeChip)) setRows(out); });
        });
    }

    private void doSearch(String query) {
        setMode(MODE_SEARCH);
        toast("Searching: " + query);
        exec.execute(() -> {
            try {
                List<Song> results = apiSearch(query, 30);
                List<Row> out = new ArrayList<>();
                out.add(Row.h("🔍 Results for \"" + query + "\""));
                Set<String> seenIds = new HashSet<>();
                for (Song s : results) { seenIds.add(s.id); out.add(Row.s(s)); }
                if (results.isEmpty()) out.add(Row.h("No songs found 😕 check the name"));
                /* More of the same kind - more songs by the first artist */
                if (!results.isEmpty()) {
                    String artist = firstArtist(results.get(0).artists);
                    if (!artist.isEmpty()) {
                        try {
                            List<Song> more = apiSearch(artist, 15);
                            List<Song> fresh = new ArrayList<>();
                            for (Song s : more) if (seenIds.add(s.id)) fresh.add(s);
                            if (!fresh.isEmpty()) {
                                out.add(Row.h("✨ More like this — " + artist));
                                for (Song s : fresh) out.add(Row.s(s));
                            }
                        } catch (Exception ignored) {}
                    }
                }
                runOnUiThread(() -> { if (mode == MODE_SEARCH) setRows(out); });
            } catch (Exception e) {
                runOnUiThread(() -> toast("Search failed — check your connection"));
            }
        });
    }

    private void showHistory() {
        setMode(MODE_HISTORY);
        List<Row> out = new ArrayList<>();
        if (history.isEmpty()) {
            out.add(Row.h("No history yet"));
            out.add(Row.h("Songs you play will appear here automatically"));
        } else {
            out.add(Row.h("🕘 Your History (" + history.size() + ")"));
            for (Song s : history) out.add(Row.s(s));
        }
        setRows(out);
    }

    private void showPlaylist() {
        setMode(MODE_PLAYLIST);
        List<Row> out = new ArrayList<>();
        if (playlist.isEmpty()) {
            out.add(Row.h("💚 My Playlist is empty"));
            out.add(Row.h("Tap ＋ on any song and it will be saved here"));
        } else {
            out.add(Row.h("💚 My Playlist (" + playlist.size() + ")"));
            for (Song s : playlist) out.add(Row.s(s));
        }
        setRows(out);
    }

    /* ================= Search screen (YouTube Music style) ================= */

    private void openSearch() {
        listPanel.setVisibility(View.GONE);
        playerPanel.setVisibility(View.GONE);
        searchPanel.setVisibility(View.VISIBLE);
        showSuggestions(searchBox.getText().toString().trim());
        searchBox.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(searchBox, InputMethodManager.SHOW_IMPLICIT);
    }

    private void closeSearch() {
        searchPanel.setVisibility(View.GONE);
        listPanel.setVisibility(View.VISIBLE);
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(searchBox.getWindowToken(), 0);
    }

    /* Empty box = recent songs. Typing = live suggestions from YouTube's
       suggest service (the same one YouTube Music uses), with local
       history matches as backup. */
    private void showSuggestions(String q) {
        if (sugPending != null) handler.removeCallbacks(sugPending);
        if (q.isEmpty()) {
            sugItems.clear();
            if (history.isEmpty()) {
                SugItem it = new SugItem();
                it.label = "🎵  Start typing to search";
                sugItems.add(it);
            } else {
                for (int i = 0; i < Math.min(12, history.size()); i++) {
                    Song s = history.get(i);
                    SugItem it = new SugItem();
                    it.label = "🕘  " + s.title + " — " + s.artists;
                    it.song = s;
                    sugItems.add(it);
                }
            }
            sugAdapter.notifyDataSetChanged();
            return;
        }
        sugPending = () -> exec.execute(() -> {
            List<String> remote = new ArrayList<>();
            try {
                String url = "https://suggestqueries.google.com/complete/search?client=firefox&q="
                        + URLEncoder.encode(q, "UTF-8");
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(6000);
                BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();
                JSONArray arr = new JSONArray(sb.toString());
                JSONArray sugs = arr.getJSONArray(1);
                for (int i = 0; i < Math.min(8, sugs.length()); i++) remote.add(sugs.getString(i));
            } catch (Exception ignored) {}
            runOnUiThread(() -> {
                if (searchPanel.getVisibility() != View.VISIBLE) return;
                if (!q.equals(searchBox.getText().toString().trim())) return;
                sugItems.clear();
                SugItem self = new SugItem();
                self.label = "🔍  " + q;
                self.query = q;
                sugItems.add(self);
                for (String s : remote) {
                    if (s.equalsIgnoreCase(q)) continue;
                    SugItem it = new SugItem();
                    it.label = "🔍  " + s;
                    it.query = s;
                    sugItems.add(it);
                }
                String ql = q.toLowerCase();
                int added = 0;
                for (Song s : history) {
                    if (added >= 4) break;
                    if (s.title.toLowerCase().contains(ql) || s.artists.toLowerCase().contains(ql)) {
                        SugItem it = new SugItem();
                        it.label = "🕘  " + s.title + " — " + s.artists;
                        it.song = s;
                        sugItems.add(it);
                        added++;
                    }
                }
                sugAdapter.notifyDataSetChanged();
            });
        });
        handler.postDelayed(sugPending, 250);
    }

    private void voiceSearch() {
        try {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak a song or artist name");
            startActivityForResult(i, REQ_VOICE);
        } catch (Exception e) {
            toast("Voice search is not available on this phone");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VOICE && resultCode == RESULT_OK && data != null) {
            ArrayList<String> heard = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (heard != null && !heard.isEmpty()) {
                String q = heard.get(0);
                searchBox.setText(q);
                closeSearch();
                doSearch(q);
            }
        }
    }

    /* ================= Player screen ================= */

    private void openPlayer() {
        if (nowPlaying == null) { toast("Pick a song first"); return; }
        listPanel.setVisibility(View.GONE);
        searchPanel.setVisibility(View.GONE);
        playerPanel.setVisibility(View.VISIBLE);
    }

    private void closePlayer() {
        playerPanel.setVisibility(View.GONE);
        listPanel.setVisibility(View.VISIBLE);
    }

    @Override
    public void onBackPressed() {
        if (searchPanel.getVisibility() == View.VISIBLE) closeSearch();
        else if (playerPanel.getVisibility() == View.VISIBLE) closePlayer();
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
        if (queue.size() > 1 && queuePos >= 0 && queuePos < queue.size() - 1) {
            Song nx = queue.get(queuePos + 1);
            nextStrip.setVisibility(View.VISIBLE);
            nextTitle.setText(nx.title);
            nextSub.setText(nx.artists + "  •  " + fmt(nx.duration));
            loadImage(nx.image, nextArt);
        } else if (queue.size() > 1 && queuePos >= 0) {
            Song nx = queue.get(0);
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
        askNotifPermissionOnce();
        /* Cache first - a link resolved before plays instantly. No cache:
           resolve now (fast innertube path first, NewPipe fallback) and
           save the link for next time. */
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
                url = InnertubeResolver.resolve(s.id);
            } catch (Exception ignored) {}
            if (url == null || url.isEmpty()) {
                try {
                    url = YtStreamResolver.resolve(s.id);
                } catch (Exception e) {
                    failReason = shortReason(e);
                }
            }
            if (url != null && !url.isEmpty()) cacheUrl(s.id, url);
            final String streamUrl = url;
            final String reason = failReason;
            runOnUiThread(() -> {
                if (token != playToken || nowPlaying == null || !nowPlaying.id.equals(s.id)) return;
                if (streamUrl == null || streamUrl.isEmpty()) {
                    playFailed(reason != null ? reason : "link not found");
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

    /* Fast path first (innertube), old extractor as fallback.
       Returns null if both fail - used by prefetch and error retry. */
    private String resolveQuiet(String videoId) {
        try {
            String u = InnertubeResolver.resolve(videoId);
            if (u != null && !u.isEmpty()) return u;
        } catch (Exception ignored) {}
        try {
            return YtStreamResolver.resolve(videoId);
        } catch (Exception e) {
            return null;
        }
    }

    /* Resolve the next song's link ahead of time so Next is instant */
    private void prefetchNext() {
        if (queue.size() <= 1 || queuePos < 0 || queuePos >= queue.size() - 1) return;
        Song nx = queue.get(queuePos + 1);
        prefetchOne(nx);
    }

    /* Resolve the first few songs of a freshly shown list, so the
       most likely taps play instantly (YouTube Music does the same) */
    private void prefetchTop(List<Row> list) {
        int done = 0;
        for (Row r : list) {
            if (done >= 3) break;
            if (r.header || r.song == null) continue;
            prefetchOne(r.song);
            done++;
        }
    }

    private void prefetchOne(Song s) {
        if (s == null || cachedUrl(s.id) != null) return;
        synchronized (resolving) {
            if (!resolving.add(s.id)) return;
        }
        exec.execute(() -> {
            try {
                String u = resolveQuiet(s.id);
                if (u != null && !u.isEmpty()) cacheUrl(s.id, u);
            } finally {
                synchronized (resolving) { resolving.remove(s.id); }
            }
        });
    }

    /* YouTube Music autoplay: at the end of the queue, add more songs
       by the same artist and keep the radio playing */
    private void fetchMore(boolean advanceAfter) {
        if (nowPlaying == null) return;
        if (loadingMore) {
            if (advanceAfter) pendingAdvance = true;
            return;
        }
        loadingMore = true;
        if (advanceAfter) toast("Autoplay: adding similar songs 🎵");
        final Song cur = nowPlaying;
        exec.execute(() -> {
            List<Song> more = new ArrayList<>();
            try {
                String seed = firstArtist(cur.artists);
                if (seed.isEmpty()) seed = cur.title;
                List<Song> found = apiSearch(seed, 20);
                Set<String> have = new HashSet<>();
                for (Song s : queue) have.add(s.id);
                for (Song s : found) if (have.add(s.id)) more.add(s);
            } catch (Exception ignored) {}
            runOnUiThread(() -> {
                loadingMore = false;
                boolean adv = advanceAfter || pendingAdvance;
                pendingAdvance = false;
                if (!more.isEmpty()) {
                    queue.addAll(more);
                    updateNextStrip();
                    if (adv && nowPlaying != null && nowPlaying.id.equals(cur.id)
                            && queuePos < queue.size() - 1) {
                        queuePos++;
                        play(queue.get(queuePos));
                        return;
                    }
                }
                if (adv && !queue.isEmpty()) {
                    queuePos = 0;
                    play(queue.get(0));
                }
            });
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

    /* Drop a bad/stale cached link (used by the error retry) */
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
            /* Keep the cache small - drop the oldest beyond 80 entries */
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

    /* Short, readable reason for a toast (max ~60 chars) */
    private static String shortReason(Exception e) {
        String m = e.getMessage();
        String s = e.getClass().getSimpleName() + (m != null && !m.isEmpty() ? ": " + m : "");
        if (s.length() > 60) s = s.substring(0, 60);
        return s;
    }

    /* On failure the loading hourglass always clears + a clear message */
    private void playFailed(String why) {
        playerReady = false;
        setPlayIcon("▶");
        MusicService.hide(this);
        toast(why == null || why.isEmpty()
                ? "This song could not play, try another"
                : "Could not play: " + why);
    }

    private void togglePlay() {
        if (mp == null || nowPlaying == null || !playerReady) return;
        try {
            if (mp.isPlaying()) {
                mp.pause();
                setPlayIcon("▶");
                MusicService.show(this, nowPlaying.title, nowPlaying.artists, false);
            } else {
                mp.start();
                setPlayIcon("⏸");
                MusicService.show(this, nowPlaying.title, nowPlaying.artists, true);
            }
        } catch (Exception e) {
            /* Player is not ready (last song failed) - just reset the icon */
            setPlayIcon("▶");
        }
    }

    private void next() {
        if (queue.isEmpty() || queuePos < 0) return;
        if (shuffle && queue.size() > 1) {
            int n;
            do { n = rnd.nextInt(queue.size()); } while (n == queuePos);
            queuePos = n;
            play(queue.get(queuePos));
            return;
        }
        if (queuePos < queue.size() - 1) {
            queuePos++;
            play(queue.get(queuePos));
        } else {
            /* End of the queue - autoplay more like YouTube Music */
            fetchMore(true);
        }
    }

    private void prev() {
        if (queue.isEmpty() || queuePos < 0) return;
        queuePos = (queuePos - 1 + queue.size()) % queue.size();
        play(queue.get(queuePos));
    }

    private void askNotifPermissionOnce() {
        if (askedNotif) return;
        askedNotif = true;
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            try {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7001);
            } catch (Exception ignored) {}
        }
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
            toast("Removed from playlist");
        } else {
            playlist.add(0, s);
            toast("Saved to My Playlist 💚");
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

    /* Square artwork with softly rounded corners (YouTube Music style).
       The rounded bitmap itself is cached so every view reuses it. */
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
        NotifReceiver.listener = null;
        MusicService.hide(this);
        if (mp != null) { mp.release(); mp = null; }
        exec.shutdownNow();
        super.onDestroy();
    }

    /* ================= List adapters ================= */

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
            /* Direct row click too - the save button inside a row can
               sometimes swallow the list's own item click */
            v.setOnClickListener(vv -> onSongTapped(s));
            loadImage(s.image, img);
            return v;
        }
    }

    class SugAdapter extends BaseAdapter {
        @Override public int getCount() { return sugItems.size(); }
        @Override public Object getItem(int position) { return sugItems.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            TextView tv = convertView instanceof TextView ? (TextView) convertView : null;
            if (tv == null) {
                tv = new TextView(MainActivity.this);
                tv.setTextColor(0xFFFFFFFF);
                tv.setTextSize(15);
                tv.setPadding(dp(16), dp(14), dp(16), dp(14));
            }
            tv.setText(sugItems.get(position).label);
            return tv;
        }
    }
}
