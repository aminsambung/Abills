package com.aminsambung.fotodslr;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.text.InputType;
import android.util.Base64;
import android.view.View;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    static final String PROMPT =
        "Edit this smartphone photo so it looks like it was shot on a professional full-frame DSLR "
      + "with an 85mm f/1.8 lens (use a 35mm f/4 look for landscapes, architecture or large groups). "
      + "Improve dynamic range, recover highlights and shadows, use natural color and white balance, "
      + "reduce noise, and remove over-sharpening, halos and the over-smoothed phone look. "
      + "Keep real texture in skin, hair, fabric and foliage. Add gentle, physically accurate depth "
      + "of field only when there is a clear subject, with clean edges around hair. "
      + "STRICT RULES: do not change any face, identity, expression, age, skin tone, body shape, "
      + "pose, clothing, text, logo, object, background content, framing or aspect ratio. "
      + "Do not add or remove anything. Output one photorealistic image.";

    Bitmap input, output;
    Uri saved;
    ImageView before, after;
    EditText key, model, prompt;
    Button pick, run, save, share;
    TextView status;
    SharedPreferences prefs;
    LinearLayout box;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("cfg", MODE_PRIVATE);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 40, 40, 40);

        label("API key Gemini");
        key = field(prefs.getString("key", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        label("Model (bisa diganti, mis. gemini-nano-banana-2.1)");
        model = field(prefs.getString("model", "gemini-nano-banana-3"), InputType.TYPE_CLASS_TEXT);
        label("Prompt");
        prompt = field(prefs.getString("prompt", PROMPT), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        prompt.setMaxLines(5);

        pick = button("Upload Gambar", v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, 1);
        });
        before = image();
        run = button("Buat dengan Gemini AI", v -> generate());
        status = label("");
        label("Hasil");
        after = image();
        save = button("Simpan ke Telepon", v -> { if (store() != null) toast("Tersimpan di Galeri/Pictures/FotoDSLR"); });
        share = button("Bagikan", v -> {
            Uri u = store();
            if (u == null) return;
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("image/png");
            i.putExtra(Intent.EXTRA_STREAM, u);
            i.setClipData(ClipData.newRawUri("foto", u));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Bagikan foto"));
        });
        save.setEnabled(false);
        share.setEnabled(false);

        ScrollView s = new ScrollView(this);
        s.setFitsSystemWindows(true);
        s.addView(box);
        setContentView(s);
    }

    TextView label(String t) { TextView v = new TextView(this); v.setText(t); box.addView(v); return v; }
    EditText field(String t, int type) { EditText e = new EditText(this); e.setInputType(type); e.setText(t); box.addView(e); return e; }
    Button button(String t, View.OnClickListener l) { Button x = new Button(this); x.setText(t); x.setOnClickListener(l); box.addView(x); return x; }
    ImageView image() { ImageView v = new ImageView(this); v.setAdjustViewBounds(true); box.addView(v); return v; }
    void toast(String t) { Toast.makeText(this, t, Toast.LENGTH_LONG).show(); }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req != 1 || res != RESULT_OK || data == null) return;
        try {
            input = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), data.getData()), (d, info, src) -> {
                d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                float f = Math.min(1f, 2048f / Math.max(w, h));
                d.setTargetSize(Math.max(1, Math.round(w * f)), Math.max(1, Math.round(h * f)));
            });
            before.setImageBitmap(input);
            after.setImageDrawable(null);
            output = null; saved = null;
            save.setEnabled(false); share.setEnabled(false);
            status.setText("");
        } catch (Exception e) { toast("Gagal membuka gambar: " + e.getMessage()); }
    }

    void busy(boolean b) { run.setEnabled(!b); pick.setEnabled(!b); }

    void generate() {
        String k = key.getText().toString().trim(), m = model.getText().toString().trim(), p = prompt.getText().toString();
        if (k.isEmpty() || m.isEmpty()) { toast("Isi API key dan model"); return; }
        if (input == null) { toast("Upload gambar dulu"); return; }
        prefs.edit().putString("key", k).putString("model", m).putString("prompt", p).apply();
        Bitmap src = input;
        busy(true);
        status.setText("Memproses, mohon tunggu...");
        new Thread(() -> {
            try {
                Bitmap r = call(k, m, p, src);
                runOnUiThread(() -> {
                    output = r; saved = null;
                    after.setImageBitmap(r);
                    save.setEnabled(true); share.setEnabled(true);
                    status.setText("Selesai");
                    busy(false);
                });
            } catch (Exception e) {
                runOnUiThread(() -> { status.setText("Gagal: " + e.getMessage()); busy(false); });
            }
        }).start();
    }

    Bitmap call(String k, String m, String p, Bitmap src) throws Exception {
        ByteArrayOutputStream jpg = new ByteArrayOutputStream();
        src.compress(Bitmap.CompressFormat.JPEG, 95, jpg);
        JSONObject img = new JSONObject().put("mimeType", "image/jpeg")
            .put("data", Base64.encodeToString(jpg.toByteArray(), Base64.NO_WRAP));
        JSONArray parts = new JSONArray().put(new JSONObject().put("text", p)).put(new JSONObject().put("inlineData", img));
        JSONObject body = new JSONObject()
            .put("contents", new JSONArray().put(new JSONObject().put("parts", parts)))
            .put("generationConfig", new JSONObject().put("responseModalities", new JSONArray().put("TEXT").put("IMAGE")));

        HttpURLConnection c = (HttpURLConnection) new URL(
            "https://generativelanguage.googleapis.com/v1beta/models/" + Uri.encode(m) + ":generateContent").openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(30000);
        c.setReadTimeout(180000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("x-goog-api-key", k);
        try (OutputStream o = c.getOutputStream()) { o.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
        int code = c.getResponseCode();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream()) {
            byte[] t = new byte[8192];
            for (int n; in != null && (n = in.read(t)) > 0; ) buf.write(t, 0, n);
        }
        String text = buf.toString("UTF-8");
        if (code >= 400) throw new IOException("HTTP " + code + " " + text.substring(0, Math.min(300, text.length())));
        JSONArray cand = new JSONObject(text).optJSONArray("candidates");
        if (cand != null) {
            JSONObject content = cand.getJSONObject(0).optJSONObject("content");
            JSONArray out = content == null ? null : content.optJSONArray("parts");
            for (int i = 0; out != null && i < out.length(); i++) {
                JSONObject part = out.getJSONObject(i);
                if (part.optBoolean("thought") || !part.has("inlineData")) continue;
                byte[] d = Base64.decode(part.getJSONObject("inlineData").getString("data"), Base64.DEFAULT);
                Bitmap r = BitmapFactory.decodeByteArray(d, 0, d.length);
                if (r != null) return r;
            }
        }
        throw new IOException("Gemini tidak mengembalikan gambar (mungkin ditolak filter)");
    }

    Uri store() {
        if (output == null) return null;
        if (saved != null) return saved;
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, "DSLR_" + System.currentTimeMillis() + ".png");
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/FotoDSLR");
        try {
            Uri u = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            try (OutputStream o = getContentResolver().openOutputStream(u)) {
                output.compress(Bitmap.CompressFormat.PNG, 100, o);
            }
            return saved = u;
        } catch (Exception e) { toast("Gagal menyimpan: " + e.getMessage()); return null; }
    }
}
