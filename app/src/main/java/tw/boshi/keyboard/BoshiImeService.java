package tw.boshi.keyboard;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.inputmethodservice.InputMethodService;
import android.net.Uri;
import android.os.Handler;
import android.provider.MediaStore;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;

public class BoshiImeService extends InputMethodService {
 private static final String[] LETTERS={"qwertyuiop","asdfghjkl","zxcvbnm"};
 private static final String[] MARKS={"@#$%&-+()/","*\"':;!?_=~","。、：「」（）"};
 // Number pad rows: two operator keys, three digits, then ⌫ / space / colon on the right.
 private static final String[][] PAD={{"+","−","1","2","3"},{"×","÷","4","5","6"},{"@","%","7","8","9"}};
 private static final String[] EMOJIS={"👍","👏","🎉","❤️","😊","🙏","💪","😂"};
 private LinearLayout root,bar,keys,clipboardPanel;private TextView preedit;private ImageView clipboardBtn,settingsBtn;private final StringBuilder buffer=new StringBuilder();private CodeDecoder decoder;private List<String> candidates=new ArrayList<>();private int epoch=0,inputSessionId=0;private boolean secure=false,passwordField=false,numberShortcuts=false,symbols=false,marks=false,english=false,shift=false,clipboardPanelOpen=false;
 private final Handler handler=new Handler(android.os.Looper.getMainLooper());private Runnable repeat;
 private final Runnable predictTask=this::predict;private final Map<String,List<String>> predictCache=new LinkedHashMap<String,List<String>>(){protected boolean removeEldestEntry(Map.Entry<String,List<String>> e){return size()>30;}};
 private int keyBg,keyFn,keyPressed,keyText,barText,accent;private int keyHeight;
 private QuickPhraseBook quickPhrases=new QuickPhraseBook();private UserDict dict;private OfflineSuggestions offline;private Homophones homophones=new Homophones();private TextView voiceKey;private VoiceInputController voice;private String lastWord="";private boolean noLearn=false;
 private static final String PREF_VOICE_SERVICE="voice_service",VOICE_DEFAULT_SENTINEL="__default__";
 private final Set<String> failedVoiceServices=new LinkedHashSet<>();
 private ClipboardStore clipboardStore;private String[] currentEditorMimeTypes;private ClipboardManager.OnPrimaryClipChangedListener clipListener;private ContentObserver mediaObserver;private boolean mediaObserverRegistered=false;
 private final Runnable mediaRefreshTask=()->syncScreenshots(true);private final Runnable pendingRetryTask=()->syncScreenshots(false);

