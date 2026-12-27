package Tools;

import arc.math.geom.Point2;
import arc.struct.Seq;
import mindustry.content.Blocks;
import mindustry.entities.units.BuildPlan;
import mindustry.world.Block;
import mindustry.world.blocks.production.SolidPump;
import static mindustry.Vars.world;

final class WaterLayout {
    static boolean generate(Seq<BuildPlan> plans, int x, int y, int tx, int ty,
                            boolean horizontal, boolean highest, int limit){
        SolidPump pump = (SolidPump)Blocks.waterExtractor;
        int left = Math.min(x,tx), bottom = Math.min(y,ty);
        int w = Math.abs(tx-x)+2, h = Math.abs(ty-y)+2;
        if((long)w*h > limit*6L) return false;
        int[] efficiency = new int[w*h];
        for(int j=0;j<h-1;j++) for(int i=0;i<w-1;i++){
            int ax = left+i, ay = bottom+j;
            if(world.tile(ax+1,ay+1)==null || !DrillLayout.free(ax,ay,pump)) continue;
            // Steam 160.9 SolidPump.drawPlace 的四格综合效率。
            float rate = pump.percentSolid(ax,ay)*pump.baseEfficiency + pump.sumAttribute(pump.attribute,ax,ay)/4f;
            efficiency[i+w*j] = Math.round(rate*10000f);
        }
        return DrillLayout.arrange(plans,pump,candidates(efficiency,w,highest),left,bottom,w,h,
            tx>=x,ty>=y,horizontal,limit,new DrillLayout.Space(){
                public boolean free(int a,int b){return DrillLayout.free(left+a,bottom+b,Blocks.bridgeConduit);}
                public boolean node(int a,int b){return DrillLayout.free(left+a,bottom+b,Blocks.powerNode);}
            });
    }

    static DrillLayout.Mine[] candidates(int[] efficiency, int w, boolean highest){
        int threshold = 10000;
        if(highest){
            threshold = 1;
            for(int e:efficiency) threshold = Math.max(threshold,e);
        }
        var result = new DrillLayout.Mine[efficiency.length];
        for(int p=0;p<result.length;p++) if(efficiency[p]>=threshold){
            result[p] = new DrillLayout.Mine(p%w,p/w,null,1,false);
        }
        return result;
    }

    // u 沿主管朝鼠标方向递增，v 为横跨主管的孔位序号。竖向模式交换两轴。
    static boolean route(Seq<BuildPlan> plans, int left, int bottom, int w, int h, boolean right,
                         boolean up, boolean horizontal, int hx, int hy, int limit, DrillLayout.Space space){
        int length = horizontal ? w : h, width = horizontal ? h : w;
        int start = horizontal ? hx : hy, cross = horizontal ? hy : hx;
        if(start>=length || cross>=width) return true;
        int cols = (length-1-start)/3+1, rows = (width-1-cross)/3+1;
        int sign = (horizontal ? right : up) ? 1 : -1;
        if(sign<0) start += (cols-1)*3;
        boolean[] near = new boolean[cols*rows];
        for(BuildPlan pump:plans){
            int a = horizontal ? pump.x-left : pump.y-bottom;
            int b = horizontal ? pump.y-bottom : pump.x-left;
            for(int k=0;k<8;k++){
                int s = a + (k<4 ? k%2 : k<6 ? -1 : 2);
                int t = b + (k>=4 ? k%2 : k<2 ? -1 : 2);
                int u = (s-start)*sign, v = t-cross;
                if(u>=0 && v>=0 && u<3*cols && v<3*rows && u%3==0 && v%3==0) near[u/3+cols*(v/3)] = true;
            }
        }
        // 奇数排：桥、节点交替，桥分别注入两边最近的主管。
        for(int v=1;v<rows;v+=2) for(int u=0;u<cols;u++){
            if(!near[u+cols*v]) continue;
            int s = start+sign*3*u, t = cross+3*v;
            int i = horizontal?s:t, j = horizontal?t:s;
            if(u%2==1){
                if(space.node(i,j))
                    add(plans,left+i,bottom+j,Blocks.powerNode,null);
            }else{
                int dir = u%4==0 && v+1<rows ? 1 : -1;
                int target = t+3*dir;
                if(!space.free(i,j) || !space.free(horizontal?s:target,horizontal?target:s)) continue;
                near[u+cols*(v+dir)] = true;
                add(plans,left+i,bottom+j,Blocks.bridgeConduit,horizontal?new Point2(0,3*dir):new Point2(3*dir,0));
            }
        }
        // 偶数排：独立输出，出口在选区外一格，受阻时在末个可用孔位结束。
        for(int v=0;v<rows;v+=2){
            int first=0, last=cols-1;
            while(first<cols && !near[first+cols*v]) first++;
            if(first==cols) continue;
            while(last>first && !near[last+cols*v]) last--;
            int t = cross+3*v, end = sign>0 ? length : -1;
            int next = Integer.MIN_VALUE;
            for(int u=last;u>=first;u--){
                int s = start+sign*3*u, i = horizontal?s:t, j = horizontal?t:s;
                if(!space.free(i,j)) continue;
                if(u==cols-1 && space.free(horizontal?end:t,horizontal?t:end)){
                    add(plans,left+(horizontal?end:t),bottom+(horizontal?t:end),Blocks.bridgeConduit,null);
                    next = end;
                }
                Point2 link = next!=Integer.MIN_VALUE && Math.abs(next-s)<=4 ?
                    (horizontal?new Point2(next-s,0):new Point2(0,next-s)) : null;
                add(plans,left+i,bottom+j,Blocks.bridgeConduit,link);
                next=s;
            }
        }
        if(plans.size>limit){plans.clear();return false;}
        return true;
    }

    private static void add(Seq<BuildPlan> plans,int x,int y,Block block,Point2 config){
        BuildPlan plan=new BuildPlan(x,y,0,block,config);
        plan.animScale=1f;
        plans.add(plan);
    }
}
