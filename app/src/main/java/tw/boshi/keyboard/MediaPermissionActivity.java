package tw.boshi.keyboard;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.TextView;
import android.widget.Toast;

/** A short permission handoff from the IME or settings to allow reading recent screenshots. */
public class MediaPermissionActivity extends Activity {
 private static final String PREF_ASKED_MEDIA = "asked_media_perm";

 @Override public void onCreate(Bundle state) {
  super.onCreate(state);
  TextView info = new TextView(this);
  info.setText("Boshi 剪貼簿需要讀取相片權限，才能自動顯示最近的螢幕截圖供一鍵貼上。建議選擇「全部允許」，新截圖才會自動出現。");
  info.setPadding(32, 32, 32, 32);
  setContentView(info);

  if (ClipboardStore.mediaPermissionState(this) == ClipboardStore.PERM_FULL) {
   Toast.makeText(this, "已允許讀取螢幕截圖", Toast.LENGTH_SHORT).show();
   finish();
   return;
  }

  if (state == null) {
   String perm = ClipboardStore.requiredMediaPermission();
   SharedPreferences p = getSharedPreferences("config", MODE_PRIVATE);
   boolean askedBefore = p.getBoolean(PREF_ASKED_MEDIA, false);
   boolean partial = ClipboardStore.mediaPermissionState(this) == ClipboardStore.PERM_PARTIAL;
   // On Android 14+, partial access can re-prompt; only jump to app settings when permanently denied.
   if (askedBefore && !partial && !shouldShowRequestPermissionRationale(perm)) {
    openAppSettings();
    return;
   }
   p.edit().putBoolean(PREF_ASKED_MEDIA, true).apply();
   requestPermissions(new String[]{perm}, 1);
  }
 }

 @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
  super.onRequestPermissionsResult(request, permissions, grants);
  if (request != 1) return;
  int state = ClipboardStore.mediaPermissionState(this);
  if (state == ClipboardStore.PERM_FULL) {
   Toast.makeText(this, "已允許讀取螢幕截圖，回到輸入框即可在鍵盤上方點一下貼上", Toast.LENGTH_LONG).show();
  } else if (state == ClipboardStore.PERM_PARTIAL) {
   Toast.makeText(this, "目前僅允許部分相片，新截圖可能無法自動出現；建議改為「全部允許」", Toast.LENGTH_LONG).show();
  } else {
   Toast.makeText(this, "尚未允許相片權限，可到 Boshi 應用程式權限 → 相片和影片選擇「全部允許」", Toast.LENGTH_LONG).show();
  }
  finish();
 }

 private void openAppSettings() {
  Toast.makeText(this, "請到「權限 → 相片和影片」選擇「全部允許」", Toast.LENGTH_LONG).show();
  try {
   startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
  } catch (RuntimeException ignored) {}
  finish();
 }
}
