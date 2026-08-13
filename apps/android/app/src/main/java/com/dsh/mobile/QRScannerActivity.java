package com.dsh.mobile;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

/**
 * QR 码扫描器 - 使用设备上已安装的扫码应用
 * 支持: 微信、支付宝、Google Lens、条码扫描器等
 */
public class QRScannerActivity extends Activity {

    private static final int REQUEST_CODE_SCAN = 0x01;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 尝试多种方式打开扫码
        if (!tryZxingIntent()) {
            if (!tryMarketScanner()) {
                Toast.makeText(this, "请安装条码扫描器或手动输入连接码", Toast.LENGTH_LONG).show();
                finish();
            }
        }
    }

    /** 方法1: zxing 标准协议 (支持 Barcode Scanner、二维码扫描器等) */
    private boolean tryZxingIntent() {
        Intent intent = new Intent("com.google.zxing.client.android.SCAN");
        intent.putExtra("SCAN_MODE", "QR_CODE_MODE");
        intent.putExtra("RESULT_TYPE", "TEXT");
        if (intent.resolveActivity(getPackageManager()) != null) {
            startActivityForResult(intent, REQUEST_CODE_SCAN);
            return true;
        }
        return false;
    }

    /** 方法2: 打开应用市场搜索条码扫描器 */
    private boolean tryMarketScanner() {
        try {
            Intent market = new Intent(Intent.ACTION_VIEW,
                Uri.parse("market://details?id=com.google.zxing.client.android"));
            market.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(market);
            Toast.makeText(this, "请安装 Barcode Scanner，然后重试扫码", Toast.LENGTH_LONG).show();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQUEST_CODE_SCAN) {
            if (resultCode == RESULT_OK && data != null) {
                String result = data.getStringExtra("SCAN_RESULT");
                if (result != null) {
                    Intent resultIntent = new Intent();
                    resultIntent.putExtra("SCAN_RESULT", result);
                    setResult(RESULT_OK, resultIntent);
                }
            }
            finish();
        }
    }
}