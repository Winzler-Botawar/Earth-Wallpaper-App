package studio.earth.filament;

import android.content.Context;
import android.graphics.*;
import java.io.*;
import java.net.*;
import java.util.zip.GZIPInputStream;

final class EarthImages {
    final Context context;
    volatile boolean cacheOnly;
    EarthImages(Context c){context=c.getApplicationContext();}
    static byte[] bytes(InputStream input)throws IOException{
        try(InputStream in=input;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] b=new byte[32768];int n;while((n=in.read(b))!=-1)out.write(b,0,n);return out.toByteArray();
        }
    }
    Bitmap asset(String name,int sample)throws IOException{
        BitmapFactory.Options o=new BitmapFactory.Options();o.inPreferredConfig=Bitmap.Config.ARGB_8888;o.inSampleSize=sample;o.inScaled=false;
        try(InputStream in=context.getAssets().open(name)){Bitmap b=BitmapFactory.decodeStream(in,null,o);if(b==null)throw new IOException(name);return b;}
    }
    static byte[] get(Context context,String url)throws IOException{
        HttpURLConnection c=EarthNetwork.open(context,url);c.setConnectTimeout(5500);c.setReadTimeout(12000);
        try{return bytes(c.getInputStream());}finally{c.disconnect();}
    }
    byte[] tile(String layer,int z,int x,int y)throws IOException{
        String ext=layer.equals("imagery")?"jpg":"png",path=layer+"/"+z+"/"+x+"_"+y+"."+ext;
        File f=new File(context.getCacheDir(),path);
        if(f.exists())return bytes(new FileInputStream(f));
        try{return bytes(context.getAssets().open("SurfaceTiles/"+path));}catch(FileNotFoundException missing){}
        if(cacheOnly)throw new FileNotFoundException(path);
        String url=ext.equals("jpg")?"https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless-2023_3857/default/g/"+z+"/"+y+"/"+x+".jpg":"https://elevation-tiles-prod.s3.amazonaws.com/terrarium/"+z+"/"+x+"/"+y+".png";
        byte[] b=get(context,url);BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(b,0,b.length,o);
        if(o.outWidth!=256||o.outHeight!=256)throw new IOException("Invalid terrain tile");
        f.getParentFile().mkdirs();File tmp=File.createTempFile("tile",".part",f.getParentFile());
        try{try(FileOutputStream out=new FileOutputStream(tmp)){out.write(b);}tmp.renameTo(f);}finally{tmp.delete();}
        return b;
    }
    static Bitmap canvas(int w,int h){return Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);}
    static void draw(Canvas c,Bitmap b,int x,int y,int side){c.drawBitmap(b,null,new Rect(x,y,x+side,y+side),new Paint(Paint.FILTER_BITMAP_FLAG));b.recycle();}
    // Format used by the Unity copy: an hourly UW-SSEC Mollweide product with an indexed legend.
    Bitmap clouds(boolean refresh)throws IOException{
        File f=new File(context.getFilesDir(),"clouds.png");
        if(refresh&&(!f.exists()||System.currentTimeMillis()-f.lastModified()>3600000)){
            try{
                byte[] gif=get(context,"https://www.ssec.wisc.edu/data/comp/latest_cmoll.gif");
                Bitmap in=BitmapFactory.decodeByteArray(gif,0,gif.length);
                if(in==null||in.getWidth()!=640||in.getHeight()!=480)throw new IOException("Unexpected satellite product");
                android.util.SparseIntArray palette=new android.util.SparseIntArray();
                for(int x=421;x<640;x++)palette.put(in.getPixel(x,440),82+(x-421)*173/218);
                if(palette.get(in.getPixel(0,0))!=0)throw new IOException("Invalid satellite legend");
                int[] source=new int[640*480];in.getPixels(source,0,640,0,0,640,480);in.recycle();
                int w=2048,h=1024;int[] out=new int[w*h];
                for(int y=0;y<h;y++){
                    double target=Math.PI*Math.sin((.5-(y+.5)/h)*Math.PI),lo=-Math.PI/2,hi=-lo;
                    for(int k=0;k<18;k++){double m=(lo+hi)/2;if(2*m+Math.sin(2*m)<target)lo=m;else hi=m;}
                    double t=(lo+hi)/2,sy=239-155*Math.sin(t);int iy=(int)sy;
                    for(int x=0;x<w;x++){double sx=319+310*Math.cos(t)*(2*(x+.5)/w-1);int ix=(int)sx;
                        double fx=sx-ix,fy=sy-iy;int p=640*iy+ix;
                        int v=(int)((1-fy)*((1-fx)*palette.get(source[p])+fx*palette.get(source[p+1]))+fy*((1-fx)*palette.get(source[p+640])+fx*palette.get(source[p+641])));
                        out[y*w+x]=Color.rgb(v,v,v);}
                }
                Bitmap b=Bitmap.createBitmap(out,w,h,Bitmap.Config.ARGB_8888);File tmp=File.createTempFile("cloud","png",f.getParentFile());
                try(FileOutputStream os=new FileOutputStream(tmp)){b.compress(Bitmap.CompressFormat.PNG,100,os);}finally{if(!tmp.renameTo(f))tmp.delete();}return b;
            }catch(IOException e){android.util.Log.w("EarthFilament","Satellite refresh: "+e);}
        }
        Bitmap stored=f.exists()?BitmapFactory.decodeFile(f.toString()):null;
        return stored!=null?stored:asset("Clouds.jpg",1);
    }
    java.nio.ByteBuffer marble(int col,int row)throws IOException{
        Bitmap day=asset("BlueMarble/"+col+"_"+row+".jpg",1);int side=2048;
        try{
            byte[] night=bytes(new GZIPInputStream(context.getAssets().open("NightLights/"+col+"_"+row+".bin")));
            java.nio.ByteBuffer tile=GodotWorld.allocate(side*side*4);int[] pixels=new int[side];byte[] scan=new byte[side*4];
            for(int y=0;y<side;y++){
                day.getPixels(pixels,0,side,0,y,side,1);
                for(int x=0;x<side;x++){
                    int p=pixels[x];scan[x*4]=(byte)(p>>16);scan[x*4+1]=(byte)(p>>8);
                    scan[x*4+2]=(byte)p;scan[x*4+3]=night[(side-1-y)*side+x];
                }
                tile.put(scan);
            }
            tile.flip();return tile;
        }finally{day.recycle();}
    }
    byte[] landTiles;
    boolean containsLand(int x,int y,int z){
        int level=Math.min(11,z),shift=z-level,n=1<<level;
        int bit=(n*n-1)/3+(y>>shift)*n+(x>>shift);
        return (landTiles[bit/8]&(1<<(bit%8)))!=0;
    }
    private static volatile CoastMask coast;
    CoastMask coast()throws IOException{
        if(coast==null)synchronized(EarthImages.class){if(coast==null)coast=new CoastMask(context);}
        return coast;
    }
    Bitmap decode(String layer,int x,int y,int level)throws IOException{
        byte[] bytes=tile(layer,level,x,y);Bitmap b=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
        if(b==null||b.getWidth()!=256||b.getHeight()!=256)throw new IOException("Invalid "+layer+" tile");return b;
    }
    // getPixels overwrites all 256x256 elements, createBitmap copies the data.
    private static final ThreadLocal<int[]> pageScratch=ThreadLocal.withInitial(()->new int[256*256]);
    Bitmap[] page(int x,int y,int level,int side,boolean terrain)throws IOException{
        Bitmap img=decode("imagery",x,y,level);Bitmap dem=null;
        try{
            int[] pixels=pageScratch.get();img.getPixels(pixels,0,256,0,0,256,256);coast().apply(pixels,256,x,y,level);
            img.recycle();img=Bitmap.createBitmap(pixels,256,256,Bitmap.Config.ARGB_8888);
            while(img.getWidth()>side){int s=img.getWidth()/2;Bitmap next=Bitmap.createScaledBitmap(img,s,s,true);img.recycle();img=next;}
            if(!terrain)return new Bitmap[]{img};
            dem=decode("elevation",x,y,level);
            if(side<256){Bitmap next=Bitmap.createScaledBitmap(dem,side,side,false);dem.recycle();dem=next;}
            return new Bitmap[]{img,dem};
        }catch(Exception e){if(!img.isRecycled())img.recycle();if(dem!=null)dem.recycle();throw e;}
    }
}
