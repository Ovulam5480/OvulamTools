package Tools;

import arc.struct.Seq;
import mindustry.entities.units.BuildPlan;
import mindustry.world.Block;
import mindustry.world.Tile;

import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;

/** Three corner tanks connected along two outer sides of the selected rectangle. */
final class TankLayout {
    static boolean generate(Seq<BuildPlan> plans,Block selected,int x,int y,int tx,int ty,
                            boolean horizontal,int limit){
        int left=Math.min(x,tx),right=Math.max(x,tx),bottom=Math.min(y,ty),top=Math.max(y,ty);
        int size=selected.size;
        int gapX=right-left+1-2*size, gapY=top-bottom+1-2*size;
        if(gapX<1||gapY<1)return true;
        if(3L+gapX+gapY>limit)return false;

        // 先让储罐占满矩形的三个角。锚点按 Block.iterateTaken 换算。
        int low=(size-1)/2, high=size/2;
        int sx=x<tx?left+low:right-high, sy=y<ty?bottom+low:top-high;
        int ex=x<tx?right-high:left+low, ey=y<ty?top-high:bottom+low;
        int cx=horizontal?ex:sx, cy=horizontal?sy:ey;
        if(!free(sx,sy,selected)||!free(cx,cy,selected)||!free(ex,ey,selected))return true;

        Block junction=selected==reinforcedLiquidContainer||selected==reinforcedLiquidTank
            ? reinforcedLiquidJunction : liquidJunction;
        int edgeX=horizontal?tx:x, edgeY=horizontal?y:ty;
        Seq<BuildPlan> result=new Seq<>();
        add(result,sx,sy,selected);
        add(result,cx,cy,selected);
        add(result,ex,ey,selected);
        // 两条边各跳过首尾储罐占用的 size 格，只补齐中间的空格。
        for(int px=left+size;px<=right-size;px++){
            if(!free(px,edgeY,junction))return true;
            add(result,px,edgeY,junction);
        }
        for(int py=bottom+size;py<=top-size;py++){
            if(!free(edgeX,py,junction))return true;
            add(result,edgeX,py,junction);
        }
        plans.addAll(result);
        return true;
    }
    private static boolean free(int x,int y,Block block){
        int minOffset=(block.size-1)/2;
        for(int i=0;i<block.size;i++)for(int j=0;j<block.size;j++){
            int tx=x+i-minOffset,ty=y+j-minOffset;
            Tile tile=world.tile(tx,ty);
            if(tile==null||tile.build!=null)return false;
            if(control!=null&&control.input instanceof mindustry.input.DesktopInput input){
                for(BuildPlan plan:input.linePlans)if(overlaps(plan,tx,ty,1))return false;
                for(BuildPlan plan:input.selectPlans)if(overlaps(plan,tx,ty,1))return false;
            }
        }
        return control==null||control.input==null||control.input.validPlace(x,y,block,0,null,true);
    }

    private static boolean overlaps(BuildPlan p,int x,int y,int size){
        if(p.breaking)return false;
        return overlaps(p.x,p.y,p.block.size,x,y,size);
    }

    private static boolean overlaps(int ax,int ay,int as,int bx,int by,int bs){
        int aMin=(as-1)/2,aMax=as-1-aMin,bMin=(bs-1)/2,bMax=bs-1-bMin;
        return ax-aMin<=bx+bMax&&bx-bMin<=ax+aMax&&
            ay-aMin<=by+bMax&&by-bMin<=ay+aMax;
    }

    private static void add(Seq<BuildPlan> plans,int x,int y,Block block){
        BuildPlan plan=new BuildPlan(x,y,0,block);
        plan.animScale=1f;
        plans.add(plan);
    }
}
