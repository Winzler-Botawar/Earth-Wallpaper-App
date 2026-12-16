package studio.earth.filament;

import java.util.*;

// Coordinates are Earth-fixed kilometre vectors, with north at the top of Mercator tiles.
final class TerrainPlan {
    static final double R=6371, TAN=Math.tan(Math.toRadians(47./2));
    static final double MIN_IMAGERY_HEIGHT=10.0;
    static final class Page {
        final int x,y; int side; final boolean visible; final double priority;
        Page(int x,int y,int side,boolean visible,double priority){
            this.x=x;this.y=y;this.side=side;this.visible=visible;this.priority=priority;
        }
        long key(){return (long)y<<32 | (x&0xffffffffL);}
    }
    final int level,n,anchorX,anchorY;
    final boolean orbital;
    final double[][] basis,planes=new double[5][3],border=new double[5][3];
    final double km,eyeLength,horizon; final EarthImages images;
    final Map<Long,Page> pages=new HashMap<>();
    int left=Integer.MAX_VALUE,right=Integer.MIN_VALUE,top=Integer.MAX_VALUE,bottom=Integer.MIN_VALUE;
    int pageSide=256;
    static int nearLevel(double km,double lat,double aspect){
        double scale=Math.max(.08,Math.cos(Math.toRadians(lat)));
        return Math.max(0,Math.min(16,(int)Math.floor(Math.log(40075*scale*3/(2*km*TAN*Math.max(1,aspect)))/Math.log(2))));
    }
    // Keep the entire imagery footprint stable during a vertical descent.
    // Rendering still uses the real camera position and terrain elevation.
    static double[][] imageryBasis(double km,double[][] basis){
        if(km>MIN_IMAGERY_HEIGHT)return basis;
        double[][] projected=basis.clone();
        projected[0]=EarthState.sum(basis[0],(R+MIN_IMAGERY_HEIGHT)/(R+km),basis[0],0);
        return projected;
    }

