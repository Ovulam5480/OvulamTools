package Tools;

import arc.struct.Seq;
import mindustry.entities.units.BuildPlan;
import mindustry.type.Item;
import mindustry.world.Block;
import mindustry.world.blocks.production.*;
import java.util.*;
import static mindustry.content.Blocks.*;
import static mindustry.Vars.world;

// Local positions are lower-left cells in a padded grid. Only emit() uses game anchors.
final class LargeDrillLayout {
    record Site(int pos,int count){}
    static class Ore {
        int tiles;
        boolean overlay;
        ArrayList<Site> sites = new ArrayList<>();
    }
    static boolean generate(Seq<BuildPlan> plans, Block block,int x,int y,int tx,int ty,boolean wet,int limit){
        Drill drill=(Drill)block;
        int s=block.size, w=Math.abs(tx-x)+s,h=Math.abs(ty-y)+s;
        if((long)w*h>limit*6L) return false;
        var grid=new LargeDrillLayout(w,h,tx>=x,ty>=y,drill);
        grid.left=Math.min(x,tx)-2;
        grid.bottom=Math.min(y,ty)-2;
        var ores=new LinkedHashMap<Item,Ore>();
        Item[] drops=new Item[grid.n], sample=new Item[s*s];
        boolean[] overlay=new boolean[grid.n];
        SolidPump pump=(SolidPump)waterExtractor;
        for(int j=1;j<=h;j++) for(int i=1;i<=w;i++){
            int p=i+j*grid.stride,a=grid.left+i,b=grid.bottom+j;
            var t=world.tile(a,b);
            if(t==null) continue;
            grid.belt[p]=DrillLayout.free(a,b,titaniumConveyor);
            grid.node[p]=DrillLayout.free(a,b,powerNode);
            if(wet && i<w && j<h && world.tile(a+1,b+1)!=null && DrillLayout.free(a,b,pump)){
                float eff=pump.percentSolid(a,b)*pump.baseEfficiency+pump.sumAttribute(pump.attribute,a,b)/4f;
                grid.water[p]=eff*pump.pumpAmount*60f >= (block==blastDrill?6f:4.8f)-0.001f;
            }
            if(t.build==null && drill.canMine(t) && (drops[p]=drill.getDrop(t))!=null){
                overlay[p]=t.overlay()!=air && t.overlay().itemDrop!=null;
                Ore ore=ores.computeIfAbsent(drops[p],k->new Ore());
                ore.tiles++;
                ore.overlay|=overlay[p];
            }
        }
        for(int j=1;j<=h-s+1;j++) for(int i=1;i<=w-s+1;i++){
            int p=i+j*grid.stride,mask=0;
            for(int k=0;k<s*s;k++){
                int q=p+k%s+k/s*grid.stride;
                sample[k]=drops[q];
                if(overlay[q]) mask|=1<<k;
            }
            var m=DrillLayout.dominant(i,j,sample,mask);
            if(m!=null && DrillLayout.free(grid.left+i+1,grid.bottom+j+1,block))
                ores.get(m.item()).sites.add(new Site(p,m.count()));
        }
        var items=new ArrayList<>(ores.keySet());
        items.sort(Comparator.comparing((Item a)->ores.get(a).overlay).thenComparingInt(a->ores.get(a).tiles).reversed());
        for(Item item:items){
            grid.arrange(ores.get(item).sites,wet,60f/drill.getDrillTime(item),limit);
            if(!grid.result.isEmpty()){
                plans.addAll(grid.result);
                break;
            }
        }
        return true;
    }

    final Drill drill;
    final int w,h,stride,n,s,mx,my;
    final int[] outlets,delta,queue,parent,seen,lane,edge;
    final float[] load;
    final boolean[] reserved,belt,node,water,busy;
    final Seq<BuildPlan> result=new Seq<>();
    int left,bottom,stamp,lanes,budget;
    LargeDrillLayout(int width,int height,boolean right,boolean up,Drill d){
        drill=d; s=d.size; w=width; h=height; stride=w+2; n=stride*(h+2);
        mx=right?w:1; my=up?h:1;
        delta=new int[]{1,stride,-1,-stride};
        queue=new int[n]; parent=new int[n]; seen=new int[n]; lane=new int[n]; edge=new int[n];
        outlets=new int[n]; load=new float[n];
        reserved=new boolean[n]; belt=new boolean[n]; node=new boolean[n]; water=new boolean[n]; busy=new boolean[n];
        for(int i=1;i<=w;i++) edge[i+my*stride]=up?2:4;
        for(int j=1;j<=h;j++) edge[mx+j*stride]=right?1:3;
    }
    boolean clear(int p,int size){
        for(int j=0;j<size;j++) for(int i=0;i<size;i++) if(busy[p+i+j*stride]) return false;
        return true;
    }
    void mark(int p,int size,boolean value){
        for(int j=0;j<size;j++) for(int i=0;i<size;i++) busy[p+i+j*stride]=value;
    }
    void emit(int p,Block b,int rotation){
        int offset=(b.size-1)/2;
        var plan=new BuildPlan(left+p%stride+offset,bottom+p/stride+offset,rotation,b,null);
        plan.animScale=1;
        result.add(plan);
        mark(p,b.size,true);
    }
    int distance(int p){
        return Math.abs(mx-p%stride)+Math.abs(my-p/stride);
    }
    // Scan all four faces, including extractors that touch only one cell.
    int adjacent(int p,int size,boolean pump,int skip){
        int best=0;
        for(int i=pump?-1:0;i<size;i++){
            int back=pump?2:1;
            for(int side=0;side<4;side++){
                int q=p+switch(side){
                    case 0 -> i-back*stride;
                    case 1 -> i+size*stride;
                    case 2 -> i*stride-back;
                    default -> i*stride+size;
                };
                if(q==skip || q<=0 || q>=n || (pump ? !water[q] || !clear(q,2) : !node[q] || busy[q])) continue;
                if(best==0 || distance(q)>distance(best)) best=q;
            }
        }
        return best;
    }
    void arrange(ArrayList<Site> sites,boolean wet,float rate,int limit){
        sites.sort(Comparator.comparingInt(Site::count).thenComparingInt(a->distance(a.pos)).reversed());
        budget=600000;
        for(Site site:sites){
            int p=site.pos;
            if(!clear(p,s)) continue;
            mark(p,s,true);
        }
        System.arraycopy(busy,0,reserved,0,n);
        Arrays.fill(busy,false);
        for(int pass=wet?0:1;pass<=1;pass++){
            if(pass==1 && wet && drill==blastDrill) break;
            for(Site site:sites){
                int p=site.pos;
                if(budget<=0 || result.size>=limit) return;
                if(!clear(p,s)) continue;
                int pump=pass==0?adjacent(p,s,true,0):0;
                if(pass==0 && pump==0) continue;
                float flow=site.count*rate*(pump==0?1:drill.liquidBoostIntensity*drill.liquidBoostIntensity);
                if(!place(p,pump,flow,limit) && pump!=0){
                    int other=adjacent(p,s,true,pump);
                    if(other!=0) place(p,other,flow,limit);
                }
            }
        }
    }

