package Tools;

import arc.struct.Seq;
import mindustry.entities.units.BuildPlan;
import mindustry.world.Tile;
import mindustry.world.blocks.power.ThermalGenerator;
import java.util.*;
import static mindustry.Vars.world;
import static mindustry.content.Blocks.thermalGenerator;

/** 以 2×2 左下角为候选点。同排相邻、相邻排左右一格内的候选互斥。 */
final class ThermalLayout {
    static boolean generate(Seq<BuildPlan> plans,int x,int y,int tx,int ty,int limit){
        ThermalGenerator gen=(ThermalGenerator)thermalGenerator;
        int left=Math.min(x,tx),bottom=Math.min(y,ty);
        int w=Math.abs(tx-x)+1,h=Math.abs(ty-y)+1;
        if((long)w*h>limit*6L) return false;
        int[] heat=new int[w*h];
        for(int j=0;j<h;j++) for(int i=0;i<w;i++){
            int a=left+i,b=bottom+j;
            float sum=0;
            for(int k=0;k<4;k++){
                Tile tile=world.tile(a+k%2,b+k/2);
                if(tile==null || tile.build!=null || tile.block().isStatic()){
                    sum=0;break;
                }
                sum+=tile.floor().attributes.get(gen.attribute);
            }
            if(sum>gen.minEfficiency && DrillLayout.free(a,b,gen)){
                heat[i+j*w]=Math.max(0,Math.round((sum+gen.attribute.env())*10000));
            }
        }
        List<Integer> best=solve(heat,w,h);
        if(best.size()>limit) return false;
        for(int p:best){
            BuildPlan plan=new BuildPlan(left+p%w,bottom+p/w,0,gen);
            plan.animScale=1f;
            plans.add(plan);
        }
        return true;
    }

    static List<Integer> solve(int[] heat,int w,int h){
        int l=w,r=-1,b=h,t=-1;
        for(int p=0;p<heat.length;p++) if(heat[p]>0){
            l=Math.min(l,p%w);r=Math.max(r,p%w);
            b=Math.min(b,p/w);t=Math.max(t,p/w);
        }
        if(r<0) return new ArrayList<>();
        List<Integer> best=new ArrayList<>();
        long peak=0;
        boolean swap=r-l>t-b;
        int narrow=Math.min(r-l,t-b)+1;
        // 窄区域整片求解；宽区域移动分界线并交换方向，避免固定分界切断热区。
        int stripe=heat.length>2500?7:9;
        int trials=narrow<=stripe?1:6;
        for(int k=0;k<trials;k++){
            boolean transposed=k<3?swap:!swap;
            int width=transposed?t-b+1:r-l+1,height=transposed?r-l+1:t-b+1;
            int dx=transposed?w:1,dy=transposed?1:w;
            List<Integer> result=new ArrayList<>();
            for(int start=0;start<width;){
                int size=Math.min(width-start,stripe-(start==0?k%3:0));
                strip(heat,l+b*w+start*dx,dx,dy,size,height,result);
                start+=size+1;
            }
            // 补上分界线处未被两边占用的候选。
            if(trials>1){
                boolean[] blocked=new boolean[heat.length];
                for(int p:result) block(blocked,w,h,p);
                List<Integer> rest=new ArrayList<>();
                for(int p=0;p<heat.length;p++) if(heat[p]>0&&!blocked[p]) rest.add(p);
                rest.sort(Comparator.comparingInt(p->-heat[p]));
                for(int p:rest) if(!blocked[p]){result.add(p);block(blocked,w,h,p);}
            }
            long total=0;
            for(int p:result) total+=heat[p];
            if(total>peak || total==peak&&result.size()<best.size()){peak=total;best=result;}
        }
        best.sort(Comparator.comparingInt(p->heat[p]));
        long spare=peak/20;
        int skip=0;
        // 只舍弃不足平均收益一半的边角机位，均匀热区保持满铺。
        while(skip<best.size()&&heat[best.get(skip)]<=spare &&
            2L*heat[best.get(skip)]*best.size()<peak) spare-=heat[best.get(skip++)];
        Collections.reverse(best);
        return best.subList(0,best.size()-skip);
    }

    private static void block(boolean[] taken,int w,int h,int p){
        for(int y=Math.max(0,p/w-1);y<=Math.min(h-1,p/w+1);y++)
            for(int x=Math.max(0,p%w-1);x<=Math.min(w-1,p%w+1);x++) taken[y*w+x]=true;
    }

    private static void strip(int[] heat,int base,int dx,int dy,int width,int height,List<Integer> result){
        int n=1<<width,full=n-1;
        long[] prev=new long[n],next=new long[n];
        int[] best=new int[n],parent=new int[height*n];
        Arrays.fill(prev,-1);prev[0]=0;
        for(int y=0;y<height;y++){
            for(int m=0;m<n;m++) best[m]=m;
            // 子集最大值表：按本排的禁用列直接查找最好的上一排。
            for(int bit=1;bit<n;bit<<=1) for(int m=0;m<n;m++) if((m&bit)!=0){
                if(prev[best[m^bit]]>prev[best[m]]) best[m]=best[m^bit];
            }
            Arrays.fill(next,-1);
            int available=0;
            for(int x=0;x<width;x++) if(heat[base+y*dy+x*dx]>0) available|=1<<x;
            for(int m=available;;m=(m-1)&available){
                if((m&(m<<1))!=0) continue;
                int from=best[full&~(m|(m<<1)|(m>>1))];
                long value=prev[from];
                for(int bits=m;bits!=0;bits&=bits-1){
                    int p=base+y*dy+Integer.numberOfTrailingZeros(bits)*dx;
                    value+=((long)heat[p]<<16)-1;
                }
                next[m]=value;parent[y*n+m]=from;
                if(m==0) break;
            }
            long[] tmp=prev;prev=next;next=tmp;
        }
        int mask=0;
        for(int m=1;m<n;m++) if(prev[m]>prev[mask]) mask=m;
        for(int y=height-1;y>=0;y--){
            for(int bits=mask;bits!=0;bits&=bits-1)
                result.add(base+y*dy+Integer.numberOfTrailingZeros(bits)*dx);
            mask=parent[y*n+mask];
        }
    }
}
