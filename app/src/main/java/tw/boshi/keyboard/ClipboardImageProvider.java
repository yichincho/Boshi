package tw.boshi.keyboard;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;

/**
 * Private read-only ContentProvider serving cached clipboard/screenshot images to target apps
 * via InputConnection.commitContent with temporary URI read permission grants.
 */
public class ClipboardImageProvider extends ContentProvider {
 static final String AUTHORITY = "tw.boshi.keyboard.clipboard";
 static final String CACHE_SUBDIR = "clipboard_images";

 static File cacheDir(Context context) {
  File dir = new File(context.getCacheDir(), CACHE_SUBDIR);
  if (!dir.exists()) dir.mkdirs();
  return dir;
 }

 static Uri uriForFilename(String filename) {
  return Uri.parse("content://" + AUTHORITY + "/" + Uri.encode(filename));
 }

 @Override public boolean onCreate() { return true; }

 private File resolveFile(Uri uri) throws FileNotFoundException {
  Context context = getContext();
  if (context == null || uri == null) throw new FileNotFoundException("Missing context or URI");
  List<String> segments = uri.getPathSegments();
  if (segments == null || segments.size() != 1) throw new FileNotFoundException("Invalid URI path");
  String name = segments.get(0);
  if (!ClipboardRules.isSafeCacheName(name)) throw new SecurityException("Unsafe clipboard filename");
  File dir = cacheDir(context);
  File file = new File(dir, name);
  try {
   String dirPath = dir.getCanonicalPath() + File.separator;
   String filePath = file.getCanonicalPath();
   if (!filePath.startsWith(dirPath)) throw new SecurityException("Path escapes cache directory");
  } catch (IOException e) {
   throw new FileNotFoundException("Cannot resolve clipboard file");
  }
  if (!file.isFile()) throw new FileNotFoundException("Clipboard image not found");
  return file;
 }

 @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
  if (mode == null || !"r".equals(mode)) throw new SecurityException("Read-only provider");
  return ParcelFileDescriptor.open(resolveFile(uri), ParcelFileDescriptor.MODE_READ_ONLY);
 }

 @Override public String getType(Uri uri) {
  if (uri == null) return null;
  List<String> segments = uri.getPathSegments();
  if (segments == null || segments.size() != 1) return null;
  String name = segments.get(0);
  return ClipboardRules.isSafeCacheName(name) ? ClipboardRules.mimeForFilename(name) : null;
 }

 @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
  File file;
  try {
   file = resolveFile(uri);
  } catch (FileNotFoundException | SecurityException e) {
   return new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
  }
  String[] cols = (projection != null && projection.length > 0)
   ? projection
   : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
  MatrixCursor cursor = new MatrixCursor(cols, 1);
  Object[] row = new Object[cols.length];
  for (int i = 0; i < cols.length; i++) {
   if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = file.getName();
   else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = file.length();
   else if ("mime_type".equals(cols[i])) row[i] = ClipboardRules.mimeForFilename(file.getName());
  }
  cursor.addRow(row);
  return cursor;
 }

 @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException("Read-only"); }
 @Override public int delete(Uri uri, String selection, String[] selectionArgs) { throw new UnsupportedOperationException("Read-only"); }
 @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { throw new UnsupportedOperationException("Read-only"); }
}
