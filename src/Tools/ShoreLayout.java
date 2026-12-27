package Tools;

import arc.struct.Seq;
import mindustry.entities.units.BuildPlan;
import mindustry.type.Liquid;
import mindustry.world.Block;
import mindustry.world.Tile;
import java.util.*;
import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;

/** 局部坐标 u 沿汇流排，v 沿出液管，鼠标在两轴最大值处。 */
final class ShoreLayout {
    interface Terrain {
        Liquid drop(int x,int y);
        boolean free(int x,int y,Block block,int rotation);
    }
    private static final Terrain game = new Terrain(){
        public Liquid drop(int x,int y){
            Tile t = world.tile(x,y);
            return t == null ? null : t.floor().liquidDrop;
        }
        public boolean free(int x,int y,Block block,int rotation){
            Tile t = world.tile(x,y);
            return t != null && t.build == null && control.input.validPlace(x,y,block,rotation,null,true);
        }
    };

    static boolean generate(Seq<BuildPlan> plans,Block selected,int x,int y,int tx,int ty,int limit,boolean tanks){
        int extra = selected.size - 1;
        return layout(plans,x+(x>tx?extra:0),y+(y>ty?extra:0),
            tx+(x<=tx?extra:0),ty+(y<=ty?extra:0),limit,game,tanks);
    }

    static boolean layout(Seq<BuildPlan> plans,int x,int y,int tx,int ty,int limit,Terrain terrain){
        return layout(plans,x,y,tx,ty,limit,terrain,false);
    }

    static boolean layout(Seq<BuildPlan> plans,int x,int y,int tx,int ty,int limit,Terrain terrain,boolean tanks){
        int w=Math.abs(tx-x)+1, h=Math.abs(ty-y)+1;
        if((long)w*h > limit*6L) return false;
        ShoreLayout best = null;
        for(boolean vertical:new boolean[]{h>=w,h<w}){
            ShoreLayout option=new ShoreLayout(x,y,tx,ty,vertical,terrain);
            option.tanks=tanks;
            option.search();
            if(best==null || option.score>best.score) best=option;
        }
        if(best.score>0) best.emit(plans);
        if(plans.size>limit){plans.clear();return false;}
        return true;
    }

    private final Terrain terrain;
    private final int x,y,dx,dy,width,depth,out;
    private final boolean vertical;
    private int score,bus,first;
    private int[] pumps;
    private boolean tanks;

    private ShoreLayout(int x,int y,int tx,int ty,boolean vertical,Terrain terrain){
        this.terrain=terrain;
        this.vertical=vertical;
        this.x=x; this.y=y;
        dx=Integer.compare(tx,x);
        dy=Integer.compare(ty,y);
        width=Math.abs(vertical?tx-x:ty-y)+1;
        depth=Math.abs(vertical?ty-y:tx-x)+1;
        out=vertical?(dy>0?1:3):(dx>0?0:2);
    }

    private int px(int u,int v){ return x+dx*(vertical?u:v); }
    private int py(int u,int v){ return y+dy*(vertical?v:u); }
    private int ax(int u,int v){ return px(u,v)+Math.min(dx,0); }
    private int ay(int u,int v){ return py(u,v)+Math.min(dy,0); }
    private boolean free(int u,int v,Block b,int r){
        return terrain.free(px(u,v),py(u,v),b,r);
    }

    private record PumpSite(int row,int count){}

