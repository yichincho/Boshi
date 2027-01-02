package tw.boshi.keyboard;
import android.content.Context;
import android.os.*;
import android.speech.*;
import java.util.*;
public class VoiceInputControllerTest {
 private static int checks;
 private static class Host implements VoiceInputController.Listener {
  final List<String> texts=new ArrayList<>(),errors=new ArrayList<>(),readyServices=new ArrayList<>(),failedServices=new ArrayList<>();
  public void onState(String text,boolean listening,boolean active){}
  public void onText(String text){texts.add(text);}
  public void onError(String text){errors.add(text);}
  public void onServiceReady(String service){readyServices.add(service);}
  public void onServiceFailed(String service){failedServices.add(service);}
 }
 private static Bundle result(String... text){Bundle b=new Bundle();b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION,new ArrayList<>(Arrays.asList(text)));return b;}
 public static void main(String[] args){
  Host host=new Host();VoiceInputController voice=new VoiceInputController(new Context(),host);
  voice.start();SpeechRecognizer first=SpeechRecognizer.last;
  check(voice.active(),"start activates dictation");
  check("zh-TW".equals(first.intent.extras.get(RecognizerIntent.EXTRA_LANGUAGE)),"request Taiwan Chinese");
  first.listener.onPartialResults(result("暫時文字"));
  check(host.texts.isEmpty(),"partial results are never inserted into the field");
  voice.stop();
  check(voice.processing(),"manual stop waits for final results rather than restarting capture");
  voice.start();check(SpeechRecognizer.last==first,"cannot start another recognition while processing");
  first.listener.onResults(result("  語音輸入測試  ","alternative"));
  check(host.texts.equals(Arrays.asList("語音輸入測試")),"only final best text is inserted");
  check(!voice.active()&&first.destroyed,"success cleans up microphone session");
  first.listener.onResults(result("重複"));
  check(host.texts.size()==1,"duplicate callbacks cannot insert twice");
  voice.start();SpeechRecognizer cancelled=SpeechRecognizer.last;voice.cancel();
  cancelled.listener.onResults(result("遲到"));
  check(host.texts.size()==1&&!voice.active()&&cancelled.destroyed,"cancelled field session cannot insert late text");
  voice.start();SpeechRecognizer failed=SpeechRecognizer.last;
  failed.listener.onError(SpeechRecognizer.ERROR_NETWORK);
  check(!voice.active()&&failed.destroyed&&host.errors.get(0).contains("連線"),"network error releases mic and explains retry");
  voice.start();SpeechRecognizer empty=SpeechRecognizer.last;empty.listener.onResults(new Bundle());
  check(!voice.active()&&host.texts.size()==1,"empty recognition does not insert anything");
  voice.start();check(!voice.hearing(),"button must not claim the microphone is open while starting");
  SpeechRecognizer.last.listener.onReadyForSpeech(null);check(voice.hearing(),"ready callback means the microphone is open");
  Handler.pending.run();
  check(voice.processing(),"maximum listening timeout requests final text");
  Handler.pending.run();
  check(!voice.active()&&host.errors.get(host.errors.size()-1).contains("逾時"),"processing timeout recovers to idle");
  SpeechRecognizer.available=false;voice.start();
  check(!voice.active()&&host.errors.get(host.errors.size()-1).contains("語音辨識服務"),"missing service gives setup hint");
  SpeechRecognizer.available=true;SpeechRecognizer.deny=true;voice.start();
  check(!voice.active()&&SpeechRecognizer.last.destroyed&&host.errors.get(host.errors.size()-1).contains("麥克風"),"permission error recovers without leaking recognizer");
  SpeechRecognizer.deny=false;voice.start();SpeechRecognizer retry=SpeechRecognizer.last;
  retry.listener.onEndOfSpeech();check(voice.processing(),"automatic end also waits for final results");
  retry.listener.onResults(result("可以再試"));
  check(host.texts.equals(Arrays.asList("語音輸入測試","可以再試")),"new session works after error and cancellation");
  List<String> two=Arrays.asList("google/.A","");
  host.readyServices.clear();host.failedServices.clear();
  voice.start(two);SpeechRecognizer google=SpeechRecognizer.last;check("google/.A".equals(google.service),"preferred service is tried first");
  check(Handler.lastDelay==VoiceInputController.FALLBACK_START_TIMEOUT_MS,"uses fast fallback timeout when another service is available");
  google.listener.onError(5);
  check(voice.active()&&google.destroyed&&SpeechRecognizer.last.service.isEmpty(),"service fault falls back to the next service");
  check(Handler.lastDelay==VoiceInputController.FINAL_START_TIMEOUT_MS,"uses longer final timeout on the last service");
  check(host.failedServices.equals(Arrays.asList("google/.A")),"faulted service is reported so caller can demote it");
  google.listener.onResults(result("舊服務"));check(voice.active(),"callbacks of the abandoned service are ignored");
  SpeechRecognizer.last.listener.onPartialResults(result("先前文字"));
  check(host.readyServices.equals(Arrays.asList("")),"working service is reported once ready");
  SpeechRecognizer.last.listener.onError(SpeechRecognizer.ERROR_NO_MATCH);
  check(host.texts.get(host.texts.size()-1).equals("先前文字")&&!voice.active(),"recognized words survive a missing final result");
  voice.start(two);Handler.pending.run();check(voice.active()&&SpeechRecognizer.last.service.isEmpty(),"silent service is replaced");
  Handler.pending.run();check(!voice.active()&&host.errors.get(host.errors.size()-1).contains("沒有回應"),"no responding service is reported");
  voice.start();voice.stop();check(!voice.active(),"stop before the microphone opens returns to idle");

  // Smart service ordering & demotion
  List<String> fresh=VoiceInputController.orderServices(Arrays.asList("tts/.S"),Arrays.asList("google/.A","google/.B"),Arrays.asList("other/.C"),true,null,Collections.emptySet());
  check(fresh.equals(Arrays.asList("","tts/.S","google/.A","google/.B","other/.C")),"fresh order puts system default and Google TTS before Google App");
  List<String> remembered=VoiceInputController.orderServices(Arrays.asList("tts/.S"),Arrays.asList("google/.A"),Collections.emptyList(),true,"tts/.S",Collections.emptySet());
  check(remembered.equals(Arrays.asList("tts/.S","","google/.A")),"last working service is promoted to first");
  List<String> demoted=VoiceInputController.orderServices(Arrays.asList("tts/.S"),Arrays.asList("google/.A"),Collections.emptyList(),true,"google/.A",new LinkedHashSet<>(Arrays.asList("google/.A")));
  check(demoted.equals(Arrays.asList("","tts/.S","google/.A")),"recently failed service is demoted to the end even if previously preferred");
  List<String> uninstalled=VoiceInputController.orderServices(Arrays.asList("tts/.S"),Collections.emptyList(),Collections.emptyList(),true,"gone/.Old",Collections.emptySet());
  check(uninstalled.equals(Arrays.asList("","tts/.S")),"uninstalled preferred service is ignored cleanly");

  System.out.println("PASS: "+checks+" voice controller checks (test SDK doubles; no hardware recognition)");
 }
 private static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
}
