package studio.earth.filament;

import android.content.Context;
import android.graphics.*;
import android.util.Log;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.util.concurrent.*;

final class SatelliteClouds {
    static final String NASA="https://gibs.earthdata.nasa.gov/wms/epsg4326/best/wms.cgi";
    static final String EUM="https://view.eumetsat.int/geoserver/ows";
    static final String[] LAYERS={"GOES-East_ABI_Band13_Clean_Infrared","GOES-West_ABI_Band13_Clean_Infrared",
        "Himawari_AHI_Band13_Clean_Infrared","mtg_fd:ir105_hrfi","msg_iodc:ir108"};
    static final double[] MERIDIANS={-75,-137,140.7,0,45.5};
    static double west(int i){return i<3?-180:i==3?-70:-35.5;}
    static double east(int i){return i<3?180:i==3?70:118.5;}
    static int height(int i){return i<3?2048:4096;}
    static double smooth(double a,double b,double value){
        double t=Math.max(0,Math.min(1,(value-a)/(b-a)));return t*t*(3-2*t);
    }
    static void refresh(Context c)throws InterruptedException {
        ExecutorService io=Executors.newFixedThreadPool(3);
        try{
            java.util.List<Callable<Boolean>> tasks=new java.util.ArrayList<>();
            for(int i=0;i<5;i++){final int index=i;tasks.add(()->{fetch(c,index);return true;});}
            io.invokeAll(tasks);
        }finally{io.shutdownNow();}
    }
    static File file(Context c,int i){return new File(c.getFilesDir(),"infrared-4k-"+i+".png");}
    static void fetch(Context c,int i){
        File file=file(c,i);
        if(file.isFile()&&System.currentTimeMillis()-file.lastModified()<3600000
                &&(i>=3||validFrame(file,i)))return;
        String query=i<3?NASA+"?service=WMS&version=1.1.1&request=GetMap&srs=EPSG:4326&bbox=-180,-90,180,90&styles=":
            EUM+"?service=WMS&version=1.3.0&request=GetMap&crs=CRS:84&bbox="+west(i)+",-70,"+east(i)+",70&styles="+(i==3?"mtg_fd:mtg_fd_ir105_hrfi_grayscale":"raster");
        File temp=null;HttpURLConnection http=null;
        try{
            http=EarthNetwork.open(c,query+"&layers="+LAYERS[i]+"&width=4096&height="+height(i)+"&format=image/png&transparent=true");
            http.setConnectTimeout(10000);http.setReadTimeout(50000);temp=File.createTempFile("cloud4k",".part",c.getFilesDir());
            try(InputStream in=http.getInputStream();OutputStream out=new FileOutputStream(temp)){
                byte[] buf=new byte[65536];int count,total=0;
                while((count=in.read(buf))!=-1){if(Thread.currentThread().isInterrupted()||(total+=count)>32*1024*1024)throw new IOException("Incomplete WMS frame");out.write(buf,0,count);}
            }
            if(!validFrame(temp,i)||!temp.renameTo(file))throw new IOException("Empty or incomplete infrared frame");
        }catch(IOException e){Log.w("EarthFilament",LAYERS[i]+": "+e);}
        finally{if(http!=null)http.disconnect();if(temp!=null)temp.delete();}
    }
    static boolean validFrame(File file,int i){
        BitmapFactory.Options opt=new BitmapFactory.Options();
        opt.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(file.getPath(),opt);
        if(opt.outWidth!=4096||opt.outHeight!=height(i))return false;
        opt.inJustDecodeBounds=false;
        opt.inSampleSize=8;
        Bitmap sample=BitmapFactory.decodeFile(file.getPath(),opt);
        if(sample==null)return false;
        try{
            int w=sample.getWidth(),h=sample.getHeight();
            int centre=(int)((MERIDIANS[i]-west(i))/(east(i)-west(i))*w);
            if(Color.alpha(sample.getPixel(centre,h/2))<100)return false;
            if(i>=3)return true;
            int[] pixels=new int[w*h];
            sample.getPixels(pixels,0,w,0,0,w,h);
            return !hasWhiteScanBand(pixels,w,h);
        }finally{sample.recycle();}
    }
    // GIBS enhanced-IR products can encode missing scans as opaque white.
    // Look for a solid rectangle, preserving isolated bright cloud tops.
    static boolean hasWhiteScanBand(int[] pixels,int w,int h){
        int[] columnHeights=new int[w];
        for(int y=0;y<h;y++){
            int run=0;
            for(int x=0;x<w;x++){
                int p=pixels[y*w+x];
                boolean white=(p>>>24)==255 && (p&0x00fefefe)==0x00fefefe;
                columnHeights[x]=white?columnHeights[x]+1:0;
                run=columnHeights[x]>=3?run+1:0;
                if(run>=16)return true;
            }
        }
        return false;
    }
    // Process a single native-size frame at a time. RG stores cloud coverage times validity, and validity.
    static ByteBuffer coverage(InputStream frame,int i)throws IOException{
        Bitmap image=BitmapFactory.decodeStream(frame);int h=height(i);
        if(image==null||image.getWidth()!=4096||image.getHeight()!=h)throw new IOException("Invalid cloud cache");
        ByteBuffer packed=GodotWorld.allocate(4096*h*2);
        int[] pixels=new int[4096];byte[] scanline=new byte[8192];
        double[] gray=new double[256],cold=new double[256];
        for(int k=0;k<256;k++){gray[k]=smooth(i<3?.55:.14,i<3?.85:.50,k/255.);cold[k]=smooth(.09,.35,k/255.);}
        try{
            for(int y=0;y<h;y++){
                image.getPixels(pixels,0,4096,0,y,4096,1);
                for(int x=0;x<4096;x++){
                    int p=pixels[x],r=Color.red(p),g=Color.green(p),b=Color.blue(p),a=Color.alpha(p);
                    double v=gray[(77*r+150*g+29*b+128)>>8],t=cold[Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))];
                    scanline[2*x]=(byte)Math.round(a*(v+(.94-v)*t));scanline[2*x+1]=(byte)a;
                }
                packed.put(scanline);
            }
        }finally{image.recycle();}
        packed.flip();return packed;
    }
}
