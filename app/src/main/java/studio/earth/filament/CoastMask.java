package studio.earth.filament;

import android.content.Context;
import java.io.*;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;

final class CoastMask {
    final int size;
    final byte[] kinds;
    final int[] offsets,edges;
    CoastMask(Context context)throws IOException{
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(new GZIPInputStream(context.getAssets().open("coast.bin")),65536))){
            size=Integer.reverseBytes(in.readInt());int count=Integer.reverseBytes(in.readInt());
            kinds=new byte[2048*2048];in.readFully(kinds);
            offsets=ints(in,size+1);edges=ints(in,count);
        }
    }
    static int[] ints(DataInputStream in,int count)throws IOException{
        int[] values=new int[count];for(int i=0;i<count;i++)values[i]=Integer.reverseBytes(in.readInt());return values;
    }
    // Sample one extra cell on each edge, using the same global scanline on both tiles.
    private void sampleRow(byte[] mask,int offset,int count,int west,int line,int step){
        int start=offsets[line],end=offsets[line+1],index=start;
        int previous=size;
        for(int col=0;col<count;col++){
            int point=Math.floorMod(west+(col-1)*step+step/2,size);
            if(point<previous){
                index=Arrays.binarySearch(edges,start,end,point);
                if(index<0)index=~index;
            }
            while(index<end&&edges[index]<=point)index++;
            mask[offset+col]=(byte)((index-start)&1);
            previous=point;
        }
    }

    void apply(int[] pixels,int side,int x,int y,int level){
        int span=size>>level,west=x*span,north=y*span;
        int cells=Math.min(side,span),step=span/cells,block=size>>11;
        // Include the filter radius when checking a known inland block.
        if(west>=step&&north>=step&&(west-step)/block==(west+span+step-1)/block&&
                (north-step)/block==(north+span+step-1)/block&&kinds[(north/block)*2048+west/block]==2)return;

        int stride=cells+2;
        byte[] mask=new byte[stride*stride];
        for(int row=0;row<stride;row++){
            int line=Math.max(0,Math.min(size-1,north+(row-1)*step+step/2));
            sampleRow(mask,row*stride,stride,west,line,step);
        }
        // Coverage at a cell corner is the mean of its four surrounding cells.
        // Calculate in place: later corners only read to the right and below.
        for(int row=0;row<=cells;row++)for(int col=0;col<=cells;col++){
            int i=row*stride+col;
            mask[i]=(byte)(mask[i]+mask[i+1]+mask[i+stride]+mask[i+stride+1]);
        }
        float scale=(float)cells/side;
        for(int row=0;row<side;row++){
            float v=(row+0.5f)*scale;
            int iy=(int)v;
            float fy=v-iy;
            for(int col=0;col<side;col++){
                float u=(col+0.5f)*scale;
                int ix=(int)u,i=iy*stride+ix;
                float fx=u-ix;
                float top=mask[i]+fx*(mask[i+1]-mask[i]);
                float bottom=mask[i+stride]+fx*(mask[i+stride+1]-mask[i+stride]);
                int alpha=Math.round(63.75f*(top+fy*(bottom-top)));
                pixels[row*side+col]=(pixels[row*side+col]&0xffffff)|(alpha<<24);
            }
        }
    }
}
