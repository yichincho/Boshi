package android.os;
public class Handler {
 public static Runnable pending;
 public static long lastDelay;
 public Handler(Looper looper){}
 public void postDelayed(Runnable action,long delay){pending=action;lastDelay=delay;}
 public void removeCallbacks(Runnable action){if(pending==action)pending=null;}
}
