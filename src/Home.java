package local.teamsnote;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import android.text.InputType;
import android.net.Uri;
import java.io.*;
import java.util.*;
import java.text.SimpleDateFormat;
import org.json.*;

public class Home extends Activity {
    static final int BG=0xff10151d,CARD=0xff1c2330,LIGHT=0xff283344,WHITE=0xfff3f6ff,
        DIM=0xffadb9ce,MINT=0xff71e5c0,RED=0xffff8f91,BLUE=0xffb4baff;
    LinearLayout page,box;
    ScrollView scroll;
    SharedPreferences p;
    Handler handler=new Handler(Looper.getMainLooper());
    int screen,filter,tab,revision;
    File selected,export;
    MediaPlayer mp;
    TextView elapsed,play,status,detail,healthState,healthSummary,history;
    long nextHealth;
    static final int AMBER=0xffffc678;
    String lastSupport="";
    TextView observation,checkAction,signalState,readerState;
    boolean generatingReport;
    String displayedEvents;
    boolean showAllEvents;
    Wave wave;
    float speed=1f;
    String last="",edition="";
    boolean pending,screenOn,stopped;
    int savedScroll;
    Bookmark bookmark;
    static final class Bookmark {
        final File call;
        final int position;
        final float speed;
        Bookmark(File d,MediaPlayer player,float rate){
            call=d;speed=rate;position=player.getCurrentPosition();
        }
        float restore(File d,MediaPlayer player){
            if(!call.equals(d))return 1f;
            if(position>0)player.seekTo(Math.min(position,player.getDuration()),MediaPlayer.SEEK_CLOSEST);
            return speed; // Setting playback parameters on a prepared player can start playback.
        }
    }
    int dp(int d){return Math.round(getResources().getDisplayMetrics().density*d);}
    GradientDrawable bg(int c,int radius){GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(radius));return d;}
    LinearLayout panel(boolean row){
        LinearLayout l=new LinearLayout(this);l.setOrientation(row?0:1);l.setGravity(Gravity.CENTER_VERTICAL);return l;
    }
    <T extends View> T add(LinearLayout host,T v,int w,int h,int top){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(w,h,w==0?1:0);lp.topMargin=dp(top);
        if(host.getOrientation()==0&&host.getChildCount()>0)lp.leftMargin=dp(8);
        host.addView(v,lp);return v;
    }
    LinearLayout row(LinearLayout host){return add(host,panel(true),-1,-2,9);}
    LinearLayout card(){
        LinearLayout l=add(box,panel(false),-1,-2,13);
        l.setPadding(dp(16),dp(12),dp(16),dp(15));l.setBackground(bg(CARD,22));return l;
    }
    TextView label(LinearLayout host,String s,int size,int color,boolean bold){
        TextView v=new TextView(this);v.setText(s);v.setTextColor(color);v.setTextSize(size);
        v.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif",0));v.setLineSpacing(dp(2),1);
        return add(host,v,host.getOrientation()==0?0:-1,-2,host.getOrientation()==0?0:5);
    }
    TextView btn(LinearLayout l,String s,int color,Runnable run){
        TextView v=label(l,s,14,color==MINT?BG:color,true);
        v.setBackground(bg(color==MINT?MINT:LIGHT,16));v.setMinHeight(dp(47));v.setPadding(dp(9),dp(9),dp(9),dp(9));v.setGravity(Gravity.CENTER);
        v.setOnClickListener(a->run.run());v.setFocusable(true);v.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            public void onInitializeAccessibilityNodeInfo(View x,android.view.accessibility.AccessibilityNodeInfo n){
                super.onInitializeAccessibilityNodeInfo(x,n);n.setClassName("android.widget.Button");
            }});
        return v;
    }
    void hint(LinearLayout host,String s){label(host,s,13,DIM,false);}
    void title(String s){label(box,s,28,WHITE,true);}
    void section(String s){TextView v=label(box,s,13,MINT,true);v.setPadding(0,dp(18),0,0);v.setLetterSpacing(.09f);}
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    void confirm(String title,String body,String yes,Runnable go){
        new AlertDialog.Builder(this).setTitle(title).setMessage(body).setNegativeButton("Cancel",null).setPositiveButton(yes,(d,w)->go.run()).show();
    }
    interface Task {void run()throws Exception;}
    void work(String finished,Task t){
        new Thread(()->{try{t.run();runOnUiThread(()->{if(!isDestroyed()){toast(finished);render();}});}
            catch(Exception e){runOnUiThread(()->{if(!isDestroyed()){toast(e instanceof IOException?e.getMessage():"Could not complete the request. Check your connection and settings.");render();}});}
        }).start();
    }
    public void onCreate(Bundle b){
        super.onCreate(b);p=Watch.prefs(this);Watch.channels(this);
        page=panel(false);page.setGravity(Gravity.TOP);page.setBackgroundColor(BG);
        page.setOnApplyWindowInsetsListener((v,w)->{Insets i=w.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(i.left,i.top,i.right,i.bottom);return w;});
        setContentView(page);Store.recover(getApplicationContext());
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,()->{if(screen==0)finish();else go(0);});
        accept(getIntent());
    }
    public void onNewIntent(Intent i){super.onNewIntent(i);accept(i);}
    void accept(Intent i){
        if("health".equals(i.getAction())){go(3);return;}
        String s=i.getStringExtra("call");
        if(s!=null&&s.matches("[0-9]+-[012]")){selected=new File(Store.root(this),s);if(selected.exists()){go(1);return;}}
        go(0);
    }
    public void onStart(){super.onStart();stopped=false;if(box==null)render();}
    public void onResume(){super.onResume();Recovery.restore(this);MobileAccess.check(this);screenOn=true;if(box==null)render();handler.removeCallbacks(tick);handler.post(tick);}
    public void onPause(){super.onPause();screenOn=false;handler.removeCallbacks(tick);if(mp!=null&&mp.isPlaying())mp.pause();}
    public void onStop(){
        stopped=true;
        handler.removeCallbacks(tick);
        hidePage();
        super.onStop();
    }
    void hidePage(){
        if(box==null)return;
        savedScroll=scroll.getScrollY();
        if(screen==1&&mp!=null){
            try{bookmark=new Bookmark(selected,mp,speed);}catch(IllegalStateException unavailable){bookmark=null;}
        }
        release();
        status=null;elapsed=null;play=null;wave=null;detail=null;healthState=null;healthSummary=null;history=null;
        observation=null;checkAction=null;signalState=null;readerState=null;
        scroll=null;box=null;page.removeAllViews();
    }
    public void onTrimMemory(int level){
        super.onTrimMemory(level);
        if(level>=ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN&&stopped)hidePage();
    }
    public void onDestroy(){handler.removeCallbacksAndMessages(null);release();super.onDestroy();}
    void release(){if(mp!=null){mp.release();mp=null;}speed=1f;}
    final Runnable tick=new Runnable(){
        public void run(){
            if(!screenOn)return;
            String now=Watch.health();
            if(screen==3&&SystemClock.uptimeMillis()>=nextHealth)refreshHealth();
            if(screen==0&&(!now.equals(last)||revision!=Store.version||!lastSupport.equals(Health.support(Home.this,Watch.self)))||screen==1&&revision!=Store.version)render();
            if(status!=null&&Watch.current!=null)status.setText("●  "+Watch.route+"   "+Store.time((System.currentTimeMillis()-Watch.start)/1000));
            if(mp!=null&&elapsed!=null){
                int ms=mp.getCurrentPosition();elapsed.setText(Store.time(ms/1000)+"   /   "+Store.time(mp.getDuration()/1000));
                play.setText(mp.isPlaying()?"Ⅱ  Pause":"▶  Play");wave.fraction=ms/(float)Math.max(1,mp.getDuration());wave.invalidate();
            }
            handler.postDelayed(this,mp==null?800:220);
        }
    };
    void go(int n){
        release();bookmark=null;savedScroll=0;scroll=null;
        screen=n;tab=0;edition="";render();
    }
    void render(){
        if(stopped||isDestroyed()||isFinishing())return;
        int y=scroll==null?savedScroll:scroll.getScrollY();revision=Store.version;last=Watch.health();
        page.removeAllViews();status=null;elapsed=null;
        LinearLayout bar=add(page,panel(true),-1,-2,0);bar.setPadding(dp(18),dp(10),dp(18),dp(8));
        if(screen==0){
            ImageView icon=new ImageView(this);icon.setImageResource(R.drawable.logo);icon.setClipToOutline(true);icon.setBackground(bg(CARD,13));add(bar,icon,dp(38),dp(38),0);
            label(bar,"Callbook",22,WHITE,true);
            TextView settings=btn(bar,"Settings",WHITE,()->go(2));settings.getLayoutParams().width=dp(88);((LinearLayout.LayoutParams)settings.getLayoutParams()).weight=0;
        }else{TextView back=btn(bar,"‹  Library",WHITE,()->go(0));label(bar,screen==1?"   Call details":screen==3?"   Recorder health":"   Settings",17,WHITE,true);}
        scroll=new ScrollView(this);page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        box=panel(false);box.setGravity(Gravity.TOP);box.setPadding(dp(18),0,dp(18),dp(44));scroll.addView(box);
        if(screen==0)library();else if(screen==1)player();else if(screen==3)healthPage();else settings();
        ScrollView target=scroll;
        target.post(()->target.scrollTo(0,y));
    }
    void arm(){
        if(checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=PackageManager.PERMISSION_GRANTED){
            pending=true;requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},4);return;
        }
        if(!p.getBoolean("teams",true)&&!p.getBoolean("wa",true)){toast("Select Teams or WhatsApp in Settings");return;}
        if(!Recovery.allowed(this)){toast("Enable Recorder & live timer notifications to record");return;}
        confirm("Arm call recording?","Record selected calls only with everyone’s permission and when work policy allows. Your local microphone can record even when muted in Teams or WhatsApp. Use Mute here to silence it in Callbook.\n\n"+(p.getBoolean("live",false)?"Live transcription will send audio to OpenAI and can incur charges.":"Audio stays on this phone unless you choose to send it."),"Arm recorder",()->{
            startForegroundService(new Intent(this,Watch.class).setAction("arm"));handler.postDelayed(this::render,400);
        });
    }
    public void onRequestPermissionsResult(int code,String[] a,int[] res){super.onRequestPermissionsResult(code,a,res);if(code==4&&pending){pending=false;if(res.length>0&&res[0]==0)arm();else toast("Notifications are required for visible recording");}}
    void control(String action){startService(new Intent(this,Watch.class).setAction(action));handler.postDelayed(this::render,300);}
    void library(){
        Watch w=Watch.self;
        boolean running=w!=null&&w.running,rec=Watch.current!=null;
        lastSupport=Health.support(this,w);
        boolean down=last.contains("unavailable")||last.contains("silenced")||(!running&&p.getBoolean("requested",false));
        boolean limited=lastSupport.startsWith("Recovery limited")||last.startsWith("Only one");
        boolean paused=RecoveryPolicy.PAUSED.equals(last),restoring=RecoveryPolicy.RESTORING.equals(last);
        int accent=down?RED:restoring?BLUE:paused||limited?AMBER:MINT;
        LinearLayout top=card();top.setBackground(bg(down?0xff361f29:restoring?0xff222c47:paused||limited?0xff322c22:0xff173134,23));
        label(top,"CALL RECORDER",12,accent,true).setLetterSpacing(.13f);
        status=label(top,down?"Recording unavailable":last,24,rec?RED:WHITE,true);
        if(running){
            if(down)label(top,last.contains("silenced")?"Android silenced the remote audio.":"Call detection paused · calls may be missed",14,RED,true);
            else label(top,lastSupport,14,accent,true);
        }
        String sources=(p.getBoolean("teams",true)?"Teams":"")+(p.getBoolean("wa",true)?(p.getBoolean("teams",true)?"  +  ":"")+"WhatsApp":"");
        hint(top,rec?(Watch.mute?"Recording remote audio only":"Local microphone on • independent of call mute"):(sources.isEmpty()?"Select a calling app in Settings":sources)+"   ·   "+(p.getBoolean("live",false)?"Live API":"On this phone"));
        LinearLayout controls=row(top);
        if(rec){btn(controls,"Open call",MINT,()->{selected=Watch.current;if(selected!=null)go(1);});btn(controls,"Stop",RED,()->control("stop"));}
        else if(running)btn(controls,"Disarm",WHITE,()->confirm("Disarm call monitoring?","Callbook will stop watching for Teams and WhatsApp calls until you arm it again.","Disarm",()->control("off")));
        else btn(controls,"Arm recorder",MINT,this::arm);
        if(paused&&!rec)btn(top,"Open Dev Mode",WHITE,this::openDevMode);
        if(running&&!down&&(limited||paused||restoring))btn(top,"Recorder health",WHITE,()->go(3));
        if(down&&!rec){
            if(running)label(top,lastSupport,14,AMBER,true);
            btn(top,"Restore after banking",WHITE,this::afterBanking);
            hint(top,"Last interruption   "+Health.time(Health.data(this).getLong("lastLoss",0)));
            if(AudioRecovery.enabled(this)){
                hint(top,AudioRecovery.detail(this));
                btn(top,"Retry recovery",MINT,()->{control("retry");toast("Retrying audio recovery…");});
            }
            btn(top,"Recorder health",AudioRecovery.enabled(this)?WHITE:MINT,()->go(3));
            btn(top,"Restore audio access",WHITE,this::help);
        }
        if(!running&&p.getBoolean("requested",false))hint(top,"Monitoring paused. Waiting for the recorder to resume.");
        if(!Store.trouble.isEmpty())label(box,Store.trouble,14,RED,true);
        section("RECORDINGS");
        LinearLayout filters=row(box);
        for(int i=0;i<3;i++){final int k=i;btn(filters,i==0?"All":Engine.LABEL[i-1],filter==i?MINT:WHITE,()->{filter=k;render();});}
        File[] calls=Store.list(Store.root(this),"");int shown=0;
        for(int i=calls.length-1;i>=0;i--){
            File d=calls[i];if(!d.isDirectory()||d.equals(Watch.current))continue;
            String source=Store.read(d,"source");
            if(filter!=0&&!source.equals(Engine.LABEL[filter-1]))continue;
            shown++;
            LinearLayout c=card();LinearLayout r=row(c);
            label(r,source,19,source.equals("Teams")?BLUE:MINT,true);
            TextView dur=label(r,duration(d),16,WHITE,true);dur.setGravity(Gravity.END);
            hint(c,date(d));
            LinearLayout q=row(c);String result=Store.read(d,"state");
            hint(q,result.isEmpty()?new File(d,"call.m4a").exists()?"On device":"Saving audio…":result);
            btn(q,"▶  Play",WHITE,()->{selected=d;go(1);playPause();});
            c.setOnClickListener(v->{selected=d;go(1);});
        }
        if(shown==0){
            LinearLayout l=card();label(l,"No recordings yet",19,WHITE,true);
            hint(l,"Saved calls appear here with their time, duration and playback controls.");
        }
        btn(row(box),"Import Teams WAV",WHITE,()->pick("audio/*",31));
        hint(box,"Record only with permission. Callbook’s mic is separate from the mute button in your calling app.");
    }
    void pick(String mime,int code){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime);startActivityForResult(i,code);
    }
    String date(File d){return new SimpleDateFormat("EEE, d MMM yyyy  •  h:mm a",Locale.getDefault()).format(new Date(Long.parseLong(d.getName().split("-")[0])));}
    String duration(File d){String ms=Store.read(d,"duration");return ms.isEmpty()?"—":Store.time(Long.parseLong(ms)/1000);}
    void player(){
        final File d=selected;
        boolean active=d.equals(Watch.current);
        title(Store.read(d,"source")+" call");hint(box,date(d));
        LinearLayout c=card();
        if(active){
            status=label(c,"Recording",22,RED,true);
            if(p.getBoolean("mic",true))btn(c,Watch.mute?"Enable my mic":"Mute here",WHITE,()->control("mute"));
            btn(c,"Stop recording",RED,()->control("stop"));
        }else if(new File(d,"call.m4a").exists()){
            if(mp==null)try{
                mp=new MediaPlayer();mp.setDataSource(new File(d,"call.m4a").toString());mp.prepare();
                mp.setOnCompletionListener(m->{if(m==mp)m.seekTo(0);});
                if(bookmark!=null){speed=bookmark.restore(d,mp);bookmark=null;}
            }catch(Exception e){release();hint(c,"Could not open the saved audio.");}
            if(mp!=null){
                wave=add(c,new Wave(Store.read(d,"wave")),-1,dp(85),5);
                elapsed=label(c,"00:00   /   "+duration(d),16,WHITE,true);elapsed.setGravity(Gravity.CENTER);
                LinearLayout actions=row(c);
                btn(actions,"−10 s",WHITE,()->seek(-10000));play=btn(actions,"▶  Play",MINT,this::playPause);
                btn(actions,"+10 s",WHITE,()->seek(10000));
                LinearLayout opt=row(c);
                TextView rate=btn(opt,speed+"×",WHITE,()->{});
                rate.setOnClickListener(v->{if(mp==null)return;speed=speed>=2?.75f:speed+.25f;rate.setText(speed+"×");if(mp.isPlaying())mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(speed));});
                btn(opt,"Export audio",WHITE,()->saveAs(new File(d,"call.m4a"),"audio/mp4"));
            }
            if(!new File(d,"open").exists()){
                TextView share=btn(c,"Share recording",MINT,()->shareRecording(d));
                Drawable icon=getDrawable(android.R.drawable.ic_menu_share).mutate();
                icon.setTint(BG);
                share.setCompoundDrawablesRelativeWithIntrinsicBounds(icon,null,null,null);
            }
        }else{hint(c,"Audio is being finalized. If this persists, use recovery in Settings.");}
        String warning=Store.read(d,"warning");if(!warning.isEmpty())label(box,warning,14,RED,true);
        String signal=Store.read(d,"signal");
        if(!signal.isEmpty()){
            String[] val=signal.split(" ");
            if(Integer.parseInt(val[1])<350)label(box,"Remote track is quiet. Check playback before relying on this call.",14,RED,true);
            if(Integer.parseInt(val[0])<350)hint(box,"Very little microphone audio detected.");
        }
        section("CALL NOTES");
        String state=Store.read(d,"state");if(!state.isEmpty())hint(box,state);
        if(new File(d,"task").exists())btn(box,"Cancel queued work",RED,()->{
            new File(d,"task").delete();try{Store.put(d,"state","Cancelled • a request already sent may finish");}catch(Exception ignored){}render();
        });
        else if(new File(d,"retry").exists())btn(box,"Retry from checkpoint",WHITE,()->{
            if(new File(d,"retry").renameTo(new File(d,"task"))){Jobs.schedule(this);render();}
        });
        String[] labels={"Transcript","Minutes","English","Q&A"},files={"transcript","notes","english","ask"};
        for(int r=0;r<2;r++){LinearLayout line=row(box);for(int i=r*2;i<r*2+2;i++){final int k=i;btn(line,labels[i],tab==i?MINT:WHITE,()->{tab=k;render();});}}
        boolean idle=!active&&!new File(d,"task").exists()&&!new File(d,"open").exists();
        if(tab==0&&new File(d,"transcript").exists()){
            String title=Store.read(d,"edition");
            List<String> ids=new ArrayList<>(),names=new ArrayList<>();
            for(String key:new String[]{"corrected","transcript","draft","raw-tracks","previous-transcript"}){
                if(!new File(d,key).exists()||key.equals("draft")&&title.equals("Live draft"))continue;
                ids.add(key);
                names.add(key.equals("corrected")?"Reviewed":key.equals("draft")?"Live draft":
                    key.equals("raw-tracks")?"Raw tracks":key.equals("previous-transcript")?"Previous":
                    title.isEmpty()?"Original":title);
            }
            int choice=Math.max(0,ids.indexOf(edition));
            files[0]=ids.get(choice);
            LinearLayout tools=card();
            if(ids.size()>1)btn(tools,names.get(choice)+"   ﹀",WHITE,()->new AlertDialog.Builder(this)
                .setTitle("Transcript versions").setSingleChoiceItems(names.toArray(new String[0]),choice,(dlg,i)->{
                    edition=ids.get(i);dlg.dismiss();render();
                }).show());
            else label(tools,names.get(0),16,MINT,true);
            if(files[0].equals("raw-tracks"))hint(tools,"Original model responses grouped by channel. Adjacent sections may repeat words.");
            else if(files[0].equals("draft"))hint(tools,"Provisional speech from live sections.");
            else if(files[0].equals("corrected"))hint(tools,"Your approved edits are used for new minutes, translations and questions.");
            else if(title.equals("Live draft"))hint(tools,"Provisional. Create a final transcript to use longer sections.");
            if(idle){
                btn(tools,title.equals("Live draft")?"Create final transcript":"Re-transcribe saved call",MINT,()->{edition="";queue("transcribe","");});
                if(new File(d,"suggested").exists())btn(tools,"Review suggested changes",MINT,()->reviewChanges(d));
                else if(!new File(d,"corrected").exists())btn(tools,"Suggest corrections",WHITE,()->queue("correct",""));
                else btn(tools,"Undo approved edits",WHITE,()->confirm("Remove reviewed version?","The original transcript is kept.","Undo",()->{
                    if(new File(d,"corrected").delete()){edition="";try{Store.put(d,"state","Ready");}catch(IOException ignored){}render();}
                }));
            }
        }
        String value=Store.read(d,files[tab]);
        if(tab==0&&value.contains(" ~ • "))hint(box,"~ marks uncertain phrase placement. Times are estimates.");
        if(tab==0&&mp!=null&&value.startsWith("["))hint(box,"Tap a timestamp to check the recording.");
        if(!value.isEmpty()){
            TextView body=label(card(),value,16,WHITE,false);body.setTextIsSelectable(true);
            if(tab==0&&mp!=null)linkTimes(body,value);
            btn(box,"Export text",WHITE,()->saveAs(new File(d,files[tab]),"text/plain"));
        }
        if(!active&&!new File(d,"task").exists()){
            if(tab==0){
                if(value.isEmpty())btn(row(box),"Transcribe with API",MINT,()->queue("transcribe",""));
                btn(box,"Import transcript",WHITE,()->pick("text/*",32));
            }else if(tab==3)btn(box,"Ask about this call",WHITE,()->input("Question",false,s->queue("ask",s)));
            else btn(box,tab==1?"Generate minutes":"Translate to English",WHITE,()->queue(files[tab],""));
            btn(row(box),"Models & sign-in",WHITE,()->go(2));
            btn(box,"Delete call",RED,()->confirm("Delete this recording?","Removes audio, transcript and notes from Callbook. Exported copies are unaffected.","Delete",()->{
                if(d.equals(Jobs.active)||new File(d,"open").exists()){toast("Wait until processing finishes");return;}
                release();try{Store.remove(d);go(0);}catch(Exception ex){toast("Unable to remove call");}
            }));
        }
    }
    void reviewChanges(File d){
        String original=Store.read(d,"transcript"),proposal=Store.read(d,"suggested");
        String[] lines=original.split("\n",-1),edits=proposal.split("\n",-1);
        if(lines.length!=edits.length){toast("Suggestions no longer match");return;}
        ArrayList<Integer> indexes=new ArrayList<>();
        ArrayList<String> options=new ArrayList<>();
        for(int i=0;i<lines.length;i++)if(!lines[i].equals(edits[i])){
            indexes.add(i);options.add(lines[i]+"\n→ "+edits[i]);
        }
        boolean[] accepted=new boolean[options.size()];
        new AlertDialog.Builder(this).setTitle("Choose edits to apply")
            .setMultiChoiceItems(options.toArray(new String[0]),accepted,(dialog,i,on)->accepted[i]=on)
            .setNegativeButton("Later",null)
            .setNeutralButton("Discard all",(dialog,w)->{
                if(new File(d,"suggested").delete())try{Store.put(d,"state","Ready");render();}catch(IOException ex){toast("Save failed");}
            })
            .setPositiveButton("Apply selected",(dialog,w)->{
                if(new File(d,"task").exists()||!Store.read(d,"transcript").equals(original)){toast("Transcript has changed");return;}
                int count=0;
                for(int j=0;j<accepted.length;j++)if(accepted[j]){
                    int line=indexes.get(j);lines[line]=edits[line];count++;
                }
                if(count==0){toast("No changes selected");return;}
                try{
                    Store.put(d,"corrected",String.join("\n",lines));new File(d,"suggested").delete();
                    Store.put(d,"state","Ready • reviewed");edition="corrected";render();
                }catch(IOException ex){toast("Could not save edits");}
            }).show();
    }
    void linkTimes(TextView body,String text){
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?m)^\\[(\\d{2,5}):([0-5]\\d)(?:\\.(\\d))?\\]").matcher(text);
        android.text.SpannableString styled=new android.text.SpannableString(text);
        int links=0;
        while(m.find()){
            long ms=Long.parseLong(m.group(1))*60000+Integer.parseInt(m.group(2))*1000+
                (m.group(3)==null?0:Integer.parseInt(m.group(3))*100);
            if(ms>=mp.getDuration())continue;
            styled.setSpan(new android.text.style.ClickableSpan(){
                public void onClick(View v){
                    if(mp==null||body.getWindowToken()==null)return;
                    mp.seekTo(Math.max(0,ms-250),MediaPlayer.SEEK_CLOSEST);
                    if(!mp.isPlaying())playPause();
                }
            },m.start(),m.end(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            links++;
        }
        if(links>0){
            body.setText(styled);body.setLinksClickable(true);body.setLinkTextColor(MINT);
            body.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        }
    }
    void playPause(){
        if(mp==null)return;
        if(mp.isPlaying())mp.pause();else{mp.start();mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(speed));}
    }
    void seek(int delta){if(mp!=null)mp.seekTo(Math.min(mp.getDuration(),Math.max(0,mp.getCurrentPosition()+delta)));}
    class Wave extends View{
        String data;Paint pen=new Paint(1);float fraction;
        Wave(String s){super(Home.this);data=s;setContentDescription("Recording waveform. Drag to seek.");pen.setStrokeCap(Paint.Cap.ROUND);pen.setStrokeWidth(dp(3));}
        protected void onDraw(Canvas canvas){
            int n=Math.max(1,getWidth()/dp(5));float mid=getHeight()/2f;
            for(int i=0;i<n;i++){
                int high=2;
                for(int j=i*data.length()/n;j<Math.min(data.length(),(i+1)*data.length()/n+1);j++)high=Math.max(high,data.charAt(j)-33);
                float x=(i+.5f)*getWidth()/n,h=mid*high/95;
                pen.setColor(x<=getWidth()*fraction?MINT:0xff647889);canvas.drawLine(x,mid-h,x,mid+h,pen);
            }
        }
        public boolean onTouchEvent(MotionEvent ev){
            if(mp==null)return false;
            getParent().requestDisallowInterceptTouchEvent(true);
            mp.seekTo((int)(Math.max(0,Math.min(1,ev.getX()/getWidth()))*mp.getDuration()),MediaPlayer.SEEK_CLOSEST);return true;
        }
    }

    static final List<String> LANG_IDS=Arrays.asList("auto","hi-en","hi","en");
    static final List<String> LANG_LABELS=Arrays.asList("Automatic","Hindi + English","Hindi","English");
    void queue(String action,String question){
        String provider=p.getString("provider","plan");
        boolean speech=action.equals("transcribe");
        if(speech&&!p.contains("api")||!speech&&!p.contains(provider)){toast("Connect "+(speech?"an API key":provider.equals("plan")?"ChatGPT":"an API key")+" first");go(2);return;}
        String info=speech?"Send audio to OpenAI via "+p.getString("speech","gpt-transcribe")+" using your paid API key.":
          "Send this transcript to "+(provider.equals("plan")?"your ChatGPT plan":"the paid API")+" using "+p.getString("model"+provider,"a selected model")+".";
        if(speech&&p.getBoolean("separate",true))info+="whisper-1".equals(p.getString("speech",""))?
            " Use word times from each track, up to two requests per section. Hindi + English uses Hindi.":
            " Each active track uses one paid request per roughly three minutes. Phrase times are estimated.";
        if(speech&&new File(selected,"transcript").exists())info+=" The previous original remains available. Reviewed edits and suggestions will be reset on success.";
        if(speech&&p.getBoolean("review",false))info+=" Request correction suggestions using the analysis account.";
        if(action.equals("correct"))info+=" You can review each change before applying it.";
        if(speech&&p.getBoolean("auto",false))info+=" Generate minutes using "+provider+" afterward.";
        final String details=info+" Only proceed if sharing this call is permitted.";
        if(speech){
            String lang=p.getString("speechLanguage","auto");
            if(lang.equals("auto")&&java.util.regex.Pattern.compile("[\\u0900-\\u097f]").matcher(Store.read(selected,"transcript")).find())lang="hi-en";
            int choice=Math.max(0,LANG_IDS.indexOf(lang));
            File call=selected;
            new AlertDialog.Builder(this).setTitle("Spoken language for this call")
                .setSingleChoiceItems(LANG_LABELS.toArray(new String[0]),choice,null)
                .setNegativeButton("Cancel",null).setPositiveButton("Next",(dialog,w)->{
                    int pos=((AlertDialog)dialog).getListView().getCheckedItemPosition();
                    confirm("Transcribe • "+LANG_LABELS.get(pos),details,"Continue",()->{
                        try{Jobs.configure(this,call,action,question,LANG_IDS.get(pos));render();}
                        catch(Exception ex){toast(ex.getMessage());}
                    });
                }).show();
            return;
        }
        confirm("Process this call?",details,"Continue",()->{
            try{Jobs.configure(this,selected,action,question);render();}catch(Exception ex){toast(ex.getMessage());}
        });
    }
    void shareRecording(File call){
        final Intent audio;
        try{audio=AudioShare.send(this,call,null);}
        catch(FileNotFoundException ex){toast("Recording unavailable");return;}
        LinearLayout panel=panel(false);
        panel.setPadding(dp(18),dp(18),dp(18),dp(18));
        label(panel,"Share recording",21,WHITE,true);
        hint(panel,"The complete M4A includes both tracks. Share only with permission. Notes stay private.");
        AlertDialog dialog=new AlertDialog.Builder(this).setView(panel).setNegativeButton("Cancel",null).create();
        String[] labels={"Gmail","WhatsApp","ChatGPT","More apps"};
        String[] apps={"com.google.android.gm","com.whatsapp","com.openai.chatgpt",null};
        int count=0;
        LinearLayout line=null;
        for(int i=0;i<apps.length;i++){
            String target=apps[i];
            Intent intent=new Intent(audio).setPackage(target);
            Drawable icon;
            if(target!=null){
                if(intent.resolveActivity(getPackageManager())==null)continue;
                try{icon=getPackageManager().getApplicationIcon(target);}
                catch(PackageManager.NameNotFoundException ex){continue;}
            }else{
                icon=getDrawable(android.R.drawable.ic_menu_more).mutate();
                icon.setTint(MINT);
            }
            if(count++%2==0)line=row(panel);
            TextView choice=btn(line,labels[i],WHITE,()->{
                dialog.dismiss();
                try{
                    AudioShare.recording(this,intent.getParcelableExtra(Intent.EXTRA_STREAM,Uri.class));
                    startActivity(target==null?Intent.createChooser(intent,"Share recording"):intent);
                }catch(FileNotFoundException ex){toast("Recording unavailable");}
                catch(ActivityNotFoundException|SecurityException ex){toast("Unable to share. Try More apps.");}
            });
            icon.setBounds(0,0,dp(32),dp(32));
            choice.setCompoundDrawables(null,icon,null,null);
            choice.setCompoundDrawablePadding(dp(5));
        }
        if(dialog.getWindow()!=null)dialog.getWindow().setBackgroundDrawable(bg(CARD,24));
        dialog.show();
    }
    void saveAs(File f,String type){
        export=f;startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(type).putExtra(Intent.EXTRA_TITLE,
            "Callbook-"+selected.getName()+"-"+f.getName()+(type.equals("text/plain")?".txt":"")),33);
    }
    public void onActivityResult(int code,int result,Intent i){
        super.onActivityResult(code,result,i);if(result!=RESULT_OK||i==null||i.getData()==null)return;
        Uri u=i.getData();final File d=selected,src=export;
        if(code==33){work("Export complete",()->{
            try(InputStream a=new FileInputStream(src);OutputStream o=getContentResolver().openOutputStream(u)){a.transferTo(o);}
        });return;}
        if(code==32){work("Transcript imported",()->{
            try(InputStream a=getContentResolver().openInputStream(u)){
                byte[] b=a.readNBytes(1000001);if(b.length>1000000)throw new IOException("Transcript must be under 1 MB");
                Review.replace(d,new String(b,"UTF-8"),"Imported");
                new File(d,"raw-tracks").delete();edition="";
            }
        });return;}
        if(code==31){
            if(Watch.current!=null){toast("Import after this call ends");return;}
            work("Recording imported",()->{
                try(InputStream a=getContentResolver().openInputStream(u)){
                    byte[] h=a.readNBytes(44);java.nio.ByteBuffer b=java.nio.ByteBuffer.wrap(h).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                    if(h.length!=44||b.getInt(0)!=0x46464952||b.getShort(20)!=1||b.getShort(22)!=2||b.getInt(24)!=16000||b.getShort(34)!=16||b.getInt(36)!=0x61746164)
                        throw new IOException("Choose a Teams Notes 16 kHz stereo PCM WAV");
                    Store.Session s=new Store.Session(getApplicationContext(),0,false);
                    try{
                        Store.put(s.dir,"warning","Imported Teams WAV • date shows import time");
                        long remaining=Integer.toUnsignedLong(b.getInt(40));
                        while(remaining>0){
                            byte[] block=a.readNBytes((int)Math.min(6400,remaining));if(block.length==0)break;
                            s.block(block.length==6400?block:Arrays.copyOf(block,6400));remaining-=block.length;
                        }
                    }finally{s.end(()->{});}
                }
            });
        }
    }
    interface Answer{void accept(String s);}
    void input(String title,boolean secret,Answer handler){
        EditText e=new EditText(this);e.setSingleLine(secret);e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if(secret)e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        AlertDialog d=new AlertDialog.Builder(this).setTitle(title).setView(e).setNegativeButton("Cancel",null).setPositiveButton(secret?"Validate":"Ask",(v,w)->{
            String s=e.getText().toString().trim();e.getText().clear();if(!s.isEmpty())handler.accept(s);
        }).create();if(secret)d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);d.show();
    }
    void toggle(LinearLayout l,String key,String title,boolean initial){
        Switch v=add(l,new Switch(this),-1,-2,4);v.setMinHeight(dp(48));v.setText(title);v.setTextColor(WHITE);v.setTextSize(15);
        v.setChecked(p.getBoolean(key,initial));v.setOnCheckedChangeListener((b,on)->{
            if(Watch.current!=null&&!key.equals("auto")){toast("Change this after the call");render();return;}
            if((key.equals("finalPass")||key.equals("review"))&&on){
                v.setChecked(false);
                boolean audio=key.equals("finalPass");
                confirm(audio?"Send audio again after live calls?":"Request suggestions after final processing?",
                    audio?"When live transcription and separate GPT tracks are enabled, the full recording will also go to OpenAI in longer sections. This incurs additional API charges.":
                    "Final transcripts will go to your selected analysis account. Usage applies. Only the edits you approve will be used.",
                    "Enable",()->{p.edit().putBoolean(key,true).apply();render();});return;
            }
            if(key.equals("live")&&on){
                if(!p.contains("api")){toast("Validate an API key first");render();return;}
                v.setChecked(false);
                confirm("Enable automatic uploads?","Each selected call will send 32-second audio sections to OpenAI under your API key. Separate tracks may use multiple paid requests per section."+(p.getBoolean("finalPass",false)?" Automatic finalization may also send the entire call again.":"")+" Enable only with permission from all participants. Translation and minutes use the analysis account selected below.","Enable live",()->{p.edit().putBoolean(key,true).apply();render();});return;
            }
            p.edit().putBoolean(key,on).apply();
            if(!p.getBoolean("teams",true)&&!p.getBoolean("wa",true)&&Watch.self!=null)control("off");
        });
    }
    void select(LinearLayout parent,String title,String key,List<String> ids,List<String> labels,String fallback){
        hint(parent,title);if(ids.isEmpty()){hint(parent,"Connect and refresh to load choices.");return;}
        String value=p.getString(key,fallback);int which=ids.indexOf(value);if(which<0)which=0;
        if(!ids.get(which).equals(p.getString(key,"")))p.edit().putString(key,ids.get(which)).apply();
        final int pos=which;
        btn(parent,labels.get(pos)+"   ﹀",WHITE,()->new AlertDialog.Builder(this).setTitle(title)
          .setSingleChoiceItems(labels.toArray(new String[0]),pos,(dialog,idx)->{
            p.edit().putString(key,ids.get(idx)).apply();
            if(key.startsWith("model"))p.edit().remove("effort"+key.substring(5)).apply();
            dialog.dismiss();render();
          }).show());
    }
    void settings(){
        section("RECORDING");
        LinearLayout l=card();toggle(l,"teams","Microsoft Teams",true);toggle(l,"wa","WhatsApp",true);toggle(l,"mic","Include my microphone",true);
        hint(l,"Headphones can stay connected. Callbook mic access is independent of the calling app’s mute button. Consent is required.");
        btn(l,"Recorder health",MINT,()->go(3));
        recoveryOptions(l);
        btn(l,"Audio access & recovery",WHITE,this::help);
        if(Build.VERSION.SDK_INT>=36){
            boolean allowed=getSystemService(NotificationManager.class).canPostPromotedNotifications();
            btn(l,"Live updates  ·  "+(allowed?"Allowed":"Check settings"),WHITE,()->{
                try{startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));}
                catch(Exception e){startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));}
            });
        }
        section("SPEECH TO TEXT");
        l=card();label(l,p.contains("api")?"OpenAI API connected":"OpenAI API key",17,WHITE,true);
        hint(l,"API transcription is billed separately. Keys and sign-in tokens are encrypted using Android Keystore. No local AI models.");
        btn(l,p.contains("api")?"Replace API key":"Connect API key",WHITE,()->input("OpenAI API key",true,s->work("API key verified",()->Accounts.refresh(this,false,s))));
        if(p.contains("api"))btn(l,"Forget API key",RED,()->{p.edit().remove("api").remove("catalogapi").remove("speechList").putBoolean("live",false).apply();render();});
        ArrayList<String> speech=new ArrayList<>();
        try{JSONArray a=new JSONArray(p.getString("speechList","[]"));for(int i=0;i<a.length();i++)speech.add(a.getString(i));}catch(Exception ignored){}
        if(speech.isEmpty())speech.addAll(Arrays.asList(Accounts.SPEECH));
        select(l,"Transcription model", "speech",speech,speech,"gpt-transcribe");
        select(l,"Spoken language","speechLanguage",LANG_IDS,LANG_LABELS,"auto");
        toggle(l,"separate","Separate Me and Remote",true);
        hint(l,"whisper-1".equals(p.getString("speech",""))?
            "Separate tracks use word timestamps with up to two paid requests per section. This legacy model accepts one language, so Hindi + English uses Hindi.":
            "Live drafts use 32-second sections. Final transcripts use up to three minutes per track with a short overlap. Each active track uses one paid request per section. Phrase timing is approximate.");
        toggle(l,"live","Live API transcription",false);
        toggle(l,"translate","English translation during live calls",false);
        section("AFTER THE CALL");
        l=card();
        if(p.getBoolean("separate",true)&&!"whisper-1".equals(p.getString("speech","")))
            toggle(l,"finalPass","Finalize live drafts automatically",false);
        hint(l,"You can always request a final transcript from a saved call. Automatic finalization adds a second paid audio pass for live GPT drafts with separate tracks.");
        toggle(l,"review","Suggest corrections to final text",false);
        hint(l,"Uses your selected analysis model. Check each suggestion before applying it. Original wording stays available.");
        toggle(l,"auto","Generate minutes after transcription",false);
        section("ANALYSIS & REASONING");
        l=card();
        boolean plan=p.getString("provider","plan").equals("plan");
        String suffix=plan?"plan":"api";
        LinearLayout line=row(l);btn(line,"ChatGPT plan",plan?MINT:WHITE,()->{p.edit().putString("provider","plan").apply();render();});
        btn(line,"API key",!plan?MINT:WHITE,()->{p.edit().putString("provider","api").apply();render();});
        if(plan){
            hint(l,"Your plan supports eligible text requests. Import a transcript or use API transcription first. Usage counts toward your plan.");
            if(!p.contains("plan"))btn(l,"Continue with ChatGPT",WHITE,()->work("ChatGPT connected",()->{Accounts.signIn(this);Accounts.refresh(this,true,null);}));
            else btn(l,"Sign out of ChatGPT",WHITE,()->work("Signed out",()->Accounts.signOut(this)));
            btn(l,"ChatGPT usage",WHITE,()->startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://chatgpt.com/#settings/Usage"))));
        }
        if(p.contains(suffix))btn(l,"Refresh available models",WHITE,()->work("Models updated",()->Accounts.refresh(this,plan,null)));
        try{
            JSONObject models=new JSONObject(p.getString("catalog"+suffix,"{}"));
            ArrayList<String> ids=new ArrayList<>(),labels=new ArrayList<>();
            for(Iterator<String> it=models.keys();it.hasNext();){String id=it.next();ids.add(id);labels.add(models.getJSONObject(id).optString("display_name",id));}
            select(l,"Analysis model","model"+suffix,ids,labels,"gpt-6-luna");
            JSONObject m=models.optJSONObject(p.getString("model"+suffix,""));
            if(m!=null){
                List<String> options=new ArrayList<>();options.add("default");
                JSONArray arr=m.optJSONArray("supported_reasoning_levels");
                if(arr==null)arr=m.optJSONArray("supported_reasoning_efforts");
                if(arr!=null)for(int i=0;i<arr.length();i++){
                    JSONObject o=arr.optJSONObject(i);String level=o==null?arr.getString(i):o.optString("effort",o.optString("reasoning_effort",""));if(!level.isEmpty())options.add(level);
                }
                if(options.size()==1){options.addAll(Arrays.asList("low","medium","high","xhigh"));hint(l,"Effort limits depend on the model. Default leaves the choice to the provider.");}
                select(l,"Reasoning effort","effort"+suffix,options,options,"default");
            }
        }catch(Exception e){hint(l,"Refresh the model list.");}
        section("STORAGE");
        l=card();hint(l,"Private on-device storage • AAC stereo • 64 kbps. Audio stays here until you delete or export it.");
        btn(l,"Recover interrupted audio",WHITE,()->{if(Watch.current==null){Store.recover(getApplicationContext());toast("Checking saved audio");}});
    }
    void refreshHealth(){
        nextHealth=SystemClock.uptimeMillis()+2500;
        if(screen!=3||healthState==null||stopped)return;
        String state=Health.heading(this);
        healthState.setText(state);
        healthState.setTextColor(RecoveryPolicy.RESTORING.equals(state)?BLUE:
            state.contains("limited")||state.equals("Limited")||RecoveryPolicy.PAUSED.equals(state)?AMBER:
            RecorderTile.active(state)?MINT:state.equals("Disarmed")?DIM:RED);
        observation.setText(Observation.summary(this));
        checkAction.setText(Observation.active(this)?"End check":"Start 5-minute check");
        if(readerState!=null)readerState.setText(readerDescription());
        signalState.setText(HealthSignal.enabled(this)?HealthSignal.status:"Sharing off");
        healthSummary.setText(Health.details(this));
        SharedPreferences data=Health.data(this);
        String encoded=data.getString("timeline","");
        if(!encoded.equals(displayedEvents)){
            displayedEvents=encoded;
            String legacy=data.getString("events","");
            String text=Diagnostics.render(encoded,showAllEvents?Diagnostics.LIMIT:20);
            if(showAllEvents&&!legacy.isEmpty())text+="\n\nEarlier versions (on device only)\n"+legacy;
            history.setText(text);
        }
    }
    static Intent shareReport(String snapshot){
        return new Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT,"Callbook recorder diagnostics")
            .putExtra(Intent.EXTRA_TEXT,snapshot);
    }
    void diagnostics(){
        if(generatingReport)return;
        generatingReport=true;
        new Thread(()->{
            try{
                String snapshot=Health.report(getApplicationContext());
                runOnUiThread(()->{if(screenOn&&screen==3&&!isDestroyed()&&!isFinishing())preview(snapshot);});
            }catch(RuntimeException failed){runOnUiThread(()->{if(screenOn)toast("Could not prepare diagnostics");});}
            finally{runOnUiThread(()->generatingReport=false);}
        },"CallbookReport").start();
    }
    void preview(String snapshot){
        new AlertDialog.Builder(this).setTitle("Review diagnostics").setMessage(snapshot)
            .setNegativeButton("Cancel",null).setPositiveButton("Choose app",(dialog,which)->{
                try{startActivity(Intent.createChooser(shareReport(snapshot),"Share diagnostics"));}
                catch(ActivityNotFoundException missing){toast("No app available to share text");}
            }).show();
    }
    String readerDescription(){
        long read=PrivateApi.lastRead;
        return PrivateApi.status(this)+(read>0?"\nLast remote read this session · "+Health.time(read):"");
    }
    void openDevMode(){
        ComponentName provider=AudioRecovery.provider(this);
        if(provider!=null){
            for(int attempt=0;attempt<2;attempt++){
                Intent launcher=getPackageManager().getLaunchIntentForPackage(provider.getPackageName());
                if(launcher==null)continue;
                try{startActivity(launcher);return;}
                catch(ActivityNotFoundException|SecurityException changed){}
            }
        }
        toast("Open your trusted Dev Mode app or Android Developer options.");
    }
    void afterBanking(){
        if(!p.getBoolean("requested",false)){toast("Monitoring is off. Arm the recorder from Library when ready.");return;}
        if(Watch.current!=null){toast("Wait until the call ends.");return;}
        if(AudioRecovery.paused()){openDevMode();return;}
        HealthJob.check(this,false);
        Watch w=Watch.self;
        String reason=w==null?"":MobileAccess.obstacle(w.networkStatus());
        if(Health.engine(w)==1){toast("Recorder status · "+Health.heading(this));return;}
        if(reason.isEmpty()){toast(AudioRecovery.enabled(this)?"Checking audio access. Wait for Armed.":"Manual recovery selected. Use Audio access & recovery.");return;}
        confirm("Restore audio access",reason+". After closing the banking app, connect to trusted Wi-Fi and restore Developer options and Wireless debugging. Automatic recovery can then retry. Check for Armed before relying on recording.","Open Dev Mode",this::openDevMode);
    }
    void banking(){
        if(Watch.current!=null||Watch.saving.get()>0){toast("Wait until the recording is saved.");return;}
        confirm("Before opening Dev Mode","Turning off Wireless debugging or Developer options can stop recording immediately. Calls may be missed until you restore debugging on trusted Wi-Fi. Callbook will keep your monitoring preference. After banking, use Restore after banking to check access. Callbook never changes these switches.","Open Dev Mode",this::openDevMode);
    }
    void healthPage(){
        LinearLayout top=card();
        healthState=label(top,"",25,MINT,true);
        LinearLayout actions=row(top);
        btn(actions,"Check now",MINT,()->{
            HealthJob.check(this,false);
            refreshHealth();
            toast("Recorder check • "+Health.state(this));
        });
        btn(actions,"Add tile",WHITE,this::addTile);
        btn(top,"Share diagnostics",WHITE,this::diagnostics);
        hint(top,"Preview events, connectivity and performance. No audio or transcripts.");
        section("INDEPENDENCE CHECK");
        LinearLayout test=card();
        checkAction=btn(test,"Start 5-minute check",WHITE,()->{
            if(Observation.active(this))Observation.stop(this);
            else if(!Health.state(this).equals("Armed")){toast("Start when Armed and between calls");return;}
            else Observation.start(this);
            refreshHealth();
        });
        hint(test,"Start while Armed, between calls. Change networks, then return to see if the engine responded. Turning off debugging may interrupt recording.");
        observation=label(test,Observation.summary(this),14,WHITE,false);
        hint(test,"Checks readiness only. No audio or settings changes. Newest events first.");
        section("DEV MODE");
        LinearLayout sharing=card();
        boolean share=HealthSignal.enabled(this);
        signalState=label(sharing,share?HealthSignal.status:"Sharing off",15,share?MINT:DIM,true);
        hint(sharing,"Optional engine and recovery reports. Dev Mode 2.9+ can also check locally whether a recording is active or saving before Pause.");
        btn(sharing,share?"Stop sharing health":"Share health with Dev Mode",share?WHITE:MINT,()->{
            if(HealthSignal.enabled(this)){HealthSignal.configure(this,false);render();return;}
            if(HealthSignal.receiver(this)==null){toast("Signed Dev Mode 2.7 or later required");return;}
            confirm("Share recorder health?","While monitoring, send engine status and your recovery preference to Dev Mode on changes and about once a minute. Dev Mode can relay these to your computer if its reporting is enabled. Status expires after 90 seconds. Dev Mode 2.9+ can separately check on this phone whether a recording is active or saving before Pause. No audio, caller details or transcripts. Disarm or stop sharing to withdraw.","Enable sharing",()->{
                HealthSignal.configure(this,true);render();
            });
        });
        section("BANKING & DEBUGGING");
        LinearLayout banking=card();
        btn(banking,"Before banking",WHITE,this::banking);
        btn(banking,"Restore after banking",WHITE,this::afterBanking);
        hint(banking,"Switches and recording readiness are separate. A green switch alone cannot confirm recovery.");
        section("PRIVATE DIAGNOSTICS");
        LinearLayout reader=card();
        readerState=label(reader,"",15,WHITE,true);
        hint(reader,"Pair one computer over authorized ADB. While armed, it can read recorder state, process health and event logs through Tailscale. No recordings, transcripts or credentials. Disarm stops network access.");
        if(PrivateApi.paired(this))btn(reader,"Revoke computer access",RED,()->confirm("Remove paired computer?","Remote diagnostics will stop. To pair again, use an authorized Android debugging connection.","Revoke",()->{PrivateApi.revoke(this);render();}));
        section("RECOVERY");
        LinearLayout provider=card();
        recoveryOptions(provider);
        hint(provider,"On trusted Wi-Fi, open Dev Mode → Connect → Set up automatic service and select Callbook · Audio recovery. Dev Mode 3.5+ can keep it available without a timer. For a timed session, check expiry in Dev Mode. Banking Pause suspends access.");
        btn(provider,"Open Dev Mode",WHITE,this::openDevMode);
        btn(provider,"Audio access & recovery",WHITE,this::help);
        if(!p.getBoolean("requested",false))btn(provider,"Arm recorder",MINT,()->{go(0);arm();});
        section("MONITORING");
        LinearLayout info=card();
        healthSummary=label(info,"",14,WHITE,false);
        healthSummary.setLineSpacing(dp(5),1);
        hint(info,"Downtime is estimated from observed interruptions. Phone battery shows the device charge. See Android app info for battery usage.");
        btn(info,"Android app info",WHITE,()->{
            try{startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));}
            catch(ActivityNotFoundException missing){toast("Open Callbook in Android app settings");}
        });
        section("RECENT EVENTS");
        LinearLayout events=card();
        displayedEvents=null;
        history=label(events,"",14,WHITE,false);
        history.setLineSpacing(dp(5),1);
        hint(events,"Newest first. Up to 120 events while monitoring. Wireless debugging shows the Android switch when readable. It does not confirm a working connection.");
        btn(events,showAllEvents?"Show latest 20":"Show all events",WHITE,()->{showAllEvents=!showAllEvents;render();});
        btn(events,"Clear history",WHITE,()->{
            confirm("Clear diagnostic history?","This clears independence checks, past events, recoveries and downtime. Any current interruption will continue to be timed.","Clear",()->{
                Health.clearHistory(this);
                displayedEvents=null;
                refreshHealth();
            });
        });
        refreshHealth();
    }
    void addTile(){
        String manual="Open Quick Settings, tap Edit and add Callbook.";
        try{
            android.app.StatusBarManager manager=getSystemService(android.app.StatusBarManager.class);
            manager.requestAddTileService(new ComponentName(this,RecorderTile.class),"Callbook",
                Icon.createWithResource(this,R.drawable.wave),getMainExecutor(),result->{
                    if(result==android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED)toast("Callbook tile added");
                    else if(result==android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED)toast("Callbook tile already added");
                    else toast(manual);
                });
        }catch(RuntimeException ex){toast(manual);}
    }
    void recoveryOptions(LinearLayout panel){
        boolean automatic=AudioRecovery.enabled(this);
        label(panel,"Recovery provider",15,WHITE,true);
        LinearLayout row=row(panel);
        btn(row,"Manual",automatic?WHITE:MINT,()->{
            if(automatic){AudioRecovery.configure(this,false);render();}
        });
        btn(row,"Automatic",automatic?MINT:WHITE,()->{
            if(automatic)return;
            if(AudioRecovery.provider(this)==null){toast("Install signed Dev Mode Tiles 1.9 or later");return;}
            confirm("Use Dev Mode Tiles?","While armed, Callbook can ask Dev Mode Tiles to start its audio engine using the existing Local ADB pairing, including after reboot. Wireless debugging must already be on. No remote port is opened. Disarm stops recovery. Choose Manual here to revoke this permission.","Enable",()->{
                AudioRecovery.configure(this,true);
                render();
            });
        });
        hint(panel,automatic?"Dev Mode Tiles uses paired Local ADB. For mobile recovery, authorize Callbook in its automatic service or a timed local session.":"Manual shell or LADB. Automatic uses Dev Mode Tiles on this phone.");
    }
    void help(){
        String cmd="unzip -p \"$(pm path --user 0 local.teamsnote | head -1 | cut -d: -f2)\" activate.sh | sh";
        Runnable copy=()->getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Callbook",cmd));
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("Phone audio access").setMessage("Callbook needs an authorized Android shell on this phone. Run the command below after reboot or if audio access stays offline. It starts the audio process and retries unexpected exits while the shell session survives.\n\nIf already armed, Callbook reconnects automatically. Otherwise choose Arm recorder. Check for Armed before relying on it.\n\n"+cmd)
        .setPositiveButton("Copy command",(d,w)->copy.run()).setNegativeButton("Close",null);
        Intent shell=getPackageManager().getLaunchIntentForPackage("app.ladb.connect");
        if(shell!=null)dialog.setNeutralButton("Copy & open LADB",(d,w)->{
            copy.run();
            try{startActivity(shell);}catch(ActivityNotFoundException missing){toast("Command copied. Open your authorized Android shell.");}
        });
        dialog.show();
    }
}
