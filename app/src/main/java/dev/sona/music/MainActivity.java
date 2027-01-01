package dev.sona.music;
import android.app.Activity;
import android.content.*;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.webkit.*;
import android.view.*;
import dev.sona.music.model.*;
import dev.sona.music.playback.PlaybackService;
import dev.sona.music.data.*;
import dev.sona.music.download.OfflineStore;
import dev.sona.music.update.SonaUpdater;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity implements PlaybackService.Listener {
    private WebView web;
    private boolean ready,bound,visible,backPending;
    private android.window.OnBackInvokedCallback platformBack;
    private PlaybackService service;
    private LibraryStore library;
    private PersonalizationStore personalization;
    private OfflineStore offline;
    private RecommendationEngine recommendations;
    private final ExecutorService io=Executors.newFixedThreadPool(3);
    private final Map<String,Song> known=new LinkedHashMap<>();
    private final Map<String,String> art=new ConcurrentHashMap<>();
    private final Set<String> fetching=ConcurrentHashMap.newKeySet();
    private int searchGeneration=0;
    private String lastKey="";
    private String lastState="";
    private String failureKey="", failureReport="";
    private boolean bundledPresent;
    
    private SonaUpdater updater;
    private AuthorizedSourceStore authorizedSources;
    private final ServiceConnection connection=new ServiceConnection(){
        public void onServiceConnected(ComponentName n, IBinder b){service=((PlaybackService.LocalBinder)b).getService();service.setListener(MainActivity.this);refreshLibrary();}
        public void onServiceDisconnected(ComponentName n){service=null; send("nativeError","播放器连接已断开");}
    };
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        library=new LibraryStore(this);
        offline=new OfflineStore(this);
        personalization=new PersonalizationStore(this);
        recommendations=new RecommendationEngine(this,new NeteaseApi(),new QQMusicApi(),personalization);
        updater=new SonaUpdater(this);
        authorizedSources=new AuthorizedSourceStore(this);
        try(InputStream in=getAssets().open("source/huibq-latest.js")){bundledPresent=in.read()!=-1;}catch(IOException ignored){bundledPresent=false;}
        if((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0)WebView.setWebContentsDebuggingEnabled(true);
        web=new WebView(this);
        web.setBackgroundColor(0xff25344f);
        WebSettings s=web.getSettings(); s.setJavaScriptEnabled(true);s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);s.setAllowContentAccess(false);s.setAllowFileAccessFromFileURLs(false);s.setAllowUniversalAccessFromFileURLs(false);s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.addJavascriptInterface(new Bridge(),"Sona");
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r){return true;}
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){
                Uri u=r.getUrl();if("https".equals(u.getScheme())&&"sona.local".equals(u.getHost())&&"/index.html".equals(u.getPath()))try{return new WebResourceResponse("text/html","UTF-8",getAssets().open("index.html"));}catch(IOException ignored){}
                return new WebResourceResponse("text/plain","UTF-8",403,"Blocked",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));
            }
            @Override public void onPageFinished(WebView v,String url){if(url.equals("https://sona.local/index.html")){ready=true;updater.check(false);refreshLibrary();if(service!=null)onPlaybackChanged(service.snapshot());}}
        });
        setContentView(web);
        if(Build.VERSION.SDK_INT>=33){platformBack=this::handleBack;getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,platformBack);}
        web.loadUrl("https://sona.local/index.html");
        bound=bindService(new Intent(this,PlaybackService.class),connection,BIND_AUTO_CREATE);
    }
    @Override protected void onResume(){super.onResume();visible=true;if(web!=null)web.onResume(); if(updater!=null)updater.check(false);}
    @Override protected void onPause(){visible=false;if(web!=null)web.onPause();super.onPause();}
    @Override protected void onDestroy(){ready=false;if(Build.VERSION.SDK_INT>=33&&platformBack!=null){getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(platformBack);platformBack=null;}if(service!=null)service.clearListener(this);if(bound)unbindService(connection);io.shutdownNow();if(updater!=null)updater.destroy();if(web!=null){web.removeJavascriptInterface("Sona");web.destroy();}super.onDestroy();}
    @Override public void onBackPressed(){handleBack();}
    private void handleBack(){if(backPending||isFinishing()||isDestroyed())return;if(!ready||web==null){finish();return;}backPending=true;web.evaluateJavascript("typeof window.sonaBack==='function' && window.sonaBack()",value->{backPending=false;if("false".equals(value)&&!isFinishing()&&!isDestroyed())finish();});}
    public boolean visible(){return visible&&!isFinishing()&&!isDestroyed();}
    public void send(String event,Object value){runOnUiThread(()->{if(ready&&!isDestroyed()){String json=value instanceof JSONObject||value instanceof JSONArray?value.toString():JSONObject.quote(String.valueOf(value)); web.evaluateJavascript("window.sonaEvent("+JSONObject.quote(event)+","+json+")",null);}});}
    private JSONObject json(Song s){JSONObject j=s.toJson();if("direct".equals(s.source)){j.remove("sourceId");j.remove("variants");j.remove("fallbackSourceId");}try{j.put("id",s.key());j.put("dur",s.durationMs/1000d);j.put("art",art.getOrDefault(s.key(),""));}catch(Exception ignored){}return j;}
    private JSONArray songs(List<Song> list){JSONArray a=new JSONArray();for(Song s:list){known.put(s.key(),s);a.put(json(s));loadArt(s);}return a;}
    private void loadArt(Song s){
      if(art.containsKey(s.key())||!fetching.add(s.key()))return;
      io.execute(()->{try{
        byte[] bytes=null;OfflineStore.Record r=offline.get(s);
        if(r!=null&&r.exists()){MediaMetadataRetriever m=new MediaMetadataRetriever();try{m.setDataSource(r.path);bytes=m.getEmbeddedPicture();}finally{m.release();}}
        else if(!s.coverUrl.isEmpty()&&s.coverUrl.startsWith("https://")){java.net.URL u=new java.net.URL(s.coverUrl);java.net.HttpURLConnection c=(java.net.HttpURLConnection)u.openConnection();c.setConnectTimeout(5000);c.setReadTimeout(5000);c.setInstanceFollowRedirects(false);try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){if(out.size()+n>4*1024*1024)throw new IOException("cover too large");out.write(b,0,n);}bytes=out.toByteArray();}finally{c.disconnect();}}
        if(bytes!=null){BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,o);int sample=1;while(Math.max(o.outWidth,o.outHeight)/sample>640)sample*=2;o.inJustDecodeBounds=false;o.inSampleSize=sample;Bitmap bmp=BitmapFactory.decodeByteArray(bytes,0,bytes.length,o);if(bmp!=null){ByteArrayOutputStream output=new ByteArrayOutputStream();bmp.compress(Bitmap.CompressFormat.JPEG,87,output);bmp.recycle();String data="data:image/jpeg;base64,"+android.util.Base64.encodeToString(output.toByteArray(),android.util.Base64.NO_WRAP);art.put(s.key(),data);JSONObject obj=new JSONObject();obj.put("id",s.key());obj.put("art",data);send("art",obj);}}
      }catch(Exception ignored){}finally{fetching.remove(s.key());if(!art.containsKey(s.key()))art.put(s.key(),"");}});
    }
    private void refreshLibrary(){if(!ready)return;try{
      List<Song> local=new ArrayList<>();for(OfflineStore.Record r:offline.all())if(r.exists())local.add(r.song);
      JSONObject j=new JSONObject();j.put("local",songs(local));j.put("authorized",songs(authorizedSources.songs()));j.put("sourceConfig",authorizedSources.summary());j.put("favorites",songs(library.favorites()));j.put("recent",songs(library.history()));
      if(service!=null)j.put("queue",songs(service.queueSnapshot()));else j.put("queue",new JSONArray());
      j.put("version",getPackageManager().getPackageInfo(getPackageName(),0).versionName);send("library",j);
      io.execute(()->{try{RecommendationEngine.PersonalizationInsights x=recommendations.insights(library.favorites(),library.playlists(),library.history());String summary="学习样本 "+x.learnedTracks+" 首 · 近期信号 "+x.recentEvents+" 次 · 完整播放 "+x.completes+" 次";if(!x.artists.isEmpty())summary+=" · 偏好 "+x.artists.get(0).name;send("taste",summary);SourceHealthStore health=new SourceHealthStore(this);JSONArray rows=new JSONArray();for(String provider:new String[]{"qdy","huibq","juhe","flower","grass","sixyin","ikun"}){JSONObject row=new JSONObject();row.put("provider",provider);JSONArray cells=new JSONArray();for(String platform:new String[]{"wy","tx","kw","kg"}){JSONObject cell=new JSONObject();cell.put("ok",health.platformOk(provider,platform));cell.put("fail",health.platformFail(provider,platform));cell.put("score",health.peekPlatformLearningScore(provider,platform));cells.put(cell);}row.put("cells",cells);rows.put(row);}send("matrix",rows);}catch(Exception ignored){}});
    }catch(Exception e){send("nativeError","无法读取本机曲库");}}
    @Override public void onPlaybackChanged(PlaybackSnapshot s){
      if(!ready)return;
      try{JSONObject j=new JSONObject();j.put("playing",s.playing);j.put("pos",s.positionMs/1000d);j.put("duration",s.durationMs/1000d);j.put("preparing",service!=null&&service.isPreparing());j.put("error",s.error==null?"":s.error);if(s.error!=null&&!s.error.isEmpty()&&service!=null){String key=(s.song==null?"":s.song.key())+"|"+s.error;if(!key.equals(failureKey)){failureKey=key;failureReport=SourceFailureReport.summarize(service.diagnostics(),bundledPresent,s.song!=null&&"direct".equals(s.song.source));}j.put("diagnostics",failureReport);}else{failureKey="";failureReport="";j.put("diagnostics","");}j.put("mode",service==null?0:service.getPlayMode());j.put("index",s.queueIndex);if(s.song!=null){known.put(s.song.key(),s.song);j.put("song",json(s.song));loadArt(s.song);if(!s.song.key().equals(lastKey)){lastKey=s.song.key();refreshLibrary();}}else j.put("song",JSONObject.NULL);
      send("playback",j);}catch(Exception ignored){}
    }
    private void choose(){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);startActivityForResult(i,42);}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request!=42||result!=RESULT_OK||data==null)return;
        List<Uri> input=new ArrayList<>();if(data.getClipData()!=null)for(int i=0;i<data.getClipData().getItemCount();i++)input.add(data.getClipData().getItemAt(i).getUri());else if(data.getData()!=null)input.add(data.getData());
        io.execute(()->{int count=0;for(Uri uri:input){File f=null;try{
           File folder=new File(getFilesDir(),"imported");folder.mkdirs();f=new File(folder,UUID.randomUUID()+".audio");
           try(InputStream in=getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(f)){byte[] b=new byte[65536];int n;long size=0;while((n=in.read(b))!=-1){size+=n;if(size>500L*1024*1024)throw new IOException("too large");out.write(b,0,n);}}
           MediaMetadataRetriever m=new MediaMetadataRetriever();String title,artist,album;long duration;try{m.setDataSource(f.getAbsolutePath());title=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);artist=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);album=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);duration=Long.parseLong(m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));}finally{m.release();}
           if(title==null||title.trim().isEmpty())try(android.database.Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){if(c!=null&&c.moveToFirst())title=c.getString(0);}
           Song song=new Song("local",f.getName(),title,artist,album,"",duration);if(offline.contains(song)){f.delete();continue;}offline.putLocalCopy(song,f,getContentResolver().getType(uri));count++;
         }catch(Exception e){if(f!=null)f.delete();}}
         final int n=count;runOnUiThread(()->{refreshLibrary();send("nativeError","已导入 "+n+" 首音乐");});});
    }
    private void search(String q,int generation){io.execute(()->{
       List<Song> local=new ArrayList<>();String needle=q.toLowerCase(Locale.ROOT);
       for(OfflineStore.Record r:offline.all())if(r.exists()&&(r.song.title+" "+r.song.artist+" "+r.song.album).toLowerCase(Locale.ROOT).contains(needle))local.add(r.song);
       for(Song item:authorizedSources.songs())if((item.title+" "+item.artist).toLowerCase(Locale.ROOT).contains(needle))local.add(item);
       if(q.isBlank()){runOnUiThread(()->{if(generation==searchGeneration)send("search",songs(local));});return;}
       // Search only returns catalog metadata. Playback is an explicit separate action on a selected track.
       SearchPaginationApi api=new SearchPaginationApi();Map<String,List<Song>> catalogs=new LinkedHashMap<>();
       for(String catalog: new String[]{"wy","tx","kw","kg"})try{SearchPaginationApi.Page p=switch(catalog){case "wy"->api.netease(q,0,15);case "tx"->api.qq(q,1,15);case "kw"->api.kuwo(q,1,15);default->api.kugou(q,1,15);};catalogs.put(catalog,p.songs);}catch(Exception ignored){}
       local.addAll(SearchRanker.mergeAndRank(q,catalogs,50));runOnUiThread(()->{if(generation==searchGeneration)send("search",songs(local));});
    });}
    private final class Bridge {
       @JavascriptInterface public void command(String name,String payload){runOnUiThread(()->{if(!ready||isDestroyed())return;try{
          JSONObject j=new JSONObject(payload);String id=j.optString("id");Song song=known.get(id);
          switch(name){
            case "import":choose();break;
            case "direct":{
                String url=j.optString("url").trim();
                Uri uri=Uri.parse(url);
                if(url.length()>4096||!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null){send("nativeError","仅支持已授权的 HTTPS 音频链接");break;}
                String title=uri.getLastPathSegment();
                if(title==null||title.isBlank())title="授权音频";
                Song direct=new Song("direct",url,title,uri.getHost(),"","",0L);
                known.put(direct.key(),direct);send("directReady",json(direct));
                break;
            }
            case "sourceSave": {
                String sourceId=j.optString("sourceId");
                String title=j.optString("title"),artist=j.optString("artist"),url=j.optString("url");
                if(!j.optBoolean("authorized")){send("sourceError","请确认有权访问该音频");break;}
                io.execute(()->{try{authorizedSources.save(sourceId,title,artist,url);runOnUiThread(()->{send("sourceSaved","已保存授权音源");refreshLibrary();});}catch(Exception e){send("sourceError","保存失败，请检查名称、HTTPS 地址或是否已添加");}});
                break;
            }
            case "sourceRemove": {
                String sourceId=j.optString("sourceId");
                io.execute(()->{try{if(!authorizedSources.remove(sourceId)){send("sourceError","音源不存在");return;}runOnUiThread(()->{send("sourceSaved","已移除音源配置");refreshLibrary();});}catch(Exception e){send("sourceError","删除失败");}});
                break;
            }
            case "search":search(j.optString("q").trim().substring(0,Math.min(150,j.optString("q").trim().length())),++searchGeneration);break;
            case "check":updater.check(true);break;
            case "download":updater.accept();break;
            case "pauseUpdate":updater.pause();break;
            case "play":if(song!=null&&service!=null){if(service.currentSong()!=null&&service.currentSong().key().equals(song.key())){service.resume();break;}List<Song> queue=new ArrayList<>();JSONArray keys=j.optJSONArray("queue");if(keys!=null)for(int i=0;i<Math.min(keys.length(),250);i++){Song item=known.get(keys.optString(i));if(item!=null&&!queue.contains(item))queue.add(item);}if(!queue.contains(song))queue.add(song);service.playQueue(queue,queue.indexOf(song));}break;
            case "toggle": if(service!=null&&service.currentSong()!=null)service.toggle();else if(song!=null&&service!=null)service.playQueue(Collections.singletonList(song),0);else choose();break;
            case "next":if(service!=null)service.next();break;
            case "prev":if(service!=null)service.skipPreviousTrack();break;
            case "seek":if(service!=null)service.seekTo(Math.max(0,j.optLong("ms")));break;
            case "mode":if(service!=null)service.setPlayMode(j.optInt("mode"));break;
            case "favorite":if(song!=null){library.toggleFavorite(song);refreshLibrary();}break;
            case "recommend": io.execute(()->{try{List<Song> r=recommendations.daily(library.favorites(),library.playlists(),library.history(),24);runOnUiThread(()->send("recommendations",songs(r)));}catch(Exception e){send("nativeError","推荐暂不可用");}});break;
            case "refresh":refreshLibrary();break;
          }
       }catch(Exception e){send("nativeError","操作未完成，请重试");}});}
    }
}
