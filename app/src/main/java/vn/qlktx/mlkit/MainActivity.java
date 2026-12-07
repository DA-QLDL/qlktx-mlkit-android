package vn.qlktx.mlkit;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import com.google.android.gms.tasks.Task;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScannerOptions;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import com.google.mlkit.vision.text.TextRecognizer;
import org.json.JSONObject;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A trusted-origin QLKTX shell: WebView retains existing KTX workflows and QR camera.
 * ML Kit runs locally and the recognized text is returned only to this same-origin page.
 * No raw images are uploaded, logged, cached, or written to disk by the OCR bridge.
 */
public final class MainActivity extends Activity {
    private static final String ORIGIN = "https://ql-ktx-hoc-mon.vercel.app";
    private static final String HOME = ORIGIN + "/index.html";
    private static final int REQUEST_MLKIT = 814;
    private static final int REQUEST_WEB_FILE = 815;
    private static final int REQUEST_CAMERA = 816;
    private static final Pattern ID12 = Pattern.compile("(?<!\\d)(?:\\d[. ]?){12}(?!\\d)");
    private WebView web;
    private TextRecognizer recognizer;
    private BarcodeScanner barcodeScanner;
    private String scannedQR = "";
    private ValueCallback<Uri[]> webFileCallback;
    private PermissionRequest cameraRequest;
    private boolean scanning;
    private long scanStart;
    private final List<Uri> selectedImages = new ArrayList<>();
    private final StringBuilder gathered = new StringBuilder();
    private int imageIndex;

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        barcodeScanner = BarcodeScanning.getClient(new BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build());
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if (isTrusted(u)) return false;
                if ("https".equalsIgnoreCase(u.getScheme()) || "mailto".equalsIgnoreCase(u.getScheme())) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (webFileCallback != null) webFileCallback.onReceiveValue(null);
                webFileCallback = callback;
                Intent picker = new Intent(Intent.ACTION_GET_CONTENT);
                picker.setType("*/*");
                picker.addCategory(Intent.CATEGORY_OPENABLE);
                picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                try { startActivityForResult(Intent.createChooser(picker, "Chọn tệp"), REQUEST_WEB_FILE); return true; }
                catch (Exception ex) { webFileCallback = null; callback.onReceiveValue(null); return false; }
            }
            @Override public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> {
                    if (!isTrusted(request.getOrigin())) { request.deny(); return; }
                    boolean video = Arrays.asList(request.getResources()).contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE);
                    if (!video) { request.deny(); return; }
                    if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        request.grant(new String[]{ PermissionRequest.RESOURCE_VIDEO_CAPTURE });
                    } else {
                        cameraRequest = request;
                        requestPermissions(new String[]{Manifest.permission.CAMERA}, REQUEST_CAMERA);
                    }
                });
            }
        });
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            Toast.makeText(this, "Cập nhật Android System WebView để dùng ML Kit", Toast.LENGTH_LONG).show();
        } else {
            WebViewCompat.addWebMessageListener(web, "KtxMLKitNative", Collections.singleton(ORIGIN),
                (view, message, sourceOrigin, isMainFrame, replyProxy) -> {
                    if (!isMainFrame || !isTrusted(sourceOrigin)) return;
                    try {
                        JSONObject json = new JSONObject(message.getData());
                        if ("scan_cccd".equals(json.optString("action"))) {
                            runOnUiThread(this::chooseImages);
                        }
                    } catch (Exception ignored) { }
                });
        }
        web.loadUrl(HOME);
    }

    private boolean isTrusted(Uri uri) {
        return uri != null && "https".equalsIgnoreCase(uri.getScheme())
            && "ql-ktx-hoc-mon.vercel.app".equalsIgnoreCase(uri.getHost())
            && (uri.getPort() == -1 || uri.getPort() == 443);
    }

    private void chooseImages() {
        if (scanning) return;
        Intent picker = new Intent(Intent.ACTION_GET_CONTENT);
        picker.setType("image/*");
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(Intent.createChooser(picker, "Chọn 1–2 ảnh CCCD"), REQUEST_MLKIT); }
        catch (Exception e) { finishWith("error", "Không mở được thư viện ảnh."); }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_WEB_FILE) {
            if (webFileCallback != null) {
                Uri[] result = null;
                if (resultCode == RESULT_OK && data != null) {
                    if (data.getClipData() != null) {
                        int n = data.getClipData().getItemCount();result = new Uri[n];
                        for (int i = 0; i < n; i++) result[i] = data.getClipData().getItemAt(i).getUri();
                    } else if (data.getData() != null) result = new Uri[]{data.getData()};
                }
                webFileCallback.onReceiveValue(result);webFileCallback = null;
            }
            return;
        }
        if (requestCode != REQUEST_MLKIT) return;
        if (resultCode != RESULT_OK || data == null) { finishWith("cancel", "Đã hủy chọn ảnh."); return; }
        selectedImages.clear();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount() && selectedImages.size() < 2; i++) {
                selectedImages.add(data.getClipData().getItemAt(i).getUri());
            }
        } else if (data.getData() != null) selectedImages.add(data.getData());
        if (selectedImages.isEmpty()) { finishWith("cancel", "Không có ảnh."); return; }
        scanning = true;scanStart = SystemClock.elapsedRealtime();imageIndex = 0;gathered.setLength(0);scannedQR = "";
        sendProgress("ML Kit đang đọc ảnh ngay trên điện thoại…");
        readNextImage();
    }

    private void readNextImage() {
        if (imageIndex >= selectedImages.size()) {
            finishWith("ok", "Đã nhận dạng " + selectedImages.size() + " ảnh."); return;
        }
        final Uri uri = selectedImages.get(imageIndex);
        final int index = imageIndex;
        sendProgress(String.format(Locale.US, "Đọc CCCD ảnh %d/%d…", index + 1, selectedImages.size()));
        try {
            // InputImage.fromFilePath respects phone camera EXIF rotation metadata.
            final InputImage original = InputImage.fromFilePath(this, uri);
            // Fastest path: decode QR locally, no OCR when the CCCD QR is readable.
            barcodeScanner.process(original).addOnSuccessListener(codes -> {
                for (Barcode code : codes) {
                    String value = code.getRawValue();
                    if (value != null && value.matches("(?s)^\\d{12}\\|.*") && value.split("\\|", -1).length >= 6) {
                        scannedQR = value;finishWith("ok", "Đã đọc QR CCCD trên điện thoại.");return;
                    }
                }
                recognizeText(original, uri);
            }).addOnFailureListener(e -> recognizeText(original, uri));
        } catch (Exception ex) {
            readRotated(uri, 90, "", false);
        }
    }

    private void recognizeText(InputImage original, Uri uri) {
        recognizer.process(original).addOnSuccessListener(text -> {
            final String raw = text.getText();
            if (hasIdAndText(raw) || !shouldTryRotation(raw, uri)) {appendAndNext(raw);return;}
            readRotated(uri, 90, raw, false);
        }).addOnFailureListener(e -> readRotated(uri, 90, "", false));
    }

    private boolean hasIdAndText(String raw) {
        return raw != null && ID12.matcher(raw).find() && raw.length() > 45;
    }
    private boolean shouldTryRotation(String raw, Uri uri) {
        // Avoid additional costly OCR passes for photos which already contain useful text.
        if (hasIdAndText(raw)) return false;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();opts.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, opts); }
            return opts.outHeight > opts.outWidth;
        } catch (Exception ex) { return false; }
    }
    private Bitmap decodeResized(Uri uri) throws Exception {
        BitmapFactory.Options opts = new BitmapFactory.Options();opts.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, opts); }
        int sample = 1;while (Math.max(opts.outHeight, opts.outWidth)/sample > 2000) sample *= 2;
        opts = new BitmapFactory.Options();opts.inSampleSize = sample;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            Bitmap b = BitmapFactory.decodeStream(in, null, opts);
            if (b == null) throw new Exception("Không mở được ảnh");return b;
        }
    }
    private void readRotated(Uri uri, int degrees, String fallbackText, boolean last) {
        Bitmap original = null, turned = null;
        try {
            original = decodeResized(uri);
            Matrix mat = new Matrix();mat.postRotate(degrees);
            turned = Bitmap.createBitmap(original, 0, 0, original.getWidth(), original.getHeight(), mat, true);
            if (turned != original) original.recycle();
            final Bitmap rotated = turned;
            recognizer.process(InputImage.fromBitmap(rotated, 0))
                .addOnSuccessListener(text -> {
                    String current = text.getText();
                    rotated.recycle();
                    if (hasIdAndText(current) || last || current.length() > fallbackText.length()) {
                        appendAndNext(current);
                    } else {
                        readRotated(uri, 270, fallbackText, true);
                    }
                }).addOnFailureListener(err -> {
                    rotated.recycle();
                    if (last) appendAndNext(fallbackText);
                    else readRotated(uri, 270, fallbackText, true);
                });
        } catch (Exception ex) {
            if (turned != null && !turned.isRecycled()) turned.recycle();
            else if (original != null && !original.isRecycled()) original.recycle();
            appendAndNext(fallbackText);
        }
    }
    private void appendAndNext(String recognized) {
        if (recognized != null && !recognized.isEmpty()) gathered.append(recognized).append('\n');
        imageIndex++;readNextImage();
    }
    private void sendProgress(String text) {
        try { JSONObject event = new JSONObject();event.put("message", text);dispatch("ktx-mlkit-progress", event); } catch (Exception ignored) { }
    }
    private void finishWith(String status, String message) {
        scanning = false;
        selectedImages.clear();
        try {
            JSONObject event = new JSONObject();event.put("status", status);event.put("message", message);
            event.put("rawText", gathered.toString());event.put("qrPayload", scannedQR);
            event.put("durationMs", SystemClock.elapsedRealtime() - scanStart);
            // The WebView receives only the text; images remain in the Android picker memory.
            dispatch("ktx-mlkit-complete", event);
        } catch (Exception ignored) { }
    }
    private void dispatch(String name, JSONObject data) {
        final String script = "window.dispatchEvent(new CustomEvent(" + JSONObject.quote(name)
            + ",{detail:JSON.parse(" + JSONObject.quote(data.toString()) + ")}));";
        runOnUiThread(() -> {if (web != null && isTrusted(Uri.parse(web.getUrl()))) web.evaluateJavascript(script, null);});
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_CAMERA && cameraRequest != null) {
            PermissionRequest req = cameraRequest;cameraRequest = null;
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED && isTrusted(req.getOrigin()))
                req.grant(new String[]{ PermissionRequest.RESOURCE_VIDEO_CAPTURE });
            else req.deny();
        }
    }
    @Override public void onBackPressed() {if (web != null && web.canGoBack()) web.goBack(); else super.onBackPressed();}
    @Override protected void onDestroy() {
        if (cameraRequest != null) cameraRequest.deny();
        if (webFileCallback != null) webFileCallback.onReceiveValue(null);
        if (recognizer != null) recognizer.close();
        if (barcodeScanner != null) barcodeScanner.close();
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
