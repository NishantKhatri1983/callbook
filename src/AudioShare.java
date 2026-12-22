package local.teamsnote;

import android.content.*;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.*;

/** Read-only, per-recording Android grants. No filesystem paths supplied by callers. */
public final class AudioShare extends ContentProvider {
    static final String TYPE="audio/mp4";
    static Uri uri(Context c,String id){
        return new Uri.Builder().scheme("content").authority(c.getPackageName()+".recordings")
            .appendPath(id).appendPath("Callbook.m4a").build();
    }
    static File recording(Context c,Uri uri)throws FileNotFoundException{
        List<String> segments=uri.getPathSegments();
        if(segments.size()!=2||!segments.get(0).matches("[0-9]{1,18}-[012]")||!uri(c,segments.get(0)).equals(uri))
            throw new FileNotFoundException("Invalid recording");
        try{
            // Android aliases /data/user/0 and /data/data. Resolve the trusted root first.
            File dir=new File(Store.root(c).getCanonicalFile(),segments.get(0));
            File audio=new File(dir,"call.m4a");
            if(audio.equals(audio.getCanonicalFile())&&audio.isFile()&&audio.length()>0&&!new File(dir,"open").exists())
                return audio;
        }catch(IOException ignored){}
        throw new FileNotFoundException("Recording unavailable");
    }
    static Intent send(Context c,File directory,String target)throws FileNotFoundException{
        Uri stream=uri(c,directory.getName());
        recording(c,stream);
        Intent intent=new Intent(Intent.ACTION_SEND).setType(TYPE)
            .putExtra(Intent.EXTRA_STREAM,stream).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri("Callbook audio",stream));
        if(target!=null)intent.setPackage(target);
        return intent;
    }
    public boolean onCreate(){return true;}
    public String getType(Uri uri){return TYPE;}
    public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        if(!"r".equals(mode))throw new FileNotFoundException("Read only");
        return ParcelFileDescriptor.open(recording(getContext(),uri),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Cursor query(Uri uri,String[] projection,String selection,String[] args,String sort){
        File audio;
        try{audio=recording(getContext(),uri);}catch(FileNotFoundException ex){return null;}
        String[] columns=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
        MatrixCursor cursor=new MatrixCursor(columns,1);
        MatrixCursor.RowBuilder row=cursor.newRow();
        for(String column:columns){
            if(OpenableColumns.DISPLAY_NAME.equals(column))row.add(uri.getLastPathSegment());
            else if(OpenableColumns.SIZE.equals(column))row.add(audio.length());
            else if("mime_type".equals(column))row.add(TYPE);
            else row.add(null);
        }
        return cursor;
    }
    public Uri insert(Uri u,ContentValues values){throw new UnsupportedOperationException();}
    public int update(Uri u,ContentValues values,String where,String[] args){throw new UnsupportedOperationException();}
    public int delete(Uri u,String where,String[] args){throw new UnsupportedOperationException();}
}
