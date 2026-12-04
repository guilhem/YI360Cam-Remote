package com.yi360.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Camera SD gallery: select, download, and explicitly confirmed remote deletion. */
public class GalleryActivity extends Activity {
    private static final int BG = 0xff101820, CARD = 0xff243344;
    private static final int PICK_FILE = 7731;
    private static final int THUMB_WIDTH = 240, THUMB_HEIGHT = 120;
    private final ExecutorService jobs = Executors.newFixedThreadPool(3);
    private final ExecutorService downloads = Executors.newSingleThreadExecutor();
    private final List<String> all = new ArrayList<>();
    private final Set<String> selected = new HashSet<>();
    private final Set<String> requestedThumbnails = new HashSet<>();
    private final List<ThumbRequest> deferredThumbnails = new ArrayList<>();
    private static final class ThumbRequest {
        final String url; final View view; final ImageView image; final TextView overlay;
        ThumbRequest(String u, View v, ImageView i, TextView o) {
            url = u; view = v; image = i; overlay = o;
        }
    }
    private TextView info, progress;
    private GridLayout grid;
    private ScrollView galleryScroll;
    private Button deleteButton;
    private boolean videoTab = false, deleting = false;
    private boolean destroyed = false;
    private String pendingLegacyUrl;

    @Override public void onCreate(Bundle state) { super.onCreate(state); build(); discover(); }
    private int dp(int n) { return (int)(n * getResources().getDisplayMetrics().density + .5f); }
    private TextView label(String name, int size) {
        TextView t = new TextView(this); t.setText(name); t.setTextColor(Color.WHITE);
        t.setTextSize(size); t.setPadding(dp(6), dp(9), dp(6), dp(9)); return t;
    }
    private Button button(String name) {
        Button b = new Button(this); b.setText(name); b.setAllCaps(false);
        b.setTextColor(Color.WHITE); b.setBackgroundTintList(ColorStateList.valueOf(CARD));
        return b;
    }
    private void build() {
        galleryScroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG); root.setPadding(dp(12), dp(10), dp(12), dp(12));
        galleryScroll.addView(root); setContentView(galleryScroll);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v,insets) -> {
            int safe = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
            root.setPadding(dp(12), dp(10), dp(12), dp(18) + safe);
            return insets;
        }); ViewCompat.requestApplyInsets(root);
        root.addView(label("YI 360 • Camera Gallery", 23));
        Button back = button("← Back to camera"); root.addView(back); back.setOnClickListener(v -> finish());
        info = label("Finding camera media folders...", 13); root.addView(info);
        LinearLayout tabs = new LinearLayout(this); root.addView(tabs);
        Button photos = button("Photos"), videos = button("Videos");
        tabs.addView(photos, new LinearLayout.LayoutParams(0, dp(58), 1));
        tabs.addView(videos, new LinearLayout.LayoutParams(0, dp(58), 1));
        photos.setOnClickListener(v -> { videoTab = false; render(); });
        videos.setOnClickListener(v -> { videoTab = true; render(); });
        LinearLayout actions = new LinearLayout(this); root.addView(actions);
        Button selectAll = button("Select all"), clear = button("Deselect all");
        Button download = button("↓ Download selected");
        actions.addView(selectAll, new LinearLayout.LayoutParams(0, dp(58), 1));
        actions.addView(clear, new LinearLayout.LayoutParams(0, dp(58), 1));
        actions.addView(download, new LinearLayout.LayoutParams(0, dp(58), 2));
        selectAll.setOnClickListener(v -> { if (!deleting) { selected.addAll(visible()); render(); } });
        clear.setOnClickListener(v -> { if (!deleting) { selected.clear(); render(); } });
        download.setOnClickListener(v -> { if (!deleting) downloadList(new ArrayList<>(selected)); });
        LinearLayout selectionRow = new LinearLayout(this);
        selectionRow.setGravity(Gravity.CENTER_VERTICAL); root.addView(selectionRow);
        progress = label("0 selected • DCIM/Yi360", 12);
        selectionRow.addView(progress, new LinearLayout.LayoutParams(0, dp(56), 1));
        deleteButton = button("🗑 Delete");
        deleteButton.setTextSize(14); deleteButton.setBackgroundTintList(ColorStateList.valueOf(0xff963544));
        selectionRow.addView(deleteButton, new LinearLayout.LayoutParams(dp(110), dp(54)));
        deleteButton.setOnClickListener(v -> confirmDelete());
        updateSelectionStatus();
        Button refresh = button("↻ Refresh gallery"); root.addView(refresh);
        refresh.setOnClickListener(v -> { if (!deleting) discover(); });
        grid = new GridLayout(this); grid.setColumnCount(2); root.addView(grid);
        galleryScroll.getViewTreeObserver().addOnScrollChangedListener(this::loadVisibleThumbnails);
    }
    private void updateSelectionStatus() {
        if (progress != null && !deleting)
            progress.setText(selected.size() + " selected • " + (videoTab ? "Videos" : "Photos") + " • DCIM/Yi360");
        if (deleteButton != null) deleteButton.setEnabled(!deleting && !selected.isEmpty());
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
            ArrayDeque<String> folders = new ArrayDeque<>(); folders.add("http://192.168.42.1/DCIM/");
            int checked = 0;
            try {
                while (!folders.isEmpty() && checked++ < 80) {
                    String folder = folders.removeFirst();
                    if (!visited.add(folder)) continue;
                    for (String link : links(folder)) {
                        if (link.endsWith("/")) { if (folders.size() < 80) folders.add(link); }
                        else if (MediaTransfer.isSupported(link)) media.add(link);
                    }
                }
                List<String> found = new ArrayList<>(media); Collections.sort(found, (a, b) -> {
                    // Sort newer time-encoded filenames first regardless of camera folder.
                    int byName = MediaTransfer.name(b).compareToIgnoreCase(MediaTransfer.name(a));
                    return byName != 0 ? byName : b.compareToIgnoreCase(a);
                });
                runOnUiThread(() -> {
                    if (destroyed || deleting) return;
                    all.clear(); all.addAll(found); selected.retainAll(found);
                    info.setText("Found " + count(false) + " photos and " + count(true)
                        + " videos across " + visited.size() + " DCIM folders");
                    render();
                });
            } catch (Exception ex) {
                runOnUiThread(() -> { if (!destroyed) info.setText("Cannot read camera gallery: " + ex.getMessage()); });
            }
        });
    }
    private int count(boolean videos) {
        int n = 0; for (String file : all) if (MediaTransfer.isVideo(file) == videos) n++;
        return n;
    }
    private List<String> links(String folder) throws Exception {
        HttpURLConnection c = (HttpURLConnection)new URL(folder).openConnection();
        c.setConnectTimeout(5000); c.setReadTimeout(7000);
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[4096]; int n;
                while ((n = in.read(buf)) != -1 && bytes.size() < 2000000) bytes.write(buf, 0, n);
            }
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("(?i)href\\s*=\\s*[\\\"']([^\\\"']+)[\\\"']")
                .matcher(bytes.toString("UTF-8"));
            List<String> list = new ArrayList<>(); URI base = URI.create(folder);
            while (matcher.find()) {
                String href = matcher.group(1).replace("&amp;", "&");
                if (href.startsWith("#") || href.startsWith("?") || href.startsWith("javascript:")) continue;
                try {
                    URI uri = base.resolve(href);
                    if (!"http".equalsIgnoreCase(uri.getScheme()) || !"192.168.42.1".equals(uri.getHost()) ||
                        uri.getPath() == null || !uri.getPath().startsWith("/DCIM/") ||
                        uri.getPath().equals(base.getPath())) continue;
                    String candidate = uri.toString();
                    if (candidate.endsWith("/") || MediaTransfer.isSupported(candidate)) list.add(candidate);
                } catch (Exception ignored) {}
            }
            return list;
        } finally { c.disconnect(); }
    }
    private void render() {
        grid.removeAllViews(); requestedThumbnails.clear(); deferredThumbnails.clear();
        updateSelectionStatus();
        List<String> files = visible();
        if (files.isEmpty()) { grid.addView(label("No " + (videoTab ? "videos" : "photos") + " found", 15)); return; }
        for (String url : files) addTile(url);
        grid.post(this::loadVisibleThumbnails);
    }
    private void addTile(String url) {
        boolean video = MediaTransfer.isVideo(url);
        LinearLayout tile = new LinearLayout(this); tile.setOrientation(LinearLayout.VERTICAL);
        tile.setBackgroundColor(CARD); tile.setPadding(dp(3), dp(3), dp(3), dp(3));
        GridLayout.LayoutParams p = new GridLayout.LayoutParams();
        p.width = (getResources().getDisplayMetrics().widthPixels - dp(42)) / 2;
        p.setMargins(dp(3), dp(3), dp(3), dp(3)); grid.addView(tile, p);
        FrameLayout frame = new FrameLayout(this); tile.addView(frame, new LinearLayout.LayoutParams(-1, dp(128)));
        ImageView image = new ImageView(this); image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundColor(0xff304257); frame.addView(image, new FrameLayout.LayoutParams(-1,-1));
        TextView overlay = label(video ? "▶ VIDEO" : "◉ PHOTO", 13); overlay.setBackgroundColor(0x77000000);
        frame.addView(overlay, new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.LEFT));
        frame.setOnClickListener(v -> { if (video) openVideo(url); else openPhoto(url); });
        TextView file = label(MediaTransfer.name(url),11); file.setMaxLines(2); tile.addView(file);
        CheckBox check = new CheckBox(this); check.setText("Select"); check.setTextColor(Color.WHITE);
        check.setChecked(selected.contains(url)); tile.addView(check);
        check.setOnCheckedChangeListener((b,checked) -> {
            if (deleting) { check.setChecked(selected.contains(url)); return; }
            if (checked) selected.add(url); else selected.remove(url);
            updateSelectionStatus();
        });
        Button save = button("↓ Save"); tile.addView(save);
        save.setOnClickListener(v -> downloadList(Collections.singletonList(url)));
        Bitmap cached = readCachedThumbnail(url);
        if (cached != null) image.setImageBitmap(cached);
        else deferredThumbnails.add(new ThumbRequest(url, frame, image, overlay));
    }
    private void openVideo(String url) {
        Intent in = new Intent(this, PanoramaVideoActivity.class); in.putExtra("camera_url",url); startActivity(in);
    }
    private void openPhoto(String url) {
        Intent in = new Intent(this, PanoramaPhotoActivity.class); in.putExtra("camera_url",url); startActivity(in);
    }
    private File thumbFile(String url) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(url.getBytes("UTF-8"));
            StringBuilder key = new StringBuilder();
            for (byte b : hash) key.append(String.format(java.util.Locale.US,"%02x",b&255));
            File dir = new File(getCacheDir(), "yi360_thumbs"); if (!dir.exists()) dir.mkdirs();
            return new File(dir,key.toString()+".jpg");
        } catch (Exception ex) { return new File(getCacheDir(),Integer.toHexString(url.hashCode())+".jpg"); }
    }
    private Bitmap readCachedThumbnail(String url) {
        File f = thumbFile(url);
        return f.isFile() ? BitmapFactory.decodeFile(f.getAbsolutePath()) : null;
    }
    private void loadVisibleThumbnails() {
        if (destroyed) return;
        java.util.Iterator<ThumbRequest> it = deferredThumbnails.iterator();
        while (it.hasNext()) {
            ThumbRequest req = it.next(); Rect r = new Rect();
            if (req.view.getGlobalVisibleRect(r) && r.height() > 0) {
                requestThumbnail(req.url,req.image,req.overlay); it.remove();
            }
        }
    }
    private void requestThumbnail(String url, ImageView image, TextView overlay) {
        if (!requestedThumbnails.add(url)) return;
        jobs.execute(() -> {
            Bitmap thumb = null;
            try {
                if (MediaTransfer.isVideo(url)) {
                    MediaMetadataRetriever retriever = new MediaMetadataRetriever();
                    try {
                        retriever.setDataSource(url, new java.util.HashMap<String,String>());
                        thumb = retriever.getScaledFrameAtTime(1000000L,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC, THUMB_WIDTH, THUMB_HEIGHT);
                    } finally { retriever.release(); }
                } else {
                    HttpURLConnection c = (HttpURLConnection)new URL(url).openConnection();
                    c.setConnectTimeout(3500); c.setReadTimeout(10000);
                    try (InputStream in = c.getInputStream()) {
                        BitmapFactory.Options opts = new BitmapFactory.Options(); opts.inSampleSize = 24;
                        thumb = BitmapFactory.decodeStream(in,null,opts);
                    } finally { c.disconnect(); }
                }
                if (thumb != null) {
                    float scale = Math.min(THUMB_WIDTH/(float)thumb.getWidth(), THUMB_HEIGHT/(float)thumb.getHeight());
                    if (scale < 1) {
                        Bitmap small = Bitmap.createScaledBitmap(thumb, Math.max(1,Math.round(thumb.getWidth()*scale)),
                            Math.max(1,Math.round(thumb.getHeight()*scale)), true);
                        if (small != thumb) { thumb.recycle(); thumb = small; }
                    }
                    try (FileOutputStream out = new FileOutputStream(thumbFile(url))) {
                        thumb.compress(Bitmap.CompressFormat.JPEG,70,out);
                    }
                }
            } catch (Exception ignored) {}
            final Bitmap result = thumb;
            runOnUiThread(() -> {
                if (destroyed) { if (result != null) result.recycle(); return; }
                if (result != null) image.setImageBitmap(result);
                else if (MediaTransfer.isVideo(url)) overlay.setText("▶ 360 VIDEO");
            });
        });
    }
    private void confirmDelete() {
        if (deleting || selected.isEmpty()) return;
        List<String> files = new ArrayList<>(selected);
        int photos = 0, videos = 0;
        for (String file : files) if (MediaTransfer.isVideo(file)) videos++; else photos++;
        String message = "Permanently delete " + files.size() + " selected file(s) from the CAMERA SD card?"
            + "\n\n" + photos + " photo(s), " + videos + " video(s)"
            + "\n\nThis cannot be undone. Files already downloaded to DCIM/Yi360 on your phone will NOT be deleted.";
        new AlertDialog.Builder(this).setTitle("Delete from camera SD card?")
            .setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete permanently", (dialog,which) -> deleteConfirmed(files))
            .show();
    }
    private void deleteConfirmed(List<String> files) {
        deleting = true; updateSelectionStatus();
        downloads.execute(() -> {
            int completed = 0, failed = 0;
            List<String> removed = new ArrayList<>(); String firstFailure = null;
            for (String file : files) {
                try {
                    CameraSdDelete.delete(this, file);
                    removed.add(file); completed++;
                } catch (Exception ex) {
                    failed++;
                    CameraDebugLog.add(this, "SD delete failed for " + MediaTransfer.name(file) + ": " + ex.getClass().getSimpleName() + " - " + ex.getMessage());
                    if (firstFailure == null) firstFailure = ex.getMessage();
                    // Do not continue if this firmware cannot confirm a safe mount path.
                    if (ex.getMessage() != null && (ex.getMessage().contains("Cannot identify SD mount safely") || ex.getMessage().contains("Camera did not confirm"))) break;
                }
                int done = completed + failed;
                runOnUiThread(() -> { if (!destroyed) progress.setText("Deleting from camera SD: " + done + "/" + files.size()); });
            }
            final int successes = completed, failures = failed;
            final String error = firstFailure;
            runOnUiThread(() -> {
                if (destroyed) return;
                selected.removeAll(removed); all.removeAll(removed);
                deleting = false; render();
                progress.setText(successes + " deleted from SD • " + failures + " failed" +
                    (error == null ? "" : " • " + error));
                // Keep the actual result visible; a rescan happens separately.
                if (error != null) {
                    new AlertDialog.Builder(this)
                        .setTitle("Camera deletion diagnostics")
                        .setMessage("Deleted: " + successes + ", failed: " + failures
                            + "\n\n" + error
                            + "\n\nNo additional files will be deleted until the camera confirms a valid path.")
                        .setPositiveButton("OK", null)
                        .setNeutralButton("Copy details", (dialog, which) -> {
                            android.content.ClipboardManager clipboard =
                                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("YI delete error", error));
                            toast("Diagnostic copied");
                        }).show();
                } else toast(successes + " deleted from camera SD");
                info.setText("Refreshing camera gallery...");
                discover();
            });
        });
    }
    private void downloadList(List<String> files) {
        if (deleting) return;
        if (files.isEmpty()) { toast("Select some photos or videos first"); return; }
        if (Build.VERSION.SDK_INT < 29) {
            if (files.size() != 1) { toast("Android 8-9 requires saving files individually"); return; }
            pendingLegacyUrl = files.get(0);
            Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            save.setType(MediaTransfer.mime(pendingLegacyUrl)); save.addCategory(Intent.CATEGORY_OPENABLE);
            save.putExtra(Intent.EXTRA_TITLE, MediaTransfer.name(pendingLegacyUrl));
            startActivityForResult(save,PICK_FILE); return;
        }
        progress.setText("Queued " + files.size() + " files for download...");
        downloads.execute(() -> {
            int saved=0, skipped=0, failed=0;
            for (int i=0;i<files.size();i++) {
                final int index=i+1; String url=files.get(i);
                try {
                    java.util.concurrent.atomic.AtomicInteger reported = new java.util.concurrent.atomic.AtomicInteger(-5);
                    boolean fresh = MediaTransfer.save(this,url,(received,total)->{
                        if (total>0) {
                            int pct=(int)Math.min(100,received*100L/total);
                            int old=reported.get();
                            if (pct>=old+5 && reported.compareAndSet(old,pct))
                                runOnUiThread(() -> { if (!destroyed) progress.setText("File "+index+"/"+files.size()+" • "+pct+"% • "+MediaTransfer.name(url)); });
                        }
                    });
                    if (fresh) saved++; else skipped++;
                } catch (Exception ex) {
                    failed++; String error=ex.getMessage();
                    runOnUiThread(() -> { if (!destroyed) progress.setText("Download error: "+error); });
                }
            }
            final String message="Downloads complete: "+saved+" saved, "+skipped+" already on phone, "+failed+" failed. DCIM/Yi360";
            runOnUiThread(() -> { if (!destroyed) { progress.setText(message); toast(message); } });
        });
    }
    private void toast(String s) { Toast.makeText(this,s,Toast.LENGTH_LONG).show(); }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request != PICK_FILE) return;
        String url=pendingLegacyUrl; pendingLegacyUrl=null;
        if (result != RESULT_OK || data == null || data.getData() == null || url == null) return;
        Uri destination=data.getData();
        downloads.execute(() -> {
            try (OutputStream out=getContentResolver().openOutputStream(destination)) {
                if (out==null) throw new IOException("Cannot open selected file");
                MediaTransfer.transfer(url,out,null);
                runOnUiThread(() -> toast("Saved "+MediaTransfer.name(url)));
            } catch (Exception ex) { runOnUiThread(() -> toast("Save failed: "+ex.getMessage())); }
        });
    }
    @Override protected void onDestroy() { destroyed=true; jobs.shutdownNow(); downloads.shutdown(); super.onDestroy(); }
}
