package studio.earth.filament;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.opengl.*;
import android.view.Surface;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static android.opengl.EGL14.*;
import static android.opengl.GLES30.*;

// WallpaperService supplies a Surface without a Godot Activity. Both entry points
// use the same material source, camera, streamed pages and hourly cloud composite.
final class WallpaperRenderer implements AutoCloseable {
    interface Capture {void done(Bitmap image,String error);}
    final Context context;
    final EarthState state;
    EGLDisplay display=EGL_NO_DISPLAY;
    EGLContext egl=EGL_NO_CONTEXT;
    EGLSurface target=EGL_NO_SURFACE;
    EGLConfig config;
    long liveFence;
    // EGL_IMG_context_priority lets the compositor and foreground client go first.
    static final int EGL_CONTEXT_PRIORITY_LEVEL_IMG=0x3100, EGL_CONTEXT_PRIORITY_LOW_IMG=0x3103;
    GodotWorld world;
    final Map<Integer,Map<String,Integer>> locations=new HashMap<>();
    final Map<String,Integer> units=new LinkedHashMap<>();
    final Map<String,int[]> images=new HashMap<>();
    int program,depthProgram,cloudProgram,w,h,framebuffer,depthVersion=-1,cloudVersion=-1;
    GlImage depthLayer,cloudLayer;
    float[][] previousCamera;
    float[] cloudSun;
    int renderedCloudQuality=-1;
    boolean cacheFailed;
    int orbitProgram;
    static final String[] CAMERA={"eye","fwd","right","up"};
    boolean enhancedStill,refreshWeather=true;
    String failure;
    double frozenTime;
    WallpaperRenderer(Context context,EarthState state){this.context=context;this.state=state;}