    private void search(){
        if(width<2 || depth<6) return;
        int pairs=width/2, input=(out+2)%4;
        // 从鼠标端倒查，出口至少保留一格导管。
        int blocked=-1;
        for(int v=depth-1;v>=0;v--) if(!free(width-1,v,reinforcedConduit,out)){
            blocked=v;
            break;
        }
        Map<Liquid,PumpSite[]> sites=new LinkedHashMap<>();
        for(int row=3;row<=depth-(tanks?5:3);row++){
            int start=pairs;
            if(tanks && !tankGroup(null,0,row)) start=0;
            for(int k=0;k<pairs;k++){
                int u=width-2-2*k;
                // 泵后必须有完整双管，遇到障碍就丢弃该列之前的所有候选。
                boolean flip=tanks && k%2==1;
                if(!free(u,row-1,reinforcedConduit,flip?out:input) || !free(u+1,row-1,reinforcedConduit,flip?input:out)){
                    for(PumpSite[] list:sites.values()) list[k]=null;
                }else{
                    int v=row-3, count=0;
                    Liquid liquid=null;
                    for(int n=0;n<4;n++){
                        Liquid l=terrain.drop(ax(u,v)+n%2,ay(u,v)+n/2);
                        if(l==null) continue;
                        if(liquid!=null && l!=liquid){count=0;break;}
                        liquid=l;
                        count++;
                    }
                    boolean shore=terrain.drop(px(u,v+2),py(u,v+2))==null ||
                        terrain.drop(px(u+1,v+2),py(u+1,v+2))==null;
                    if(count>0 && shore && terrain.free(ax(u,v),ay(u,v),reinforcedPump,0)){
                        PumpSite[] list=sites.computeIfAbsent(liquid,l->new PumpSite[pairs]);
                        if(list[k]==null || count>=list[k].count) list[k]=new PumpSite(v,count);
                    }
                }
                if(tanks){
                    if(start==pairs && !tankGroup(null,k+1,row)) start=k;
                    if(!free(u+(flip?0:1),row,reinforcedConduit,out)){
                        for(PumpSite[] list:sites.values()) list[k]=null;
                    }
                }else if(start==pairs && (!free(u,row,reinforcedLiquidJunction,0) ||
                    !free(u+1,row,reinforcedLiquidRouter,0) || !free(u,row+1,reinforcedLiquidRouter,0) ||
                    !free(u+1,row+1,reinforcedLiquidJunction,0))) start=k;
            }
            if(row+(tanks?3:1)<blocked) continue;
            for(PumpSite[] list:sites.values()){
                int total=0, far=0;
                for(int k=0;k<start;k++) if(list[k]!=null){
                    total+=list[k].count;
                    far=k;
                }
                if(total<=score) continue;
                score=total;
                bus=row;
                first=width-2-2*far;
                pumps=new int[far+1];
                for(int k=0;k<=far;k++) pumps[k]=list[k]==null?-1:list[k].row;
            }
        }
    }

    private void add(Seq<BuildPlan> plans,int u,int v,Block b,int rotation){
        BuildPlan p=new BuildPlan(b.size==2?ax(u,v):px(u,v),
            b.size==2?ay(u,v):py(u,v),rotation,b);
        p.animScale=1f;
        plans.add(p);
    }

    // 两格一组，输出容器靠外、输入容器靠泵。两端各留半个容器在泵排之外。
    private boolean tankGroup(Seq<BuildPlan> plans,int k,int row){
        int u=width-1-2*k;
        boolean output=k%2==0;
        int tank=row+(output?2:0), cross=row+(output?1:2);
        if(plans==null){
            if(!terrain.free(ax(u,tank),ay(u,tank),reinforcedLiquidContainer,0)) return false;
        }else add(plans,u,tank,reinforcedLiquidContainer,0);
        for(int i=u;i<=u+1;i++){
            if(plans==null){
                if(!free(i,cross,reinforcedLiquidJunction,0)) return false;
            }else add(plans,i,cross,reinforcedLiquidJunction,0);
        }
        return true;
    }

    private void emit(Seq<BuildPlan> plans){
        if(tanks) for(int k=0;k<=pumps.length;k++) tankGroup(plans,k,bus);
        for(int u=first;u<width;u+=2){
            int k=(width-2-u)/2, v=pumps[k];
            if(v>=0){
                add(plans,u,v,reinforcedPump,0);
                int flip=tanks?k%2:0;
                for(int j=v+2;j<bus;j++) add(plans,u+flip,j,reinforcedConduit,(out+2)%4);
                for(int j=v+2;j<bus+(tanks?1:0);j++) add(plans,u+1-flip,j,reinforcedConduit,out);
            }
            if(tanks) continue;
            add(plans,u,bus,reinforcedLiquidJunction,0);
            add(plans,u+1,bus,reinforcedLiquidRouter,0);
            add(plans,u,bus+1,reinforcedLiquidRouter,0);
            add(plans,u+1,bus+1,reinforcedLiquidJunction,0);
        }
        for(int v=bus+(tanks?4:2);v<depth;v++) add(plans,width-1,v,reinforcedConduit,out);
    }
}
