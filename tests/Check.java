package local.teamsnote;
import android.app.*;
import android.os.*;
import android.media.*;
import android.content.*;
import java.io.*;
import java.util.concurrent.*;
import java.nio.*;

public class Check extends Instrumentation {
    Bundle args,report=new Bundle();
    public void onCreate(Bundle b){super.onCreate(b);args=b;start();}
    void check(boolean b,String name){if(!b)throw new AssertionError(name);report.putString(name,"PASS");}
    void verifyShare(Context c,File d)throws Exception{
        ContentResolver resolver=c.getContentResolver();
        Intent intent=AudioShare.send(c,d,null);
        android.net.Uri uri=intent.getParcelableExtra(Intent.EXTRA_STREAM,android.net.Uri.class);
        check(Intent.ACTION_SEND.equals(intent.getAction())&&"audio/mp4".equals(intent.getType())&&
            uri.equals(intent.getClipData().getItemAt(0).getUri())&&intent.getFlags()==Intent.FLAG_GRANT_READ_URI_PERMISSION,"Audio intent");
        try(android.database.Cursor cursor=resolver.query(uri,null,null,null,null)){
            check(cursor.moveToFirst()&&cursor.getString(0).endsWith(".m4a")&&cursor.getLong(1)==new File(d,"call.m4a").length(),"Audio metadata");
        }
        try(InputStream data=resolver.openInputStream(uri)){
            check(data.readNBytes(8)[4]=='f',"Open M4A");
        }
        try{resolver.openFileDescriptor(uri,"rw").close();throw new AssertionError("Writable audio");}
        catch(FileNotFoundException expected){}
        for(android.net.Uri invalid:new android.net.Uri[]{uri.buildUpon().appendPath("transcript").build(),AudioShare.uri(c,".."),AudioShare.uri(c,"123-0/../456-0")}){
            try{AudioShare.recording(c,invalid);throw new AssertionError("Invalid URI accepted");}
            catch(FileNotFoundException expected){}
        }
        check(true,"Share restrictions");
    }
    void await(java.util.function.BooleanSupplier condition,int seconds,String name){
        long end=SystemClock.uptimeMillis()+seconds*1000L;
        while(!condition.getAsBoolean()&&SystemClock.uptimeMillis()<end)SystemClock.sleep(100);
        check(condition.getAsBoolean(),name);
    }
    boolean alert(Context c){
        for(android.service.notification.StatusBarNotification item:c.getSystemService(NotificationManager.class).getActiveNotifications())
            if(item.getId()==Recovery.ALERT)return true;
        return false;
    }
    void recovery(Context c){
        IBinder original=Link.recorder;
        check(original!=null&&original.isBinderAlive(),"Audio link for recovery test");
        check(!Watch.prefs(c).getBoolean("requested",false)&&!Watch.prefs(c).getBoolean("live",false),"Fresh test profile");
        Intent service=new Intent(c,Watch.class);
        try{
            Link.recorder=null;
            c.startForegroundService(new Intent(service).setAction("arm"));
            await(()->Watch.status.equals("Reconnecting audio"),5,"Retry while missing");
            await(()->alert(c)&&Watch.status.equals("Audio access offline"),20,"Offline warning");
            synchronized(Link.life){Link.recorder=original;Link.life.notifyAll();}
            await(()->Watch.status.equals("Armed")&&!alert(c),8,"Automatic reconnect and clear warning");
            runOnMainSync(()->{
                for(String action:new String[]{"mute","stop"})
                    check(Watch.self.onStartCommand(new Intent(service).setAction(action),0,1)==Service.START_STICKY,"Sticky after "+action);
            });
            Watch.guard(c,1,false,true);
            c.stopService(service);
            await(()->Watch.self==null,4,"Service interrupted");
            runOnMainSync(()->Recovery.restore(c));
            await(()->Watch.status.equals("Armed"),8,"Previously armed listener recovered");
            check(Watch.answer(c,1)==2&&Watch.answer(c,0)==1,"Mute survives reconnect for this source");
            Watch.guard(c,1,true,false);
            check(Watch.answer(c,1)==0,"Stop suppresses capture on reconnect");
            await(()->Watch.answer(c,1)==1,12,"Idle clears call controls");
            c.startService(new Intent(service).setAction("off"));
            await(()->Watch.self==null&&!Recovery.requested(c),4,"Disarm persisted");
            runOnMainSync(()->Recovery.restore(c));
            SystemClock.sleep(1000);
            check(Watch.self==null,"Disarm blocks recovery");
        }finally{
            Link.recorder=original;
            Recovery.disarm(c);
            Watch.guard(c,0,false,false);
            c.stopService(service);
        }
    }
    public void onStart(){
        Context c=getTargetContext();
        try{
            if(args.containsKey("qaWindow")){
                Watch.prefs(c).edit().putLong("qaUntil",System.currentTimeMillis()+3600000L).commit();
                finish(-1,report);return;
            }
            if(args.containsKey("tone")){
                AudioTrack track=new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(16000).build();
                short[] samples=new short[1600];
                for(int k=0;k<samples.length;k++)samples[k]=(short)(18*Math.sin(.19*k));
                try{track.play();for(int i=0;i<38;i++)track.write(samples,0,samples.length);}
                finally{track.stop();track.release();}
                finish(-1,report);return;
            }
            for(int i=0;i<40&&(Link.recorder==null||!Link.recorder.isBinderAlive());i++)SystemClock.sleep(250);
            if(args.containsKey("recovery")){recovery(c);finish(-1,report);return;}
            try(ParcelFileDescriptor fd=Link.connect()){
                DataOutputStream out=new DataOutputStream(new FileOutputStream(fd.getFileDescriptor()));
                DataInputStream in=new DataInputStream(new FileInputStream(fd.getFileDescriptor()));
                out.writeByte(3);check(in.readUnsignedByte()==Engine.READY,"Handshake");
                check(in.readUnsignedByte()==3,"Both app IDs");
                int code=in.readUnsignedByte();out.writeByte(0);
                check(code==Engine.IDLE,"Idle detection");
            }
            if(!Watch.prefs(c).getBoolean("live",false)){
                final CountDownLatch fakeEnd=new CountDownLatch(1);
                IBinder orig=Link.recorder;
                Link.recorder=new Binder(){
                    protected boolean onTransact(int code,Parcel req,Parcel res,int flags){
                        try{
                            req.enforceInterface(Link.AUTH);
                            ParcelFileDescriptor[] pair=ParcelFileDescriptor.createSocketPair();
                            res.writeNoException();pair[0].writeToParcel(res,Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
                            new Thread(()->{
                                try(ParcelFileDescriptor fd=pair[1]){
                                    DataInputStream input=new DataInputStream(new FileInputStream(fd.getFileDescriptor()));
                                    DataOutputStream send=new DataOutputStream(new FileOutputStream(fd.getFileDescriptor()));
                                    input.readByte();send.writeByte(Engine.READY);send.writeByte(3);
                                    SystemClock.sleep(400);
                                    send.writeByte(Engine.START);send.writeByte(1);input.readByte();
                                    for(int i=0;i<32;i++){
                                        send.writeByte(Engine.BLOCK);send.writeByte(1);send.write(new byte[6400]);input.readByte();SystemClock.sleep(100);
                                    }
                                    send.writeByte(Engine.END);fakeEnd.countDown();SystemClock.sleep(5000);
                                }catch(Exception e){android.util.Log.e("Callbook","Fixture",e);}
                            }).start();return true;
                        }catch(Exception e){throw new IllegalStateException(e);}
                    }
                };
                boolean requested=Watch.prefs(c).getBoolean("requested",false);
                File sample=null;
                try{
                    c.startForegroundService(new Intent(c,Watch.class).setAction("arm"));
                    SystemClock.sleep(2000);sample=Watch.current;
                    check(sample!=null,"Recording state");
                    NotificationManager nm=c.getSystemService(NotificationManager.class);
                    Notification timer=null;
                    for(android.service.notification.StatusBarNotification item:nm.getActiveNotifications())if(item.getId()==1)timer=item.getNotification();
                    check(timer!=null&&timer.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)&&timer.actions.length==2,"Timer and actions");
                    report.putString("promotion","eligible="+timer.hasPromotableCharacteristics()+" allowed="+nm.canPostPromotedNotifications()+" promoted="+((timer.flags&Notification.FLAG_PROMOTED_ONGOING)!=0));
                    check(fakeEnd.await(6,TimeUnit.SECONDS),"Synthetic teardown");
                    SystemClock.sleep(1800);
                    check(Watch.current==null&&new File(sample,"call.m4a").exists(),"Notification session saved");
                    boolean saved=false;
                    for(android.service.notification.StatusBarNotification item:nm.getActiveNotifications())if(item.getId()==sample.getName().hashCode())saved=true;
                    check(saved,"Saved notification");
                }finally{
                    c.stopService(new Intent(c,Watch.class));SystemClock.sleep(400);
                    Link.recorder=orig;
                    Watch.prefs(c).edit().putBoolean("requested",requested).commit();
                    if(sample!=null){
                        c.getSystemService(NotificationManager.class).cancel(sample.getName().hashCode());
                        Store.remove(sample);
                    }
                }
            }
            Engine.Pair pair=new Engine.Pair();
            byte[] side=new byte[3200];side[0]=12;pair.add(false,side,side.length);
            check(!pair.pop(true,false,false)&&pair.r==3200,"Remote retained");
            side[0]=44;pair.add(true,side,side.length);
            check(pair.pop(true,false,false)&&pair.pcm[0]==44&&pair.pcm[2]==12,"Channels aligned");
            pair.add(false,side,side.length);pair.add(true,side,side.length);
            check(pair.pop(true,true,false)&&pair.pcm[0]==0&&pair.pcm[2]==44,"Mic mute");
            Accounts.save(c,"qa","synthetic secret");check(Accounts.load(c,"qa").equals("synthetic secret")&&!Watch.prefs(c).getString("qa","").contains("secret"),"Keystore");
            Watch.prefs(c).edit().remove("qa").commit();
            check(Accounts.stream(new BufferedReader(new StringReader("data: {\"type\":\"response.output_text.delta\",\"delta\":\"ok\"}\n\ndata: {\"type\":\"response.completed\"}\n"))).equals("ok"),"Responses parser");
            Store.Session ss=new Store.Session(c,1,false);
            try{
                byte[] buf=new byte[6400];
                for(int i=0;i<325;i++){
                    ByteBuffer b=ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
                    for(int k=0;k<1600;k++){b.putShort((short)(Math.sin(k*.2)*900));b.putShort((short)(Math.sin(k*.4)*10000));}
                    ss.block(buf);
                }
                CountDownLatch done=new CountDownLatch(1);
                ss.end(done::countDown);check(done.await(50,TimeUnit.SECONDS),"Compression");
                File audio=new File(ss.dir,"call.m4a");
                check(audio.exists()&&audio.length()>20000&&audio.length()<500000,"Saved M4A");
                verifyShare(c,ss.dir);
                MediaPlayer player=new MediaPlayer();
                try{
                    player.setDataSource(audio.toString());player.prepare();int duration=player.getDuration();
                    report.putString("audio",audio.length()+" bytes "+duration+"ms");
                    check(Math.abs(duration-32500)<70,"Duration");
                    player.setVolume(0,0);player.start();SystemClock.sleep(200);
                    check(player.isPlaying(),"Playback");player.seekTo(15000);SystemClock.sleep(250);
                    check(player.getCurrentPosition()>13500,"Seek");
                }finally{player.release();}
                Jobs.split(audio);File[] parts=Store.list(ss.dir,".m4a");check(parts.length==3,"Segment boundaries");
                int[] peaks=Jobs.decode(parts[0],new File(ss.dir,"left"),new File(ss.dir,"right"));
                report.putString("peaks",peaks[0]+"/"+peaks[1]);check(peaks[0]>100&&peaks[0]<2500&&peaks[1]>7000,"Track recovery");
                try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(new File(ss.dir,"right"))))){
                    in.skipBytes(44);int first=-1,last=-1,idx=0;
                    while(in.available()>1){if(Math.abs(Short.reverseBytes(in.readShort()))>6000){if(first<0)first=idx;last=idx;}idx++;}
                    report.putString("samples",first+"-"+last+" of "+idx);
                }
                check(Store.read(ss.dir,"source").equals("WhatsApp"),"Source");
            }finally{Store.remove(ss.dir);}
            Store.Session rec=new Store.Session(c,0,false);
            try{
                for(int i=0;i<10;i++)rec.block(new byte[6400]);
                rec.out.close();Store.finish(c,rec.dir);check(new File(rec.dir,"call.m4a").exists(),"Crash recovery");
            }finally{Store.remove(rec.dir);}
            finish(-1,report);
        }catch(Throwable t){report.putString("FAIL",android.util.Log.getStackTraceString(t));finish(0,report);}
    }
    public static void main(String[] args)throws Exception{
        Workarounds.apply();
        int uid=Engine.uid("local.teamsnote");
        if(args.length>0){
            Engine.audio=(AudioManager)FakeContext.get().getSystemService("audio");
            Engine.active=AudioPlaybackConfiguration.class.getDeclaredMethod("isActive");
            Engine.owner=AudioPlaybackConfiguration.class.getDeclaredMethod("getClientUid");
            Engine.active.setAccessible(true);Engine.owner.setAccessible(true);
            Engine.ids[0]=uid;Engine.ids[1]=-1;
            long limit=SystemClock.elapsedRealtime()+12000;
            while(Engine.detect(1)<0&&SystemClock.elapsedRealtime()<limit)SystemClock.sleep(120);
            if(Engine.detect(1)<0)throw new IOException("Test stream not detected");
            ByteArrayOutputStream buf=new ByteArrayOutputStream();
            byte[] replies=new byte[500];java.util.Arrays.fill(replies,(byte)2);
            long t=SystemClock.elapsedRealtime();
            Engine.capture(0,2,new DataInputStream(new ByteArrayInputStream(replies)),new DataOutputStream(buf));
            DataInputStream in=new DataInputStream(new ByteArrayInputStream(buf.toByteArray()));
            int frames=0,peak=0,gaps=0;
            while(in.available()>0){int op=in.readUnsignedByte();if(op==Engine.GAP){gaps++;continue;}in.readByte();
                byte[] samples=in.readNBytes(6400);frames++;peak=Math.max(peak,Store.peak(samples,1));}
            System.out.println("Controlled stream frames="+frames+" peak="+peak+" gap checks="+gaps+" elapsed="+(SystemClock.elapsedRealtime()-t));
            if(frames<10||peak==0||gaps<10)throw new IOException("Capture quality");
            return;
        }
        PlaybackCapture cap=PlaybackCapture.start(uid);
        try{System.out.println("Audio policy registered for test app only • silenced="+cap.isSilenced());}
        finally{cap.stop();}
    }
}
