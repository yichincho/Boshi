package tw.boshi.keyboard;

import java.io.*;
import java.util.*;

/** Multiple literal phrases per code; edits and deletions identify a single stable entry ID. */
final class QuickPhraseBook {
 static final int MAX_TEXT=10000,MAX_ENTRIES=200;
 static final class Entry {
  final String id,code,name,text;
  Entry(String id,String code,String name,String text){this.id=id;this.code=code;this.name=name;this.text=text;}
  String preview(int limit){
   String compact=text.replaceAll("\\s+"," ").trim();
   if(limit<=0)return "";
   return compact.codePointCount(0,compact.length())<=limit?compact:compact.substring(0,compact.offsetByCodePoints(0,limit))+"…";
  }
 }
 private final Map<String,Entry> entries=new LinkedHashMap<>();
 private static String normalize(String code){return code==null?"":code.trim().toLowerCase(Locale.ROOT);}
 Entry get(String id){return entries.get(id);}
 List<Entry> matches(String code){
  String normalized=normalize(code);List<Entry> matches=new ArrayList<>();
  for(Entry entry:entries.values())if(entry.code.equals(normalized))matches.add(entry);
  return matches;
 }
 List<Entry> entries(){return new ArrayList<>(entries.values());}
 private static Entry validated(String id,String code,String name,String text){
  code=normalize(code);name=name==null?"":name.trim();
  if(id==null||id.isEmpty()||id.length()>128)throw new IllegalArgumentException("片語識別資料無效");
  if(!code.matches("[a-z]{1,16}|[0-9]{1,16}"))throw new IllegalArgumentException("快捷字碼請使用 1～16 個英文字母，或 1～16 個數字（不能混用）");
  if(name.length()>60)throw new IllegalArgumentException("名稱最多 60 個字元");
  if(text==null||text.trim().isEmpty())throw new IllegalArgumentException("請輸入完整字串內容");
  if(text.length()>MAX_TEXT)throw new IllegalArgumentException("內容最多 10,000 個字元");
  return new Entry(id,code,name.isEmpty()?code:name,text);
 }
 Entry save(String id,String code,String name,String text){
  if(id!=null&&!entries.containsKey(id))throw new IllegalArgumentException("原字串已不存在，請重新開啟編輯");
  if(id==null&&entries.size()>=MAX_ENTRIES)throw new IllegalArgumentException("最多可儲存 200 組常用字串");
  Entry entry=validated(id==null?UUID.randomUUID().toString():id,code,name,text);
  entries.put(entry.id,entry);return entry;
 }
 void delete(String id){entries.remove(id);}
 /*
  * Plain-text backup, easy to edit by hand:
  *   === sub 回覆一
  *   已收到您的訊息。
  *   === mail Email
  *   hello@example.com
  * A header is "=== " + code + optional name; the following lines are the content.
  * Content lines starting with "=== " are written with a leading "\" and read back without it.
  */
 private static final java.util.regex.Pattern HEADER=java.util.regex.Pattern.compile("^=== ([A-Za-z]{1,16}|[0-9]{1,16})(?: +(.*))?$");
 private static final java.util.regex.Pattern ESCAPED=java.util.regex.Pattern.compile("^\\\\+=== ");
 String exportText(){
  StringBuilder out=new StringBuilder();
  for(Entry entry:entries.values()){
   out.append("=== ").append(entry.code);if(!entry.name.equals(entry.code))out.append(' ').append(entry.name);out.append('\n');
   for(String line:entry.text.split("\n",-1)){
    if(line.startsWith("=== ")||ESCAPED.matcher(line).find())out.append('\\');
    out.append(line).append('\n');
   }
  }
  return out.toString();
 }
 /** Adds the entries in a text backup; identical entries already present are skipped. Nothing is added if any entry is invalid. Returns the number added. */
 int importText(String text){
  if(text==null)text="";
  String[] lines=text.replace("\r\n","\n").replace('\r','\n').split("\n",-1);
  List<String[]> parsed=new ArrayList<>();String code=null,name=null;StringBuilder body=null;int headerLine=0,bodyLines=0;
  for(int i=0;i<=lines.length;i++){
   java.util.regex.Matcher m=i<lines.length?HEADER.matcher(lines[i]):null;
   if(i==lines.length||m.matches()){
    if(code!=null){
     String content=body.toString().replaceAll("\n+$","");
     try{validated("check",code,name,content);}
     catch(IllegalArgumentException e){throw new IllegalArgumentException("第 "+headerLine+" 行「"+code+"」："+e.getMessage());}
     parsed.add(new String[]{code,name,content});
    }
    if(i<lines.length){code=m.group(1);name=m.group(2)==null?"":m.group(2);body=new StringBuilder();bodyLines=0;headerLine=i+1;}
   }else if(lines[i].startsWith("=== ")){
    throw new IllegalArgumentException("第 "+(i+1)+" 行：標題格式應為「=== 字碼 名稱」，字碼是 1～16 個英文字母或數字，不能混用");
   }else if(code==null){
    if(!lines[i].trim().isEmpty())throw new IllegalArgumentException("第 "+(i+1)+" 行：找不到「=== 字碼 名稱」開頭");
   }else{
    String line=lines[i];if(ESCAPED.matcher(line).find())line=line.substring(1);
    if(bodyLines++>0)body.append('\n');
    body.append(line);
   }
  }
  if(parsed.isEmpty())throw new IllegalArgumentException("沒有找到任何片語，請確認每筆以「=== 字碼 名稱」開頭");
  List<String[]> fresh=new ArrayList<>();
  outer:for(String[] p:parsed){
   Entry probe=validated("check",p[0],p[1],p[2]);
   for(Entry e:entries.values())if(e.code.equals(probe.code)&&e.name.equals(probe.name)&&e.text.equals(probe.text))continue outer;
   for(String[] f:fresh)if(f[0].equalsIgnoreCase(p[0])&&f[1].equals(p[1])&&f[2].equals(p[2]))continue outer;
   fresh.add(p);
  }
  if(entries.size()+fresh.size()>MAX_ENTRIES)throw new IllegalArgumentException("匯入後會超過 200 組上限（目前 "+entries.size()+" 組，新增 "+fresh.size()+" 組）");
  for(String[] p:fresh)save(null,p[0],p[1],p[2]);
  return fresh.size();
 }
 String encode(){
  try{
   ByteArrayOutputStream bytes=new ByteArrayOutputStream();DataOutputStream out=new DataOutputStream(bytes);
   out.writeInt(2);out.writeInt(entries.size());
   for(Entry entry:entries.values()){out.writeUTF(entry.id);out.writeUTF(entry.code);out.writeUTF(entry.name);out.writeUTF(entry.text);}
   out.close();return Base64.getEncoder().encodeToString(bytes.toByteArray());
  }catch(IOException e){throw new IllegalArgumentException("常用字串無法編碼",e);}
 }
 static QuickPhraseBook decode(String encoded){
  QuickPhraseBook book=new QuickPhraseBook();if(encoded==null||encoded.isEmpty())return book;
  try(DataInputStream in=new DataInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)))){
   int version=in.readInt();if(version!=1&&version!=2)throw new IOException("Unknown dictionary version");
   int count=in.readInt();if(count<0||count>MAX_ENTRIES)throw new IOException("Invalid dictionary size");
   for(int i=0;i<count;i++){
    String id=version==2?in.readUTF():UUID.randomUUID().toString();
    Entry entry=validated(id,in.readUTF(),in.readUTF(),in.readUTF());
    if(book.entries.containsKey(id))throw new IOException("Duplicate entry ID");
    book.entries.put(id,entry);
   }
   if(in.available()!=0)throw new IOException("Unexpected dictionary data");
   return book;
  }catch(IOException|IllegalArgumentException e){throw new IllegalArgumentException("常用字串資料讀取失敗，請保留資料並重新開啟",e);}
 }
}
