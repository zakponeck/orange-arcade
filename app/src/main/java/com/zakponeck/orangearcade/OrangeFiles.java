package com.zakponeck.orangearcade;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.*;
/** Provider propio para compartir clips/capturas sin AndroidX. */
public class OrangeFiles extends ContentProvider {
    static Uri uri(Context c,File f){
        return new Uri.Builder().scheme("content")
            .authority("com.zakponeck.orangearcade.files")
            .appendPath(f.getName()).appendQueryParameter("p",f.getAbsolutePath()).build();
    }
    File file(Uri u){
        String p=u.getQueryParameter("p"); if(p==null)return null;
        File f=new File(p);
        try{
            String root=getContext().getExternalFilesDir(null).getCanonicalPath();
            String root2=getContext().getFilesDir().getCanonicalPath();
            String path=f.getCanonicalPath();
            if(!path.startsWith(root)&&!path.startsWith(root2))return null;
        }catch(Exception e){return null;}
        return f;
    }
    public boolean onCreate(){return true;}
    public Cursor query(Uri u,String[] p,String s,String[] a,String o){
        MatrixCursor c=new MatrixCursor(new String[]{"_display_name","_size"});
        File f=file(u); if(f!=null)c.addRow(new Object[]{f.getName(),f.length()}); return c;
    }
    public String getType(Uri u){
        String n=u.getLastPathSegment()==null?"":u.getLastPathSegment().toLowerCase();
        return n.endsWith(".mp4")?"video/mp4":n.endsWith(".gif")?"image/gif":
            n.endsWith(".png")?"image/png":"application/octet-stream";
    }
    public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{
        File f=file(u); if(f==null||!f.isFile())throw new FileNotFoundException();
        return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    public int delete(Uri u,String s,String[] a){return 0;}
    public int update(Uri u,ContentValues v,String s,String[] a){return 0;}
}
