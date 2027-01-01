package local.teamsnote;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import java.io.*;

/** Shell-only recorder handshake, enrollment and read-only diagnostics. */
public class Link extends ContentProvider {
    static final String AUTH="local.teamsnote.capture";
    static volatile IBinder recorder;
    static final Binder life=new Binder();
    public boolean onCreate(){return true;}
    public Bundle call(String method,String arg,Bundle extras){
        if(Binder.getCallingUid()!=2000)throw new SecurityException();
        if(!"attach".equals(method)){
            long id=Binder.clearCallingIdentity();
            try{
                Context app=getContext().getApplicationContext();
                Bundle result=new Bundle();
                if("pair-reader".equals(method))result.putString("server",PrivateApi.pair(app,arg));
                else result.putString("json",RecorderReport.json(app,method));
                return result;
            }catch(SecurityException denied){throw denied;}
            catch(Exception unavailable){throw new IllegalArgumentException("Diagnostics unavailable",unavailable);}
            finally{Binder.restoreCallingIdentity(id);}
        }
        if(extras==null)throw new SecurityException();
        IBinder b=extras.getBinder("engine");
        if(b==null)throw new SecurityException();
        synchronized(life){
            recorder=b;
            life.notifyAll();
        }
        try{
            b.linkToDeath(()->{
                synchronized(life){
                    if(recorder!=b)return;
                    recorder=null;
                    life.notifyAll();
                }
                new Handler(Looper.getMainLooper()).post(()->{
                    Watch w=Watch.self;
                    if(w==null||!w.running||recorder!=null)return;
                    w.confirmedLoss=true;
                    Health.event(w,Diagnostics.Event.BINDER_LOST);
                    w.resetSocket();
                    w.update(Watch.status);
                    HealthSignal.changed(w);
                });
            },0);
        }catch(RemoteException gone){
            synchronized(life){if(recorder==b)recorder=null;}
        }
        // Leave the shell Binder transaction before making any Android service calls.
        Context app=getContext().getApplicationContext();
        new Handler(Looper.getMainLooper()).post(()->Recovery.restore(app));
        Bundle result=new Bundle();result.putBinder("life",life);return result;
    }
    public String getType(Uri u){return null;}
    public Cursor query(Uri u,String[] a,String s,String[] args,String sort){return null;}
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    public int delete(Uri u,String s,String[] args){throw new UnsupportedOperationException();}
    public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
    static ParcelFileDescriptor connect()throws Exception{
        IBinder remote=recorder;
        if(remote==null||!remote.isBinderAlive())throw new IOException("Recorder not started");
        Parcel req=Parcel.obtain(),res=Parcel.obtain();
        try{
            req.writeInterfaceToken(AUTH);
            if(!remote.transact(IBinder.FIRST_CALL_TRANSACTION,req,res,0))throw new IOException("Recorder unavailable");
            res.readException();return ParcelFileDescriptor.CREATOR.createFromParcel(res);
        }finally{req.recycle();res.recycle();}
    }
}
