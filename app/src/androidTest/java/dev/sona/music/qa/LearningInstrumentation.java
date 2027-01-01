package dev.sona.music.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import dev.sona.music.data.SourceHealthStore;
import dev.sona.music.data.TrackRouteStore;

/** Test-only native process. Synthetic route evidence; never contacts a music service. */
public final class LearningInstrumentation extends Instrumentation {
    private String phase;
    private static final String TRACK="qa-original-local-fixture|qa|13";
    private static final String OTHER="qa-different-recording|qa|13";
    private static final String A="qa-failing-route", B="qa-ready-route", P="wy", Q="320k";
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        phase=args.getString("phase","");
        start();
    }
    private static void require(boolean ok,String label) { if(!ok)throw new AssertionError(label); }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            Context c=getTargetContext();
            SourceHealthStore health=new SourceHealthStore(c);
            TrackRouteStore routes=new TrackRouteStore(c);
            if ("write".equals(phase)) {
                require(health.ok(B,P,Q)==0 && health.fail(A,P,Q)==0,"fresh QA fixture route");
                health.routeFailure(A,P,Q,"QA synthetic failure",1500);
                health.playbackSuccess(B,P,Q,120);
                routes.markReady(TRACK,P,Q,B,"QA local fixture");
                require(health.cooling(A,P,Q),"short circuit breaker");
                require(health.peekLearningScore(A,P,Q)<0,"negative learning");
                require(health.peekLearningScore(B,P,Q)>0,"positive learning");
                require((P+"|"+B).equals(routes.preferredRoute(TRACK,Q)),"ready route saved");
                // Commit to the same preference objects to drain pending apply writes before process restart.
                require(c.getSharedPreferences("source_health_v8",0).edit().putBoolean("qa_written",true).commit(),"health flushed");
                require(c.getSharedPreferences("lunaxy_track_routes_v1",0).edit().putBoolean("qa_written",true).commit(),"affinity flushed");
            } else if ("read".equals(phase)) {
                String report=(String)Class.forName("dev.sona.music.SourceFailureReport").getMethod("summarize",String.class,boolean.class).invoke(null,"01:02:03.000  resolver-fail  example HTTP 403 https://test.invalid/private-token\n01:02:04.000  resolver-fail  initialization script error", false);
                require(report.contains("访问或授权受限")&&report.contains("音源适配初始化失败")&&!report.contains("private-token"),"failure report typed and redacted");
                require(health.ok(B,P,Q)==1&&health.fail(A,P,Q)==1,"counters survived process restart");
                require(health.peekLearningScore(A,P,Q)<0&&health.peekLearningScore(B,P,Q)>0,"learning survived restart");
                require(!health.cooling(A,P,Q),"failed route cooldown expired");
                int bonus=routes.globalAffinityBonus(TRACK,Q,P,B);
                require(bonus>0&&routes.globalAffinityBonus(OTHER,Q,P,B)==0,"recording affinity isolated");
                require(routes.preferredRoute(OTHER,Q).isEmpty(),"other recording has no affinity");
                routes.markFreshFailure(TRACK,P,Q,B);
                require(routes.globalAffinityBonus(TRACK,Q,P,B)<bonus,"fresh failure reduces affinity");
                routes.markFreshFailure(TRACK,P,Q,B);
                require(routes.preferredRoute(TRACK,Q).isEmpty(),"twice failed route no longer preferred");
                // Isolated test-only registry; all URLs are reserved example domains, never fetched.
                Class<?> sourceClass=Class.forName("dev.sona.music.data.AuthorizedSourceStore");
                Object store=sourceClass.getConstructor(Context.class).newInstance(c);
                java.lang.reflect.Method summary=sourceClass.getMethod("summary"),save=sourceClass.getMethod("save",String.class,String.class,String.class,String.class),remove=sourceClass.getMethod("remove",String.class);
                int prior=((org.json.JSONArray)summary.invoke(store)).length();
                save.invoke(store,"","QA registry fixture","QA","https://example.invalid/qa-original.wav");
                org.json.JSONArray records=(org.json.JSONArray)summary.invoke(store);
                require(records.length()==prior+1,"source saved");
                org.json.JSONObject row=records.getJSONObject(records.length()-1);
                String id=row.getString("sourceId");
                require(!row.toString().contains("example.invalid")&&row.getInt("version")==1,"source metadata redacted");
                save.invoke(store,id,"QA updated","QA","https://example.invalid/qa-updated.wav");
                require(((org.json.JSONArray)summary.invoke(sourceClass.getConstructor(Context.class).newInstance(c))).getJSONObject(records.length()-1).getInt("version")==2,"persistent source update");
                try{save.invoke(store,id,"QA bad","","http://example.invalid/qa.wav");throw new AssertionError("insecure URL accepted");}catch(java.lang.reflect.InvocationTargetException expected){require(expected.getCause() instanceof IllegalArgumentException,"insecure URL rejected");}
                require(Boolean.TRUE.equals(remove.invoke(store,id))&&((org.json.JSONArray)summary.invoke(store)).length()==prior,"source removed without touching other records");
            } else throw new IllegalArgumentException("unsupported phase");
            result.putString("stream","SONA_LEARNING_PASS_"+phase+"\n"+("read".equals(phase)?"SONA_SOURCE_REGISTRY_PASS\n":""));
            finish(Activity.RESULT_OK,result);
        } catch(Throwable error) {
            result.putString("stream","SONA_LEARNING_FAIL_"+phase+": "+error.toString()+"\n");
            finish(Activity.RESULT_CANCELED,result);
        }
    }
}
