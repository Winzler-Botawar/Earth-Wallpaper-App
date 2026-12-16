#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <math.h>

typedef struct { const unsigned char* rg; int width,height; double west,east,north,meridian; } Source;
typedef struct { int x0,x1; float fraction, facing,edge; } Column;

static double smooth(double a,double b,double x){
    double t=fmin(1.,fmax(0.,(x-a)/(b-a)));return t*t*(3.-2.*t);
}
static void sample(const Source* s,const Column* c,int y0,int y1,float f,float* power,float* alpha){
    const unsigned char* a=s->rg+2*(y0*s->width+c->x0);
    const unsigned char* b=s->rg+2*(y0*s->width+c->x1);
    const unsigned char* d=s->rg+2*(y1*s->width+c->x0);
    const unsigned char* e=s->rg+2*(y1*s->width+c->x1);
    float h=c->fraction;
    *power=(1-f)*(a[0]+(b[0]-a[0])*h)+f*(d[0]+(e[0]-d[0])*h);
    *alpha=(1-f)*(a[1]+(b[1]-a[1])*h)+f*(d[1]+(e[1]-d[1])*h);
}
JNIEXPORT jboolean JNICALL Java_studio_earth_filament_CloudAtlas_merge(JNIEnv* env,jclass cls,jobjectArray frames,jobject base,jobject output,jint region){
    const int w=4096,h=region==0?2048:4096;
    const double west=region==0?-180.:region==1?-70.:-35.5,east=region==0?180.:region==1?70.:118.5,north=region==0?90.:70.;
    const double meridians[]={-75.,-137.,140.7,0.,45.5};
    Source sources[5]; Column* cols=malloc(5*w*sizeof(Column));
    if(!cols)return JNI_FALSE;
    const uint8_t* fallback=(*env)->GetDirectBufferAddress(env,base);
    uint8_t* dest=(*env)->GetDirectBufferAddress(env,output);
    for(int i=0;i<5;i++){
        jobject buf=(*env)->GetObjectArrayElement(env,frames,i);
        sources[i]=(Source){buf?(*env)->GetDirectBufferAddress(env,buf):NULL,4096,i<3?2048:4096,i<3?-180.:i==3?-70.:-35.5,i<3?180.:i==3?70.:118.5,i<3?90.:70.,meridians[i]};
        if(buf)(*env)->DeleteLocalRef(env,buf);
        Source* s=&sources[i];
        for(int x=0;x<w;x++){
            double lon=west+(x+.5)*(east-west)/w;
            double sx=(lon-s->west)*s->width/(s->east-s->west)-.5;int ix=(int)floor(sx);
            int a=ix,b=ix+1;
            if(i<3){a=(a+s->width)%s->width;b=(b+s->width)%s->width;}
            else {a=fmin(s->width-1,fmax(0,a));b=fmin(s->width-1,fmax(0,b));}
            cols[i*w+x]=(Column){a,b,sx-ix,cos((lon-s->meridian)*M_PI/180.),
                i<3?1.:smooth(0,2,fmin(lon-s->west,s->east-lon))};
        }
    }
    for(int y=0;y<h;y++){
        double lat=north-(y+.5)*(2*north)/h,cs=cos(lat*M_PI/180.);
        float sums[4096]={0},weights[4096]={0};
        for(int i=0;i<5;i++){
            Source* s=&sources[i];if(!s->rg||fabs(lat)>s->north)continue;
            double sy=(s->north-lat)*s->height/(2*s->north)-.5;int iy=(int)floor(sy);
            int y0=fmax(0,fmin(s->height-1,iy)),y1=fmax(0,fmin(s->height-1,iy+1));
            float edge=i<3?1.:smooth(0,2,s->north-fabs(lat));
            for(int x=0;x<w;x++){
                Column* c=&cols[i*w+x];float weight=c->edge*edge*smooth(.23,.68,c->facing*cs);
                if(weight<=0)continue;
                float a,v;sample(s,c,y0,y1,sy-iy,&v,&a);weights[x]+=weight*a;sums[x]+=weight*v;
            }
        }
        int by=(int)((90-lat)*1024/180);by=fmax(0,fmin(1023,by));
        for(int x=0;x<w;x++){
            double lon=west+(x+.5)*(east-west)/w;int bx=(int)((lon+180)*2048/360);
            float f=fmin(1,weights[x]/255.f),v=fallback[by*2048+(bx&2047)];
            if(weights[x]>0)v+=(255.f*sums[x]/weights[x]-v)*f;
            dest[y*w+x]=(uint8_t)lroundf(fmin(255,fmax(0,v)));
        }
    }
    free(cols);return JNI_TRUE;
}
