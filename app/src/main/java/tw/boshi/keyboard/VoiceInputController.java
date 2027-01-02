package tw.boshi.keyboard;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Uses the phone's speech-to-text service; never creates an audio file or sends a chat message. */
final class VoiceInputController {
 static final long FALLBACK_START_TIMEOUT_MS = 2500;
 static final long FINAL_START_TIMEOUT_MS = 5000;

 interface Listener {
  void onState(String text,boolean listening,boolean active);
  void onText(String text);
  void onError(String text);
  default void onServiceReady(String service){}
  default void onServiceFailed(String service){}
 }
 private final Context context;
 private final Listener listener;
 private final VoiceInputSession session=new VoiceInputSession();
 private final Handler handler=new Handler(Looper.getMainLooper());
 private SpeechRecognizer recognizer;
 private Runnable timeout;

 VoiceInputController(Context context,Listener listener){this.context=context;this.listener=listener;}
 boolean active(){return session.active();}
 boolean processing(){return session.processing();}

 /** True once the speech service reports that the microphone is really open. */
 boolean hearing(){return session.listening()&&ready;}

 /**
  * Orders available speech recognition services to minimize startup delay:
  * 1. Last working service (when still installed and not recently failed)
  * 2. System default ("") — matches the phone's own configured speech provider
  * 3. Google Speech Recognition & Synthesis (com.google.android.tts)
  * 4. Google App (com.google.android.googlequicksearchbox)
  * 5. Other installed RecognitionServices
  * Services that recently timed out or faulted are demoted to the end.
  */
 static List<String> orderServices(List<String> ttsServices,List<String> googleServices,List<String> otherServices,
                                   boolean defaultAvailable,String preferred,Set<String> failed){
  LinkedHashSet<String> base=new LinkedHashSet<>();
  boolean anyInstalled=(ttsServices!=null&&!ttsServices.isEmpty())
   ||(googleServices!=null&&!googleServices.isEmpty())
   ||(otherServices!=null&&!otherServices.isEmpty());
  if(defaultAvailable||!anyInstalled)base.add("");
  if(ttsServices!=null)base.addAll(ttsServices);
  if(googleServices!=null)base.addAll(googleServices);
  if(otherServices!=null)base.addAll(otherServices);

  List<String> healthy=new ArrayList<>(),demoted=new ArrayList<>();
  if(preferred!=null&&base.contains(preferred)&&(failed==null||!failed.contains(preferred))){
   healthy.add(preferred);
  }
  for(String s:base){
   if(healthy.contains(s))continue;
   if(failed!=null&&failed.contains(s))demoted.add(s);
   else healthy.add(s);
  }
  healthy.addAll(demoted);
  return healthy;
 }

 void start(){start(Collections.singletonList(""));}
 /** services: flattened RecognitionService names in order of preference; "" is the system default. */
 void start(List<String> services){
  if(active())return;
  boolean named=false;for(String s:services)if(!s.isEmpty())named=true;
  if(!named&&!SpeechRecognizer.isRecognitionAvailable(context)){listener.onError("手機未提供語音辨識服務，請先啟用 Google 語音辨識或系統語音服務");return;}
  this.services=new ArrayList<>(services);serviceIndex=0;partial="";
  currentToken=session.start();open(currentToken);
 }

 private boolean live(int token,int openedAttempt){return session.current(token)&&openedAttempt==attempt;}
 private void markReady(){
  if(!ready){
   ready=true;
   if(serviceIndex<services.size())listener.onServiceReady(services.get(serviceIndex));
   arm(45000,this::stop);
  }
 }

