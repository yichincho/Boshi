package tw.boshi.keyboard;

public class ClipboardRulesTest {
 public static void main(String[] args) {
  // Screenshot detection across common OEM layouts
  check(ClipboardRules.isScreenshot("Screenshots", "Pictures/Screenshots/", null, "Screenshot_20261230.png"), "Pixel screenshot");
  check(ClipboardRules.isScreenshot("Screenshots", "DCIM/Screenshots/", null, "IMG_001.jpg"), "Samsung/Xiaomi DCIM Screenshots");
  check(ClipboardRules.isScreenshot("Camera", "DCIM/Camera/", "/storage/emulated/0/DCIM/Camera/Screenshot_1.png", "Screenshot_1.png"), "Screenshot filename prefix");
  check(ClipboardRules.isScreenshot("螢幕截圖", "Pictures/螢幕截圖/", null, "123.png"), "Localized screenshot folder");
  check(!ClipboardRules.isScreenshot("Camera", "DCIM/Camera/", "/storage/emulated/0/DCIM/Camera/IMG_2026.jpg", "IMG_2026.jpg"), "Camera photo is not a screenshot");
  check(!ClipboardRules.isScreenshot(null, null, null, null), "Null metadata is not a screenshot");

  // MIME matching & preferred commit MIME
  check(ClipboardRules.acceptsImages(new String[]{"image/*"}), "image/* accepts images");
  check(ClipboardRules.acceptsImages(new String[]{"text/plain", "image/png", "image/jpeg"}), "explicit image types accept images");
  check(ClipboardRules.acceptsImages(new String[]{"*/*"}), "wildcard accepts images");
  check(!ClipboardRules.acceptsImages(null), "null mime list does not advertise image support");
  check(!ClipboardRules.acceptsImages(new String[]{"text/plain"}), "text-only field rejects images");

  check("image/png".equals(ClipboardRules.preferredCommitMime("image/png", new String[]{"image/*"})), "PNG preserved under image/*");
  check("image/jpeg".equals(ClipboardRules.preferredCommitMime("image/jpg", new String[]{"image/jpeg"})), "image/jpg normalized to image/jpeg");
  check("image/png".equals(ClipboardRules.preferredCommitMime("image/heic", new String[]{"image/png", "image/jpeg"})), "HEIC falls back to accepted PNG");
  check("image/jpeg".equals(ClipboardRules.preferredCommitMime("image/webp", new String[]{"image/jpeg"})), "WebP falls back to accepted JPEG");
  check(ClipboardRules.preferredCommitMime("image/png", new String[]{"text/plain"}) == null, "text-only rejects commit");
  check("image/png".equals(ClipboardRules.preferredCommitMime(null, null)), "null source defaults to PNG when editor has no filter");

  // Safe cache filename validation
  check(ClipboardRules.isSafeCacheName("shot_12345.png"), "normal cache name allowed");
  check(ClipboardRules.isSafeCacheName("clip-abc.jpg"), "jpeg cache name allowed");
  check(!ClipboardRules.isSafeCacheName("../secret.png"), "path traversal rejected");
  check(!ClipboardRules.isSafeCacheName("a/b.png"), "slash rejected");
  check(!ClipboardRules.isSafeCacheName("note.txt"), "non-image extension rejected");
  check(!ClipboardRules.isSafeCacheName(""), "empty name rejected");

  // Recency & labels
  long now = 1_700_000_000_000L;
  check(ClipboardRules.isRecentSuggestion(now - 30_000L, now), "30s old screenshot is suggested");
  check(ClipboardRules.isRecentSuggestion(now - 5 * 60 * 1000L, now), "5m old screenshot is still suggested");
  check(!ClipboardRules.isRecentSuggestion(now - 6 * 60 * 1000L, now), "6m old screenshot is no longer auto-suggested");
  check(ClipboardRules.isWithinPanelWindow(now - 2 * 60 * 60 * 1000L, now), "2h old screenshot stays in clipboard panel");
  check("剛剛".equals(ClipboardRules.relativeTimeLabel(now - 15_000L, now)), "under 1 min is 剛剛");
  check("3 分鐘前".equals(ClipboardRules.relativeTimeLabel(now - 3 * 60_000L, now)), "3 minutes ago");
  check("2 小時前".equals(ClipboardRules.relativeTimeLabel(now - 2 * 3600_000L, now)), "2 hours ago");

  // MediaStore URI ID extraction
  check("98765".equals(ClipboardRules.extractMediaStoreId("content://media/external/images/media/98765")), "extracts numeric MediaStore ID");
  check("42".equals(ClipboardRules.extractMediaStoreId("content://media/external_primary/images/media/42?foo=1")), "strips query parameters");
  check(ClipboardRules.extractMediaStoreId("content://tw.boshi.keyboard.clipboard/shot_1.png").isEmpty(), "non-MediaStore URI returns empty");

  System.out.println("PASS: 33 clipboard-rule checks");
 }

 private static void check(boolean ok, String message) {
  if (!ok) throw new AssertionError(message);
 }
}
