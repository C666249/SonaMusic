package dev.sona.music.data;

import android.content.Context;
import android.content.SharedPreferences;
import dev.sona.music.model.Song;
import org.json.*;
import java.net.URI;
import java.util.*;

/** Data-only registry for individually supplied, authorized HTTPS recordings.
 * Never executes third-party scripts, obtains credentials, or resolves commercial catalog IDs.
 * Native private preferences retain URLs; only IDs and metadata are presented to the WebView.
 */
public final class AuthorizedSourceStore {
    private static final int MAX=500;
    private final SharedPreferences prefs;
    public AuthorizedSourceStore(Context context){prefs=context.getSharedPreferences("sona_authorized_sources_v1",Context.MODE_PRIVATE);}
    private JSONArray read(){try{return new JSONArray(prefs.getString("sources","[]"));}catch(JSONException e){return new JSONArray();}}
    private void write(JSONArray a)throws Exception{if(!prefs.edit().putString("sources",a.toString()).commit())throw new IllegalStateException("save");}
    private static String text(String s,int max){s=s==null?"":s.trim();if(s.isEmpty()||s.length()>max||s.codePoints().anyMatch(c->c<32||c==127))throw new IllegalArgumentException("text");return s;}
    public static String checkedUrl(String s)throws Exception {
        s=text(s,4096);URI u=new URI(s);
        if(!"https".equalsIgnoreCase(u.getScheme())||u.getHost()==null||u.getRawUserInfo()!=null||u.getRawFragment()!=null||u.getRawPath()==null||u.getRawPath().isEmpty())throw new IllegalArgumentException("url");
        return s;
    }
    public synchronized void save(String id,String name,String artist,String url)throws Exception {
        name=text(name,120);artist=artist==null||artist.trim().isEmpty()?"我的音源":text(artist,100);url=checkedUrl(url);
        JSONArray old=read(),next=new JSONArray();boolean replaced=false;
        for(int i=0;i<old.length();i++){
            JSONObject o=old.getJSONObject(i);String key=o.getString("id");
            if(!id.isEmpty()&&key.equals(id)){
                if(replaced)throw new IllegalStateException("duplicate");
                JSONObject row=record(id,name,artist,url,o.optInt("version",1)+1);next.put(row);replaced=true;
            }else{
                if(o.getString("url").equals(url))throw new IllegalArgumentException("already added");
                next.put(o);
            }
        }
        if(!id.isEmpty()&&!replaced)throw new IllegalArgumentException("unknown id");
        if(!replaced){if(old.length()>=MAX)throw new IllegalArgumentException("limit");next.put(record(UUID.randomUUID().toString(),name,artist,url,1));}
        write(next);
    }
    private static JSONObject record(String id,String name,String artist,String url,int version)throws JSONException {
        return new JSONObject().put("id",id).put("name",name).put("artist",artist).put("url",url).put("version",version);
    }
    public synchronized boolean remove(String id)throws Exception {
        JSONArray old=read(),next=new JSONArray();boolean changed=false;
        for(int i=0;i<old.length();i++){JSONObject o=old.getJSONObject(i);if(id.equals(o.getString("id")))changed=true;else next.put(o);}
        if(changed)write(next);return changed;
    }
    private static Song song(JSONObject o){return new Song("direct",o.optString("url"),o.optString("name"),o.optString("artist"),"我的音源","",0L);}
    public synchronized List<Song> songs(){List<Song> list=new ArrayList<>();JSONArray a=read();for(int i=0;i<a.length();i++){JSONObject o=a.optJSONObject(i);if(o!=null)list.add(song(o));}return list;}
    public synchronized JSONArray summary()throws JSONException {
        JSONArray out=new JSONArray(),a=read();
        for(int i=0;i<a.length();i++){JSONObject o=a.getJSONObject(i);out.put(new JSONObject().put("sourceId",o.getString("id")).put("name",o.getString("name")).put("artist",o.getString("artist")).put("version",o.getInt("version")).put("trackId",song(o).key()));}
        return out;
    }
}
