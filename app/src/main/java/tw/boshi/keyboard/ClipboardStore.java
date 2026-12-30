package tw.boshi.keyboard;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Manages clipboard text history and recent screenshots (from MediaStore and system ClipboardManager),
 * caching thumbnails and preparing ContentProvider URIs for InputConnection.commitContent().
 */
final class ClipboardStore {
 static final String PREF_ENABLED = "clipboard_enabled";
 static final String PREF_SCREENSHOTS = "clipboard_screenshots";
 static final String PREF_LAST_HANDLED_SHOT = "clipboard_last_handled_shot";
 static final int PERM_NONE = 0;
 static final int PERM_PARTIAL = 1;
 static final int PERM_FULL = 2;

 private static final int MAX_TEXT_ITEMS = 20;
 private static final int MAX_SCREENSHOTS = 8;
 private static final int MAX_CACHE_FILES = 12;
 private static final int MAX_COPY_BYTES = 25 * 1024 * 1024;
 private static final int MAX_TEXT_LENGTH = 4000;
 private static final int MEDIA_SCAN_LIMIT = 35;

 static final class Item {
  final String id;
  final boolean isImage;
  final String text;
  final Uri sourceUri;
  final String cachedFilename;
  final String mimeType;
  final String displayName;
  final long timestampMs;
  final long sizeBytes;

  Item(String id, boolean isImage, String text, Uri sourceUri, String cachedFilename,
       String mimeType, String displayName, long timestampMs, long sizeBytes) {
   this.id = id;
   this.isImage = isImage;
   this.text = text;
   this.sourceUri = sourceUri;
   this.cachedFilename = cachedFilename;
   this.mimeType = mimeType;
   this.displayName = displayName;
   this.timestampMs = timestampMs;
   this.sizeBytes = sizeBytes;
  }
 }

 static final class PreparedImage {
  final Uri contentUri;
  final String mimeType;
  final String label;

  PreparedImage(Uri contentUri, String mimeType, String label) {
   this.contentUri = contentUri;
   this.mimeType = mimeType;
   this.label = label;
  }
 }

 interface RefreshCallback { void onRefreshed(boolean sawPending); }
 interface PrepareCallback { void onPrepared(PreparedImage prepared, boolean unsupportedEditor); }
 interface ThumbnailCallback { void onThumbnail(Bitmap bitmap); }

 private final Object lock = new Object();
 private final List<Item> mediaScreenshots = new ArrayList<>();
 private final List<Item> clipImages = new ArrayList<>();
 private final List<Item> texts = new ArrayList<>();
 private final Set<String> dismissedIds = new HashSet<>();
 private final LruCache<String, Bitmap> thumbnails = new LruCache<>(16);
 private final ExecutorService io = Executors.newSingleThreadExecutor();
 private final Handler main = new Handler(Looper.getMainLooper());
 private long nextSeq = 1;

 static boolean isEnabled(Context context) {
  return context.getSharedPreferences("config", Context.MODE_PRIVATE).getBoolean(PREF_ENABLED, true);
 }

 static void setEnabled(Context context, boolean enabled) {
  context.getSharedPreferences("config", Context.MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, enabled).apply();
 }

 static boolean isScreenshotsEnabled(Context context) {
  return context.getSharedPreferences("config", Context.MODE_PRIVATE).getBoolean(PREF_SCREENSHOTS, true);
 }

 static void setScreenshotsEnabled(Context context, boolean enabled) {
  context.getSharedPreferences("config", Context.MODE_PRIVATE).edit().putBoolean(PREF_SCREENSHOTS, enabled).apply();
 }

 static String requiredMediaPermission() {
  return Build.VERSION.SDK_INT >= 33
   ? Manifest.permission.READ_MEDIA_IMAGES
   : Manifest.permission.READ_EXTERNAL_STORAGE;
 }

 static int mediaPermissionState(Context context) {
  if (Build.VERSION.SDK_INT >= 33) {
   if (context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED) {
    return PERM_FULL;
   }
   if (Build.VERSION.SDK_INT >= 34 &&
       context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED) {
    return PERM_PARTIAL;
   }
   return PERM_NONE;
  }
  return context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
   ? PERM_FULL : PERM_NONE;
 }

