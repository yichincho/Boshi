package tw.boshi.keyboard;

import android.app.Activity;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;

/** Targeting Android 15 draws screens behind the system bars; keep content clear of them and of the keyboard. */
final class ScreenInsets {
 private ScreenInsets(){}
 /** Call after setContentView(content). The screens are always light, so status bar icons must be dark. */
 static void apply(Activity activity,View content){
  if(Build.VERSION.SDK_INT<30)return; // older versions already reserve this space
  content.setOnApplyWindowInsetsListener((v,insets)->{
   android.graphics.Insets i=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
   v.setPadding(i.left,i.top,i.right,i.bottom);return insets;
  });
  content.requestApplyInsets();
  WindowInsetsController bars=activity.getWindow().getInsetsController();
  int dark=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
  if(bars!=null)bars.setSystemBarsAppearance(dark,dark);
 }
}
