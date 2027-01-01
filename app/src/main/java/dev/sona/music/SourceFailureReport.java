package dev.sona.music;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** On-device summary of observed playback outcomes; never emits raw URLs, tokens, IDs or track names. */
public final class SourceFailureReport {
    private SourceFailureReport() {}
    public static String summarize(String trace, boolean bundledPresent) {return summarize(trace,bundledPresent,false);}
    public static String summarize(String trace, boolean bundledPresent,boolean direct) {
        Map<String,Integer> count=new LinkedHashMap<>();
        if(trace!=null) for(String line:trace.split("\\r?\\n")) {
            if(!line.matches("^\\d\\d:\\d\\d:\\d\\d\\.\\d+  (resolver-fail|candidate-reject|media3-fail|http|prepare-error)  .*")) continue;
            String detail=line.toLowerCase(Locale.ROOT), label;
            if(detail.matches(".*(?:http[ :]*(?:401|403)|unauthoriz|forbidden|权限|未授权|拒绝访问|ip 被限制).*"))label="访问或授权受限";
            else if(detail.matches(".*(?:http[ :]*429|rate.limit|频率受限|限流).*"))label="上游请求限流";
            else if(detail.matches(".*(?:初始化|init(?:ializ| error)|脚本|script|asset).*"))label="音源适配初始化失败";
            else if(detail.matches(".*(?:timeout|timed out|超时|network|网络|dns|ssl|tls|connect|连接).*"))label="网络、连接或超时";
            else if(detail.matches(".*(?:无效|invalid|未返回|unavailable|不可用|missing|not found|empty|为空|不支持).*"))label="未取得可播放候选";
            else label="其他音频或适配错误";
            count.put(label,count.getOrDefault(label,0)+1);
        }
        StringBuilder out=new StringBuilder("本次实际失败诊断（近期事件）");
        if(count.isEmpty())out.append("\n暂未得到可进一步分类的错误。");
        else for(Map.Entry<String,Integer> e:count.entrySet())out.append("\n").append(e.getKey()).append(" · ").append(e.getValue()).append(" 次");
        if(!bundledPresent&&!direct)out.append("\nHuibq：本发行包未配置内置来源。");
        out.append(direct?"\n授权链接直连，不依赖第三方音源插件。":"\n搜索结果仅为曲目信息，不代表可播放权限。");
        return out.toString();
    }
}
