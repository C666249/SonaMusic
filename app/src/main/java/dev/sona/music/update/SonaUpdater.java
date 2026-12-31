package dev.sona.music.update;
import android.app.PendingIntent;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import dev.sona.music.MainActivity;
import org.json.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SonaUpdater {
    static final String ROOT="https://github.com/C666249/SonaMusic/releases/download/";
    static final String PKG="dev.sona.music";
    private final MainActivity host;
    private final AtomicBoolean checking=new AtomicBoolean(), downloading=new AtomicBoolean(),cancelled=new AtomicBoolean();
    private volatile JSONObject offer;
    private volatile boolean dead;
    public SonaUpdater(MainActivity host){this.host=host;}
    public void check(boolean manual){
      if(dead||downloading.get()||!checking.compareAndSet(false,true))return;
      new Thread(()->{try{
        JSONObject m=new JSONObject(read(ROOT+"sona-stable-channel/stable-update.json"));
        PackageInfo old=host.getPackageManager().getPackageInfo(PKG,flags());
        int code=m.getInt("versionCode");String sha=m.getString("sha256"),signer=m.getString("certificateSha256"),url=m.getString("apkUrl"),version=m.getString("versionName");
        long bytes=m.getLong("sizeBytes");
        if(!PKG.equals(m.getString("packageName"))||!"stable".equals(m.getString("channel"))||!"main".equals(m.getString("sourceBranch"))||!m.getString("sourceCommit").matches("[0-9a-f]{40}")||!sha.matches("[0-9a-f]{64}")||!signer.equals(cert(old))||!url.equals(ROOT+"sona-stable-"+code+"/SONA-"+code+".apk")||bytes<1||bytes>250L*1024*1024||!version.matches("[0-9]+\\.[0-9]+\\.[0-9]+"))throw new IOException("更新清单或签名不匹配");
        if(code<=version(old)){if(manual)host.send("updateDone","已经是最新版本");return;}
        offer=m;JSONObject out=new JSONObject();out.put("version",version);out.put("notes",m.getString("releaseNotes"));out.put("size",String.format(Locale.ROOT,"%.1f",bytes/1048576d));if(host.visible()&&!dead)host.send("updateOffer",out);
      }catch(Exception e){if(manual&&!dead)host.send("updateDone","无法检查更新："+RangeApkDownload.describe(e));}finally{checking.set(false);}},"sona-update-check").start();
    }
    public void accept(){
       JSONObject m=offer;if(m==null||dead||downloading.get())return;
       if(!host.getPackageManager().canRequestPackageInstalls()){host.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+PKG)));host.send("updateDone","请允许系统安装授权，再检查更新");return;}
       if(!downloading.compareAndSet(false,true))return;cancelled.set(false);
       new Thread(()->{int session=-1;boolean committed=false;File dir=null;PackageInstaller installer=host.getPackageManager().getPackageInstaller();try{
         long size=m.getLong("sizeBytes");String sha=m.getString("sha256"),url=m.getString("apkUrl"),signer=m.getString("certificateSha256");int code=m.getInt("versionCode");
         dir=new File(host.getCacheDir(),"sona-update-"+sha);File[] other=host.getCacheDir().listFiles((d,n)->n.matches("sona-update-[0-9a-f]{64}"));if(other!=null)for(File f:other)if(!f.equals(dir))RangeApkDownload.clear(f);
         RangeApkDownload engine=new RangeApkDownload(dir,size,sha,(start,end,range)->open(url,range?"bytes="+start+"-"+end:null),snapshot->{
           try{if(cancelled.get()||dead)return;JSONObject out=new JSONObject();out.put("stage",snapshot.stage);out.put("percent",String.format(Locale.ROOT,"%.1f",snapshot.received==snapshot.total?100d:Math.min(99.9,100d*snapshot.received/snapshot.total)));out.put("speed",String.format(Locale.ROOT,"%.2f MB/s",snapshot.bytesPerSecond/1048576d));out.put("eta",snapshot.bytesPerSecond>0?"约 "+Math.max(0,(snapshot.total-snapshot.received)/snapshot.bytesPerSecond)+" 秒":"正在估算");JSONArray lanes=new JSONArray();for(int i=0;i<snapshot.lanes;i++)lanes.put(snapshot.length[i]==0?0:Math.min(100,100d*snapshot.got[i]/snapshot.length[i]));out.put("lanes",lanes);host.send("updateProgress",out);}catch(Exception ignored){}
         },()->cancelled.get()||dead);
         File apk=engine.fetch();PackageInfo archive=host.getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(),flags());PackageInfo installed=host.getPackageManager().getPackageInfo(PKG,flags());
         if(archive==null||!PKG.equals(archive.packageName)||version(archive)!=code||code<=version(installed)||!signer.equals(cert(archive))||!signer.equals(cert(installed))||apk.length()!=size)throw new IOException("安装包验证失败");
         if(cancelled.get()||dead)throw new IOException("已暂停");
         PackageInstaller.SessionParams p=new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);p.setAppPackageName(PKG);p.setSize(size);session=installer.createSession(p);
         try(PackageInstaller.Session s=installer.openSession(session)){
           try(InputStream in=new FileInputStream(apk);OutputStream out=s.openWrite("base.apk",0,size)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){if(cancelled.get()||dead)throw new IOException("已暂停");out.write(b,0,n);}s.fsync(out);}
           Intent result=new Intent(host,InstallReceiver.class).setAction(PKG+".UPDATE_RESULT");int flags=PendingIntent.FLAG_UPDATE_CURRENT|(Build.VERSION.SDK_INT>=31?PendingIntent.FLAG_MUTABLE:0);
           s.commit(PendingIntent.getBroadcast(host,session,result,flags).getIntentSender());committed=true;
         }
         RangeApkDownload.clear(dir);host.send("updateDone","安装包校验完成，请在系统安装界面确认");
       }catch(Exception e){if(dir!=null)new File(dir,"verified.apk").delete();if(!dead)host.send("updateDone","更新未完成："+RangeApkDownload.describe(e));}
       finally{if(!committed&&session>=0)try{installer.abandonSession(session);}catch(Exception ignored){}downloading.set(false);}
       },"sona-update-download").start();
    }
    public void pause(){cancelled.set(true);}
    public void destroy(){dead=true;cancelled.set(true);}
    private static int flags(){return Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;}
    private static long version(PackageInfo x){return Build.VERSION.SDK_INT>=28?x.getLongVersionCode():x.versionCode;}
    private static String cert(PackageInfo p)throws Exception{Signature[] a=Build.VERSION.SDK_INT>=28?(p.signingInfo==null?null:p.signingInfo.getApkContentsSigners()):p.signatures;if(a==null||a.length!=1)throw new IOException("签名不可验证");StringBuilder b=new StringBuilder();for(byte v:MessageDigest.getInstance("SHA-256").digest(a[0].toByteArray()))b.append(String.format(Locale.ROOT,"%02x",v&255));return b.toString();}
    private static String read(String url)throws Exception{HttpURLConnection c=open(url,null);try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1){if(out.size()+n>65536)throw new IOException("清单过大");out.write(b,0,n);}return out.toString("UTF-8");}finally{c.disconnect();}}
    private static HttpURLConnection open(String value,String range)throws Exception{URL u=new URL(value);for(int i=0;i<7;i++){String h=u.getHost().toLowerCase(Locale.ROOT);if(!"https".equals(u.getProtocol())||u.getUserInfo()!=null||!(h.equals("github.com")||h.endsWith(".githubusercontent.com")))throw new IOException("不可信更新地址");HttpURLConnection c=(HttpURLConnection)u.openConnection();c.setInstanceFollowRedirects(false);c.setConnectTimeout(15000);c.setReadTimeout(15000);c.setRequestProperty("Accept-Encoding","identity");c.setUseCaches(false);if(range!=null)c.setRequestProperty("Range",range);int response=c.getResponseCode();if(response>=300&&response<400){String loc=c.getHeaderField("Location");c.disconnect();u=new URL(u,loc);continue;}return c;}throw new IOException("重定向次数过多");}
}
