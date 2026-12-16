package studio.earth.filament;

import android.content.Context;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import static android.opengl.GLES30.*;

/** Builds the terrain depth and atmospheric caches on Godot's GLES context. */
final class AirCache {
    private static final String VERTEX="#version 300 es\n"
            +"out highp vec2 coords;\n"
            +"void main(){vec2 p=vec2((gl_VertexID<<1)&2,gl_VertexID&2);coords=p*2.0-1.0;gl_Position=vec4(coords,0,1);}";
    private static final int LOOKUP_WIDTH=256, LOOKUP_HEIGHT=768, LOOKUP_LAYERS=9;
    private static final String[] SAMPLERS={"depth","lights","solar","nearMap","dem","airScattering"};
    static final String[] PARAMETERS={"eye","fwd","right","up","sun","nearGrid","clearance","moonView","useGroundBounds"};
    private final Pass air=new Pass("air",2,GL_RGBA16F);
    private final Pass terrain=new Pass("depth",1,GL_RGBA8);

    private static int integer(int key){
        int[] value=new int[1];
        glGetIntegerv(key,value,0);
        return value[0];
    }

    static ByteBuffer readLookup(Context context)throws IOException{
        byte[] raw=EarthImages.bytes(new GZIPInputStream(context.getAssets().open("air-scattering-v1.bin")));
        if(raw.length!=LOOKUP_WIDTH*LOOKUP_HEIGHT*LOOKUP_LAYERS*8)throw new IOException("Invalid air-scattering lookup size");
        ByteBuffer data=GodotWorld.allocate(raw.length);
        data.put(raw).flip();
        return data;
    }

    static GlImage uploadLookup(ByteBuffer data){
        GlImage lookup=new GlImage(LOOKUP_WIDTH,LOOKUP_HEIGHT,LOOKUP_LAYERS,1,GL_RGBA16F);
        glTexSubImage3D(GL_TEXTURE_2D_ARRAY,0,0,0,0,LOOKUP_WIDTH,LOOKUP_HEIGHT,LOOKUP_LAYERS,GL_RGBA,GL_HALF_FLOAT,data);
        return lookup;
    }

    private static int samplerTarget(int index){
        return index==1||index==5?GL_TEXTURE_2D_ARRAY:GL_TEXTURE_2D;
    }

    int[] render(Context context,GodotWorld world,Map<String,Object> pose,int depth,int width,int height)throws IOException{
        return draw(context,world,pose,depth,width,height,air);
    }

    int[] renderDepth(Context context,GodotWorld world,Map<String,Object> pose,int width,int height)throws IOException{
        return draw(context,world,pose,0,width,height,terrain);
    }