    void surface(Surface surface,int width,int height)throws IOException {
        if(display==EGL_NO_DISPLAY){
            display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
            if(!eglInitialize(display,new int[1],0,new int[1],0))throw new IOException("EGL initialize");
            int[] attributes={EGL_RENDERABLE_TYPE,0x40,EGL_SURFACE_TYPE,EGL_WINDOW_BIT|EGL_PBUFFER_BIT,
                EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_NONE};
            EGLConfig[] choices=new EGLConfig[1];int[] count=new int[1];
            if(!eglChooseConfig(display,attributes,0,choices,0,1,count,0)||count[0]==0)throw new IOException("GLES 3 configuration");
            config=choices[0];
            String extensions=eglQueryString(display,EGL_EXTENSIONS);
            if(surface!=null && extensions!=null && Arrays.asList(extensions.split(" ")).contains("EGL_IMG_context_priority")){
                egl=eglCreateContext(display,config,EGL_NO_CONTEXT,new int[]{EGL_CONTEXT_CLIENT_VERSION,3,
                        EGL_CONTEXT_PRIORITY_LEVEL_IMG,EGL_CONTEXT_PRIORITY_LOW_IMG,EGL_NONE},0);
            }
            if(egl==EGL_NO_CONTEXT)egl=eglCreateContext(display,config,EGL_NO_CONTEXT,new int[]{EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE},0);
        }
        if(target!=EGL_NO_SURFACE){eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);eglDestroySurface(display,target);}
        w=width;h=height;
        target=surface==null?eglCreatePbufferSurface(display,config,new int[]{EGL_WIDTH,w,EGL_HEIGHT,h,EGL_NONE},0):
            eglCreateWindowSurface(display,config,surface,new int[]{EGL_NONE},0);
        if(!current())throw new IOException("Wallpaper surface "+eglGetError());
        if(surface!=null)eglSwapInterval(display,0);
        if(world==null){program=createProgram("wallpaper");world=new GodotWorld(context,state,false);}
        if(depthLayer!=null&&(depthLayer.w!=w||depthLayer.h!=h))releaseLayers();
    }
    boolean current(){return target!=EGL_NO_SURFACE&&eglMakeCurrent(display,target,target,egl);}
    static int compile(int type,String source)throws IOException{
        int shader=glCreateShader(type);glShaderSource(shader,source);glCompileShader(shader);
        int[] ok=new int[1];glGetShaderiv(shader,GL_COMPILE_STATUS,ok,0);
        if(ok[0]==0){String error=glGetShaderInfoLog(shader);glDeleteShader(shader);throw new IOException(error);}
        return shader;
    }
    int createProgram(String material)throws IOException{
        String vertex="#version 300 es\n out highp vec2 coords; void main(){vec2 p=vec2((gl_VertexID<<1)&2,gl_VertexID&2);coords=p*2.0-1.0;gl_Position=vec4(coords,0,1);}";
        String fragment=new String(EarthImages.bytes(context.getAssets().open(material+".frag")),StandardCharsets.UTF_8);
        int vs=compile(GL_VERTEX_SHADER,vertex),fs=compile(GL_FRAGMENT_SHADER,fragment);
        int p=glCreateProgram();glAttachShader(p,vs);glAttachShader(p,fs);glLinkProgram(p);glDeleteShader(vs);glDeleteShader(fs);
        int[] ok=new int[1];glGetProgramiv(p,GL_LINK_STATUS,ok,0);
        if(ok[0]==0){String error=glGetProgramInfoLog(p);glDeleteProgram(p);throw new IOException(error);}
        glUseProgram(p);
        int unit=0;
        for(String name:"day lights stars marbleDay regionalIR nearImage nearMap orbitMap orbitImage dem label cloudLayer depth solar air static".split(" ")){
            units.put(name,unit);glUniform1i(glGetUniformLocation(p,"t_"+name),unit++);
        }
        return p;
    }
    void configure(int active){
        glUseProgram(active);
        Map<String,Integer> params=locations.computeIfAbsent(active,k->new HashMap<>());
        for(Map.Entry<String,Object> e:world.uniforms.entrySet()){
            int loc=params.computeIfAbsent(e.getKey(),n->glGetUniformLocation(active,"u_"+n));
            Object value=e.getValue();
            if(value instanceof Number){float v=((Number)value).floatValue();if(e.getKey().equals("irMask"))glUniform1i(loc,(int)v);else glUniform1f(loc,v);}
            else{float[] v=(float[])value;if(v.length==3)glUniform3fv(loc,1,v,0);else glUniform4fv(loc,1,v,0);}
        }
    }
    void bindImages(){
        for(Map.Entry<String,Object> e:world.bindings.entrySet())images.put(e.getKey(),(int[])e.getValue());
        world.bindings.clear();
        for(Map.Entry<String,Integer> e:units.entrySet()){
            glActiveTexture(GL_TEXTURE0+e.getValue());int[] image=images.get(e.getKey());
            boolean layered=e.getValue()<5||e.getKey().equals("air");
            int id=image==null?0:image[0];
            if(e.getKey().equals("depth")&&depthLayer!=null)id=depthLayer.id;
            if(e.getKey().equals("cloudLayer")&&cloudLayer!=null)id=cloudLayer.id;
            glBindTexture(layered?GL_TEXTURE_2D_ARRAY:GL_TEXTURE_2D,id);
        }
        glActiveTexture(GL_TEXTURE0);
    }
    void releaseLayers(){
        if(depthLayer!=null)depthLayer.close();
        if(cloudLayer!=null)cloudLayer.close();
        depthLayer=cloudLayer=null;
        if(framebuffer!=0)glDeleteFramebuffers(1,new int[]{framebuffer},0);
        framebuffer=0;depthVersion=cloudVersion=-1;cloudSun=null;
    }
    void targetLayer(GlImage layer){
        glBindFramebuffer(GL_FRAMEBUFFER,framebuffer);
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,layer.id,0);
    }
    boolean ensureLayers(boolean clouds){
        try{
            if(depthLayer==null){
                if(depthProgram==0)depthProgram=createProgram("depth");
                int[] name=new int[1];glGenFramebuffers(1,name,0);framebuffer=name[0];
                depthLayer=new GlImage(w,h,1,1,GL_RGBA8);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
                targetLayer(depthLayer);
                if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)throw new IOException("Depth buffer");
            }
            if(clouds&&cloudLayer==null){
                if(cloudProgram==0)cloudProgram=createProgram("cloud");
                cloudLayer=new GlImage(w,h,1,1,GL_RGBA16F);
                targetLayer(cloudLayer);
                if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)throw new IOException("Cloud buffer");
            }
            return true;
        }catch(IOException e){
            android.util.Log.w("EarthGodot","Wallpaper cache unavailable",e);
            releaseLayers();cacheFailed=true;return false;
        }finally{glBindFramebuffer(GL_FRAMEBUFFER,0);}
    }
    void paint(boolean live){
        float[][] camera=new float[CAMERA.length][];
        for(int i=0;i<CAMERA.length;i++)camera[i]=(float[])world.uniforms.get(CAMERA[i]);
        boolean stable=Arrays.deepEquals(previousCamera,camera);
        previousCamera=camera;
        if(!stable){depthVersion=-1;cloudSun=null;}
        boolean clouds=!state.moonView&&state.clouds&&world.cloudRestored&&state.volume&&state.km<210;
        boolean orbital=world.orbitalView();
        boolean cache=!orbital&&live&&stable&&!cacheFailed&&ensureLayers(clouds);
        glViewport(0,0,w,h);
        bindImages();
        if(cache){
            glDisable(GL_DITHER);
            if(depthVersion!=world.near.revision){
                configure(depthProgram);targetLayer(depthLayer);glDrawArrays(GL_TRIANGLES,0,3);
                depthVersion=world.near.revision;cloudSun=null;
            }
            float[] sun=(float[])world.uniforms.get("sun");
            if(clouds&&(cloudSun==null||cloudVersion!=world.cloudAtlas.revision||renderedCloudQuality!=state.cloudQuality||
                    Math.abs(sun[0]-cloudSun[0])+Math.abs(sun[1]-cloudSun[1])+Math.abs(sun[2]-cloudSun[2])>0.00004)){
                configure(cloudProgram);targetLayer(cloudLayer);glDrawArrays(GL_TRIANGLES,0,3);
                cloudVersion=world.cloudAtlas.revision;cloudSun=sun;renderedCloudQuality=state.cloudQuality;
            }
            glBindFramebuffer(GL_FRAMEBUFFER,0);
        }
        int main=program;
        if(orbital){
            if(orbitProgram==0){
                try{orbitProgram=createProgram("orbit");}
                catch(IOException e){android.util.Log.w("EarthGodot","Orbit material unavailable",e);orbitProgram=-1;}
            }
            if(orbitProgram>0)main=orbitProgram;
        }
        configure(main);
        glUniform1i(glGetUniformLocation(main,"u_cachedDepth"),cache?1:0);
        glUniform1i(glGetUniformLocation(main,"u_separate"),cache&&clouds?1:0);
        glEnable(GL_DITHER);
        glDrawArrays(GL_TRIANGLES,0,3);
    }
    // Poll without blocking the wallpaper service or queuing more GPU work ahead of launcher gestures.
    void drawLive(){
        if(!current())return;
        if(liveFence!=0){
            int status=glClientWaitSync(liveFence,0,0);
            if(status==GL_TIMEOUT_EXPIRED)return;
            glDeleteSync(liveFence);
            liveFence=0;
        }
        draw(null);
    }

    boolean draw(Capture capture){
        if(world==null||!current())return false;
        world.width=w;world.height=h;world.refreshWeather=refreshWeather;
        for(GlImage t:world.retiring)t.close();world.retiring.clear();
        world.drainUploads(frozenTime>0||capture!=null);
        failure=world.failure;
        if(!world.baseReady)return false;
        world.draw(frozenTime>0?frozenTime:System.currentTimeMillis()/1000.,enhancedStill);
        if(capture!=null&&(!world.ready()||world.cloudBusy))return false;
        paint(frozenTime<=0&&!enhancedStill&&capture==null);
        if(capture!=null){
            ByteBuffer rgba=GodotWorld.allocate(w*h*4);glReadPixels(0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,rgba);
            Bitmap input=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);input.copyPixelsFromBuffer(rgba);
            Matrix flip=new Matrix();flip.setScale(1,-1);
            Bitmap output=Bitmap.createBitmap(input,0,0,w,h,flip,true);if(output!=input)input.recycle();
            capture.done(output,null);
        }
        if(capture==null && !enhancedStill && frozenTime<=0)liveFence=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
        eglSwapBuffers(display,target);return true;
    }
    @Override public void close(){
        if(display==EGL_NO_DISPLAY)return;
        if(current()){if(liveFence!=0)glDeleteSync(liveFence);if(world!=null)world.close();releaseLayers();for(int p:new int[]{program,orbitProgram,cloudProgram,depthProgram})if(p>0)glDeleteProgram(p);}
        eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
        if(target!=EGL_NO_SURFACE)eglDestroySurface(display,target);
        if(egl!=EGL_NO_CONTEXT)eglDestroyContext(display,egl);
        eglTerminate(display);display=EGL_NO_DISPLAY;
    }
}
