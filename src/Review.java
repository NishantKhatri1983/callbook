package local.teamsnote;

import java.io.*;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/** Suggestions only. The recognizer output remains unchanged. */
final class Review {
    static final String PROMPT="Review this transcript for high-confidence speech recognition mistakes using the full conversation. Keep the original languages, numbers, amounts, units, names, technical terms, meaning, sequence and speaker roles. Never translate, paraphrase or infer missing speech. Skip uncertain suggestions. Return only a JSON array of objects with line (1-based), before (an exact unique substring of that line), after (short replacement). One edit per line, up to 50. Return [] when no edits are justified.";
    static final Pattern PREFIX=Pattern.compile("^\\[[^\\]\\n]+\\]\\s*(?:(?:Me|Remote)[^•\\n]*•\\s*)?");
    static final Pattern NUMBER=Pattern.compile("[\\p{N}]+(?:[.,:/-][\\p{N}]+)*|[₹$%€£]");
    static String numbers(String s){
        StringBuilder b=new StringBuilder();Matcher m=NUMBER.matcher(s);
        while(m.find())b.append(m.group()).append('|');
        return b.toString();
    }
    static String input(String tx){
        String[] lines=tx.split("\n",-1);
        StringBuilder b=new StringBuilder();
        for(int i=0;i<lines.length;i++)if(!lines[i].trim().isEmpty())b.append(i+1).append(" | ").append(lines[i]).append('\n');
        return b.toString();
    }
    static String candidate(String tx,String reply)throws Exception{
        String json=reply.trim().replaceFirst("^\\x60{3}(?:json)?\\s*","").replaceFirst("\\s*\\x60{3}$","");
        JSONArray edits=new JSONArray(json);
        String[] lines=tx.split("\n",-1);
        Set<Integer> changed=new HashSet<>();
        for(int i=0;i<Math.min(50,edits.length());i++){
            JSONObject edit=edits.getJSONObject(i);
            int at=edit.getInt("line")-1;
            String before=edit.getString("before"),after=edit.getString("after");
            if(at<0||at>=lines.length||changed.contains(at)||before.trim().isEmpty()||after.trim().isEmpty()||
               before.length()>160||after.length()>160||after.matches("(?s).*[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}\\[\\]•].*")||
               !numbers(before).equals(numbers(after)))continue;
            String line=lines[at];
            Matcher m=PREFIX.matcher(line);
            int pos=line.indexOf(before,m.find()?m.end():0);
            if(pos<0||pos!=line.lastIndexOf(before))continue;
            String updated=line.substring(0,pos)+after+line.substring(pos+before.length());
            if(!numbers(line).equals(numbers(updated)))continue;
            lines[at]=updated;changed.add(at);
        }
        return String.join("\n",lines);
    }
    static void replace(File d,String tx,String kind)throws IOException{
        String previous=Store.read(d,"transcript");
        if(!previous.isEmpty()&&!previous.equals(tx))Store.put(d,"previous-transcript",previous);
        Store.put(d,"transcript",tx);
        Store.put(d,"edition",kind);
        new File(d,"suggested").delete();
        new File(d,"corrected").delete();
    }
}
