package android.content;
public class ComponentName {
 public final String name;
 private ComponentName(String name){this.name=name;}
 public static ComponentName unflattenFromString(String s){return new ComponentName(s);}
}