 private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+.5f);}
 private TextView label(String s){TextView t=new TextView(this);t.setText(s);t.setTextSize(15);t.setTextColor(barText);t.setPadding(dp(10),0,dp(10),0);t.setGravity(Gravity.CENTER_VERTICAL);return t;}

 private void loadTheme(){
  boolean dark=(getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
  keyBg=dark?0xff3c4043:0xffffffff;keyFn=dark?0xff2a2c2e:0xffc4c9d0;keyPressed=dark?0xff5f6368:0xffaab2bd;
  keyText=dark?0xffe8eaed:0xff202124;barText=dark?0xffbdc1c6:0xff5f6368;accent=dark?0xff8ab4f8:0xff1a73e8;
  root.setBackgroundColor(dark?0xff202124:0xffe8eaed);
  SharedPreferences p=getSharedPreferences("config",MODE_PRIVATE);keyHeight=p.getInt("key_height",56);
 }

 // Targeting Android 15 draws the keyboard behind the system navigation bar, so lift the bottom row above it.
 // Where the system already reserves that space, the inset arrives as 0 and nothing changes.
 private void keepAboveNavigationBar(View view){
  int left=view.getPaddingLeft(),top=view.getPaddingTop(),right=view.getPaddingRight(),bottom=view.getPaddingBottom();
  view.setOnApplyWindowInsetsListener((v,insets)->{
   int nav=android.os.Build.VERSION.SDK_INT>=30
    ?insets.getInsets(WindowInsets.Type.navigationBars()|WindowInsets.Type.tappableElement()).bottom
    :insets.getSystemWindowInsetBottom();
   v.setPadding(left,top,right,bottom+nav);return insets;
  });
  view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
   public void onViewAttachedToWindow(View v){v.requestApplyInsets();}
   public void onViewDetachedFromWindow(View v){}
  });
 }

 @Override public View onCreateInputView(){
  decoder=new CodeDecoder();try{decoder.load(this);}catch(Exception ignored){}
  offline=new OfflineSuggestions();
  try{offline.load(new java.io.InputStreamReader(getAssets().open("offline_phrases.txt"),"UTF-8"));}
  catch(Exception e){Toast.makeText(this,"內建聯想詞庫載入失敗，請重新安裝新版 APK",Toast.LENGTH_LONG).show();}
  homophones=new Homophones();
  try{homophones.load(new java.io.InputStreamReader(getAssets().open("homophones.tsv"),"UTF-8"));}catch(Exception ignored){}
  dict=UserDict.get(this);try{AnalysisJob.schedule(this);}catch(Exception ignored){}
  root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(3),0,dp(3),dp(6));keepAboveNavigationBar(root);
  loadTheme();
  LinearLayout top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);root.addView(top,new LinearLayout.LayoutParams(-1,dp(48)));
  clipboardBtn=toolbarIcon(R.drawable.ic_clipboard,"剪貼簿",this::toggleClipboardPanel);
  top.addView(clipboardBtn,toolbarIconParams());
  settingsBtn=toolbarIcon(R.drawable.ic_settings,"鍵盤設定",this::openSettings);
  top.addView(settingsBtn,toolbarIconParams());
  preedit=label("");preedit.setTextColor(accent);preedit.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);top.addView(preedit,new LinearLayout.LayoutParams(-2,-1));
  // Forgot to switch to English? Long-press the pending code to send those letters as typed.
  preedit.setBackground(keyDrawable(0x00000000,keyPressed));preedit.setContentDescription("字碼，長按直接輸出英文");
  preedit.setOnClickListener(v->Toast.makeText(this,"長按字碼可直接輸出英文",Toast.LENGTH_SHORT).show());
  preedit.setOnLongClickListener(v->{v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);codeAsEnglish();return true;});
  HorizontalScrollView scroll=new HorizontalScrollView(this);scroll.setHorizontalScrollBarEnabled(false);bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER_VERTICAL);scroll.addView(bar,new FrameLayout.LayoutParams(-2,-1));top.addView(scroll,new LinearLayout.LayoutParams(0,-1,1));
  voiceKey=label("🎤");voiceKey.setTextSize(23);voiceKey.setGravity(Gravity.CENTER);
  voiceKey.setTextColor(accent);voiceKey.setBackground(keyDrawable(keyFn,keyPressed));
  voiceKey.setContentDescription("開始語音輸入");
  top.addView(voiceKey,new LinearLayout.LayoutParams(dp(48),-1));voiceKey.setOnClickListener(v->toggleVoice());
  if(voice==null)voice=new VoiceInputController(this,new VoiceInputController.Listener(){
   public void onState(String text,boolean listening,boolean active){
    if(voiceKey!=null){voiceKey.setText(active?(listening?"■":"…"):"🎤");voiceKey.setContentDescription(active?(listening?"停止語音輸入":"正在辨識語音"):"開始語音輸入");paintVoiceKey(active);}
    if(active){setClipboardPanelOpen(false);updateToolbarVisibility(false);bar.removeAllViews();bar.addView(label(text),new LinearLayout.LayoutParams(-2,-1));}
    else refresh();
   }
   public void onText(String text){
    // Leaving the field cancels the session, so a live result always belongs to the current field.
    if(secure)return;
    if(getCurrentInputConnection()==null){voiceError("輸入框已關閉，文字沒有填入");return;}
    lastWord="";commit(text);
   }
   public void onError(String message){voiceError(message);}
   public void onServiceReady(String service){
    failedVoiceServices.remove(service);
    getSharedPreferences("config",MODE_PRIVATE).edit().putString(PREF_VOICE_SERVICE,service.isEmpty()?VOICE_DEFAULT_SENTINEL:service).apply();
   }
   public void onServiceFailed(String service){
    failedVoiceServices.add(service);
    SharedPreferences p=getSharedPreferences("config",MODE_PRIVATE);
    String saved=p.getString(PREF_VOICE_SERVICE,null);
    String encoded=service.isEmpty()?VOICE_DEFAULT_SENTINEL:service;
    if(encoded.equals(saved))p.edit().remove(PREF_VOICE_SERVICE).apply();
   }
  });
  keys=new LinearLayout(this);keys.setOrientation(LinearLayout.VERTICAL);root.addView(keys);
  clipboardPanel=new LinearLayout(this);clipboardPanel.setOrientation(LinearLayout.VERTICAL);clipboardPanel.setVisibility(View.GONE);root.addView(clipboardPanel);
  initClipboard();
  loadQuickPhrases();buildKeys();refresh();return root;
 }

 @Override public void onStartInputView(EditorInfo info,boolean restarting){
  super.onStartInputView(info,restarting);
  currentEditorMimeTypes=extractEditorMimeTypes(info);
  int h=getSharedPreferences("config",MODE_PRIVATE).getInt("key_height",56);
  if(keys!=null&&h!=keyHeight){keyHeight=h;buildKeys();}
  loadQuickPhrases();
  ensureMediaObserver();
  syncClipboardAndScreenshots(true);
  refresh();if(buffer.length()==0)schedulePredict();
 }

 private void buildKeys(){
  keys.removeAllViews();String[] rows=symbols?MARKS:LETTERS;
  // Number mode: a row of common emoji; pending codes commit first, like other symbol keys.
  if(symbols){LinearLayout line=row();for(String e:EMOJIS){TextView k=addKey(line,e,()->symbol(e),1,false);k.setTextSize(22);}}
  if(symbols&&!marks){buildNumberPad();return;}
  for(int r=0;r<3;r++){
   LinearLayout line=row();
   if(r==1&&!symbols)spacer(line,0.5f);
   if(r==2){
    if(symbols)addKey(line,english?",":"，",()->symbol(english?",":"，"),1.5f,true);
    else if(english){TextView sh=addKey(line,shift?"⇪":"⇧",()->{shift=!shift;buildKeys();},1.5f,true);if(shift){sh.setTextColor(accent);sh.setTypeface(null,Typeface.BOLD);}sh.setContentDescription(shift?"大寫鎖定中，點一下改回小寫":"切換為大寫");}
    else addKey(line,"AI ✨",this::ai,1.5f,true);
   }
   for(char ch:rows[r].toCharArray()){String s=String.valueOf(ch);if(symbols)addKey(line,s,()->symbol(s),1,false);else{String shown=english&&!shift?s:s.toUpperCase(Locale.ROOT);addKey(line,shown,()->type(ch),1,false);}}
   if(r==1&&!symbols)spacer(line,0.5f);
   if(r==2){TextView del=addKey(line,"⌫",this::back,1.5f,true);repeatOnHold(del);}
  }
  LinearLayout bottom=row();
  if(symbols){lettersKey(bottom,1.2f);addKey(bottom,"123",()->{marks=false;buildKeys();},1.3f,true);}
  else{
   TextView lang=addKey(bottom,english?"英":"中",this::toggleLanguage,1.2f,true);lang.setTextColor(accent);lang.setTypeface(null,Typeface.BOLD);
   addKey(bottom,"?123",()->{symbols=true;marks=false;buildKeys();},1.3f,true);
  }
  String comma=english||symbols?",":"，",period=".";
  addKey(bottom,comma,()->symbol(comma),1,true);
  addKey(bottom,english?"English":"嘸蝦米",this::space,3.5f,false);
  addKey(bottom,period,this::period,1,true);
  enterKey(bottom,1.5f);
 }

 private void lettersKey(LinearLayout line,float weight){addKey(line,"ABC",()->{symbols=false;buildKeys();},weight,true);}
 private void enterKey(LinearLayout line,float weight){TextView enter=addKey(line,"↵",this::enter,weight,true);enter.setTextColor(0xffffffff);enter.setBackground(keyDrawable(accent,keyPressed));}

 /** Phone-style 3x3 digits with + − × ÷ @ % on the left; the other symbols are on the 符號 page. */
 private void buildNumberPad(){
  float op=0.8f,digit=1.3f,side=1.1f;
  for(int r=0;r<PAD.length;r++){
   LinearLayout line=row();
   for(int c=0;c<PAD[r].length;c++){
    String s=PAD[r][c];
    if(c>=2){addKey(line,s,()->symbol(s),digit,false);continue;}
    TextView k=addKey(line,s,()->symbol(s.equals("−")?"-":s),op,true);k.setTextColor(accent);k.setTextSize(22);
    if(s.equals("×"))holdFor(k,s,"*");else if(s.equals("÷"))holdFor(k,s,"/");
   }
   if(r==0)repeatOnHold(addKey(line,"⌫",this::back,side,true));
   else if(r==1){TextView sp=addKey(line,"空白",this::space,side,true);sp.setTextSize(15);}
   else addKey(line,":",()->symbol(":"),side,true);
  }
  LinearLayout last=row();
  lettersKey(last,op);((TextView)last.getChildAt(0)).setTextSize(14);
  TextView more=addKey(last,"符號",()->{marks=true;buildKeys();},op,true);more.setTextSize(14);
  addKey(last,",",()->symbol(","),digit,true);
  addKey(last,"0",()->symbol("0"),digit,false);
  addKey(last,".",()->symbol("."),digit,true);
  enterKey(last,side);
 }
 /** Long-press types the alternative, shown small beside the main symbol. */
 private void holdFor(TextView key,String main,String alt){
  SpannableString text=new SpannableString(main+alt);
  text.setSpan(new RelativeSizeSpan(0.6f),main.length(),text.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
  text.setSpan(new ForegroundColorSpan(barText),main.length(),text.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
  key.setText(text);key.setContentDescription(main+"，長按輸入 "+alt);
  key.setOnLongClickListener(v->{v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);symbol(alt);return true;});
 }

 private LinearLayout row(){LinearLayout l=new LinearLayout(this);keys.addView(l,new LinearLayout.LayoutParams(-1,dp(keyHeight)));return l;}
 private void spacer(LinearLayout row,float weight){row.addView(new View(this),new LinearLayout.LayoutParams(0,-1,weight));}
 private GradientDrawable shape(int color){GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(6));return g;}
 private StateListDrawable keyDrawable(int normal,int pressed){StateListDrawable s=new StateListDrawable();s.addState(new int[]{android.R.attr.state_pressed},shape(pressed));s.addState(new int[]{},shape(normal));return s;}

 private TextView addKey(LinearLayout row,String s,Runnable action,float weight,boolean fn){
  TextView k=new TextView(this);k.setText(s);k.setGravity(Gravity.CENTER);k.setTextColor(keyText);
  k.setTextSize(s.length()==1&&!fn?24:(s.length()>3?15:18));
  k.setBackground(keyDrawable(fn?keyFn:keyBg,keyPressed));k.setElevation(dp(1));
  LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-1,weight);lp.setMargins(dp(3),dp(4),dp(3),dp(4));row.addView(k,lp);
  k.setOnClickListener(v->{v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);action.run();});
  return k;
 }

 /** Keep deleting while ⌫ is held, like system keyboards. */
 private void repeatOnHold(TextView del){
  del.setOnLongClickListener(v->{repeat=new Runnable(){public void run(){back();handler.postDelayed(this,60);}};handler.post(repeat);return true;});
  del.setOnTouchListener((v,e)->{if((e.getAction()==MotionEvent.ACTION_UP||e.getAction()==MotionEvent.ACTION_CANCEL)&&repeat!=null){handler.removeCallbacks(repeat);repeat=null;}return false;});
 }

 @Override public void onStartInput(EditorInfo info,boolean restarting){super.onStartInput(info,restarting);inputSessionId++;currentEditorMimeTypes=extractEditorMimeTypes(info);if(!restarting){cancelVoice();setClipboardPanelOpen(false);}int inputType=info==null?0:info.inputType;int variation=inputType&android.text.InputType.TYPE_MASK_VARIATION;secure=variation==android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD||variation==android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD||variation==android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD||variation==android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD;int cls=inputType&android.text.InputType.TYPE_MASK_CLASS;if(cls==android.text.InputType.TYPE_CLASS_NUMBER||cls==android.text.InputType.TYPE_CLASS_PHONE)secure=true;
  // Number and phone fields stay out of AI, voice and learning, but the user's own shortcuts work there.
  passwordField=cls==android.text.InputType.TYPE_CLASS_NUMBER?variation==android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
   :cls==android.text.InputType.TYPE_CLASS_TEXT&&(variation==android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD||variation==android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD||variation==android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
  noLearn=info!=null&&(info.imeOptions&EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)!=0;lastWord="";handler.removeCallbacks(predictTask);buffer.setLength(0);epoch++;if(secure)cancelVoice();refresh();}
 private void type(char c){
  cancelVoice();
  if(english){InputConnection ic=getCurrentInputConnection();if(ic!=null)ic.commitText(String.valueOf(shift?Character.toUpperCase(c):c),1);if(numberShortcuts)refresh();return;} // ⇪ stays on until tapped again
  if(buffer.length()<48)buffer.append(c);refresh();}

 /** 中/英 key: English types letters straight into the field; pending Boshiamy codes are committed first. */
 private void toggleLanguage(){
  cancelVoice();
  if(buffer.length()>0)space();
  handler.removeCallbacks(predictTask);english=!english;shift=false;symbols=false;buildKeys();refresh();
 }
 /** Commit the pending Boshiamy letters literally and continue in English mode. */
 private void codeAsEnglish(){
  if(buffer.length()==0)return;
  cancelVoice();handler.removeCallbacks(predictTask);
  String raw=buffer.toString();lastWord="";
  english=true;shift=false;symbols=false;buildKeys();
  commit(raw);
 }
 private void back(){cancelVoice();handler.removeCallbacks(predictTask);epoch++;if(buffer.length()>0){buffer.deleteCharAt(buffer.length()-1);refresh();}else{lastWord="";if(getCurrentInputConnection()!=null)getCurrentInputConnection().deleteSurroundingText(1,0);refresh();schedulePredict();}}
 private void commit(String s){cancelVoice();InputConnection ic=getCurrentInputConnection();if(ic!=null)ic.commitText(s,1);buffer.setLength(0);epoch++;refresh();if(!s.trim().isEmpty())schedulePredict();}

 private boolean learnEnabled(){return dict!=null&&!secure&&!noLearn&&getSharedPreferences("config",MODE_PRIVATE).getBoolean("learn",true);}
 /** Saves the pick to the on-device SQLite store (code may be null for a suggestion) and remembers it as context. */
 private void learn(String code,String word){if(!english&&learnEnabled())dict.record(code,lastWord,word);lastWord=word;}
 /** Personal followers first, then bundled phrase completions, even with no learning history. */
 private List<String> localSuggestions(){
  if(english||secure||offline==null)return new ArrayList<>();
  String context=beforeCursor();if(context.isEmpty())return new ArrayList<>();
  String head=!lastWord.isEmpty()&&context.endsWith(lastWord)?lastWord:context.substring(context.offsetByCodePoints(context.length(),-1));
  List<String> learned=learnEnabled()?dict.suggestions(head,8):new ArrayList<>();
  return OfflineSuggestions.combine(learned,offline.suggest(context,8),8);
 }

 /** Settings needed to call the AI, or null when AI is off or has no key. */
 private String[] aiConfig(){SharedPreferences p=getSharedPreferences("config",MODE_PRIVATE);int provider=p.getInt("provider",0);if(provider<1)return null;String key=new SecureKeyStore(this).get(SecureKeyStore.PROVIDERS[provider-1]);return key.isEmpty()?null:new String[]{String.valueOf(provider),key,SettingsActivity.model(p,provider)};}
 private boolean autoPredict(){return !secure&&!english&&getSharedPreferences("config",MODE_PRIVATE).getBoolean("auto_predict",true);}

 /** After a pick, wait briefly so quick typing does not send one request per character. */
 private void schedulePredict(){handler.removeCallbacks(predictTask);if(autoPredict()&&(voice==null||!voice.active()))handler.postDelayed(predictTask,400);}

 /** The current sentence only; earlier sentences do not satisfy the six-character gate. */
 private String beforeCursor(){
  InputConnection ic=getCurrentInputConnection();CharSequence cs=ic==null?null:ic.getTextBeforeCursor(120,0);
  return InputRules.sentence(cs==null?"":cs.toString());
 }
 private String composedText(){return candidates.isEmpty()?"":candidates.get(0);}

 /** Automatic requests keep local candidates visible, then append AI suggestions. */
 private void predict(){requestAi(false);}
 private void requestAi(boolean manual){
  handler.removeCallbacks(predictTask);
  if(secure||english||bar==null||(!manual&&!autoPredict()))return;
  final String raw=buffer.toString();final boolean composing=!raw.isEmpty();
  if(composing&&!quickPhrases.matches(raw).isEmpty()){
   if(manual)Toast.makeText(this,"點選 📌 片語名稱即可插入完整原文",Toast.LENGTH_SHORT).show();
   return;
  }
  if(!composing&&!manual&&numberShortcuts)return; // keep the 📌 candidates visible
  // With pending codes, AI suggests complete replacements; otherwise it suggests continuations.
  final String text=composing?composedText():beforeCursor();
  if(!InputRules.useAi(text)){
   if(manual)Toast.makeText(this,"1～5 個中文字使用一般候選，6 字起才使用 AI",Toast.LENGTH_SHORT).show();
   return;
  }
  final String[] cfg=aiConfig();
  if(cfg==null){if(manual)Toast.makeText(this,"請先開啟 Boshi 設定並填寫 AI Key",Toast.LENGTH_SHORT).show();return;}
  final int requestEpoch=++epoch;
  final String before=beforeCursor();
  final String cacheKey=cfg[0]+":"+cfg[2]+":"+(composing?"compose:":"next:")+text;
  final List<String> local=composing?new ArrayList<>(candidates):localSuggestions();
  List<String> cached=predictCache.get(cacheKey);
  if(cached!=null){showAiCandidates(merge(local,cached),composing?raw:null,local.size());return;}
  final List<String> habits=learnEnabled()&&getSharedPreferences("config",MODE_PRIVATE).getBoolean("ai_habits",true)?dict.habits(lastWord):new ArrayList<>();
  showAiCandidates(local,composing?raw:null,local.size());
  bar.addView(label("AI 聯想中…"),new LinearLayout.LayoutParams(-2,-1));
  new Thread(()->{
   try{
    List<String> list=composing?AiClient.query(Integer.parseInt(cfg[0]),cfg[1],cfg[2],text):AiClient.predict(Integer.parseInt(cfg[0]),cfg[1],cfg[2],text,habits);
    handler.post(()->{
     if(!currentRequest(requestEpoch,raw,before,manual))return;
     predictCache.put(cacheKey,list);showAiCandidates(merge(local,list),composing?raw:null,local.size());
    });
   }catch(Exception e){handler.post(()->{
    if(!currentRequest(requestEpoch,raw,before,manual))return;
    showAiCandidates(local,composing?raw:null,local.size());
    Toast.makeText(this,"AI 聯想失敗，保留一般候選",Toast.LENGTH_SHORT).show();
   });}
  }).start();
 }
 private boolean currentRequest(int requestEpoch,String raw,String before,boolean manual){
  return requestEpoch==epoch&&!secure&&!english&&bar!=null&&(manual||autoPredict())
   &&raw.equals(buffer.toString())&&before.equals(beforeCursor());
 }
 private void showAiCandidates(List<String> list,String code,int localCount){
  bar.removeAllViews();
  if(code==null){ClipboardStore.Item shot=latestTopBarScreenshot();if(shot!=null)addScreenshotChip(shot);}
  for(int i=0;i<list.size();i++){
   if(code!=null&&i>=localCount)candidate(list.get(i),false); // AI rewrites are not literal dictionary mappings.
   else candidate(list.get(i),i==0,code);
  }
 }
 private void showPredictions(List<String> list){showAiCandidates(list,null,list.size());}
 private static List<String> merge(List<String> a,List<String> b){LinkedHashSet<String> s=new LinkedHashSet<>(a);s.addAll(b);return new ArrayList<>(s);}
 private void period(){
  String mark=InputRules.period(buffer.toString(),english);
  if("？".equals(mark)){buffer.setLength(0);lastWord="";commit(mark);}
  else symbol(mark);
 }
 private void symbol(String s){cancelVoice();if(english){commitPlain(s);return;}if(buffer.length()>0){String w=candidates.isEmpty()?buffer.toString():candidates.get(0);if(!candidates.isEmpty())learn(buffer.toString(),w);lastWord="";commit(w+s);}else{lastWord="";commit(s);}}
 private void commitPlain(String s){InputConnection ic=getCurrentInputConnection();if(ic!=null)ic.commitText(s,1);refresh();}
 private void space(){cancelVoice();if(english){commitPlain(" ");return;}if(buffer.length()>0){if(candidates.isEmpty()){lastWord="";commit(buffer.toString());}else{String w=candidates.get(0);learn(buffer.toString(),w);commit(w);}}else{lastWord="";commit(" ");}}
 private void enter(){cancelVoice();if(buffer.length()>0)space();lastWord="";InputConnection ic=getCurrentInputConnection();if(ic!=null){ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_ENTER));ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_ENTER));}}

 /** A candidate that is learned when tapped: code is the typed Boshiamy code, or null for a next-word suggestion. */
 private void candidate(String word,boolean first,String code){candidate(word,first);bar.getChildAt(bar.getChildCount()-1).setOnClickListener(v->{learn(code,word);commit(word);});}
 private void candidate(String word,boolean first){
  TextView t=label(word);t.setTextSize(20);t.setTextColor(first?accent:keyText);if(first)t.setTypeface(null,Typeface.BOLD);
  t.setBackground(keyDrawable(0x00000000,keyPressed));t.setPadding(dp(14),0,dp(14),0);
  bar.addView(t,new LinearLayout.LayoutParams(-2,-1));t.setOnClickListener(v->commit(word));
  t.setOnLongClickListener(v->{v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);showHomophones(word);return true;});
 }
 /** Long-press a candidate: list 同音字 of its last character with their Boshiamy codes. */
 private void showHomophones(String word){
  String ch=Homophones.lastChar(word);if(ch.isEmpty()||bar==null)return;
  if(homophones.size()==0){Toast.makeText(this,"同音字表載入失敗，請重新安裝新版 APK",Toast.LENGTH_LONG).show();return;}
  List<Homophones.Entry> list=homophones.of(ch,60);
  if(list.isEmpty()){Toast.makeText(this,"找不到「"+ch+"」的同音字",Toast.LENGTH_SHORT).show();return;}
  handler.removeCallbacks(predictTask);epoch++; // late AI results must not replace this list
  String prefix=word.substring(0,word.length()-ch.length());
  bar.removeAllViews();
  TextView close=label("✕");close.setTextSize(18);close.setBackground(keyDrawable(0x00000000,keyPressed));close.setContentDescription("關閉同音字");
  close.setOnClickListener(v->refresh());bar.addView(close,new LinearLayout.LayoutParams(-2,-1));
  bar.addView(label("「"+ch+"」同音"),new LinearLayout.LayoutParams(-2,-1));
  for(Homophones.Entry e:list){
   SpannableString text=new SpannableString(e.text+" "+e.code);
   text.setSpan(new RelativeSizeSpan(0.6f),e.text.length(),text.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
   text.setSpan(new ForegroundColorSpan(barText),e.text.length(),text.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
   TextView t=label("");t.setText(text);t.setTextSize(20);t.setTextColor(keyText);
   t.setBackground(keyDrawable(0x00000000,keyPressed));t.setPadding(dp(12),0,dp(12),0);
   t.setContentDescription(e.text+"，字碼 "+e.code);
   String pick=prefix+e.text;
   t.setOnClickListener(v->{learn(null,pick);commit(pick);});
   bar.addView(t,new LinearLayout.LayoutParams(-2,-1));
  }
 }
 private void refresh(){handler.removeCallbacks(predictTask);if(preedit==null||decoder==null||(voice!=null&&voice.active()))return;epoch++;String raw=buffer.toString();preedit.setText(raw);preedit.setVisibility(raw.isEmpty()?View.GONE:View.VISIBLE);updateToolbarVisibility(raw.isEmpty());candidates=decoder.decode(raw);if(dict!=null&&getSharedPreferences("config",MODE_PRIVATE).getBoolean("learn",true))candidates=dict.preferred(raw,candidates);bar.removeAllViews();numberShortcuts=false;if(raw.isEmpty()){
  String digits=typedDigits();
  List<QuickPhraseBook.Entry> numbered=digits.isEmpty()?Collections.emptyList():quickPhrases.matches(digits);
  if(!numbered.isEmpty()){
   numberShortcuts=true;
   for(QuickPhraseBook.Entry entry:numbered)quickPhraseCandidate(entry,numbered.size()>1,digits);
   return;
  }
  ClipboardStore.Item recentShot=latestTopBarScreenshot();
  List<String> local=localSuggestions();
  if(!local.isEmpty())showPredictions(local);
  else if(recentShot!=null)addScreenshotChip(recentShot);
  else bar.addView(label(english?"英文模式 · 點左下角「英」切回嘸蝦米":beforeCursor().isEmpty()?"輸入字碼開始打字":"暫無接續詞，請繼續輸入字碼"),new LinearLayout.LayoutParams(-2,-1));
  return;
 }
 List<QuickPhraseBook.Entry> shortcuts=passwordField||english?Collections.emptyList():quickPhrases.matches(raw);
 for(QuickPhraseBook.Entry shortcut:shortcuts)quickPhraseCandidate(shortcut,shortcuts.size()>1,"");
 if(candidates.isEmpty()&&shortcuts.isEmpty())bar.addView(label("未匹配字碼；空白鍵輸出英文"),new LinearLayout.LayoutParams(-2,-1));
 for(int i=0;i<candidates.size();i++)candidate(candidates.get(i),i==0,raw);
 if(shortcuts.isEmpty()&&InputRules.useAi(composedText()))schedulePredict();
 }
 private void loadQuickPhrases(){
  try{quickPhrases=new QuickPhraseStore(this).load();}
  catch(IllegalArgumentException e){quickPhrases=new QuickPhraseBook();Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show();}
 }
 /** Digits go straight into the field, so a numeric code is read back from the text before the cursor. */
 private String typedDigits(){
  if(passwordField||quickPhrases.entries().isEmpty())return "";
  InputConnection ic=getCurrentInputConnection();CharSequence cs=ic==null?null:ic.getTextBeforeCursor(17,0);
  return InputRules.trailingDigits(cs==null?"":cs.toString());
 }
 /** typed: digits already in the field that the phrase replaces; empty for a pending letter code. */
 private void quickPhraseCandidate(QuickPhraseBook.Entry entry,boolean multiple,String typed){
  String title=entry.name+(multiple?" · "+entry.preview(16):"");
  TextView item=label("📌 "+title);item.setTextSize(19);item.setTextColor(accent);
  item.setBackground(keyDrawable(0x00000000,keyPressed));item.setContentDescription("常用字串："+title+"，點選插入完整內容");
  bar.addView(item,new LinearLayout.LayoutParams(-2,-1));
  item.setOnClickListener(v->{
   cancelVoice();handler.removeCallbacks(predictTask);epoch++;
   InputConnection ic=getCurrentInputConnection();if(ic==null)return;
   if(!typed.isEmpty()&&!typed.equals(typedDigits())){refresh();return;} // the cursor moved; delete nothing
   ic.beginBatchEdit();
   if(!typed.isEmpty())ic.deleteSurroundingText(typed.length(),0);
   ic.commitText(entry.text,1);ic.endBatchEdit();buffer.setLength(0);lastWord="";
   // Literal snippets do not enter learned picks/habits or trigger an AI request.
   refresh();
  });
 }
 private void ai(){
  cancelVoice();
  if(secure){Toast.makeText(this,"密碼欄位不使用 AI",Toast.LENGTH_SHORT).show();return;}
  requestAi(true);
 }
 private void toggleVoice(){
  setClipboardPanelOpen(false);
  if(secure){Toast.makeText(this,"此欄位不使用語音輸入",Toast.LENGTH_SHORT).show();return;}
  if(voice==null)return;
  if(voice.active()){
   if(voice.processing())Toast.makeText(this,"正在轉成文字，請稍候",Toast.LENGTH_SHORT).show();
   else voice.stop();
   return;
  }
  if(buffer.length()>0){Toast.makeText(this,"請先完成目前選字，再點 🎤 語音輸入",Toast.LENGTH_SHORT).show();return;}
  if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
   try{startActivity(new android.content.Intent(this,VoicePermissionActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));}
   catch(RuntimeException e){Toast.makeText(this,"請開啟 Boshi 設定允許麥克風權限",Toast.LENGTH_LONG).show();}
   return;
  }
  if(getCurrentInputConnection()==null){voiceError("請先點一下輸入框，再點 🎤");return;}
  handler.removeCallbacks(predictTask);epoch++;voice.start(speechServices());
 }
 /** Last working service first, then system default, Google TTS speech service, Google App, then others. */
 private List<String> speechServices(){
  List<String> tts=new ArrayList<>(),google=new ArrayList<>(),others=new ArrayList<>();
  try{
   for(android.content.pm.ResolveInfo r:getPackageManager().queryIntentServices(new android.content.Intent(android.speech.RecognitionService.SERVICE_INTERFACE),0)){
    if(r.serviceInfo==null)continue;
    String name=new android.content.ComponentName(r.serviceInfo.packageName,r.serviceInfo.name).flattenToString();
    if(r.serviceInfo.packageName.equals("com.google.android.tts"))tts.add(name);
    else if(r.serviceInfo.packageName.equals("com.google.android.googlequicksearchbox"))google.add(name);
    else others.add(name);
   }
  }catch(RuntimeException ignored){}
  String saved=getSharedPreferences("config",MODE_PRIVATE).getString(PREF_VOICE_SERVICE,null);
  String preferred=saved==null?null:(VOICE_DEFAULT_SENTINEL.equals(saved)?"":saved);
  boolean defaultAvailable=android.speech.SpeechRecognizer.isRecognitionAvailable(this);
  return VoiceInputController.orderServices(tts,google,others,defaultAvailable,preferred,failedVoiceServices);
 }
 /** Amber: opening; red: the microphone is really on; blue: turning speech into text. */
 private void paintVoiceKey(boolean active){
  if(!active){voiceKey.setTextColor(accent);voiceKey.setBackground(keyDrawable(keyFn,keyPressed));return;}
  voiceKey.setTextColor(0xffffffff);
  voiceKey.setBackground(keyDrawable(voice.processing()?0xff1a73e8:voice.hearing()?0xffd93025:0xffb06000,keyPressed));
 }
 /** Stays in the candidate row until the next key, because some phones hide a keyboard's toasts. */
 private void voiceError(String message){
  if(bar==null)return;
  bar.removeAllViews();TextView t=label("⚠ "+message);t.setTextColor(accent);bar.addView(t,new LinearLayout.LayoutParams(-2,-1));
 }
 private void cancelVoice(){if(voice!=null)voice.cancel();}

 // --- Clipboard toolbar, recent screenshot quick-paste chip, and clipboard panel ---

 private ImageView toolbarIcon(int drawableRes,String description,Runnable action){
  ImageView iv=new ImageView(this);
  iv.setImageResource(drawableRes);
  iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
  iv.setPadding(dp(8),dp(8),dp(8),dp(8));
  iv.setColorFilter(barText);
  iv.setBackground(keyDrawable(0x00000000,keyPressed));
  iv.setContentDescription(description);
  iv.setOnClickListener(v->{v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);action.run();});
  return iv;
 }
 private LinearLayout.LayoutParams toolbarIconParams(){
  LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(40),dp(40));
  lp.setMargins(dp(1),dp(4),dp(1),dp(4));
  return lp;
 }
 private void updateToolbarVisibility(boolean show){
  int vis=show?View.VISIBLE:View.GONE;
  if(clipboardBtn!=null){
   clipboardBtn.setVisibility(vis);
   clipboardBtn.setColorFilter(clipboardPanelOpen?accent:barText);
   clipboardBtn.setBackground(keyDrawable(clipboardPanelOpen?keyFn:0x00000000,keyPressed));
  }
  if(settingsBtn!=null)settingsBtn.setVisibility(vis);
 }
 private void openSettings(){
  cancelVoice();
  setClipboardPanelOpen(false);
  try{startActivity(new Intent(this,SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));}
  catch(RuntimeException e){Toast.makeText(this,"無法開啟 Boshi 設定",Toast.LENGTH_SHORT).show();}
 }
 private void initClipboard(){
  if(clipboardStore==null)clipboardStore=new ClipboardStore();
  if(clipListener==null){
   ClipboardManager cm=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
   if(cm!=null){
    clipListener=()->clipboardStore.capturePrimaryClip(this,()->{
     refresh();
     if(clipboardPanelOpen)renderClipboardPanel();
    });
    try{cm.addPrimaryClipChangedListener(clipListener);}catch(RuntimeException ignored){}
   }
  }
  ensureMediaObserver();
 }
 private void ensureMediaObserver(){
  boolean want=ClipboardStore.isEnabled(this)&&ClipboardStore.isScreenshotsEnabled(this)&&ClipboardStore.hasAnyMediaPermission(this);
  if(want&&!mediaObserverRegistered){
   if(mediaObserver==null){
    mediaObserver=new ContentObserver(handler){
     @Override public void onChange(boolean selfChange){onChange(selfChange,null);}
     @Override public void onChange(boolean selfChange,Uri uri){
      handler.removeCallbacks(mediaRefreshTask);
      handler.postDelayed(mediaRefreshTask,250);
     }
    };
   }
   try{
    getContentResolver().registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,true,mediaObserver);
    mediaObserverRegistered=true;
   }catch(RuntimeException ignored){}
  }else if(!want&&mediaObserverRegistered){
   unregisterMediaObserver();
  }
 }
 private void unregisterMediaObserver(){
  if(mediaObserverRegistered&&mediaObserver!=null){
   try{getContentResolver().unregisterContentObserver(mediaObserver);}catch(RuntimeException ignored){}
   mediaObserverRegistered=false;
  }
 }
 private void syncClipboardAndScreenshots(boolean allowPendingRetry){
  if(clipboardStore==null)return;
  clipboardStore.capturePrimaryClip(this,()->{
   refresh();
   if(clipboardPanelOpen)renderClipboardPanel();
  });
  syncScreenshots(allowPendingRetry);
 }
 private void syncScreenshots(boolean allowPendingRetry){
  if(clipboardStore==null)return;
  clipboardStore.refreshScreenshotsAsync(this,sawPending->{
   refresh();
   if(clipboardPanelOpen)renderClipboardPanel();
   if(sawPending&&allowPendingRetry){
    handler.removeCallbacks(pendingRetryTask);
    handler.postDelayed(pendingRetryTask,700);
   }
  });
 }
 private ClipboardStore.Item latestTopBarScreenshot(){
  if(clipboardStore==null||secure||passwordField||!ClipboardRules.acceptsImages(currentEditorMimeTypes))return null;
  return clipboardStore.latestTopBarScreenshot(this);
 }
 private void addScreenshotChip(ClipboardStore.Item shot){
  LinearLayout chip=new LinearLayout(this);
  chip.setOrientation(LinearLayout.HORIZONTAL);
  chip.setGravity(Gravity.CENTER_VERTICAL);
  chip.setPadding(dp(4),dp(3),dp(10),dp(3));
  GradientDrawable bg=new GradientDrawable();
  bg.setColor(keyBg);bg.setCornerRadius(dp(8));bg.setStroke(dp(1),accent);
  StateListDrawable sel=new StateListDrawable();
  sel.addState(new int[]{android.R.attr.state_pressed},shape(keyPressed));
  sel.addState(new int[]{},bg);
  chip.setBackground(sel);
  chip.setContentDescription("貼上最近螢幕截圖");

  ImageView thumb=roundedThumbnail(dp(34),dp(34),dp(5));
  clipboardStore.loadThumbnailAsync(this,shot,dp(72),bmp->{if(bmp!=null)thumb.setImageBitmap(bmp);});
  chip.addView(thumb,new LinearLayout.LayoutParams(dp(34),dp(34)));

  TextView caption=new TextView(this);
  caption.setText("貼上截圖");
  caption.setTextSize(14);
  caption.setTextColor(accent);
  caption.setTypeface(null,Typeface.BOLD);
  caption.setPadding(dp(6),0,0,0);
  chip.addView(caption,new LinearLayout.LayoutParams(-2,-2));

  chip.setOnClickListener(v->{v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);commitImageItem(shot);});
  LinearLayout.LayoutParams chipLp=new LinearLayout.LayoutParams(-2,dp(40));
  chipLp.setMargins(dp(2),dp(4),dp(2),dp(4));
  bar.addView(chip,chipLp);

  TextView dismiss=label("✕");
  dismiss.setTextSize(14);dismiss.setPadding(dp(6),0,dp(8),0);
  dismiss.setBackground(keyDrawable(0x00000000,keyPressed));
  dismiss.setContentDescription("略過這張截圖");
  dismiss.setOnClickListener(v->{clipboardStore.markTopBarHandled(this,shot.id);refresh();});
  bar.addView(dismiss,new LinearLayout.LayoutParams(-2,-1));
 }
 private ImageView roundedThumbnail(int w,int h,int radius){
  ImageView iv=new ImageView(this);
  iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
  iv.setBackgroundColor(keyFn);
  iv.setClipToOutline(true);
  iv.setOutlineProvider(new ViewOutlineProvider(){
   @Override public void getOutline(View view,Outline outline){outline.setRoundRect(0,0,view.getWidth(),view.getHeight(),radius);}
  });
  return iv;
 }
 private void commitImageItem(ClipboardStore.Item item){
  if(clipboardStore==null||item==null||!item.isImage)return;
  cancelVoice();handler.removeCallbacks(predictTask);epoch++;
  if(getCurrentInputConnection()==null){voiceError("請先點一下輸入框再貼上圖片");return;}
  final int session=inputSessionId;
  clipboardStore.prepareCommitContentAsync(this,item,currentEditorMimeTypes,(prepared,unsupportedEditor)->{
   if(session!=inputSessionId)return;
   InputConnection ic=getCurrentInputConnection();
   if(ic==null){voiceError("輸入框已關閉，圖片沒有貼上");return;}
   if(unsupportedEditor){
    voiceError("此輸入框不支援直接貼上圖片");
    Toast.makeText(this,"此輸入框不支援直接貼上圖片",Toast.LENGTH_SHORT).show();
    return;
   }
   if(prepared==null){
    voiceError("無法讀取這張截圖，請確認相片權限");
    Toast.makeText(this,"無法讀取這張截圖",Toast.LENGTH_SHORT).show();
    return;
   }
   ClipDescription desc=new ClipDescription(prepared.label,new String[]{prepared.mimeType});
   InputContentInfo contentInfo=new InputContentInfo(prepared.contentUri,desc,null);
   boolean ok=false;
   try{ok=ic.commitContent(contentInfo,InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,null);}
   catch(RuntimeException ignored){}
   if(ok){
    clipboardStore.markTopBarHandled(this,item.id);
    setClipboardPanelOpen(false);
    refresh();
   }else{
    voiceError("此輸入框不支援直接附加圖片");
    Toast.makeText(this,"此輸入框不支援直接附加圖片",Toast.LENGTH_SHORT).show();
   }
  });
 }
 private void toggleClipboardPanel(){
  cancelVoice();
  setClipboardPanelOpen(!clipboardPanelOpen);
 }
 private void setClipboardPanelOpen(boolean open){
  if(clipboardPanel==null||keys==null){clipboardPanelOpen=false;return;}
  if(clipboardPanelOpen==open){updateToolbarVisibility(buffer.length()==0&&(voice==null||!voice.active()));return;}
  clipboardPanelOpen=open;
  if(open){
   int panelHeight=keys.getHeight()>0?keys.getHeight():dp(keyHeight*4);
   clipboardPanel.setLayoutParams(new LinearLayout.LayoutParams(-1,panelHeight));
   keys.setVisibility(View.GONE);
   clipboardPanel.setVisibility(View.VISIBLE);
   ensureMediaObserver();
   syncClipboardAndScreenshots(true);
   renderClipboardPanel();
  }else{
   clipboardPanel.setVisibility(View.GONE);
   keys.setVisibility(View.VISIBLE);
  }
  updateToolbarVisibility(buffer.length()==0&&(voice==null||!voice.active()));
 }
 private void renderClipboardPanel(){
  if(clipboardPanel==null||clipboardStore==null)return;
  clipboardPanel.removeAllViews();
  boolean enabled=ClipboardStore.isEnabled(this);

  LinearLayout header=new LinearLayout(this);
  header.setOrientation(LinearLayout.HORIZONTAL);
  header.setGravity(Gravity.CENTER_VERTICAL);
  header.setPadding(dp(4),dp(2),dp(8),dp(2));
  TextView back=label("←");back.setTextSize(20);back.setTextColor(keyText);
  back.setBackground(keyDrawable(0x00000000,keyPressed));back.setContentDescription("返回鍵盤");
  back.setOnClickListener(v->setClipboardPanelOpen(false));
  header.addView(back,new LinearLayout.LayoutParams(dp(40),dp(40)));
  TextView title=label("剪貼簿");title.setTextSize(16);title.setTextColor(keyText);title.setTypeface(null,Typeface.BOLD);
  header.addView(title,new LinearLayout.LayoutParams(0,-2,1));

  List<ClipboardStore.Item> shots=enabled&&ClipboardStore.isScreenshotsEnabled(this)?clipboardStore.screenshots():Collections.emptyList();
  List<ClipboardStore.Item> texts=enabled?clipboardStore.textItems():Collections.emptyList();
  if(enabled&&(!shots.isEmpty()||!texts.isEmpty())){
   TextView clear=label("清空");clear.setTextSize(14);clear.setTextColor(accent);
   clear.setBackground(keyDrawable(0x00000000,keyPressed));
   clear.setOnClickListener(v->{clipboardStore.clearAll(this);renderClipboardPanel();refresh();});
   header.addView(clear,new LinearLayout.LayoutParams(-2,dp(36)));
  }

  Switch toggle=new Switch(this);
  toggle.setChecked(enabled);
  toggle.setContentDescription("剪貼簿開關");
  toggle.setOnCheckedChangeListener((btn,on)->{
   ClipboardStore.setEnabled(this,on);
   ensureMediaObserver();
   if(on)syncClipboardAndScreenshots(true);
   renderClipboardPanel();
   refresh();
  });
  header.addView(toggle,new LinearLayout.LayoutParams(-2,-2));
  clipboardPanel.addView(header,new LinearLayout.LayoutParams(-1,dp(44)));

  ScrollView scroll=new ScrollView(this);
  LinearLayout content=new LinearLayout(this);
  content.setOrientation(LinearLayout.VERTICAL);
  content.setPadding(dp(8),dp(4),dp(8),dp(12));
  scroll.addView(content,new FrameLayout.LayoutParams(-1,-2));
  clipboardPanel.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));

  if(!enabled){
   TextView off=new TextView(this);
   off.setText("剪貼簿已關閉。\n開啟右上角開關，即可暫存最近螢幕截圖與複製的文字，點一下直接貼上。");
   off.setTextSize(14);off.setTextColor(barText);off.setGravity(Gravity.CENTER);
   off.setPadding(dp(16),dp(28),dp(16),dp(16));
   content.addView(off);
   TextView turnOn=new TextView(this);
   turnOn.setText("開啟剪貼簿");turnOn.setTextSize(15);turnOn.setTextColor(0xffffffff);turnOn.setGravity(Gravity.CENTER);
   turnOn.setTypeface(null,Typeface.BOLD);turnOn.setBackground(keyDrawable(accent,keyPressed));
   turnOn.setPadding(dp(20),dp(10),dp(20),dp(10));
   turnOn.setOnClickListener(v->{
    ClipboardStore.setEnabled(this,true);
    ensureMediaObserver();syncClipboardAndScreenshots(true);
    renderClipboardPanel();refresh();
   });
   LinearLayout.LayoutParams btnLp=new LinearLayout.LayoutParams(-2,-2);btnLp.gravity=Gravity.CENTER_HORIZONTAL;
   content.addView(turnOn,btnLp);
   return;
  }

  if(ClipboardStore.isScreenshotsEnabled(this)&&ClipboardStore.mediaPermissionState(this)!=ClipboardStore.PERM_FULL){
   int permState=ClipboardStore.mediaPermissionState(this);
   LinearLayout banner=new LinearLayout(this);
   banner.setOrientation(LinearLayout.HORIZONTAL);banner.setGravity(Gravity.CENTER_VERTICAL);
   banner.setPadding(dp(10),dp(8),dp(10),dp(8));
   banner.setBackground(shape(keyFn));
   TextView msg=new TextView(this);
   msg.setText(permState==ClipboardStore.PERM_PARTIAL?"目前僅允許部分相片，新截圖可能無法自動出現":"允許相片權限以自動顯示最近的螢幕截圖");
   msg.setTextSize(13);msg.setTextColor(keyText);
   banner.addView(msg,new LinearLayout.LayoutParams(0,-2,1));
   TextView allow=new TextView(this);
   allow.setText("允許");allow.setTextSize(13);allow.setTextColor(0xffffffff);allow.setTypeface(null,Typeface.BOLD);
   allow.setBackground(keyDrawable(0xffb06000,keyPressed));allow.setPadding(dp(12),dp(6),dp(12),dp(6));
   allow.setOnClickListener(v->{
    try{startActivity(new Intent(this,MediaPermissionActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));}
    catch(RuntimeException e){Toast.makeText(this,"請開啟 Boshi 設定允許相片權限",Toast.LENGTH_LONG).show();}
   });
   banner.addView(allow,new LinearLayout.LayoutParams(-2,-2));
   LinearLayout.LayoutParams bLp=new LinearLayout.LayoutParams(-1,-2);bLp.setMargins(0,0,0,dp(8));
   content.addView(banner,bLp);
  }

  if(!shots.isEmpty()){
   TextView sh=new TextView(this);
   sh.setText("最近螢幕截圖（點一下附加到輸入框）");
   sh.setTextSize(13);sh.setTextColor(barText);sh.setPadding(dp(2),dp(2),dp(2),dp(6));
   content.addView(sh);
   long now=System.currentTimeMillis();
   int cols=3;
   for(int i=0;i<shots.size();i+=cols){
    LinearLayout gridRow=new LinearLayout(this);gridRow.setOrientation(LinearLayout.HORIZONTAL);
    for(int c=0;c<cols;c++){
     int idx=i+c;
     if(idx>=shots.size()){gridRow.addView(new View(this),new LinearLayout.LayoutParams(0,dp(92),1));continue;}
     ClipboardStore.Item shot=shots.get(idx);
     FrameLayout card=new FrameLayout(this);
     card.setBackground(keyDrawable(keyBg,keyPressed));
     card.setClipToOutline(true);
     card.setOutlineProvider(new ViewOutlineProvider(){@Override public void getOutline(View view,Outline outline){outline.setRoundRect(0,0,view.getWidth(),view.getHeight(),dp(8));}});
     ImageView iv=roundedThumbnail(dp(96),dp(92),dp(8));
     clipboardStore.loadThumbnailAsync(this,shot,dp(180),bmp->{if(bmp!=null)iv.setImageBitmap(bmp);});
     card.addView(iv,new FrameLayout.LayoutParams(-1,-1));
     TextView badge=new TextView(this);
     badge.setText(ClipboardRules.relativeTimeLabel(shot.timestampMs,now));
     badge.setTextSize(11);badge.setTextColor(0xffffffff);
     badge.setBackgroundColor(0x99000000);badge.setPadding(dp(6),dp(2),dp(6),dp(2));
     FrameLayout.LayoutParams badgeLp=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);
     card.addView(badge,badgeLp);
     card.setContentDescription("截圖，"+badge.getText()+"，點一下貼上");
     card.setOnClickListener(v->{v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);commitImageItem(shot);});
     LinearLayout.LayoutParams cLp=new LinearLayout.LayoutParams(0,dp(92),1);
     cLp.setMargins(dp(3),dp(3),dp(3),dp(3));
     gridRow.addView(card,cLp);
    }
    content.addView(gridRow,new LinearLayout.LayoutParams(-1,-2));
   }
  }

  if(!texts.isEmpty()){
   TextView th=new TextView(this);
   th.setText("最近複製的文字");
   th.setTextSize(13);th.setTextColor(barText);th.setPadding(dp(2),dp(8),dp(2),dp(6));
   content.addView(th);
   for(ClipboardStore.Item item:texts){
    LinearLayout row=new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);
    row.setBackground(keyDrawable(keyBg,keyPressed));
    row.setPadding(dp(10),dp(8),dp(4),dp(8));
    TextView tv=new TextView(this);
    tv.setText(item.text);tv.setTextSize(14);tv.setTextColor(keyText);
    tv.setMaxLines(2);tv.setEllipsize(TextUtils.TruncateAt.END);
    row.addView(tv,new LinearLayout.LayoutParams(0,-2,1));
    row.setOnClickListener(v->{
     v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
     setClipboardPanelOpen(false);
     lastWord="";commit(item.text);
    });
    TextView del=label("✕");del.setTextSize(14);del.setPadding(dp(8),dp(4),dp(8),dp(4));
    del.setBackground(keyDrawable(0x00000000,keyPressed));del.setContentDescription("刪除此項目");
    del.setOnClickListener(v->{clipboardStore.deleteItem(this,item);renderClipboardPanel();});
    row.addView(del,new LinearLayout.LayoutParams(-2,-2));
    LinearLayout.LayoutParams rLp=new LinearLayout.LayoutParams(-1,-2);rLp.setMargins(0,dp(3),0,dp(3));
    content.addView(row,rLp);
   }
  }

  if(shots.isEmpty()&&texts.isEmpty()){
   TextView empty=new TextView(this);
   empty.setText(ClipboardStore.isScreenshotsEnabled(this)?"目前沒有剪貼簿內容。\n截圖或複製文字後，會自動顯示在這裡。":"目前沒有剪貼簿文字。\n可在設定 → 剪貼簿開啟「在剪貼簿中儲存最近的螢幕截圖」。");
   empty.setTextSize(14);empty.setTextColor(barText);empty.setGravity(Gravity.CENTER);
   empty.setPadding(dp(16),dp(28),dp(16),dp(16));
   content.addView(empty);
  }
 }
 private static String[] extractEditorMimeTypes(EditorInfo info){
  if(info==null)return null;
  if(info.contentMimeTypes!=null&&info.contentMimeTypes.length>0)return info.contentMimeTypes;
  if(info.extras!=null){
   String[] androidx=info.extras.getStringArray("androidx.core.view.inputmethod.EditorInfoCompat.CONTENT_MIME_TYPES");
   if(androidx!=null&&androidx.length>0)return androidx;
   String[] support=info.extras.getStringArray("android.support.v13.view.inputmethod.EditorInfoCompat.CONTENT_MIME_TYPES");
   if(support!=null&&support.length>0)return support;
  }
  return null;
 }

 @Override public void onFinishInputView(boolean finishingInput){cancelVoice();setClipboardPanelOpen(false);handler.removeCallbacks(predictTask);handler.removeCallbacks(mediaRefreshTask);handler.removeCallbacks(pendingRetryTask);epoch++;super.onFinishInputView(finishingInput);}
 @Override public void onDestroy(){
  cancelVoice();
  handler.removeCallbacks(predictTask);handler.removeCallbacks(mediaRefreshTask);handler.removeCallbacks(pendingRetryTask);
  unregisterMediaObserver();
  if(clipListener!=null){
   ClipboardManager cm=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
   if(cm!=null)try{cm.removePrimaryClipChangedListener(clipListener);}catch(RuntimeException ignored){}
   clipListener=null;
  }
  if(clipboardStore!=null){clipboardStore.shutdown();clipboardStore=null;}
  super.onDestroy();
 }
 @Override public void onFinishInput(){
  cancelVoice();
  setClipboardPanelOpen(false);
  handler.removeCallbacks(predictTask);epoch++;buffer.setLength(0);
  if(repeat!=null){handler.removeCallbacks(repeat);repeat=null;}
  super.onFinishInput();
 }
}
