package com.brank.watchpost;
import android.app.*;
import android.content.*;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.*;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.integration.android.*;
import com.journeyapps.barcodescanner.BarcodeEncoder;
import java.io.*;

public class MainActivity extends Activity {
  Hub hub; WebView web; String hubUrl = "";

  @Override public void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    home();
  }
  void home() {
    LinearLayout box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL); box.setGravity(17); box.setPadding(60, 60, 60, 60); box.setBackgroundColor(0xff0c2230);
    TextView title = new TextView(this); title.setText("Watchpost"); title.setTextSize(36); title.setTextColor(0xffeaf4f4); title.setGravity(17); title.setPadding(0, 0, 0, 80);
    box.addView(title);
    button(box, "Be the master", this::master);
    button(box, "Be a camera: scan QR", () -> new IntentIntegrator(this).setDesiredBarcodeFormats(IntentIntegrator.QR_CODE).setBeepEnabled(false).setOrientationLocked(false).initiateScan());
    button(box, "Be a camera: type address", () -> {
      EditText e = new EditText(this); e.setHint("192.168.43.1");
      new AlertDialog.Builder(this).setTitle("Master address").setView(e).setPositiveButton("Connect", (d, w) -> camera("http://" + e.getText().toString().trim() + ":8443")).show();
    });
    setContentView(box);
  }
  void button(LinearLayout box, String text, Runnable action) {
    Button b = new Button(this); b.setText(text); b.setAllCaps(false); b.setTextSize(18); b.setOnClickListener(v -> action.run());
    box.addView(b, new LinearLayout.LayoutParams(-1, 170));
  }
  void web() {
    web = new WebView(this);
    web.getSettings().setJavaScriptEnabled(true);
    web.getSettings().setDomStorageEnabled(true);
    web.getSettings().setMediaPlaybackRequiresUserGesture(false);
    web.addJavascriptInterface(new Bridge(), "Android");
    web.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
    });
    web.setWebChromeClient(new WebChromeClient() {
      @Override public void onPermissionRequest(PermissionRequest r) { r.grant(r.getResources()); }
    });
    setContentView(web);
  }
  void master() {
    try { hub = new Hub(getAssets()); } catch (IOException e) { Toast.makeText(this, "Could not start: " + e.getMessage(), 1).show(); return; }
    web(); web.loadUrl("http://localhost:8443/");
  }
  void camera(String url) {
    hubUrl = url;
    if (checkSelfPermission(android.Manifest.permission.CAMERA) != 0) { requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 1); return; }
    web();
    try (InputStream f = getAssets().open("cam.html")) {
      ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[8192]; int n; while ((n = f.read(b)) > 0) o.write(b, 0, n);
      web.loadDataWithBaseURL("http://localhost/", o.toString("UTF-8"), "text/html", "UTF-8", null);
    } catch (IOException e) { home(); }
  }
  @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) { if (r.length > 0 && r[0] == 0) camera(hubUrl); }
  @Override protected void onActivityResult(int req, int code, Intent data) {
    IntentResult r = IntentIntegrator.parseActivityResult(req, code, data);
    if (r != null && r.getContents() != null && r.getContents().startsWith("http://")) camera(r.getContents());
  }
  @Override public void onBackPressed() { if (web == null) super.onBackPressed(); else { close(); home(); } }
  void close() { if (hub != null) hub.stop(); hub = null; if (web != null) web.destroy(); web = null; }
  @Override protected void onDestroy() { close(); super.onDestroy(); }

  class Bridge {
    @JavascriptInterface public String hub() { return hubUrl; }
    @JavascriptInterface public String qr(String text) {
      try { Bitmap m = new BarcodeEncoder().encodeBitmap(text, BarcodeFormat.QR_CODE, 400, 400);
        ByteArrayOutputStream o = new ByteArrayOutputStream(); m.compress(Bitmap.CompressFormat.PNG, 100, o);
        return "data:image/png;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
      } catch (Exception e) { return ""; }
    }
    @JavascriptInterface public void save(String name, String data) {
      String file = System.currentTimeMillis() + "-" + name.replaceAll("[^A-Za-z0-9._ -]", "_");
      try {
        OutputStream o;
        if (Build.VERSION.SDK_INT >= 29) {
          ContentValues v = new ContentValues(); v.put(MediaStore.Downloads.DISPLAY_NAME, file);
          Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
          o = getContentResolver().openOutputStream(u);
        } else o = new FileOutputStream(new File(getExternalFilesDir(null), file));
        try (OutputStream out = o) { out.write(Base64.decode(data, Base64.DEFAULT)); }
        runOnUiThread(() -> Toast.makeText(MainActivity.this, "Saved " + file, 0).show());
      } catch (Exception e) { runOnUiThread(() -> Toast.makeText(MainActivity.this, "Save failed", 0).show()); }
    }
  }
}
