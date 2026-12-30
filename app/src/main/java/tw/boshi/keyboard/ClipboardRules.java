package tw.boshi.keyboard;

import java.util.Locale;

/** Pure rules for screenshot detection, image MIME matching, cache filename validation, and recency. */
final class ClipboardRules {
 static final long TOP_BAR_SUGGESTION_WINDOW_MS = 5 * 60 * 1000L;
 static final long PANEL_SCREENSHOT_WINDOW_MS = 24 * 60 * 60 * 1000L;
 static final long FUTURE_SKEW_MS = 60 * 1000L;

 private ClipboardRules() {}

 /** Recognizes screenshots across Android OEMs (Pixel, Samsung, Xiaomi, Sony, etc.). */
 static boolean isScreenshot(String bucket, String relativePath, String dataPath, String displayName) {
  String b = lower(bucket);
  if (b.equals("screenshots") || b.equals("screenshot") || b.contains("螢幕截圖") || b.contains("截圖")) return true;
  String rel = lower(relativePath);
  if (rel.contains("screenshot") || rel.contains("螢幕截圖")) return true;
  String data = lower(dataPath);
  if (data.contains("/screenshot") || data.contains("/螢幕截圖")) return true;
  String name = lower(displayName);
  return name.startsWith("screenshot") || name.startsWith("screen_shot") || name.startsWith("螢幕截圖");
 }

 /** True when an editor advertises acceptance of at least one image MIME type. */
 static boolean acceptsImages(String[] editorMimeTypes) {
  if (editorMimeTypes == null || editorMimeTypes.length == 0) return false;
  for (String pattern : editorMimeTypes) {
   String p = baseMime(pattern);
   if (p.equals("*/*") || p.equals("image/*") || p.startsWith("image/")) return true;
  }
  return false;
 }

 /** Matches a concrete MIME type against an EditorInfo pattern such as image/* or image/png. */
 static boolean matchesMimeType(String mimeType, String pattern) {
  String m = normalizeImageMime(mimeType);
  String p = baseMime(pattern);
  if (m.isEmpty() || p.isEmpty()) return false;
  if (p.equals("*/*")) return true;
  int slash = p.indexOf('/');
  if (slash <= 0 || slash == p.length() - 1) return false;
  String pType = p.substring(0, slash), pSub = p.substring(slash + 1);
  int mSlash = m.indexOf('/');
  if (mSlash <= 0 || mSlash == m.length() - 1) return false;
  String mType = m.substring(0, mSlash), mSub = m.substring(mSlash + 1);
  return pType.equals(mType) && (pSub.equals("*") || pSub.equals(mSub));
 }

 /**
  * Chooses the MIME type to send via InputConnection.commitContent.
  * Keeps the original MIME when accepted; falls back to image/png or image/jpeg when transcoding helps;
  * returns null if the editor explicitly lists MIME types and rejects all images.
  */
 static String preferredCommitMime(String sourceMime, String[] editorMimeTypes) {
  String src = normalizeImageMime(sourceMime);
  if (src.isEmpty() || !src.startsWith("image/")) src = "image/png";
  if (editorMimeTypes == null || editorMimeTypes.length == 0) return src;
  for (String pattern : editorMimeTypes) {
   if (matchesMimeType(src, pattern)) return src;
  }
  for (String fallback : new String[]{"image/png", "image/jpeg"}) {
   for (String pattern : editorMimeTypes) {
    if (matchesMimeType(fallback, pattern)) return fallback;
   }
  }
  return null;
 }

 static String normalizeImageMime(String mime) {
  String m = baseMime(mime);
  if (m.equals("image/jpg")) return "image/jpeg";
  return m;
 }

 static String extensionForMime(String mime) {
  String m = normalizeImageMime(mime);
  if (m.equals("image/jpeg")) return ".jpg";
  if (m.equals("image/webp")) return ".webp";
  if (m.equals("image/gif")) return ".gif";
  return ".png";
 }

 static String mimeForFilename(String filename) {
  String f = lower(filename);
  if (f.endsWith(".jpg") || f.endsWith(".jpeg")) return "image/jpeg";
  if (f.endsWith(".webp")) return "image/webp";
  if (f.endsWith(".gif")) return "image/gif";
  if (f.endsWith(".png")) return "image/png";
  return "application/octet-stream";
 }

 /** Strictly allows single-segment cache image names without path traversal. */
 static boolean isSafeCacheName(String name) {
  if (name == null || name.isEmpty() || name.length() > 128) return false;
  if (name.contains("..") || name.contains("/") || name.contains("\\")) return false;
  for (int i = 0; i < name.length(); i++) {
   char c = name.charAt(i);
   boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-';
   if (!ok) return false;
  }
  String f = name.toLowerCase(Locale.ROOT);
  return f.endsWith(".png") || f.endsWith(".jpg") || f.endsWith(".jpeg") || f.endsWith(".webp") || f.endsWith(".gif");
 }

 /** True when a screenshot is fresh enough to surface automatically on the keyboard top bar. */
 static boolean isRecentSuggestion(long itemTimeMs, long nowMs) {
  if (itemTimeMs <= 0) return false;
  long age = nowMs - itemTimeMs;
  return age >= -FUTURE_SKEW_MS && age <= TOP_BAR_SUGGESTION_WINDOW_MS;
 }

 /** True when a screenshot is within the clipboard panel retention window. */
 static boolean isWithinPanelWindow(long itemTimeMs, long nowMs) {
  if (itemTimeMs <= 0) return false;
  long age = nowMs - itemTimeMs;
  return age >= -FUTURE_SKEW_MS && age <= PANEL_SCREENSHOT_WINDOW_MS;
 }

 static String relativeTimeLabel(long itemTimeMs, long nowMs) {
  long age = Math.max(0L, nowMs - itemTimeMs);
  long minutes = age / 60000L;
  if (minutes < 1) return "剛剛";
  if (minutes < 60) return minutes + " 分鐘前";
  long hours = minutes / 60;
  if (hours < 24) return hours + " 小時前";
  return "較早";
 }

 /** Extracts a numeric MediaStore ID when a URI ends with /images/media/<id>, or empty string. */
 static String extractMediaStoreId(String uriString) {
  if (uriString == null || !uriString.startsWith("content://media/")) return "";
  int slash = uriString.lastIndexOf('/');
  if (slash < 0 || slash == uriString.length() - 1) return "";
  String tail = uriString.substring(slash + 1);
  int q = tail.indexOf('?');
  if (q >= 0) tail = tail.substring(0, q);
  if (tail.isEmpty()) return "";
  for (int i = 0; i < tail.length(); i++) {
   char c = tail.charAt(i);
   if (c < '0' || c > '9') return "";
  }
  return tail;
 }

 private static String baseMime(String mime) {
  if (mime == null) return "";
  int semi = mime.indexOf(';');
  String s = semi >= 0 ? mime.substring(0, semi) : mime;
  return s.trim().toLowerCase(Locale.ROOT);
 }

 private static String lower(String s) {
  return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
 }
}
