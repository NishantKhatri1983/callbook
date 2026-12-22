package local.teamsnote;

import java.io.IOException;
import java.util.*;
import org.json.*;

/** Merge the two time-aligned, uncut channel responses on the recording clock. */
final class WordTimeline {
    static final class Word {
        int side,start,end;
        String text;
    }
    final List<Word> words=new ArrayList<>();
    void add(int side,JSONObject result,long lengthMs)throws Exception{
        JSONArray list=result.optJSONArray("words");
        if(list==null||list.length()==0){
            if(!result.getString("text").trim().isEmpty())throw new IOException("Speech result lacks word times");
            return;
        }
        int last=-1;
        for(int i=0;i<list.length();i++){
            JSONObject item=list.getJSONObject(i);
            double start=item.getDouble("start")*1000,end=item.getDouble("end")*1000;
            if(!Double.isFinite(start)||!Double.isFinite(end)||start<0||end<start||
                start>=lengthMs||end>lengthMs+250||Math.round(start)<last)
                throw new IOException("Invalid speech timing. Check the audio before retrying");
            Word w=new Word();
            w.side=side;w.start=(int)Math.round(start);w.end=(int)Math.round(end);
            last=w.start;w.text=item.getString("word").trim();
            if(!w.text.isEmpty())words.add(w);
        }
    }
    String render(long baseMs,long primingMs){
        words.sort(Comparator.comparingInt(w->w.start));
        StringBuilder out=new StringBuilder();
        int[] ends={0,0};
        int side=-1,first=0;
        for(Word w:words){
            if(side!=w.side||w.start-ends[w.side]>1200||w.start-first>=8000){
                if(out.length()>0)out.append("\n\n");
                side=w.side;first=w.start;
                out.append(Turns.label(baseMs,primingMs,first,side,ends[1-side]>first));
            }else if(".,!?;:।".indexOf(w.text.charAt(0))<0)out.append(' ');
            out.append(w.text);
            ends[side]=Math.max(ends[side],w.end);
        }
        return out.toString();
    }
}