 static boolean hasAnyMediaPermission(Context context) {
  return mediaPermissionState(context) != PERM_NONE;
 }

 boolean isTopBarHandled(Context context, String id) {
  if (id == null || id.isEmpty()) return true;
  synchronized (lock) {
   if (dismissedIds.contains(id)) return true;
  }
  String last = context.getSharedPreferences("config", Context.MODE_PRIVATE).getString(PREF_LAST_HANDLED_SHOT, "");
  return id.equals(last);
 }

 void markTopBarHandled(Context context, String id) {
  if (id == null || id.isEmpty()) return;
  synchronized (lock) { dismissedIds.add(id); }
  context.getSharedPreferences("config", Context.MODE_PRIVATE).edit().putString(PREF_LAST_HANDLED_SHOT, id).apply();
 }

 List<Item> screenshots() {
  synchronized (lock) {
   List<Item> out = new ArrayList<>();
   Set<String> seenIds = new LinkedHashSet<>();
   for (Item item : mediaScreenshots) {
    if (seenIds.add(item.id)) out.add(item);
   }
   for (Item clip : clipImages) {
    if (seenIds.contains(clip.id) || isDuplicateOfMedia(clip, mediaScreenshots)) continue;
    seenIds.add(clip.id);
    out.add(clip);
   }
   out.sort((a, b) -> Long.compare(b.timestampMs, a.timestampMs));
   if (out.size() > MAX_SCREENSHOTS) return new ArrayList<>(out.subList(0, MAX_SCREENSHOTS));
   return out;
  }
 }

 List<Item> textItems() {
  synchronized (lock) { return new ArrayList<>(texts); }
 }

 Item latestTopBarScreenshot(Context context) {
  if (!isEnabled(context) || !isScreenshotsEnabled(context)) return null;
  List<Item> list = screenshots();
  if (list.isEmpty()) return null;
  Item newest = list.get(0);
  if (!ClipboardRules.isRecentSuggestion(newest.timestampMs, System.currentTimeMillis())) return null;
  if (isTopBarHandled(context, newest.id)) return null;
  return newest;
 }

 void deleteItem(Context context, Item item) {
  if (item == null) return;
  synchronized (lock) {
   if (item.isImage) {
    mediaScreenshots.removeIf(x -> x.id.equals(item.id));
    clipImages.removeIf(x -> x.id.equals(item.id));
    dismissedIds.add(item.id);
   } else {
    texts.removeIf(x -> x.id.equals(item.id));
   }
   thumbnails.remove(item.id);
  }
  if (item.cachedFilename != null) {
   File f = new File(ClipboardImageProvider.cacheDir(context), item.cachedFilename);
   if (f.exists()) f.delete();
  }
 }

 void clearAll(Context context) {
  synchronized (lock) {
   texts.clear();
   clipImages.clear();
   for (Item s : mediaScreenshots) dismissedIds.add(s.id);
   thumbnails.evictAll();
  }
  io.execute(() -> {
   File[] files = ClipboardImageProvider.cacheDir(context).listFiles();
   if (files != null) for (File f : files) f.delete();
  });
 }