 private void open(int token){
  final int opened=++attempt;ready=false;String service=services.get(serviceIndex);
  try{
   recognizer=service.isEmpty()?SpeechRecognizer.createSpeechRecognizer(context)
    :SpeechRecognizer.createSpeechRecognizer(context,ComponentName.unflattenFromString(service));
   recognizer.setRecognitionListener(new RecognitionListener(){
    public void onReadyForSpeech(Bundle b){if(live(token,opened)&&session.listening()){markReady();listener.onState("麥克風已開啟，請說話",true,true);}}
    public void onBeginningOfSpeech(){if(live(token,opened)&&session.listening()){markReady();listener.onState("聽到聲音了，說完點 ■",true,true);}}
    public void onRmsChanged(float rms){}
    public void onBufferReceived(byte[] audio){} // Audio is not retained by Boshi.
    public void onEndOfSpeech(){
     if(!live(token,opened))return;
     session.stop(token);listener.onState(partial.isEmpty()?"正在轉成文字…":partial,false,true);
     arm(15000,()->fail(token,"語音辨識逾時，請再試一次"));
    }
    public void onError(int error){
     if(!live(token,opened))return;
     if(serviceFault(error)&&tryNext(token))return;
     fail(token,errorMessage(error));
    }
    public void onResults(Bundle results){
     if(!live(token,opened))return;
     String text=firstResult(results);
     if(text.isEmpty())fail(token,"沒有辨識到文字，請再試一次");else succeed(token,text);
    }
    public void onPartialResults(Bundle results){
     if(!live(token,opened))return;
     String text=firstResult(results);
     if(text.isEmpty())return;
     partial=text;if(session.listening())markReady();
     listener.onState(text,session.listening(),true);
    }
    public void onEvent(int event,Bundle params){}
   });
   Intent intent=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
   intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
   intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE,"zh-TW");
   intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true);
   intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,1);
   listener.onState("正在啟動麥克風…",true,true);
   long startTimeout=serviceIndex+1<services.size()?FALLBACK_START_TIMEOUT_MS:FINAL_START_TIMEOUT_MS;
   arm(startTimeout,()->{if(live(token,opened)&&!tryNext(token))fail(token,"語音服務沒有回應，請確認系統語音服務已啟用並允許麥克風");});
   recognizer.startListening(intent);
  }catch(SecurityException e){if(!tryNext(token))fail(token,"請允許 Boshi 使用麥克風後再試一次");}
  catch(RuntimeException e){if(!tryNext(token))fail(token,"無法啟動語音辨識，請檢查手機的語音服務");}
 }
 /** Moves to the next speech service, but only while nothing has been heard yet. */
 private boolean tryNext(int token){
  if(!session.current(token)||!session.listening()||!partial.isEmpty())return false;
  if(serviceIndex<services.size())listener.onServiceFailed(services.get(serviceIndex));
  if(serviceIndex+1>=services.size())return false;
  serviceIndex++;dispose();open(token);return true;
 }
 /** Faults of the service itself, not of the speech or the network. */
 private static boolean serviceFault(int error){
  // 4 server, 5 client, 8 busy, 9 permission, 10 too many requests, 11 disconnected, 12/13 language, 14 cannot check
  return error==4||error==5||error>=8;
 }

 void stop(){
  if(!session.listening()||recognizer==null)return;
  if(!ready){cancel();return;} // the microphone never opened, so there is nothing to wait for
  // The token is captured by the recognizer callbacks; no new session may start while processing.
  final int token=currentToken;
  session.stop(token);
  listener.onState("正在轉成文字…",false,true);
  arm(15000,()->fail(token,"語音辨識逾時，請再試一次"));
  try{recognizer.stopListening();}catch(RuntimeException e){fail(token,"無法完成語音辨識，請再試一次");}
 }
 private int currentToken,attempt,serviceIndex;private boolean ready;private String partial="";private List<String> services=new ArrayList<>();

 void cancel(){
  boolean wasActive=active();session.cancel();dispose();
  if(wasActive)listener.onState("",false,false);
 }
 private void succeed(int token,String text){
  if(!session.finish(token))return;
  dispose();listener.onState("",false,false);listener.onText(text);
 }
 private void fail(int token,String text){
  if(!partial.isEmpty()){succeed(token,partial);return;} // keep the words already recognized
  if(!session.finish(token))return;
  dispose();listener.onState("",false,false);listener.onError(text);
 }
 private void arm(long milliseconds,Runnable action){
  if(timeout!=null)handler.removeCallbacks(timeout);
  timeout=action;handler.postDelayed(action,milliseconds);
 }
 private void dispose(){
  if(timeout!=null){handler.removeCallbacks(timeout);timeout=null;}
  SpeechRecognizer old=recognizer;recognizer=null;
  if(old!=null){try{old.cancel();}catch(RuntimeException ignored){}try{old.destroy();}catch(RuntimeException ignored){}}
 }
 private static String firstResult(Bundle result){
  ArrayList<String> values=result==null?null:result.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
  return values==null||values.isEmpty()||values.get(0)==null?"":values.get(0).trim();
 }
 private static String errorMessage(int error){
  switch(error){
   case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:return "麥克風被擋住，請確認 Boshi 和 Google App 都允許麥克風";
   case SpeechRecognizer.ERROR_NO_MATCH:
   case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:return "沒有聽清楚，請再說一次";
   case SpeechRecognizer.ERROR_NETWORK:
   case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:return "語音服務連線失敗，請檢查網路後重試";
   case SpeechRecognizer.ERROR_AUDIO:return "無法使用麥克風，請確認沒有其他程式正在使用";
   case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:return "手機語音服務忙碌，請稍後再試";
   case 12:case 13:return "語音服務沒有中文（台灣）語言，請在 Google 語音設定下載";
   default:return "語音辨識失敗（"+error+"），請再試一次";
  }
 }
}
