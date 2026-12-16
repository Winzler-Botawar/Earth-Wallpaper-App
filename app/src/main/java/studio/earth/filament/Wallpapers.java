package studio.earth.filament;

import android.content.*;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import android.net.Uri;
import android.os.*;
import java.io.*;

final class Wallpapers {
    static Bundle call(Context c,String op,Bundle args){
        return c.getContentResolver().call(Uri.parse("content://"+c.getPackageName()+".wallpaper.state"),op,null,args);
    }
    static boolean publishPeriodic(Context c,Bitmap image,String state,String generation,long generatedAt)throws IOException {
        File f=File.createTempFile("earth-",".jpg",c.getCacheDir());
        try {
            if(call(c,"timestamp",null).getBoolean("enabled")){
                if(!image.isMutable()){
                    Bitmap writable=image.copy(Bitmap.Config.ARGB_8888,true);
                    image.recycle();
                    image=writable;
                }
                drawTimestamp(image,generatedAt);
            }
            try(FileOutputStream file=new FileOutputStream(f)){if(!image.compress(Bitmap.CompressFormat.JPEG,96,file))return false;}
            return publishFile(c,f,state,true,generation,image.getWidth(),image.getHeight());
        }finally{f.delete();image.recycle();}
    }

    static void drawTimestamp(Bitmap image,long generatedAt){
        drawTimestamp(new Canvas(image),generatedAt);
    }
    static void drawTimestamp(Canvas canvas,long generatedAt){
        String localTime=new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.ROOT).format(new Date(generatedAt));
        float size=Math.min(canvas.getWidth(),canvas.getHeight())*.032f;
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(size);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(Color.WHITE);
        paint.setShadowLayer(size*.12f,0,size*.04f,Color.BLACK);
        canvas.drawText("生成于 "+localTime,canvas.getWidth()*.5f,canvas.getHeight()*.08f,paint);
    }

    static boolean publishJpeg(Context c,byte[] jpeg,String state,boolean repeat)throws IOException{
        if(jpeg.length==0)return false;
        File f=File.createTempFile("earth-",".jpg",c.getCacheDir());
        try{
            try(FileOutputStream out=new FileOutputStream(f)){out.write(jpeg);}
            android.graphics.BitmapFactory.Options size=new android.graphics.BitmapFactory.Options();
            size.inJustDecodeBounds=true;
            android.graphics.BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,size);
            return publishFile(c,f,state,repeat,null,size.outWidth,size.outHeight);
        }finally{f.delete();}
    }
    private static boolean publishFile(Context c,File f,String state,boolean repeat,String generation,int width,int height)throws IOException{
            try(ParcelFileDescriptor fd=ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY)){
                Bundle args=new Bundle();args.putParcelable("image",fd);args.putString("view",state);args.putBoolean("repeat",repeat);
                args.putInt("imageWidth",width);args.putInt("imageHeight",height);
                if(generation!=null)args.putString("generation",generation);
                return call(c,"publish",args).getBoolean("ok");
            }
    }
}
