package studio.earth.filament;

import android.graphics.Bitmap;
import android.util.Half;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.zip.GZIPInputStream;
import static android.opengl.GLES30.*;

// Two maximum-height grids, each padded by one geographic cell on every side.
final class TerrainBounds {
    static final int WIDTH=1024, ROWS=512, SOLAR_ROWS=128;
    // Four R8 height codes fit into the four half-float channels of a lookup texel.
    private static final int STRIDE=WIDTH+WIDTH/2;
    private static final short[] HALF_CODES=new short[256];
    static {
        for(int i=0;i<HALF_CODES.length;i++)HALF_CODES[i]=Half.toHalf(i);
    }
    private final byte[] maxima=new byte[STRIDE*ROWS];
    private final ByteBuffer upload=GodotWorld.allocate(maxima.length*2);
    private int firstDirty=0,lastDirty=ROWS-1;

    static int encode(double kilometres){return Math.min(255,(int)Math.ceil(Math.max(0,kilometres)*25));}

    void loadBundled(InputStream asset)throws IOException{
        try(InputStream source=asset;DataInputStream decoded=new DataInputStream(new GZIPInputStream(source))){
            decoded.readFully(maxima);
            if(decoded.read()!=-1)throw new IOException("Unexpected terrain bounds size");
        }
    }

    // Include every geographic cell overlapped by the clamped Mercator tile.
    void addTile(int x,int y,int level,int maximum){
        int n=1<<level;
        int left=(int)((long)x*WIDTH/n), right=(int)((long)(x+1)*WIDTH/n);
        int top=(int)((.5-TerrainPlan.latitude((double)y/n)/Math.PI)*512);
        int bottom=(int)((.5-TerrainPlan.latitude((y+1.)/n)/Math.PI)*512);
        includeCell(left,top,right,bottom,maximum);
    }

    private static final ThreadLocal<int[]> rowBlock=ThreadLocal.withInitial(()->new int[256*256]);
    static int tileMaximum(Bitmap dem){
        int side=dem.getWidth();
        int[] pixels=rowBlock.get();
        dem.getPixels(pixels,0,side,0,0,side,dem.getHeight());
        int max=0;
        for(int i=0,n=side*dem.getHeight();i<n;i++)max=Math.max(max,pixels[i]&0xffffff);
        return encode(Math.min(8.9,(max/256.0-32768)*.001));
    }

    private void includeCell(int left,int top,int right,int bottom,int height){
        raise(left,top,right,bottom,height,WIDTH,512,0);
        raise(left/2,top/2,right/2,bottom/2,height,WIDTH/2,256,WIDTH);
    }

    private void raise(int left,int top,int right,int bottom,int height,int width,int rows,int offset){
        for(int y=Math.max(0,top-1);y<=Math.min(rows-1,bottom+1);y++){
            for(int x=left-1;x<=right+1;x++){
                int index=y*STRIDE+offset+(x&(width-1));
                if(height<=(maxima[index]&255))continue;
                maxima[index]=(byte)height;
                firstDirty=Math.min(firstDirty,y);
                lastDirty=Math.max(lastDirty,y);
            }
        }
    }

    void upload(GlImage texture){
        if(firstDirty>lastDirty)return;
        int rows=lastDirty-firstDirty+1;
        upload.clear();
        for(int i=firstDirty*STRIDE;i<(lastDirty+1)*STRIDE;i++)upload.putShort(HALF_CODES[maxima[i]&255]);
        upload.flip();
        texture.bind();
        glTexSubImage2D(GL_TEXTURE_2D,0,0,SOLAR_ROWS+firstDirty,STRIDE/4,rows,GL_RGBA,GL_HALF_FLOAT,upload);
        firstDirty=ROWS;
        lastDirty=-1;
    }
}