    // Reserve both outputs before committing a high-rate drill.
    boolean place(int p,int pump,float flow,int limit){
        mark(p,s,true);
        if(pump!=0) mark(pump,2,true);
        int power=adjacent(pump!=0?pump:p,pump!=0?2:s,false,0);
        if(power!=0) busy[power]=true;
        int start=result.size, oldLanes=lanes;
        int parts=(int)Math.ceil(flow/10f);
        float share=flow/parts;
        int first=0;
        for(int i=0;i<parts;i++){
            int end=power==0?0:route(p,share);
            int count=result.size+2+(pump==0?0:1);
            for(int q=end;q!=0;q=parent[q]) if(lane[q]==0) count++;
            if(end==0 || count>limit){
                while(result.size>start){
                    var plan=result.pop();
                    int q=plan.x-left+(plan.y-bottom)*stride;
                    busy[q]=false;
                    lane[q]=0;
                }
                if(first!=0) load[first]-=share;
                lanes=oldLanes;
                mark(p,s,false);
                if(pump!=0) mark(pump,2,false);
                busy[power]=false;
                return false;
            }
            int id=lane[end]!=0?lane[end]:++lanes;
            if(lane[end]==0) outlets[id]=end;
            first=id;
            load[id]+=share;
            int next=0;
            for(int q=end;q!=0;next=q,q=parent[q]){
                if(lane[q]!=0) continue;
                int dir=exitDir(q);
                if(next!=0) for(int r=0;r<4;r++) if(q+delta[r]==next) dir=r;
                emit(q,titaniumConveyor,dir);
                lane[q]=id;
            }
        }
        emit(p,drill,0);
        if(pump!=0) emit(pump,waterExtractor,0);
        emit(power,powerNode,0);
        return true;
    }
    // The shared corner belongs to the preferred output side.
    int exitDir(int q){
        if(q==mx+my*stride && h>w) return my==1?3:1;
        return edge[q]-1;
    }

    int exitCost(int q){
        int dir=exitDir(q);
        if(lanes==0) return distance(q)*8+((dir%2==0)==(w>=h)?0:24);
        int anchor=outlets[1];
        int gap=Math.abs(q%stride-anchor%stride)+Math.abs(q/stride-anchor/stride);
        return gap*12+distance(q)*2+(dir==exitDir(anchor)?0:48);
    }

    // Search beyond the first edge. Prefer a straight final approach so the
    // first belt does not run along the boundary and seal off the next outlet.
    // Multi-source search from drill faces. Existing belts are terminal only.
    int route(int p,float flow){
        int end=search(p,flow,true);
        return end!=0?end:search(p,flow,false);
    }
    int search(int p,float flow,boolean avoid){
        stamp++;
        int head=0,tail=0;
        for(int i=0;i<s;i++) for(int q:new int[]{p+i-stride,p+i+s*stride,p+i*stride-1,p+i*stride+s}){
            if(belt[q] && (!avoid || !reserved[q]) && (!busy[q] || lane[q]!=0)){
                queue[tail++]=q; seen[q]=stamp; parent[q]=0;
            }
        }
        int best=0,cost=Integer.MAX_VALUE,depth=0,layer=tail;
        while(head<tail && --budget>0){
            if(head==layer){
                layer=tail;
                if(++depth>=cost) break;
            }
            int q=queue[head++];
            if(lane[q]!=0){
                if(load[lane[q]]+flow<=10.001f) return q;
                continue;
            }
            if(edge[q]!=0){
                int score=depth+exitCost(q);
                int step=delta[exitDir(q)],cur=q;
                for(int i=0;i<3 && parent[cur]!=0;i++){
                    if(parent[cur]!=cur-step){ score+=(3-i)*(lanes==0?16:3); break; }
                    cur=parent[cur];
                }
                if(score<cost){ best=q; cost=score; }
            }
            for(int k=0;k<4;k++){
                int step=delta[(k+(w>=h?1:0))%4];
                int a=q+step;
                if(avoid && reserved[a] || seen[a]==stamp || !belt[a] || busy[a] && lane[a]==0) continue;
                seen[a]=stamp; parent[a]=q; queue[tail++]=a;
            }
        }
        return best;
    }
}
