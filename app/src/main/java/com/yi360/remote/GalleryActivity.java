package com.yi360.remote;

import android.app.Activity;
import android.content.res.ColorStateList;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Recursively discovers DCIM media folders; supports tabs, thumbnails, 360 video and bulk download. */
public class GalleryActivity extends Activity {
    private static final int BG = 0xff101820, CARD = 0xff243344, SUBTLE = 0xffb7c5d5;
    private static final int PICK_FILE = 7731;
    private final ExecutorService jobs = Executors.newFixedThreadPool(3);
    private final ExecutorService downloads = Executors.newSingleThreadExecutor();
    private final List<String> all = new ArrayList<>();
    private final Set<String> selected = new HashSet<>();
    private TextView info, progress;
    private GridLayout grid;
    private LinearLayout root;
    private boolean videoTab = false, selecting = false;
    private String pendingLegacyUrl;
    private volatile boolean destroyed = false;
    @Override public void onCreate(Bundle state) { super.onCreate(state); build(); discover(); }
    private int dp(int x) { return (int)(x * getResources().getDisplayMetrics().density + .5f); }
    private TextView label(String t, int sp) {
        TextView v = new TextView(this); v.setText(t); v.setTextColor(Color.WHITE); v.setTextSize(sp);
        v.setPadding(dp(6), dp(9), dp(6), dp(9)); return v;
    }
    private Button button(String t) {
        Button b = new Button(this); b.setText(t); b.setAllCaps(false);
        b.setTextColor(Color.WHITE); b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(CARD)); return b;
    }
    private void build() {
        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(12)); root.setBackgroundColor(BG);
        scroll.addView(root); setContentView(scroll);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            int safe = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
            root.setPadding(dp(12), dp(10), dp(12), dp(18) + safe);
            return insets;
        }); ViewCompat.requestApplyInsets(root);
        root.addView(label("YI 360 • Camera Gallery", 23));
        Button back = button("← Back to camera"); root.addView(back); back.setOnClickListener(v -> finish());
        info = label("Finding camera media folders...", 13); root.addView(info);
        LinearLayout tabs = new LinearLayout(this); root.addView(tabs);
        Button photos = button("Photos"); tabs.addView(photos, new LinearLayout.LayoutParams(0, dp(62), 1));
        Button videos = button("Videos"); tabs.addView(videos, new LinearLayout.LayoutParams(0, dp(62), 1));
        photos.setOnClickListener(v -> { videoTab = false; render(); });
        videos.setOnClickListener(v -> { videoTab = true; render(); });
        LinearLayout actions = new LinearLayout(this); root.addView(actions);
        Button selectAll = button("Select all"); actions.addView(selectAll, new LinearLayout.LayoutParams(0, dp(62), 1));
        Button clear = button("Clear"); actions.addView(clear, new LinearLayout.LayoutParams(0, dp(62), 1));
        Button download = button("↓ Download selected"); actions.addView(download, new LinearLayout.LayoutParams(0, dp(62), 2));
        selectAll.setOnClickListener(v -> { selected.addAll(visible()); selecting = true; render(); });
        clear.setOnClickListener(v -> { selected.clear(); selecting = false; render(); });
        download.setOnClickListener(v -> downloadSelected());
        progress = label("Downloads go to DCIM/Yi360", 12); root.addView(progress);
        Button refresh = button("↻ Refresh gallery"); root.addView(refresh); refresh.setOnClickListener(v -> discover());
        grid = new GridLayout(this); grid.setColumnCount(2); root.addView(grid);
    }
    private List<String> visible() {
        List<String> list = new ArrayList<>();
        for (String s : all) if (MediaTransfer.isVideo(s) == videoTab) list.add(s);
        return list;
    }
    private void discover() {
        info.setText("Scanning camera DCIM folders...");
        jobs.execute(() -> {
            Set<String> visited = new HashSet<>(), media = new HashSet<>();
            ArrayDeque<String> folders = new ArrayDeque<>();
            folders.add("http://192.168.42.1/DCIM/");
            int checked = 0;
            try {
                // No hardcoded 100MEDIA: newer cards may use 101MEDIA, 102MEDIA, etc.
                while (!folders.isEmpty() && checked++ < 80) {
                    String folder = folders.removeFirst();
                    if (!visited.add(folder)) continue;
                    for (String next : links(folder)) {
                        if (next.endsWith("/")) {
                            if (folders.size() < 80) folders.add(next);
                        } else if (MediaTransfer.isSupported(next)) media.add(next);
                    }
                }
                List<String> found = new ArrayList<>(media); Collections.sort(found);
                runOnUiThread(() -> {
                    if (destroyed) return;
                    all.clear(); all.addAll(found); selected.retainAll(found);
                    info.setText("Found " + count(false) + " photos and " + count(true) + " videos across " + visited.size() + " DCIM folders");
                    render();
                });
            } catch (Exception ex) {
                runOnUiThread(() -> info.setText("Could not scan camera media: " + ex.getMessage()));
            }
        });
    }
    private int count(boolean videos) {
        int n = 0; for (String s : all) if (MediaTransfer.isVideo(s) == videos) n++; return n;
    }
    private List<String> links(String folder) throws Exception {
        HttpURLConnection conn = (HttpURLConnection)new URL(folder).openConnection();
        conn.setConnectTimeout(5000); conn.setReadTimeout(7000);
        try {
            if (conn.getResponseCode() != 200) throw new IOException("HTTP " + conn.getResponseCode() + ": " + folder);
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[4096]; int n;
                while ((n = in.read(buf)) != -1 && data.size() < 2000000) data.write(buf, 0, n);
            }
            String html = data.toString("UTF-8");
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)href\\s*=\\s*[\\\"']([^\\\"']+)[\\\"']").matcher(html);
            List<String> out = new ArrayList<>(); URI base = URI.create(folder);
            while (m.find()) {
                String href = m.group(1).replace("&amp;", "&");
                if (href.startsWith("#") || href.startsWith("?") || href.startsWith("javascript:")) continue;
                try {
                    URI u = base.resolve(href);
                    if (!"http".equalsIgnoreCase(u.getScheme()) || !"192.168.42.1".equals(u.getHost()) ||
                        u.getPath() == null || !u.getPath().startsWith("/DCIM/") ||
                        u.getPath().equals(base.getPath())) continue;
                    String path = u.toString();
                    if (path.endsWith("/") || MediaTransfer.isSupported(path)) out.add(path);
                } catch (Exception ignored) {}
            }
            return out;
        } finally { conn.disconnect(); }
    }
    private void render() {
        grid.removeAllViews();
        List<String> files = visible();
        progress.setText(selected.size() + " selected • " + (videoTab ? "Videos" : "Photos") + " • DCIM/Yi360");
        if (files.isEmpty()) { grid.addView(label("No " + (videoTab ? "videos" : "photos") + " found", 15)); return; }
        for (String url : files) addTile(url);
    }
    private void addTile(String url) {
        boolean video = MediaTransfer.isVideo(url);
        LinearLayout tile = new LinearLayout(this); tile.setOrientation(LinearLayout.VERTICAL);
        tile.setBackgroundColor(CARD); tile.setPadding(dp(3), dp(3), dp(3), dp(3));
        GridLayout.LayoutParams params = new GridLayout.LayoutParams();
        params.width = (getResources().getDisplayMetrics().widthPixels - dp(42)) / 2;
        params.setMargins(dp(3), dp(3), dp(3), dp(3)); grid.addView(tile, params);
        FrameLayout frame = new FrameLayout(this); tile.addView(frame, new LinearLayout.LayoutParams(-1, dp(128)));
        ImageView image = new ImageView(this); image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundColor(0xff304257);
        frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
        TextView overlay = label(video ? "▶ VIDEO" : "◉ PHOTO", 13);
        overlay.setBackgroundColor(0x77000000);
        FrameLayout.LayoutParams o = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.LEFT);
        frame.addView(overlay, o);
        frame.setOnClickListener(v -> { if (video) playVideo(url); else showPhoto(url); });
        TextView file = label(MediaTransfer.name(url), 11); file.setMaxLines(2); tile.addView(file);
        CheckBox check = new CheckBox(this); check.setText("Select"); check.setTextColor(Color.WHITE);
        check.setChecked(selected.contains(url)); tile.addView(check);
        check.setOnCheckedChangeListener((b,checked) -> {
            if (checked) selected.add(url); else selected.remove(url);
            progress.setText(selected.size() + " selected • DCIM/Yi360");
        });
        Button save = button("↓ Save"); tile.addView(save);
        save.setOnClickListener(v -> downloadList(java.util.Collections.singletonList(url)));
        jobs.execute(() -> {
            Bitmap thumb = null;
            try {
                HttpURLConnection head = (HttpURLConnection)new URL(url).openConnection();
                head.setRequestMethod("HEAD"); head.setConnectTimeout(2500); head.setReadTimeout(2500);
                try {
                    if (head.getResponseCode() == 200) {
                        long length = head.getContentLengthLong();
                        if (length > 0) {
                            final String filesize = length >= 1048576
                                ? String.format(java.util.Locale.US, "%.1f MB", length / 1048576.0)
                                : (length / 1024) + " KB";
                            runOnUiThread(() -> { if (!destroyed) file.setText(MediaTransfer.name(url) + " • " + filesize); });
                        }
                    }
                } finally { head.disconnect(); }
            } catch (Exception ignored) { /* HEAD not supported by all camera servers */ }
            try {
                if (video) {
                    MediaMetadataRetriever r = new MediaMetadataRetriever();
                    try { r.setDataSource(url, new java.util.HashMap<String, String>());
                          thumb = r.getFrameAtTime(1000000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC); }
                    finally { r.release(); }
                } else {
                    HttpURLConnection conn = (HttpURLConnection)new URL(url).openConnection();
                    conn.setConnectTimeout(5000); conn.setReadTimeout(8000);
                    try (InputStream in = conn.getInputStream()) {
                        BitmapFactory.Options opt = new BitmapFactory.Options(); opt.inSampleSize = 12;
                        thumb = BitmapFactory.decodeStream(in, null, opt);
                    } finally { conn.disconnect(); }
                }
            } catch (Exception ignored) { /* some camera formats/servers don't support HTTP thumbnail extraction */ }
            final Bitmap result = thumb;
            if (result != null) runOnUiThread(() -> { if (!destroyed) image.setImageBitmap(result); });
            else if (video) runOnUiThread(() -> overlay.setText("▶ 360 VIDEO"));
        });
    }
    private void playVideo(String address) {
        Intent intent = new Intent(this, PanoramaVideoActivity.class);
        intent.putExtra("camera_url", address);
        startActivity(intent);
    }
    private void showPhoto(String url) {
        Intent intent = new Intent(this, PanoramaPhotoActivity.class);
        intent.putExtra("camera_url", url); startActivity(intent);
    }
    private void saveOne(String url) { downloadList(java.util.Collections.singletonList(url)); }
    private void downloadSelected() { downloadList(new ArrayList<>(selected)); }
    private void downloadList(List<String> files) {
        if (files.isEmpty()) { toast("Select some photos or videos first"); return; }
        if (Build.VERSION.SDK_INT < 29) {
            if (files.size() != 1) { toast("Android 8-9 requires saving files individually"); return; }
            pendingLegacyUrl = files.get(0);
            Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            save.setType(MediaTransfer.mime(pendingLegacyUrl)); save.addCategory(Intent.CATEGORY_OPENABLE);
            save.putExtra(Intent.EXTRA_TITLE, MediaTransfer.name(pendingLegacyUrl));
            startActivityForResult(save, PICK_FILE); return;
        }
        progress.setText("Queued " + files.size() + " files for download...");
        downloads.execute(() -> {
            int saved = 0, skipped = 0, failed = 0;
            for (int i = 0; i < files.size(); i++) {
                final int index = i + 1; String url = files.get(i);
                try {
                    java.util.concurrent.atomic.AtomicInteger reported = new java.util.concurrent.atomic.AtomicInteger(-5);
                    boolean fresh = MediaTransfer.save(this, url, (received, total) -> {
                        if (total > 0) {
                            int pct = (int)Math.min(100, received * 100L / total);
                            int previous = reported.get();
                            if (pct >= previous + 5 && reported.compareAndSet(previous, pct))
                                runOnUiThread(() -> { if (!destroyed) progress.setText("File " + index + "/" + files.size() + " • " + pct + "% • " + MediaTransfer.name(url)); });
                        }
                    });
                    if (fresh) saved++; else skipped++;
                } catch (Exception ex) {
                    failed++; final String problem = ex.getMessage();
                    runOnUiThread(() -> { if (!destroyed) progress.setText("Download error: " + problem); });
                }
            }
            final String outcome = "Downloads complete: " + saved + " saved, " + skipped + " already on phone, " + failed + " failed. DCIM/Yi360";
            runOnUiThread(() -> { if (!destroyed) { progress.setText(outcome); toast(outcome); } });
        });
    }
    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_LONG).show(); }
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_FILE) return;
        String url = pendingLegacyUrl; pendingLegacyUrl = null;
        if (resultCode != RESULT_OK || data == null || data.getData() == null || url == null) return;
        Uri destination = data.getData();
        downloads.execute(() -> {
            try (OutputStream out = getContentResolver().openOutputStream(destination)) {
                if (out == null) throw new IOException("Unable to open selected file");
                MediaTransfer.transfer(url, out, null);
                runOnUiThread(() -> toast("Saved " + MediaTransfer.name(url)));
            } catch (Exception ex) { runOnUiThread(() -> toast("Save failed: " + ex.getMessage())); }
        });
    }
    @Override protected void onDestroy() { destroyed = true; jobs.shutdownNow(); downloads.shutdown(); super.onDestroy(); }
}
