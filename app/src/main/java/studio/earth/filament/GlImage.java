package studio.earth.filament;

import android.graphics.Bitmap;
import android.opengl.GLUtils;
import java.nio.ByteBuffer;
import static android.opengl.GLES30.*;

// Storage for streamed satellite pages. Godot owns the material and all draw calls.
final class GlImage {
    final int id,w,h,layers,target,format;
    GlImage(int w,int h,int layers,int levels,int format){
        this.w=w;this.h=h;this.layers=layers;this.format=format;
        target=layers==1?GL_TEXTURE_2D:GL_TEXTURE_2D_ARRAY;
        int[] handle=new int[1];glGenTextures(1,handle,0);id=handle[0];bind();
        glTexParameteri(target,GL_TEXTURE_MAX_LEVEL,levels-1);
        glTexParameteri(target,GL_TEXTURE_MIN_FILTER,levels>1?GL_LINEAR_MIPMAP_LINEAR:GL_LINEAR);
        glTexParameteri(target,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(target,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(target,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        if(layers==1)glTexStorage2D(target,levels,format,w,h);else glTexStorage3D(target,levels,format,w,h,layers);
    }
    void bind(){glBindTexture(target,id);}
    void raw(int layer,int y,int rows,ByteBuffer data){
        bind();int channels=format==GL_R8?GL_RED:GL_RGBA;
        if(layers==1)glTexSubImage2D(target,0,0,y,w,rows,channels,GL_UNSIGNED_BYTE,data);
        else glTexSubImage3D(target,0,0,y,layer,w,rows,1,channels,GL_UNSIGNED_BYTE,data);
    }
    void bitmap(int x,int y,Bitmap bitmap){
        bind();try{GLUtils.texSubImage2D(target,0,x,y,bitmap);}finally{bitmap.recycle();}
    }
    void mip(){bind();glGenerateMipmap(target);}
    int[] descriptor(){return new int[]{id,w,h,layers,format==GL_R8?2:format==GL_RGBA16F?15:format==GL_COMPRESSED_SRGB8_ETC2?30:5};}
    void close(){glDeleteTextures(1,new int[]{id},0);}
}
