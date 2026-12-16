package studio.earth.filament;

import android.content.*;
import android.graphics.Bitmap;
import android.util.Log;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;

final class GodotCloudAtlas {
    final GodotWorld earth;
    final Context context;
    GlImage regions;
    int revision;
    GodotCloudAtlas(GodotWorld r,Context c){earth=r;context=c.getApplicationContext();}
    static ByteBuffer mapped(File f)throws IOException{
        try(FileInputStream in=new FileInputStream(f)){return in.getChannel().map(FileChannel.MapMode.READ_ONLY,0,f.length());}
    }
    static File scratch(Context c)throws IOException{return File.createTempFile("coverage-",".bin",c.getCacheDir());}
    static ByteBuffer mappedSource(ByteBuffer pixels,Context c)throws IOException{
        File f=scratch(c);
        try{try(FileOutputStream out=new FileOutputStream(f)){while(pixels.hasRemaining())out.getChannel().write(pixels);}return mapped(f);}
        finally{f.delete();}
    }
    void upload(int i,ByteBuffer pixels){
        if(regions==null)regions=earth.make("regionalIR",4096,4096,3,android.opengl.GLES30.GL_R8);
        if(i==0){regions.raw(2,0,2048,pixels);regions.raw(2,2048,2048,pixels);}
        else regions.raw(i-1,0,4096,pixels);
        if(i==2){regions.mip();earth.set("irMask",24);revision++;}
    }
    byte[] base(Bitmap b){
        int[] row=new int[b.getWidth()];byte[] result=new byte[2048*1024];
        for(int y=0;y<1024;y++){b.getPixels(row,0,row.length,0,y*b.getHeight()/1024,row.length,1);
            for(int x=0;x<2048;x++)result[y*2048+x]=(byte)(row[x*row.length/2048]>>16);}
        b.recycle();return result;
    }
    String signature(){
        StringBuilder key=new StringBuilder("cloud-atlas-v5-scan-check-"+new File(context.getFilesDir(),"clouds.png").lastModified());
        for(int i=0;i<5;i++)key.append('-').append(SatelliteClouds.file(context,i).lastModified());
        return key.toString();
    }
    void rebuild()throws IOException,InterruptedException{
        String signature=signature();
        SharedPreferences prefs=context.getSharedPreferences("coverage-index",0);
        boolean cached=signature.equals(prefs.getString("version",""));
        File[] cache=new File[3];
        for(int i=0;i<3;i++){
            cache[i]=new File(context.getCacheDir(),"coverage-"+i+"-"+Integer.toHexString(signature.hashCode())+".r8");
            cached&=cache[i].length()==4096*(i==0?2048:4096);
        }
        if(!cached){
            ByteBuffer[] sources=new ByteBuffer[5];
            for(int i=0;i<5;i++){
                if(earth.closed)throw new InterruptedException();
                File file=SatelliteClouds.file(context,i);
                boolean usable=file.isFile() && (i>=3 || SatelliteClouds.validFrame(file,i));
                try(InputStream in=usable?new FileInputStream(file):context.getAssets().open("infrared/"+i+".png")){
                    sources[i]=mappedSource(SatelliteClouds.coverage(in,i),context);
                }
            }
            byte[] bytes=base(earth.images.clouds(false));ByteBuffer background=GodotWorld.allocate(bytes.length);background.put(bytes).flip();
            for(int i=0;i<3;i++){
                if(earth.closed)throw new InterruptedException();
                File tmp=scratch(context);
                try{
                    try(RandomAccessFile out=new RandomAccessFile(tmp,"rw")){
                        int length=4096*(i==0?2048:4096);out.setLength(length);
                        MappedByteBuffer target=out.getChannel().map(FileChannel.MapMode.READ_WRITE,0,length);
                        if(!CloudAtlas.merge(sources,background,target,i))throw new IOException("Cloud coverage merge");target.force();
                    }
                    if(!tmp.renameTo(cache[i]))throw new IOException("Cloud cache commit");
                }finally{tmp.delete();}
            }
            prefs.edit().putString("version",signature).apply();
            // Keep only completed prior generations; exclude in-progress temporary files.
            File[] stale=context.getCacheDir().listFiles((d,n)->n.startsWith("coverage-")&&n.endsWith(".r8"));
            if(stale!=null)for(File f:stale)if(!java.util.Arrays.asList(cache).contains(f)&&System.currentTimeMillis()-f.lastModified()>86400000)f.delete();
        }
        ByteBuffer[] result={mapped(cache[0]),mapped(cache[1]),mapped(cache[2])};
        earth.onRender(()->{for(int i=0;i<3;i++)upload(i,result[i]);Log.i("EarthFilament","Cloud coverage ready: 4096x2048 + 2 x 4096x4096");});
    }
}
