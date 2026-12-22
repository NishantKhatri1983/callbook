package local.teamsnote;

import java.io.*;
import java.nio.file.Files;
import java.util.*;

/** Find turns on the shared 16 kHz clock before submitting mono audio for ASR. */
final class Turns {
    static final int HEADER=44, MS=20, BYTES=320*2;
    static final class Turn {
        final int side,start;
        int end,from,to;
        boolean overlap;
        Turn(int c,int a,int b){side=c;start=a;end=b;}
    }
    // A short frame makes the quiet gap around a quick reply visible.
    static List<Turn> detect(byte[] wav,int side){
        int count=(wav.length-HEADER+BYTES-1)/BYTES;
        int[] rms=new int[count];
        for(int i=0;i<count;i++){
            int base=HEADER+i*BYTES,limit=Math.min(base+BYTES,wav.length);
            long sum=0;
            for(int j=base;j+1<limit;j+=2){
                int sample=(wav[j]&255)|(wav[j+1]<<8);
                sum+=sample*sample;
            }
            rms[i]=(int)Math.sqrt(sum/Math.max(1,(limit-base)/2));
        }
        List<Turn> result=new ArrayList<>();
        if(count==0)return result;
        int[] sorted=rms.clone();
        Arrays.sort(sorted);
        // Estimate the noise floor independently. Cap it for continuous speech.
        int floor=sorted[count/8],voice=sorted[count*9/10];
        int threshold=Math.max(65,Math.min(floor*3,Math.max(voice/3,Math.min(500,floor*2))));
        int first=-1,last=-1,hits=0;
        for(int i=0;i<=count;i++){
            if(i<count&&rms[i]>=threshold){
                if(first<0)first=i;
                last=i;hits++;
            }else if(first>=0&&(i==count||i-last>=5)){
                if(hits>=4)result.add(new Turn(side,first,last+1));
                first=-1;hits=0;
            }
        }
        return result;
    }
    static List<Turn> timeline(byte[][] tracks){
        List<Turn> spans=detect(tracks[0],0);
        spans.addAll(detect(tracks[1],1));
        spans.sort(Comparator.comparingInt(t->t.start));
        List<Turn> out=new ArrayList<>();
        Turn[] previous=new Turn[2];
        for(Turn t:spans){
            Turn same=previous[t.side],other=previous[1-t.side];
            // Join pauses within one speaker's phrase, never across a reply.
            if(same!=null&&same==out.get(out.size()-1)&&t.start-same.end<=65){
                same.end=t.end;
                continue;
            }
            t.overlap=other!=null&&other.end>t.start;
            // Include soft consonants. Share short gaps so no samples are sent twice.
            t.from=Math.max(0,t.start-8);t.to=t.end+10;
            if(same!=null){
                int mid=(same.end+t.start)/2;
                same.to=Math.min(same.end+10,mid);
                t.from=Math.max(t.from,mid);
            }
            previous[t.side]=t;
            out.add(t);
        }
        for(Turn t:previous)if(t!=null)t.to=t.end+10;
        return out;
    }
    static void little(byte[] b,int at,int n){
        for(int i=0;i<4;i++)b[at+i]=(byte)(n>>>(8*i));
    }
    static void writeClip(byte[] source,Turn t,File file)throws IOException{
        int from=HEADER+t.from*BYTES;
        int length=Math.min(source.length,HEADER+t.to*BYTES)-from;
        // Pad brief acknowledgements with silence, never with adjacent speech.
        byte[] clip=new byte[HEADER+Math.max(32000,length)];
        System.arraycopy(source,0,clip,0,HEADER);
        System.arraycopy(source,from,clip,HEADER,length);
        little(clip,4,clip.length-8);little(clip,40,clip.length-HEADER);
        Files.write(file.toPath(),clip);
    }
    interface Speech {String submit(File clip)throws Exception;}
    static String transcribe(File dir,String key,File left,File right,File clip,long baseMs,long primingMs,Speech api)throws Exception{
        byte[][] tracks={Files.readAllBytes(left.toPath()),Files.readAllBytes(right.toPath())};
        StringBuilder lines=new StringBuilder();
        for(Turn t:timeline(tracks)){
            String id=key+"-"+t.side+"-"+t.start+"-"+t.end;
            String cached=Store.read(dir,id);
            if(cached.isEmpty()){
                try{
                    writeClip(tracks[t.side],t,clip);
                    cached="+"+api.submit(clip).trim();
                    Store.put(dir,id,cached);
                }finally{clip.delete();}
            }
            String words=cached.substring(1).trim();
            if(words.isEmpty())continue;
            if(lines.length()>0)lines.append("\n\n");
            long time=baseMs+Math.max(0,t.start*MS-primingMs)+50; // round to nearest tenth
            lines.append('[').append(Store.time(time/1000)).append('.').append(time%1000/100)
                .append("]  ").append(t.side==0?"Me":"Remote")
                .append(t.overlap?" (overlap)":"").append(" • ").append(words);
        }
        return lines.toString();
    }
}