    static TerrainPlan nearPlan(double km,double lat,double[][] basis,double aspect,EarthImages images,long budget,int maxTexture){
        double height=Math.max(MIN_IMAGERY_HEIGHT,km);
        int level=nearLevel(height,lat,aspect);
        return new TerrainPlan(false,level,height,basis,aspect,images,budget,maxTexture);
    }
    static int orbitalLevel(double km,int previous){return km<=600||(previous==11&&km<660)?11:10;}
    TerrainPlan(boolean orbital,int level,double km,double[][] basis,double aspect,EarthImages images,long pixelBudget,int maxTexture){
        this.level=level;this.n=1<<level;this.km=km;this.basis=basis;this.orbital=orbital;this.images=images;
        double[] eye=basis[0];eyeLength=Math.sqrt(EarthState.dot(eye,eye));
        anchorX=Math.floorMod((int)Math.floor((.5+Math.atan2(-eye[0],eye[2])/(2*Math.PI))*n),n);
        double lat=Math.asin(EarthState.clamp(eye[1]/eyeLength,-1,1));
        anchorY=Math.max(0,Math.min(n-1,(int)Math.floor(n*(.5-Math.log(Math.tan(Math.PI/4+lat/2))/(2*Math.PI)))));
        horizon=orbital?R*R/eyeLength-9:R*Math.cos(Math.acos(Math.min(1,R/eyeLength))+Math.acos(R/(R+9)));
        frustum(planes,TAN,aspect);frustum(border,TAN*(orbital?1:1.3),aspect);visit(0,0,0);
        if(!orbital)for(int y=Math.max(0,anchorY-4);y<=Math.min(n-1,anchorY+4);y++)for(int x=anchorX-4;x<=anchorX+4;x++){
            int wx=Math.floorMod(x,n);if(images.containsLand(wx,y,level))add(new Page(wx,y,256,false,200000+Math.abs(x-anchorX)+Math.abs(y-anchorY)));
        }
        if(orbital&&!pages.isEmpty()){
            int w=Math.min(n,right-left+5),h=Math.min(n,bottom+3)-Math.max(0,top-2);
            while(pageSide>1&&((long)w*h*pageSide*pageSide>pixelBudget||Math.max(w,h)*pageSide>maxTexture))pageSide/=2;
            for(Page p:pages.values())p.side=pageSide;
        }
    }
    void frustum(double[][] dst,double tangent,double aspect){
        for(int i=0;i<4;i++){
            double[] v=EarthState.sum(basis[1],tangent*(i<2?aspect:1),basis[i<2?2:3],(i%2==0?1:-1));
            double len=Math.sqrt(EarthState.dot(v,v));for(int j=0;j<3;j++)dst[i][j]=v[j]/len;
        }
        dst[4]=basis[1];
    }
    int unwrap(int x){return anchorX+Math.floorMod(x-anchorX+n/2,n)-n/2;}
    void add(Page p){
        if(pages.putIfAbsent(p.key(),p)!=null)return;
        int x=unwrap(p.x);left=Math.min(left,x);right=Math.max(right,x);top=Math.min(top,p.y);bottom=Math.max(bottom,p.y);
    }
    static double latitude(double v){return Math.atan(Math.sinh(Math.PI*(1-2*v)));}
    void visit(int x,int y,int z){
        if(z>=10&&!images.containsLand(x,y,z))return;
        int count=1<<z;double north=latitude((double)y/count),south=latitude((y+1.)/count);
        double lat=(north+south)/2,lon=((x+.5)/count-.5)*2*Math.PI,cl=Math.cos(lat),sl=Math.sin(lat);
        double[] normal={-Math.sin(lon)*cl,sl,Math.cos(lon)*cl};
        double halfLon=Math.PI/count,halfLat=(north-south)/2,eastArc=halfLon*Math.cos(Math.max(0,Math.max(south,-north)));
        double arc=halfLat+eastArc,radius=R*Math.min(2,arc)+9;
        if(R*EarthState.dot(normal,basis[0])/eyeLength+radius<horizon)return;
        double[] rel=EarthState.sum(normal,R,basis[0],-1);
        for(double[] plane:border)if(EarthState.dot(rel,plane)<-radius)return;
        if(z<level){for(int j=0;j<2;j++)for(int i=0;i<2;i++)visit(x*2+i,y*2+j,z+1);return;}
        boolean visible=true;
        if(!orbital){
            double[] east={-Math.cos(lon),0,-Math.sin(lon)},up=EarthState.cross(east,normal);
            double sag=(R+9)*arc*arc*.5;double[] center=EarthState.sum(rel,1,normal,(9-sag)/2);
            if(!intersects(border,center,east,(R+9)*eastArc,up,(R+9)*(halfLat+.5*halfLon*halfLon),normal,(9+sag)/2))return;
            visible=intersects(planes,center,east,(R+9)*eastArc,up,(R+9)*(halfLat+.5*halfLon*halfLon),normal,(9+sag)/2);
        }
        double distance=Math.sqrt(EarthState.dot(rel,rel));
        boolean core=Math.abs(unwrap(x)-anchorX)<=4&&Math.abs(y-anchorY)<=4;
        int mip=orbital||core?0:Math.min(4,Math.max(0,(int)Math.floor(Math.log(Math.max(1,distance/km))/Math.log(2))-2));
        add(new Page(x,y,256>>mip,visible,(visible?0:100000)+distance));
    }
    static boolean intersects(double[][] planes,double[] c,double[] a,double as,double[] b,double bs,double[] d,double ds){
        for(double[] p:planes)if(EarthState.dot(p,c)<-(Math.abs(EarthState.dot(p,a))*as+Math.abs(EarthState.dot(p,b))*bs+Math.abs(EarthState.dot(p,d))*ds))return false;
        return true;
    }
}