 /** Reads the current system clipboard (text or image URI) while the IME is active. */
 void capturePrimaryClip(Context context, Runnable onImageCaptured) {
  if (!isEnabled(context)) return;
  ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
  if (cm == null) return;
  ClipData clip;
  try {
   if (!cm.hasPrimaryClip()) return;
   clip = cm.getPrimaryClip();
  } catch (RuntimeException e) {
   return;
  }
  if (clip == null || clip.getItemCount() == 0) return;
  ClipDescription desc = clip.getDescription();
  if (isSensitiveClip(desc)) return;
  long clipTime = desc != null && desc.getTimestamp() > 0 ? desc.getTimestamp() : System.currentTimeMillis();
  ClipData.Item first = clip.getItemAt(0);
  if (first == null) return;

  Uri uri = first.getUri();
  String uriMime = uri != null ? resolveClipImageMime(context, desc, uri) : null;
  if (uri != null && uriMime != null) {
   if (!isScreenshotsEnabled(context)) return;
   String mediaId = ClipboardRules.extractMediaStoreId(uri.toString());
   String itemId = !mediaId.isEmpty() ? "media:" + mediaId : "clip_img:" + Integer.toHexString((uri.toString() + ":" + clipTime).hashCode());
   synchronized (lock) {
    for (Item existing : clipImages) if (existing.id.equals(itemId)) return;
    for (Item existing : mediaScreenshots) if (existing.id.equals(itemId)) return;
   }
   Context appCtx = context.getApplicationContext();
   io.execute(() -> {
    String ext = ClipboardRules.extensionForMime(uriMime);
    String safeName = sanitizePrefix(itemId) + ext;
    File outFile = copyUriToCache(appCtx, uri, safeName);
    if (outFile == null) return;
    Item item = new Item(itemId, true, null, uri, safeName, uriMime, safeName, clipTime, outFile.length());
    synchronized (lock) {
     clipImages.removeIf(x -> x.id.equals(itemId));
     clipImages.add(0, item);
     while (clipImages.size() > MAX_SCREENSHOTS) clipImages.remove(clipImages.size() - 1);
    }
    pruneCacheDir(appCtx);
    if (onImageCaptured != null) main.post(onImageCaptured);
   });
   return;
  }

  CharSequence rawText = first.coerceToText(context);
  if (rawText == null) return;
  String raw = rawText.toString();
  if (raw.trim().isEmpty()) return;
  final String clipText = raw.length() > MAX_TEXT_LENGTH ? raw.substring(0, MAX_TEXT_LENGTH) : raw;
  synchronized (lock) {
   texts.removeIf(x -> clipText.equals(x.text));
   texts.add(0, new Item("txt:" + (nextSeq++), false, clipText, null, null, "text/plain", "", clipTime, clipText.length()));
   while (texts.size() > MAX_TEXT_ITEMS) texts.remove(texts.size() - 1);
  }
 }

