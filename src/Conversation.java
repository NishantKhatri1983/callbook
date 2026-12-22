package local.teamsnote;

import java.util.*;
import java.util.regex.*;

/** Align continuous ASR to detected speech, keeping each channel's word order.
 * This is approximate phrase alignment. Only a timed ASR can supply word times. */
final class Conversation {
    static final int STEP=176000, OVERLAP=4096;
    static final Pattern TIMED=Pattern.compile("(?m)^\\[(\\d{2,5}):(\\d{2})\\.(\\d)\\] +(Me|Remote)[^\\n•]*• (.+)$");
    static final Pattern CLEAN=Pattern.compile("[^\\p{L}\\p{M}\\p{N}]");
    static final Pattern STOP=Pattern.compile(".*[।.!?。？！][\"'’”)]?$");
    static class Line {
        final long start,end;
        final int side;
        final String text;
        final boolean uncertain;
        Line(long a,long b,int c,String s,boolean u){start=a;end=b;side=c;text=s;uncertain=u;}
    }
    final List<Line> lines=new ArrayList<>();
    final StringBuilder raw=new StringBuilder();
    final String[] tails={"",""};
    final long[] lastEnd={-1,-1};
    final List<Line> reference=new ArrayList<>();
    Conversation(String draft){
        Matcher m=TIMED.matcher(draft);
        while(m.find()){
            long at=Long.parseLong(m.group(1))*60000+Integer.parseInt(m.group(2))*1000+Integer.parseInt(m.group(3))*100;
            reference.add(new Line(at,at,m.group(4).equals("Me")?0:1,m.group(5),false));
        }
    }
    static String norm(String s){return CLEAN.matcher(s.toLowerCase(Locale.ROOT)).replaceAll("");}
    static String[] tokens(String text){return text.trim().isEmpty()?new String[0]:text.trim().split("\\s+");}
    static int shared(String before,String[] next){
        String[] prev=tokens(before);
        for(int n=Math.min(32,Math.min(prev.length,next.length));n>=2;n--){
            int k=0;
            for(;k<n;k++){
                String a=norm(prev[prev.length-n+k]);
                if(a.isEmpty()||!a.equals(norm(next[k])))break;
            }
            if(k==n)return n;
        }
        return 0;
    }
    // Align a draft to the new recognition with a longest common subsequence.
    // Only contiguous matches with a distinctive neighbor carry timing. Draft
    // words are never copied. Unmatched phrases rely on local acoustic evidence.
    int[] anchors(int side,long base,String[] words,List<Turns.Turn> turns,long pad,boolean[] inferred){
        int[] hint=new int[words.length];Arrays.fill(hint,-1);
        List<String> ref=new ArrayList<>();
        List<Integer> slots=new ArrayList<>();
        for(Line r:reference){
            if(r.side!=side||r.start<base-250||r.start>base+STEP+OVERLAP)continue;
            int slot=-1;
            for(int j=0;j<turns.size();j++){
                long start=base+Math.max(0,turns.get(j).start*Turns.MS-pad);
                if(Math.abs(start-r.start)<=240){slot=j;break;}
            }
            for(String word:tokens(r.text)){
                ref.add(norm(word));slots.add(slot);
            }
        }
        int n=words.length,m=ref.size();
        if(m==0||(long)n*m>1500000)return hint;
        String[] current=new String[n];
        short[][] dp=new short[n+1][m+1];
        for(int i=0;i<n;i++){
            current[i]=norm(words[i]);
            for(int j=0;j<m;j++)
                dp[i+1][j+1]=(short)(!current[i].isEmpty()&&current[i].equals(ref.get(j))?
                    dp[i][j]+1:Math.max(dp[i+1][j],dp[i][j+1]));
        }
        int[] match=new int[n];Arrays.fill(match,-1);
        for(int i=n,j=m;i>0&&j>0;){
            if(!current[i-1].isEmpty()&&current[i-1].equals(ref.get(j-1))){match[--i]=--j;}
            else if(dp[i-1][j]>=dp[i][j-1])i--;
            else j--;
        }
        for(int i=0;i<n;){
            if(match[i]<0){i++;continue;}
            int k=i+1;
            boolean distinct=false;
            while(k<n&&match[k]==match[k-1]+1){
                if(!current[k].equals(current[i]))distinct=true;
                k++;
            }
            if(distinct)for(int a=i;a<k;a++)hint[a]=slots.get(match[a]);
            i=k;
        }
        // Bridge small substitutions between strong matches only when the
        // two runs have identical lengths. These are always marked uncertain.
        for(int start=0;start<n;){
            if(hint[start]>=0){start++;continue;}
            int end=start+1;
            while(end<n&&hint[end]<0)end++;
            int left=start==0?0:match[start-1]+1;
            int right=end==n?m:match[end];
            if(end-start<=5&&right-left==end-start&&(start>0||end<n)){
                for(int i=start;i<end;i++){
                    hint[i]=slots.get(left+i-start);
                    inferred[i]=true;
                }
            }
            start=end;
        }
        return hint;
    }
    void add(int side,long base,long pad,List<Turns.Turn> all,String transcript){
        List<Turns.Turn> turns=new ArrayList<>();
        for(Turns.Turn t:all)if(t.side==side)turns.add(t);
        if(turns.isEmpty())return;
        raw.append('[').append(Store.time(base/1000)).append("]  ").append(side==0?"Me":"Remote")
            .append(" • ").append(transcript).append("\n\n");
        String[] words=tokens(transcript);
        boolean overlap=lastEnd[side]>base&&turns.get(0).start*Turns.MS<OVERLAP;
        int skip=overlap?shared(tails[side],words):0;
        tails[side]=transcript;
        lastEnd[side]=base+turns.get(turns.size()-1).end*Turns.MS-pad;
        if(skip>0){
            words=Arrays.copyOfRange(words,skip,words.length);
            turns.removeIf(t->t.end*Turns.MS<=OVERLAP);
            if(turns.isEmpty())return;
        }
        int n=words.length,m=turns.size();
        if(n==0)return;
        // A previous section boundary can be in the middle of sustained
        // speech. Retain that timing cue only inside detected activity.
        for(Line r:reference){
            if(r.side!=side||r.start<base+(skip>0?OVERLAP:0)||r.start>=lastEnd[side])continue;
            int cut=(int)((r.start-base+pad)/Turns.MS);
            for(int j=0;j<turns.size();j++){
                Turns.Turn t=turns.get(j);
                if(cut-t.start>12&&t.end-cut>9){
                    turns.set(j,new Turns.Turn(side,t.start,cut));
                    turns.add(j+1,new Turns.Turn(side,cut,t.end));
                    break;
                }
            }
        }
        m=turns.size();
        boolean[] inferred=new boolean[n];
        int[] anchor=anchors(side,base,words,turns,pad,inferred);
        // Duration estimates use token length, phrase endings and local pauses.
        // Solve a monotone partition, permitting unmatched noise / dropped replies.
        double[] weight=new double[n+1];
        boolean[] stop=new boolean[n+1];
        for(int i=0;i<n;i++){
            weight[i+1]=weight[i]+Math.min(3,0.55+words[i].codePointCount(0,words[i].length())*.14);
            stop[i+1]=STOP.matcher(words[i]).matches();
        }
        double total=0;
        for(Turns.Turn t:turns)total+=t.end-t.start;
        if((long)m*n>1500000||n>3000){
            lines.add(new Line(base+Math.max(0,turns.get(0).start*20-pad),lastEnd[side],side,String.join(" ",words),true));
            return;
        }
        double[] prior=new double[n+1];Arrays.fill(prior,Double.POSITIVE_INFINITY);prior[0]=0;
        int[][] back=new int[m][n+1];
        double elapsed=0;
        for(int j=0;j<m;j++){
            Turns.Turn t=turns.get(j);
            elapsed+=t.end-t.start;
            double expected=weight[n]*(t.end-t.start)/total;
            double[] row=new double[n+1];Arrays.fill(row,Double.POSITIVE_INFINITY);
            int limit=Math.max(48,(n+m-1)/m+16);
            for(int end=0;end<=n;end++){
                double mismatch=0;
                for(int k=end;k>=Math.max(0,end-limit);k--){
                    if(k<end&&anchor[k]>=0)mismatch+=anchor[k]==j?-3:10;
                    if(!Double.isFinite(prior[k]))continue;
                    double delta=weight[end]-weight[k]-expected;
                    double cost=prior[k]+delta*delta/(1+expected)+mismatch;
                    if(k==end)cost+=1.4;
                    else if(end<n&&!stop[end])cost+=1.65;
                    if(k<end&&anchor[k]==j&&(k==0||anchor[k-1]!=j))cost-=5;
                    cost+=.012*Math.abs(weight[end]-weight[n]*elapsed/total);
                    if(cost<row[end]){row[end]=cost;back[j][end]=k;}
                }
            }
            prior=row;
        }
        int end=n;
        for(int j=m-1;j>=0;j--){
            Turns.Turn t=turns.get(j);
            int from=back[j][end];
            if(from<end){
                long at=base+Math.max(skip>0?OVERLAP:0,t.start*Turns.MS-pad);
                int supported=0;
                for(int i=from;i<end;i++)if(anchor[i]==j&&!inferred[i])supported++;
                boolean weak=overlap&&skip==0||(m>1||n>40)&&(anchor[from]!=j||supported<end-from);
                lines.add(new Line(at,base+Math.max(0,t.end*Turns.MS-pad),side,
                    String.join(" ",Arrays.copyOfRange(words,from,end)),weak));
            }
            end=from;
        }
    }
    String render(){
        lines.sort(Comparator.comparingLong((Line a)->a.start).thenComparingInt(a->a.side));
        long[] ends={0,0};
        StringBuilder result=new StringBuilder();
        for(Line l:lines){
            if(result.length()>0)result.append("\n\n");
            String label=Turns.label(l.start,0,0,l.side,ends[1-l.side]>l.start);
            if(l.uncertain)label=label.replace(" • "," ~ • ");
            result.append(label).append(l.text);
            ends[l.side]=Math.max(ends[l.side],l.end);
        }
        return result.toString();
    }
}
