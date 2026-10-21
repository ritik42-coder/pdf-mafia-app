package com.pdfmafia.app;

import android.Manifest;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.getcapacitor.BridgeActivity;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * PDF Mafia shell.
 *
 * The whole UI lives on the website (https://pdf-mafia.netlify.app/), so updating the website
 * updates the app. This class only adds what a website cannot do on its own:
 *   1. Appear in "Open with" for PDFs and hand the opened PDF to the website.
 *   2. Save exported / converted files into the phone's Downloads folder.
 *   3. Ask for storage permission on old Android versions (9 and below) where it is required.
 *   4. Draw the web page between the status bar and the navigation bar.
 */
public class MainActivity extends BridgeActivity {

    private static final String SITE = "https://pdf-mafia.netlify.app/";
    private static final int REQ_STORAGE = 7001;
    private static final int BG_COLOR = Color.parseColor("#0B0B0F");

    private final Object openedLock = new Object();
    private File openedFile = null;
    private String openedName = "document.pdf";
    private long openedId = 0L;

    private final ConcurrentHashMap<String, SaveSession> sessions = new ConcurrentHashMap<>();

    private static class SaveSession {
        String name;
        String mime;
        boolean share;
        OutputStream os;
        Uri uri;
        File file;
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setupWindow();
        askLegacyStoragePermission();
    }

    /** BridgeActivity.load() creates the Capacitor bridge and starts loading the website. */
    @Override
    protected void load() {
        // Register the JavaScript API BEFORE the first page starts loading.
        WebView web = findWebView(findViewById(android.R.id.content));
        if (web != null) {
            web.addJavascriptInterface(new NativeApi(), "PDFMafiaNative");
            web.setBackgroundColor(BG_COLOR);
            web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        }
        super.load(); // ends by calling onNewIntent(getIntent())
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncoming(intent);
    }

    // ------------------------------------------------------------------ window / insets

    private void setupWindow() {
        try {
            WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
            getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            getWindow().getDecorView().setBackgroundColor(BG_COLOR);

            View content = findViewById(android.R.id.content);
            ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
                Insets bars = insets.getInsets(
                        WindowInsetsCompat.Type.systemBars()
                                | WindowInsetsCompat.Type.displayCutout()
                                | WindowInsetsCompat.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsetsCompat.CONSUMED;
            });
            ViewCompat.requestApplyInsets(content);

            WindowInsetsControllerCompat c =
                    WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
            c.setAppearanceLightStatusBars(false);
            c.setAppearanceLightNavigationBars(false);
        } catch (Throwable ignored) {
            // Never crash because of cosmetics.
        }
    }

    private WebView findWebView(View v) {
        if (v instanceof WebView) return (WebView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                WebView w = findWebView(g.getChildAt(i));
                if (w != null) return w;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ permissions

    private boolean hasLegacyWritePermission() {
        return Build.VERSION.SDK_INT >= 29
                || ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void askLegacyStoragePermission() {
        if (!hasLegacyWritePermission()) {
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE,
                            Manifest.permission.READ_EXTERNAL_STORAGE},
                    REQ_STORAGE);
        }
    }

    // ------------------------------------------------------------------ "Open with" PDF

    private void handleIncoming(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        Uri uri = null;
        if (Intent.ACTION_VIEW.equals(action)) {
            uri = intent.getData();
        } else if (Intent.ACTION_SEND.equals(action)) {
            if (Build.VERSION.SDK_INT >= 33) {
                uri = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
            } else {
                uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            }
        }
        if (uri == null) return;
        if (intent.getBooleanExtra("pdfmafia_handled", false)) return;
        intent.putExtra("pdfmafia_handled", true);
        importPdfAsync(uri);
    }

    private void importPdfAsync(final Uri uri) {
        toast("Opening PDF…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String name = sanitizeName(queryDisplayName(uri));
                    if (name.isEmpty()) name = "document.pdf";
                    if (!name.toLowerCase().endsWith(".pdf")) name = name + ".pdf";

                    File dir = new File(getCacheDir(), "opened");
                    dir.mkdirs();
                    File[] old = dir.listFiles();
                    if (old != null) for (File f : old) f.delete();
                    File out = new File(dir, "current.pdf");

                    InputStream in = getContentResolver().openInputStream(uri);
                    if (in == null) throw new Exception("no stream");
                    OutputStream os = new FileOutputStream(out);
                    try {
                        byte[] buf = new byte[64 * 1024];
                        int n;
                        while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                    } finally {
                        try { os.close(); } catch (Exception ignored) { }
                        try { in.close(); } catch (Exception ignored) { }
                    }

                    synchronized (openedLock) {
                        openedFile = out;
                        openedName = name;
                        openedId = System.currentTimeMillis();
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            WebView web = getBridge() != null ? getBridge().getWebView() : null;
                            if (web != null) {
                                web.loadUrl(SITE + "viewer.html?native=1&t=" + openedId);
                            }
                        }
                    });
                } catch (Exception e) {
                    toast("Could not open this PDF");
                }
            }
        }).start();
    }

    private String queryDisplayName(Uri uri) {
        String name = null;
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        if (name == null || name.trim().isEmpty()) name = uri.getLastPathSegment();
        return name == null ? "" : name;
    }

    private static String sanitizeName(String name) {
        if (name == null) return "";
        String n = name.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_").trim();
        int slash = n.lastIndexOf('/');
        if (slash >= 0) n = n.substring(slash + 1);
        if (n.length() > 120) n = n.substring(n.length() - 120);
        return n;
    }

    private void toast(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        String base = name;
        String ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            base = name.substring(0, dot);
            ext = name.substring(dot);
        }
        int i = 1;
        while (true) {
            f = new File(dir, base + " (" + i + ")" + ext);
            if (!f.exists()) return f;
            i++;
        }
    }

    // ------------------------------------------------------------------ JavaScript API

    public class NativeApi {

        @JavascriptInterface
        public String version() {
            return "1";
        }

        // ---- the PDF that Android handed to us ("Open with PDF Mafia")

        @JavascriptInterface
        public String getOpenedPdfInfo() {
            synchronized (openedLock) {
                if (openedFile == null || !openedFile.exists()) return "";
                return "{\"id\":\"" + openedId + "\",\"name\":" + JSONObject.quote(openedName)
                        + ",\"size\":" + openedFile.length() + "}";
            }
        }

        @JavascriptInterface
        public String readOpenedPdfChunk(int offset, int length) {
            File f;
            synchronized (openedLock) {
                f = openedFile;
            }
            if (f == null || !f.exists() || length <= 0) return "";
            RandomAccessFile raf = null;
            try {
                raf = new RandomAccessFile(f, "r");
                raf.seek(offset);
                byte[] buf = new byte[length];
                int total = 0;
                while (total < length) {
                    int n = raf.read(buf, total, length - total);
                    if (n < 0) break;
                    total += n;
                }
                return Base64.encodeToString(buf, 0, total, Base64.NO_WRAP);
            } catch (Exception e) {
                return "";
            } finally {
                if (raf != null) try { raf.close(); } catch (Exception ignored) { }
            }
        }

        @JavascriptInterface
        public void clearOpenedPdf() {
            synchronized (openedLock) {
                if (openedFile != null) openedFile.delete();
                openedFile = null;
            }
        }

        // ---- permission

        @JavascriptInterface
        public boolean hasStoragePermission() {
            return hasLegacyWritePermission();
        }

        @JavascriptInterface
        public void requestStoragePermission() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    askLegacyStoragePermission();
                }
            });
        }

        // ---- saving files (mode "download" = Downloads folder, "share" = share sheet)

        @JavascriptInterface
        public String saveBegin(String name, String mime, String mode) {
            try {
                String clean = sanitizeName(name);
                if (clean.isEmpty()) clean = "file";
                if (mime == null || mime.isEmpty()) mime = "application/octet-stream";

                SaveSession s = new SaveSession();
                s.name = clean;
                s.mime = mime;
                s.share = "share".equals(mode);

                if (s.share) {
                    File dir = new File(getCacheDir(), "share");
                    dir.mkdirs();
                    File[] old = dir.listFiles();
                    if (old != null) for (File f : old) f.delete();
                    s.file = new File(dir, clean);
                    s.os = new FileOutputStream(s.file);
                } else if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, clean);
                    v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                    v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                    Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (u == null) return "ERR:Could not create the file in Downloads";
                    s.uri = u;
                    s.os = getContentResolver().openOutputStream(u);
                    if (s.os == null) return "ERR:Could not write to Downloads";
                } else {
                    if (!hasLegacyWritePermission()) {
                        requestStoragePermission();
                        return "ERR:PERMISSION";
                    }
                    File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                    dir.mkdirs();
                    s.file = uniqueFile(dir, clean);
                    s.os = new FileOutputStream(s.file);
                }

                String id = UUID.randomUUID().toString();
                sessions.put(id, s);
                return id;
            } catch (Exception e) {
                return "ERR:" + e.getMessage();
            }
        }

        @JavascriptInterface
        public String saveChunk(String id, String base64) {
            SaveSession s = sessions.get(id);
            if (s == null || s.os == null) return "ERR:no session";
            try {
                byte[] data = Base64.decode(base64, Base64.DEFAULT);
                s.os.write(data);
                return "OK";
            } catch (Exception e) {
                return "ERR:" + e.getMessage();
            }
        }

        @JavascriptInterface
        public void saveAbort(String id) {
            SaveSession s = sessions.remove(id);
            if (s == null) return;
            try { if (s.os != null) s.os.close(); } catch (Exception ignored) { }
            try {
                if (s.uri != null) getContentResolver().delete(s.uri, null, null);
                if (s.file != null) s.file.delete();
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public String saveEnd(String id) {
            final SaveSession s = sessions.remove(id);
            if (s == null) return "{\"ok\":false,\"error\":\"no session\"}";
            try {
                s.os.flush();
                s.os.close();

                String finalName = s.name;
                String uriStr;

                if (s.share) {
                    final Uri u = FileProvider.getUriForFile(
                            MainActivity.this, getPackageName() + ".fileprovider", s.file);
                    uriStr = u.toString();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                Intent send = new Intent(Intent.ACTION_SEND);
                                send.setType(s.mime);
                                send.putExtra(Intent.EXTRA_STREAM, u);
                                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                startActivity(Intent.createChooser(send, "Share"));
                            } catch (Exception e) {
                                toast("Nothing to share with");
                            }
                        }
                    });
                } else if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    getContentResolver().update(s.uri, v, null, null);
                    uriStr = s.uri.toString();
                    Cursor c = null;
                    try {
                        c = getContentResolver().query(
                                s.uri, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null);
                        if (c != null && c.moveToFirst()) finalName = c.getString(0);
                    } catch (Exception ignored) {
                    } finally {
                        if (c != null) c.close();
                    }
                } else {
                    MediaScannerConnection.scanFile(
                            MainActivity.this,
                            new String[]{s.file.getAbsolutePath()},
                            new String[]{s.mime},
                            null);
                    uriStr = FileProvider.getUriForFile(
                            MainActivity.this, getPackageName() + ".fileprovider", s.file).toString();
                    finalName = s.file.getName();
                }

                return "{\"ok\":true,\"uri\":" + JSONObject.quote(uriStr)
                        + ",\"name\":" + JSONObject.quote(finalName)
                        + ",\"mime\":" + JSONObject.quote(s.mime) + "}";
            } catch (Exception e) {
                return "{\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}";
            }
        }

        @JavascriptInterface
        public void openSaved(final String uri, final String mime) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent view = new Intent(Intent.ACTION_VIEW);
                        view.setDataAndType(Uri.parse(uri),
                                (mime == null || mime.isEmpty()) ? "*/*" : mime);
                        view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(view, "Open with"));
                    } catch (Exception e) {
                        toast("No app found to open this file");
                    }
                }
            });
        }

        @JavascriptInterface
        public void shareText(final String text) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent send = new Intent(Intent.ACTION_SEND);
                        send.setType("text/plain");
                        send.putExtra(Intent.EXTRA_TEXT, text);
                        startActivity(Intent.createChooser(send, "Share"));
                    } catch (Exception ignored) { }
                }
            });
        }

        @JavascriptInterface
        public void toast(String msg) {
            MainActivity.this.toast(msg);
        }
    }
}