 /** Scans MediaStore for recent screenshots off the main thread. */
 void refreshScreenshotsAsync(Context context, RefreshCallback callback) {
  Context appCtx = context.getApplicationContext();
  if (!isEnabled(appCtx) || !isScreenshotsEnabled(appCtx)) {
   synchronized (lock) { mediaScreenshots.clear(); }
   if (callback != null) main.post(() -> callback.onRefreshed(false));
   return;
  }
  if (!hasAnyMediaPermission(appCtx)) {
   synchronized (lock) { mediaScreenshots.clear(); }
   if (callback != null) main.post(() -> callback.onRefreshed(false));
   return;
  }
  io.execute(() -> {
   boolean sawPending = false;
   List<Item> found = new ArrayList<>();
   long now = System.currentTimeMillis();
   String[] cols = Build.VERSION.SDK_INT >= 29
    ? new String[]{
       MediaStore.Images.Media._ID,
       MediaStore.Images.Media.DISPLAY_NAME,
       MediaStore.Images.Media.MIME_TYPE,
       MediaStore.Images.Media.DATE_ADDED,
       MediaStore.Images.Media.DATE_MODIFIED,
       MediaStore.Images.Media.SIZE,
       MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
       MediaStore.Images.Media.RELATIVE_PATH,
       MediaStore.Images.Media.IS_PENDING
      }
    : new String[]{
       MediaStore.Images.Media._ID,
       MediaStore.Images.Media.DISPLAY_NAME,
       MediaStore.Images.Media.MIME_TYPE,
       MediaStore.Images.Media.DATE_ADDED,
       MediaStore.Images.Media.DATE_MODIFIED,
       MediaStore.Images.Media.SIZE,
       MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
       MediaStore.Images.Media.DATA
      };
   String sort = MediaStore.Images.Media.DATE_ADDED + " DESC, " + MediaStore.Images.Media._ID + " DESC";
   try (Cursor c = appCtx.getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cols, null, null, sort)) {
    if (c != null) {
     int iId = c.getColumnIndex(MediaStore.Images.Media._ID);
     int iName = c.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME);
     int iMime = c.getColumnIndex(MediaStore.Images.Media.MIME_TYPE);
     int iAdded = c.getColumnIndex(MediaStore.Images.Media.DATE_ADDED);
     int iMod = c.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED);
     int iSize = c.getColumnIndex(MediaStore.Images.Media.SIZE);
     int iBucket = c.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME);
     int iRel = Build.VERSION.SDK_INT >= 29 ? c.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH) : -1;
     int iPending = Build.VERSION.SDK_INT >= 29 ? c.getColumnIndex(MediaStore.Images.Media.IS_PENDING) : -1;
     int iData = Build.VERSION.SDK_INT < 29 ? c.getColumnIndex(MediaStore.Images.Media.DATA) : -1;
     int scanned = 0;
     while (c.moveToNext() && scanned < MEDIA_SCAN_LIMIT && found.size() < MAX_SCREENSHOTS) {
      scanned++;
      String bucket = iBucket >= 0 ? c.getString(iBucket) : null;
      String relPath = iRel >= 0 ? c.getString(iRel) : null;
      String dataPath = iData >= 0 ? c.getString(iData) : null;
      String name = iName >= 0 ? c.getString(iName) : null;
      if (!ClipboardRules.isScreenshot(bucket, relPath, dataPath, name)) continue;
      if (iPending >= 0 && c.getInt(iPending) != 0) {
       sawPending = true;
       continue;
      }
      long id = iId >= 0 ? c.getLong(iId) : 0;
      if (id <= 0) continue;
      long added = iAdded >= 0 ? toEpochMs(c.getLong(iAdded)) : 0;
      long mod = iMod >= 0 ? toEpochMs(c.getLong(iMod)) : 0;
      long timeMs = Math.max(added, mod);
      if (!ClipboardRules.isWithinPanelWindow(timeMs, now)) continue;
      long size = iSize >= 0 ? c.getLong(iSize) : 0;
      String mime = ClipboardRules.normalizeImageMime(iMime >= 0 ? c.getString(iMime) : null);
      if (mime.isEmpty() || !mime.startsWith("image/")) mime = "image/png";
      Uri uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
      found.add(new Item("media:" + id, true, null, uri, null, mime, name != null ? name : ("Screenshot_" + id), timeMs, size));
     }
    }
   } catch (RuntimeException ignored) {}
   synchronized (lock) {
    mediaScreenshots.clear();
    mediaScreenshots.addAll(found);
   }
   boolean pending = sawPending;
   if (callback != null) main.post(() -> callback.onRefreshed(pending));
  });
 }

 /** Prepares a ContentProvider URI with an editor-compatible MIME type for InputConnection.commitContent(). */
 void prepareCommitContentAsync(Context context, Item item, String[] editorMimeTypes, PrepareCallback callback) {
  Context appCtx = context.getApplicationContext();
  String targetMime = ClipboardRules.preferredCommitMime(item.mimeType, editorMimeTypes);
  if (targetMime == null) {
   main.post(() -> callback.onPrepared(null, true));
   return;
  }
  io.execute(() -> {
   PreparedImage prepared = prepareSync(appCtx, item, targetMime);
   main.post(() -> callback.onPrepared(prepared, false));
  });
 }

 private PreparedImage prepareSync(Context context, Item item, String targetMime) {
  String srcMime = ClipboardRules.normalizeImageMime(item.mimeType);
  if (srcMime.isEmpty() || !srcMime.startsWith("image/")) srcMime = "image/png";
  boolean needsTranscode = !targetMime.equals(srcMime);
  String filename = sanitizePrefix(item.id) + ClipboardRules.extensionForMime(targetMime);
  File dir = ClipboardImageProvider.cacheDir(context);
  File existing = item.cachedFilename != null ? new File(dir, item.cachedFilename) : new File(dir, filename);

  if (!needsTranscode && existing.isFile() && existing.length() > 0) {
   return new PreparedImage(ClipboardImageProvider.uriForFilename(existing.getName()), targetMime,
    item.displayName != null && !item.displayName.isEmpty() ? item.displayName : "螢幕截圖");
  }

  File targetFile;
  if (!needsTranscode) {
   targetFile = copyUriToCache(context, item.sourceUri, filename);
  } else {
   targetFile = transcodeToCache(context, item, filename, targetMime);
  }
  if (targetFile == null || !targetFile.isFile() || targetFile.length() == 0) return null;
  pruneCacheDir(context);
  return new PreparedImage(ClipboardImageProvider.uriForFilename(targetFile.getName()), targetMime,
   item.displayName != null && !item.displayName.isEmpty() ? item.displayName : "螢幕截圖");
 }

 void loadThumbnailAsync(Context context, Item item, int targetPx, ThumbnailCallback callback) {
  if (item == null || !item.isImage) return;
  String cacheKey = item.id + "@" + targetPx;
  Bitmap cached = thumbnails.get(cacheKey);
  if (cached != null && !cached.isRecycled()) {
   callback.onThumbnail(cached);
   return;
  }
  Context appCtx = context.getApplicationContext();
  io.execute(() -> {
   Bitmap bmp = decodeThumbnail(appCtx, item, targetPx);
   if (bmp != null) thumbnails.put(cacheKey, bmp);
   main.post(() -> callback.onThumbnail(bmp));
  });
 }

 private Bitmap decodeThumbnail(Context context, Item item, int targetPx) {
  if (item.cachedFilename != null) {
   File file = new File(ClipboardImageProvider.cacheDir(context), item.cachedFilename);
   if (file.isFile()) return decodeSampledFile(file, targetPx);
  }
  if (item.sourceUri == null) return null;
  if (Build.VERSION.SDK_INT >= 29) {
   try {
    Bitmap thumb = context.getContentResolver().loadThumbnail(item.sourceUri, new Size(targetPx, targetPx), null);
    if (thumb != null) return thumb;
   } catch (IOException | RuntimeException ignored) {}
  }
  return decodeSampledUri(context.getContentResolver(), item.sourceUri, targetPx);
 }

 private static Bitmap decodeSampledFile(File file, int targetPx) {
  BitmapFactory.Options opts = new BitmapFactory.Options();
  opts.inJustDecodeBounds = true;
  BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
  opts.inSampleSize = computeSampleSize(opts.outWidth, opts.outHeight, targetPx);
  opts.inJustDecodeBounds = false;
  return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
 }

 private static Bitmap decodeSampledUri(ContentResolver cr, Uri uri, int targetPx) {
  BitmapFactory.Options opts = new BitmapFactory.Options();
  opts.inJustDecodeBounds = true;
  try (InputStream is = cr.openInputStream(uri)) {
   if (is == null) return null;
   BitmapFactory.decodeStream(is, null, opts);
  } catch (IOException | RuntimeException e) {
   return null;
  }
  opts.inSampleSize = computeSampleSize(opts.outWidth, opts.outHeight, targetPx);
  opts.inJustDecodeBounds = false;
  try (InputStream is = cr.openInputStream(uri)) {
   if (is == null) return null;
   return BitmapFactory.decodeStream(is, null, opts);
  } catch (IOException | RuntimeException e) {
   return null;
  }
 }

 private static int computeSampleSize(int width, int height, int targetPx) {
  int sample = 1;
  if (width <= 0 || height <= 0 || targetPx <= 0) return 1;
  while ((width / (sample * 2)) >= targetPx && (height / (sample * 2)) >= targetPx) sample *= 2;
  return sample;
 }

 private static File copyUriToCache(Context context, Uri sourceUri, String filename) {
  if (sourceUri == null || !ClipboardRules.isSafeCacheName(filename)) return null;
  File dir = ClipboardImageProvider.cacheDir(context);
  File dst = new File(dir, filename);
  File tmp = new File(dir, filename + ".tmp");
  try (InputStream in = context.getContentResolver().openInputStream(sourceUri);
       FileOutputStream out = new FileOutputStream(tmp)) {
   if (in == null) { tmp.delete(); return null; }
   byte[] buf = new byte[16384];
   int total = 0, n;
   while ((n = in.read(buf)) >= 0) {
    total += n;
    if (total > MAX_COPY_BYTES) { tmp.delete(); return null; }
    out.write(buf, 0, n);
   }
   out.flush();
  } catch (IOException | RuntimeException e) {
   tmp.delete();
   return null;
  }
  if (dst.exists()) dst.delete();
  if (!tmp.renameTo(dst)) { tmp.delete(); return null; }
  return dst;
 }

 private static File transcodeToCache(Context context, Item item, String filename, String targetMime) {
  if (!ClipboardRules.isSafeCacheName(filename)) return null;
  Bitmap bmp = null;
  if (item.cachedFilename != null) {
   File f = new File(ClipboardImageProvider.cacheDir(context), item.cachedFilename);
   if (f.isFile()) bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
  }
  if (bmp == null && item.sourceUri != null) {
   try (InputStream in = context.getContentResolver().openInputStream(item.sourceUri)) {
    if (in != null) bmp = BitmapFactory.decodeStream(in);
   } catch (IOException | RuntimeException ignored) {}
  }
  if (bmp == null) return null;
  File dir = ClipboardImageProvider.cacheDir(context);
  File dst = new File(dir, filename);
  File tmp = new File(dir, filename + ".tmp");
  try (FileOutputStream out = new FileOutputStream(tmp)) {
   Bitmap.CompressFormat fmt = "image/jpeg".equals(targetMime) ? Bitmap.CompressFormat.JPEG : Bitmap.CompressFormat.PNG;
   int quality = "image/jpeg".equals(targetMime) ? 92 : 100;
   if (!bmp.compress(fmt, quality, out)) { tmp.delete(); return null; }
   out.flush();
  } catch (IOException | RuntimeException e) {
   tmp.delete();
   return null;
  } finally {
   bmp.recycle();
  }
  if (dst.exists()) dst.delete();
  if (!tmp.renameTo(dst)) { tmp.delete(); return null; }
  return dst;
 }

 private static void pruneCacheDir(Context context) {
  File[] files = ClipboardImageProvider.cacheDir(context).listFiles();
  if (files == null || files.length <= MAX_CACHE_FILES) return;
  Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
  for (int i = MAX_CACHE_FILES; i < files.length; i++) files[i].delete();
 }

 private static boolean isDuplicateOfMedia(Item clip, List<Item> media) {
  for (Item m : media) {
   if (Math.abs(m.timestampMs - clip.timestampMs) <= 10_000L &&
       (m.sizeBytes <= 0 || clip.sizeBytes <= 0 || m.sizeBytes == clip.sizeBytes)) {
    return true;
   }
  }
  return false;
 }

 private static boolean isSensitiveClip(ClipDescription desc) {
  if (desc == null || Build.VERSION.SDK_INT < 33) return false;
  PersistableBundle extras = desc.getExtras();
  return extras != null && extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false);
 }

 private static String resolveClipImageMime(Context context, ClipDescription desc, Uri uri) {
  if (desc != null) {
   for (int i = 0; i < desc.getMimeTypeCount(); i++) {
    String m = ClipboardRules.normalizeImageMime(desc.getMimeType(i));
    if (m.startsWith("image/") && !m.equals("image/*")) return m;
   }
   if (desc.hasMimeType("image/*")) {
    String t = ClipboardRules.normalizeImageMime(context.getContentResolver().getType(uri));
    return t.startsWith("image/") ? t : "image/png";
   }
  }
  String resolved = ClipboardRules.normalizeImageMime(context.getContentResolver().getType(uri));
  return resolved.startsWith("image/") ? resolved : null;
 }

 private static String sanitizePrefix(String id) {
  StringBuilder sb = new StringBuilder("shot_");
  for (int i = 0; i < id.length() && sb.length() < 48; i++) {
   char c = id.charAt(i);
   if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '-') sb.append(c);
   else sb.append('_');
  }
  return sb.toString();
 }

 private static long toEpochMs(long value) {
  if (value <= 0) return 0;
  return value > 10_000_000_000L ? value : value * 1000L;
 }

 void shutdown() {
  io.shutdownNow();
 }
}
