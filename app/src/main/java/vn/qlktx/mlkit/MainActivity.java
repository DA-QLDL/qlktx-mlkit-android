package vn.qlktx.mlkit;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.provider.MediaStore;
import android.content.ClipData;
import java.io.File;
import java.io.IOException;
import androidx.core.content.FileProvider;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import androidx.exifinterface.media.ExifInterface;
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
import org.json.JSONArray;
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
    private static final int REQUEST_CCCD_CAPTURE = 817;
    private static final int REQUEST_STILL_CAMERA_PERMISSION = 818;
    private static final int MAX_OCR_SIDE = 1500;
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
    private final List<String> recognizedPages = new ArrayList<>();
    private int imageIndex;
    private int captureTotal = 0;
    private Uri pendingCaptureUri;
    private File pendingCaptureFile;
    private final List<File> capturedFiles = new ArrayList<>();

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
        if (scanning || pendingCaptureUri != null) return;
        new AlertDialog.Builder(this)
            .setTitle("Đọc CCCD bằng Google ML Kit")
            .setItems(new String[]{"Chụp mặt trước", "Chụp cả mặt trước và mặt sau", "Chọn ảnh từ thư viện"}, (dialog, which) -> {
                if (which == 2) openGallery();
                else {
                    selectedImages.clear();
                    clearCapturedFiles();
                    captureTotal = which == 0 ? 1 : 2;
                    launchCapture();
                }
            })
            .setNegativeButton("Hủy", (dialog, which) -> { })
            .show();
    }

    private void openGallery() {
        Intent picker = new Intent(Intent.ACTION_GET_CONTENT);
        picker.setType("image/*");
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(Intent.createChooser(picker, "Chọn 1–2 ảnh CCCD"), REQUEST_MLKIT); }
        catch (Exception e) { sendProgress("Không mở được thư viện ảnh."); }
    }

    private void launchCapture() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQUEST_STILL_CAMERA_PERMISSION);
            return;
        }
        try {
            File folder = new File(getCacheDir(), "cccd_capture");
            if (!folder.exists() && !folder.mkdirs()) throw new IOException("Không tạo được thư mục ảnh tạm");
            pendingCaptureFile = File.createTempFile("cccd_", ".jpg", folder);
            pendingCaptureUri = FileProvider.getUriForFile(this, getPackageName() + ".cccdfileprovider", pendingCaptureFile);
            Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            camera.putExtra(MediaStore.EXTRA_OUTPUT, pendingCaptureUri);
            camera.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            camera.setClipData(ClipData.newUri(getContentResolver(), "CCCD", pendingCaptureUri));
            startActivityForResult(camera, REQUEST_CCCD_CAPTURE);
        } catch (Exception e) {
            if (pendingCaptureFile != null) pendingCaptureFile.delete();
            pendingCaptureFile = null; pendingCaptureUri = null;
            captureTotal = 0;
            clearCapturedFiles();
            selectedImages.clear();
            sendProgress("Không mở được máy ảnh. Kiểm tra ứng dụng Camera trên điện thoại.");
        }
    }

    private void beginOCR() {
        if (selectedImages.isEmpty()) { sendProgress("Chưa chọn hoặc chụp ảnh CCCD."); return; }
        scanning = true;
        scanStart = SystemClock.elapsedRealtime();
        imageIndex = 0;
        gathered.setLength(0);
        recognizedPages.clear();
        scannedQR = "";
        sendProgress("ML Kit đang đọc ảnh ngay trên điện thoại…");
        readNextImage();
    }

    private void clearCapturedFiles() {
        for (File f : capturedFiles) { if (f != null) f.delete(); }
        capturedFiles.clear();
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
        if (requestCode == REQUEST_CCCD_CAPTURE) {
            Uri capturedUri = pendingCaptureUri;
            File capturedFile = pendingCaptureFile;
            pendingCaptureUri = null;
            pendingCaptureFile = null;
            if (resultCode != RESULT_OK || capturedFile == null || !capturedFile.isFile() || capturedFile.length() == 0) {
                if (capturedFile != null) capturedFile.delete();
                selectedImages.clear();
                clearCapturedFiles();
                captureTotal = 0;
                sendProgress("Đã hủy chụp ảnh CCCD.");
                return;
            }
            selectedImages.add(capturedUri);
            capturedFiles.add(capturedFile);
            if (selectedImages.size() < captureTotal) {
                new AlertDialog.Builder(this)
                    .setTitle("Chụp mặt sau CCCD")
                    .setMessage("Đã chụp mặt trước. Chụp mặt sau để đọc cả hai mặt cùng một thẻ.")
                    .setPositiveButton("Chụp mặt sau", (dialog, which) -> launchCapture())
                    .setNegativeButton("Chỉ đọc mặt trước", (dialog, which) -> { captureTotal = 0; beginOCR(); })
                    .show();
            } else { captureTotal = 0; beginOCR(); }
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
        beginOCR();
    }

    // P22: Decode once, correct EXIF orientation once, reuse the same scaled bitmap for QR and OCR.
    // A second OCR orientation is attempted ONLY when a portrait photo contains no ID.
    private void readNextImage() {
        if (imageIndex >= selectedImages.size()) {
            finishWith("ok", "Đã xử lý " + selectedImages.size() + " ảnh."); return;
        }
        final Uri uri = selectedImages.get(imageIndex);
        sendProgress(String.format(Locale.US, "Đang xử lý ảnh %d/%d…", imageIndex + 1, selectedImages.size()));
        final Bitmap bitmap;
        try { bitmap = decodeResized(uri); }
        catch (Exception e) { appendAndNext(""); return; }
        final InputImage input = InputImage.fromBitmap(bitmap, 0);
        // Barcode scan first. If a valid VN ID QR is present, OCR is unnecessary.
        barcodeScanner.process(input).addOnSuccessListener(codes -> {
            for (Barcode code : codes) {
                final String value = code.getRawValue();
                if (value != null && value.matches("(?s)^\\d{12}\\|.*")
                    && value.split("\\|", -1).length >= 6) {
                    scannedQR = value;
                    bitmap.recycle();
                    finishWith("ok", "Đã đọc QR CCCD ngay trên thiết bị.");
                    return;
                }
            }
            runTextOCR(bitmap);
        }).addOnFailureListener(e -> runTextOCR(bitmap));
    }

    private void runTextOCR(Bitmap bitmap) {
        sendProgress("Đang đọc chữ CCCD bằng ML Kit…");
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener(result -> {
                final String raw = result.getText();
                // Portrait captures can contain a sideways photocopy. Try ONE rotation,
                // but only if the first OCR has no 12-digit identifier.
                boolean sideways = bitmap.getHeight() > bitmap.getWidth() * 1.18f;
                if (sideways && (!hasId(raw) || !hasCardNameLabel(raw))) {
                    runRotatedOCR(bitmap, raw);
                } else {
                    bitmap.recycle();
                    appendAndNext(raw);
                }
            })
            .addOnFailureListener(e -> { bitmap.recycle(); appendAndNext(""); });
    }

    private boolean hasCardNameLabel(String raw) {
        if (raw == null) return false;
        String s = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFD)
            .replaceAll("\\p{M}", "").toUpperCase(Locale.ROOT).replace('Đ','D');
        return s.contains("FULL NAME") || s.contains("HO VA TEN") || s.contains("CHU DEM VA TEN");
    }

    private boolean hasId(String raw) {
        return raw != null && ID12.matcher(raw).find();
    }

    private int ocrScore(String raw) {
        if (raw == null) return 0;
        int score = Math.min(50, raw.length()/15);
        if (hasId(raw)) score += 90;
        if (hasCardNameLabel(raw)) score += 65;
        if (raw.matches("(?s).*\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{4}.*")) score += 20;
        return score;
    }

    private void runRotatedOCR(Bitmap bitmap, String fallback) {
        // Only photos suspected sideways arrive here. Try both directions and
        // retain the orientation with the most recognizable identity labels.
        scanRotation(bitmap, fallback, 90, 0);
    }

    private void scanRotation(Bitmap original, String best, int angle, int attempt) {
        Bitmap rotated;
        try {
            Matrix m = new Matrix(); m.postRotate(angle);
            rotated = Bitmap.createBitmap(original, 0, 0, original.getWidth(), original.getHeight(), m, true);
        } catch (Exception ex) {
            original.recycle();appendAndNext(best);return;
        }
        sendProgress("Đang kiểm tra chiều chữ của CCCD…");
        recognizer.process(InputImage.fromBitmap(rotated,0))
          .addOnSuccessListener(res -> {
            String found=res.getText();rotated.recycle();
            String winner=ocrScore(found)>ocrScore(best)?found:best;
            if(attempt==0 && !hasCardNameLabel(winner) && original.getHeight()>original.getWidth()*1.18f){
                scanRotation(original,winner,270,1);
            }else{original.recycle();appendAndNext(winner);}
          })
          .addOnFailureListener(e -> {
            rotated.recycle();
            if(attempt==0)scanRotation(original,best,270,1);
            else{original.recycle();appendAndNext(best);}
          });
    }

    private Bitmap decodeResized(Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new Exception("Ảnh không hợp lệ");
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / sample > MAX_OCR_SIDE * 1.7f) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        Bitmap decoded;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            decoded = BitmapFactory.decodeStream(in, null, opts);
        }
        if (decoded == null) throw new Exception("Không đọc được ảnh");
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            orientation = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (Exception ignored) { }
        int angle = orientation == ExifInterface.ORIENTATION_ROTATE_90 ? 90
            : orientation == ExifInterface.ORIENTATION_ROTATE_180 ? 180
            : orientation == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
        if (angle != 0) {
            Matrix m = new Matrix(); m.postRotate(angle);
            Bitmap turned = Bitmap.createBitmap(decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), m, true);
            if (turned != decoded) decoded.recycle();
            decoded = turned;
        }
        int maxSide = Math.max(decoded.getWidth(), decoded.getHeight());
        if (maxSide > MAX_OCR_SIDE) {
            float ratio = (float) MAX_OCR_SIDE / maxSide;
            Bitmap scaled = Bitmap.createScaledBitmap(decoded,
                Math.max(1, Math.round(decoded.getWidth() * ratio)),
                Math.max(1, Math.round(decoded.getHeight() * ratio)), true);
            if (scaled != decoded) decoded.recycle();
            decoded = scaled;
        }
        return decoded;
    }

    private void appendAndNext(String recognized) {
        recognizedPages.add(recognized == null ? "" : recognized);
        if (recognized != null && !recognized.isEmpty()) gathered.append(recognized).append('\n');
        imageIndex++;readNextImage();
    }
    private void sendProgress(String text) {
        try { JSONObject event = new JSONObject();event.put("message", text);dispatch("ktx-mlkit-progress", event); } catch (Exception ignored) { }
    }
    private void finishWith(String status, String message) {
        scanning = false;
        selectedImages.clear();
        clearCapturedFiles();
        try {
            JSONObject event = new JSONObject();event.put("status", status);event.put("message", message);
            event.put("rawText", gathered.toString());event.put("qrPayload", scannedQR);
            JSONArray pageArray=new JSONArray();for(String p:recognizedPages)pageArray.put(p);
            event.put("ocrPages",pageArray);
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
        if (requestCode == REQUEST_STILL_CAMERA_PERMISSION) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) launchCapture();
            else {
                selectedImages.clear(); clearCapturedFiles(); captureTotal = 0;
                sendProgress("Cần cho phép dùng Camera để chụp CCCD.");
            }
            return;
        }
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
        if (pendingCaptureFile != null) pendingCaptureFile.delete();
        clearCapturedFiles();
        if (webFileCallback != null) webFileCallback.onReceiveValue(null);
        if (recognizer != null) recognizer.close();
        if (barcodeScanner != null) barcodeScanner.close();
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