    private int[] draw(Context context,GodotWorld world,Map<String,Object> pose,int depth,int width,int height,Pass pass)throws IOException{
        int previousProgram=integer(GL_CURRENT_PROGRAM);
        int previousFramebuffer=integer(GL_DRAW_FRAMEBUFFER_BINDING);
        int previousUnit=integer(GL_ACTIVE_TEXTURE);
        int[] viewport=new int[4],bindings=new int[SAMPLERS.length];
        glGetIntegerv(GL_VIEWPORT,viewport,0);
        int[] capabilities={GL_BLEND,GL_SCISSOR_TEST,GL_DEPTH_TEST,GL_CULL_FACE,GL_DITHER,GL_STENCIL_TEST};
        boolean[] enabled=new boolean[capabilities.length],mask=new boolean[4];
        glGetBooleanv(GL_COLOR_WRITEMASK,mask,0);
        for(int i=0;i<capabilities.length;i++){
            enabled[i]=glIsEnabled(capabilities[i]);
            glDisable(capabilities[i]);
        }
        for(int i=0;i<SAMPLERS.length;i++){
            glActiveTexture(GL_TEXTURE0+i);
            bindings[i]=integer(samplerTarget(i)==GL_TEXTURE_2D_ARRAY?GL_TEXTURE_BINDING_2D_ARRAY:GL_TEXTURE_BINDING_2D);
        }
        try{
            if(pass.program==0)pass.initialize(context);
            glActiveTexture(pass.layers==1?GL_TEXTURE0:GL_TEXTURE1);
            pass.bindTarget(width,height);
            GlImage[] inputs={null,world.textures.get("lights"),world.textures.get("solar"),
                    world.near.table,world.near.dem,world.textures.get("airScattering")};
            for(int i=0;i<inputs.length;i++){
                glActiveTexture(GL_TEXTURE0+i);
                glBindTexture(samplerTarget(i),i==0?depth:inputs[i]==null?0:inputs[i].id);
            }
            glUseProgram(pass.program);
            glUniform2f(pass.sizeLocation,width,height);
            glUniform1i(pass.depthLocation,depth==0?0:1);
            for(int i=0;i<PARAMETERS.length;i++){
                Object value=pose.get(PARAMETERS[i]);
                if(value==null)continue; // Optional near-terrain grid before the first tile plan.
                if(value instanceof Number)glUniform1f(pass.locations[i],((Number)value).floatValue());
                else {
                    float[] v=(float[])value;
                    if(v.length==3)glUniform3fv(pass.locations[i],1,v,0);
                    else glUniform4fv(pass.locations[i],1,v,0);
                }
            }
            glViewport(0,0,width,height);
            glColorMask(true,true,true,true);
            glDrawArrays(GL_TRIANGLES,0,3);
            return pass.target.descriptor();
        }finally{
            for(int i=0;i<SAMPLERS.length;i++){
                glActiveTexture(GL_TEXTURE0+i);
                glBindTexture(samplerTarget(i),bindings[i]);
            }
            glActiveTexture(previousUnit);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER,previousFramebuffer);
            glUseProgram(previousProgram);
            glViewport(viewport[0],viewport[1],viewport[2],viewport[3]);
            glColorMask(mask[0],mask[1],mask[2],mask[3]);
            for(int i=0;i<capabilities.length;i++)if(enabled[i])glEnable(capabilities[i]);
        }
    }

    private static final class Pass {
        final String shader;
        final int layers,format;
        final int[] locations=new int[PARAMETERS.length];
        int program,framebuffer,sizeLocation,depthLocation;
        GlImage target;

        Pass(String shader,int layers,int format){
            this.shader=shader;this.layers=layers;this.format=format;
        }

        void bindTarget(int width,int height)throws IOException{
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER,framebuffer);
            if(target!=null&&target.w==width&&target.h==height)return;
            GlImage previous=target;
            target=new GlImage(width,height,layers,1,format);
            if(layers==1)glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,target.id,0);
            else for(int i=0;i<layers;i++)glFramebufferTextureLayer(GL_DRAW_FRAMEBUFFER,GL_COLOR_ATTACHMENT0+i,target.id,0,i);
            glDrawBuffers(layers,new int[]{GL_COLOR_ATTACHMENT0,GL_COLOR_ATTACHMENT1},0);
            if(previous!=null)previous.close();
            if(glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)
                throw new IOException("Incomplete "+shader+" framebuffer");
        }

        void initialize(Context context)throws IOException{
            String fragment=new String(EarthImages.bytes(context.getAssets().open(shader+".frag")),StandardCharsets.UTF_8);
            int vertex=WallpaperRenderer.compile(GL_VERTEX_SHADER,VERTEX),pixel=0;
            try{
                pixel=WallpaperRenderer.compile(GL_FRAGMENT_SHADER,fragment);
                program=glCreateProgram();
                glAttachShader(program,vertex);
                glAttachShader(program,pixel);
                glLinkProgram(program);
                int[] linked=new int[1];
                glGetProgramiv(program,GL_LINK_STATUS,linked,0);
                if(linked[0]==0)throw new IOException(glGetProgramInfoLog(program));
                glUseProgram(program);
                for(int i=0;i<SAMPLERS.length;i++)glUniform1i(glGetUniformLocation(program,"t_"+SAMPLERS[i]),i);
                for(int i=0;i<PARAMETERS.length;i++)locations[i]=glGetUniformLocation(program,"u_"+PARAMETERS[i]);
                sizeLocation=glGetUniformLocation(program,"u_airSize");
                depthLocation=glGetUniformLocation(program,"u_hasDepth");
                glGenFramebuffers(1,linked,0);
                framebuffer=linked[0];
            }finally{
                glDeleteShader(vertex);
                if(pixel!=0)glDeleteShader(pixel);
            }
        }

        void close(){
            if(target!=null)target.close();
            if(framebuffer!=0)glDeleteFramebuffers(1,new int[]{framebuffer},0);
            if(program!=0)glDeleteProgram(program);
        }
    }

    void close(){
        air.close();
        terrain.close();
    }
}
