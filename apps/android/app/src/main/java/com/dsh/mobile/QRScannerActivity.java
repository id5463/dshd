package com.dsh.mobile;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Handler;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.Button;
import android.widget.TextView;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.util.HashMap;
import java.util.Map;

/**
 * 内置二维码扫描器：使用相机预览 + zxing 解码，不依赖第三方 App。
 */
public class QRScannerActivity extends Activity
        implements SurfaceHolder.Callback, Camera.PictureCallback, Camera.AutoFocusCallback {

    private SurfaceView previewView;
    private TextView statusText;
    private Camera camera;
    private boolean scanning = true;
    private final Handler handler = new Handler();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_qr_scanner);

        previewView = findViewById(R.id.scanner_preview);
        statusText = findViewById(R.id.scanner_status);
        Button cancelBtn = findViewById(R.id.btn_cancel);

        previewView.getHolder().addCallback(this);
        cancelBtn.setOnClickListener(v -> finish());
    }

    // ===== SurfaceHolder.Callback =====

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        try {
            camera = Camera.open();
            camera.setPreviewDisplay(holder);

            // 竖屏方向修正（老 Camera API 默认横屏预览）
            camera.setDisplayOrientation(90);

            // 预览比例与屏幕匹配，避免畸变
            Camera.Parameters params = camera.getParameters();
            Camera.Size best = pickPreviewSize(params, previewView.getWidth(), previewView.getHeight());
            if (best != null) {
                params.setPreviewSize(best.width, best.height);
            }
            params.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            camera.setParameters(params);

            camera.startPreview();
            triggerScan();
        } catch (Exception e) {
            statusText.setText("无法打开相机: " + e.getMessage());
        }
    }

    /** 选一个和屏幕宽高比最接近的预览尺寸，避免画面拉伸 */
    private Camera.Size pickPreviewSize(Camera.Parameters params, int screenW, int screenH) {
        try {
            double target = (double) Math.max(screenW, screenH) / Math.min(screenW, screenH);
            Camera.Size best = null;
            double bestDiff = Double.MAX_VALUE;
            for (Camera.Size s : params.getSupportedPreviewSizes()) {
                double ratio = (double) Math.max(s.width, s.height) / Math.min(s.width, s.height);
                double diff = Math.abs(ratio - target);
                if (diff < bestDiff) { bestDiff = diff; best = s; }
            }
            return best;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        // 忽略：预览已启动
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        releaseCamera();
    }

    // ===== 扫码流程 =====

    private void triggerScan() {
        if (!scanning || camera == null) return;
        try {
            camera.autoFocus(this);
        } catch (Exception ignored) {
            takePictureNow();
        }
    }

    @Override
    public void onAutoFocus(boolean success, Camera cam) {
        takePictureNow();
    }

    private void takePictureNow() {
        if (!scanning || camera == null) return;
        try {
            camera.takePicture(null, null, this);
        } catch (Exception ignored) {
            handler.postDelayed(this::triggerScan, 1000);
        }
    }

    @Override
    public void onPictureTaken(byte[] data, Camera cam) {
        if (!scanning) return;
        String result = decode(data);
        if (result != null) {
            scanning = false;
            Intent intent = new Intent();
            intent.putExtra("SCAN_RESULT", result);
            setResult(RESULT_OK, intent);
            finish();
        } else {
            statusText.setText("未识别到二维码，重试…");
            try {
                camera.startPreview();
                handler.postDelayed(this::triggerScan, 1200);
            } catch (Exception ignored) {
            }
        }
    }

    /** 用 zxing 解码 JPEG 数据中的二维码（先旋转 90° 修正横屏传感器方向） */
    private String decode(byte[] jpegData) {
        try {
            Bitmap bitmap = BitmapFactory.decodeByteArray(jpegData, 0, jpegData.length);
            if (bitmap == null) return null;
            // 拍照 JPEG 是传感器方向（横屏），竖屏使用需旋转 90°
            try {
                android.graphics.Matrix matrix = new android.graphics.Matrix();
                matrix.postRotate(90);
                bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            } catch (Exception ignored) {
            }
            int w = bitmap.getWidth();
            int h = bitmap.getHeight();
            int[] pixels = new int[w * h];
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
            LuminanceSource source = new RGBLuminanceSource(w, h, pixels);
            BinaryBitmap binary = new BinaryBitmap(new HybridBinarizer(source));
            Map<DecodeHintType, Object> hints = new HashMap<>();
            hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
            Result result = new MultiFormatReader().decode(binary, hints);
            return result != null ? result.getText() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private void releaseCamera() {
        if (camera != null) {
            try { camera.stopPreview(); } catch (Exception ignored) {}
            try { camera.release(); } catch (Exception ignored) {}
            camera = null;
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        scanning = false;
        releaseCamera();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        scanning = false;
        releaseCamera();
    }
}