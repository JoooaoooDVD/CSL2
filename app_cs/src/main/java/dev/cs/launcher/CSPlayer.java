package dev.cs.launcher;

import android.app.Activity;
import android.graphics.Color;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import org.json.*;

/** One Activity-owned, visible YouTube player. UI methods run on the main thread. */
public final class CSPlayer {
 private final Activity host;
 private final String key;
 private final File ready,open;
 private final Handler main=new Handler(Looper.getMainLooper());
 private final ExecutorService worker=Executors.newSingleThreadExecutor();
 private LinearLayout panel;
 private WebView video;
 private int generation;
 private boolean running;
 public CSPlayer(Activity host,File privateDir,String youtubeDataApiKey){
  this.host=host;key=youtubeDataApiKey;privateDir.mkdirs();
  ready=new File(privateDir,"ready");open=new File(privateDir,"open");
 }
 private final Runnable polling=new Runnable(){public void run(){
  if(!running)return;
  try{if(!ready.exists())ready.createNewFile();ready.setLastModified(System.currentTimeMillis());
   if(open.delete())show();
  }catch(IOException ignored){ready.delete();}
  main.postDelayed(this,800);
 }};
 public void resume(){if(!running){running=true;polling.run();}}
 public void pause(){running=false;main.removeCallbacks(polling);ready.delete();open.delete();close();}
 public void destroy(){pause();worker.shutdownNow();}
 private void close(){
  generation++;
  if(video!=null){video.stopLoading();video.loadUrl("about:blank");((ViewGroup)video.getParent()).removeView(video);video.destroy();video=null;}
  if(panel!=null){((ViewGroup)panel.getParent()).removeView(panel);panel=null;}
 }
 private int dp(int d){return Math.round(host.getResources().getDisplayMetrics().density*d);}
 private Button button(String label,View.OnClickListener cb){
  Button b=new Button(host);b.setText(label);b.setOnClickListener(cb);b.setMinWidth(0);return b;
 }
 private void show(){
  close();
  int width=Math.min(dp(390),host.getWindow().getDecorView().getWidth());
  int height=Math.min(dp(288),host.getWindow().getDecorView().getHeight());
  if(width<dp(210)||height<dp(254)){Toast.makeText(host,"More screen space needed",Toast.LENGTH_SHORT).show();return;}
  panel=new LinearLayout(host);panel.setOrientation(LinearLayout.VERTICAL);panel.setBackgroundColor(Color.rgb(20,25,34));
  FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(width,height,Gravity.TOP|Gravity.RIGHT);
  host.addContentView(panel,params);
  LinearLayout row=new LinearLayout(host);panel.addView(row,-1,dp(50));
  EditText field=new EditText(host);field.setSingleLine();field.setHint("YouTube music search");field.setTextColor(Color.WHITE);field.setHintTextColor(Color.LTGRAY);
  row.addView(field,new LinearLayout.LayoutParams(0,-1,1));
  LinearLayout results=new LinearLayout(host);results.setOrientation(LinearLayout.VERTICAL);
  ScrollView list=new ScrollView(host);list.addView(results);panel.addView(list,-1,-1);
  row.addView(button("Find",v->search(field.getText().toString().trim(),results)));
  row.addView(button("X",v->close()));
 }
 private void search(String q,LinearLayout results){
  if(q.isEmpty())return;
  int ticket=++generation;results.removeAllViews();
  TextView info=new TextView(host);info.setTextColor(Color.WHITE);info.setText("Searching YouTube…");results.addView(info);
  if(key==null||key.isEmpty()){info.setText("Launcher needs a restricted YouTube Data API key");return;}
  worker.submit(()->{
   try{
    URL url=new URL("https://www.googleapis.com/youtube/v3/search?part=snippet&type=video&videoCategoryId=10&videoEmbeddable=true&videoSyndicated=true&safeSearch=strict&maxResults=10&q="+URLEncoder.encode(q,"UTF-8"));
    HttpURLConnection c=(HttpURLConnection)url.openConnection();
    c.setConnectTimeout(7000);c.setReadTimeout(9000);c.setInstanceFollowRedirects(false);
    c.setRequestProperty("X-Goog-Api-Key",key);
    c.setRequestProperty("X-Android-Package",host.getPackageName());
    android.content.pm.Signature cert=host.getPackageManager().getPackageInfo(host.getPackageName(),64).signatures[0];
    StringBuilder digest=new StringBuilder();
    for(byte b:java.security.MessageDigest.getInstance("SHA-1").digest(cert.toByteArray()))digest.append(String.format("%02X",b&255));
    c.setRequestProperty("X-Android-Cert",digest.toString());
    StringBuilder data=new StringBuilder();
    try(BufferedReader in=new BufferedReader(new InputStreamReader(c.getInputStream(),"UTF-8"))){
     for(String line;(line=in.readLine())!=null;){data.append(line);if(data.length()>500000)throw new IOException();}
    }finally{c.disconnect();}
    JSONArray hits=new JSONObject(data.toString()).getJSONArray("items");
    main.post(()->{
     if(!running||generation!=ticket)return;
     info.setText(hits.length()==0?"No YouTube results":"YouTube");
     for(int i=0;i<hits.length();i++){
      JSONObject hit=hits.optJSONObject(i);if(hit==null||hit.optJSONObject("id")==null||hit.optJSONObject("snippet")==null)continue;
      String id=hit.optJSONObject("id").optString("videoId");
      if(id.matches("[A-Za-z0-9_-]{11}"))results.addView(button(hit.optJSONObject("snippet").optString("title"),v->play(id)));
     }
    });
   }catch(Exception error){main.post(()->{if(generation==ticket)info.setText("Search failed. Check connection, API key and quota.");});}
  });
 }
 private void play(String id){
  generation++;panel.removeAllViews();
  LinearLayout row=new LinearLayout(host);panel.addView(row,-1,dp(50));
  row.addView(button("YouTube search",v->show()));row.addView(button("Close",v->close()));
  video=new WebView(host);panel.addView(video,-1,-1);
  WebSettings s=video.getSettings();s.setJavaScriptEnabled(true);s.setDomStorageEnabled(true);s.setAllowFileAccess(false);s.setAllowContentAccess(false);
  String base="https://"+host.getPackageName().toLowerCase(java.util.Locale.ROOT)+"/";
  video.loadDataWithBaseURL(base,"<meta name='viewport' content='width=device-width,initial-scale=1'><body style='margin:0;background:black'><iframe style='border:0;width:100%;height:100%' allow='encrypted-media; picture-in-picture' src='https://www.youtube.com/embed/"+id+"?playsinline=1&cc_load_policy=1'></iframe></body>","text/html","UTF-8",null);
 }
}
