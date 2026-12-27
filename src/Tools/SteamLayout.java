package Tools;

import arc.struct.Seq;
import mindustry.content.Liquids;
import mindustry.entities.units.BuildPlan;
import mindustry.world.Block;
import mindustry.world.Tile;

import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;

final class SteamLayout {
    // 单元左下角为原点，依次为发电机、培养机、四台机械泵。
    private static final int[][] vertical = {{1,2},{0,0},{0,3},{0,2},{2,1},{2,0}};
    private static final int[][] horizontal = {{2,0},{0,1},{2,2},{3,2},{0,0},{1,0}};

    interface Space {
        boolean free(int x, int y, Block block);
    }

    static boolean free(int x, int y, Block block){
        for(int i=0;i<block.size;i++) for(int j=0;j<block.size;j++){
            Tile tile = world.tile(x+i,y+j);
            if(tile == null || tile.build != null) return false;
            if(block == mechanicalPump && tile.floor().liquidDrop != Liquids.water) return false;
        }
        return control.input.validPlace(x,y,block,0);
    }

    static boolean generate(Seq<BuildPlan> plans, int x, int y, int tx, int ty,
                            boolean across, int limit, Space space){
        int w=across?4:3, h=across?3:4;
        int cols=(Math.abs(tx-x)+1)/w, rows=(Math.abs(ty-y)+1)/h;
        int[][] offsets=across?horizontal:vertical;
        Block[] parts={steamGenerator,cultivator,mechanicalPump,mechanicalPump,mechanicalPump,mechanicalPump};
        // 从起点向鼠标铺设，反向拖拽只改变单元顺序。
        for(int row=0;row<rows;row++){
            int bottom=ty<y?y+1-(row+1)*h:y+row*h;
            units: for(int col=0;col<cols;col++){
                int left=tx<x?x+1-(col+1)*w:x+col*w;
                for(int i=parts.length-1;i>=0;i--){
                    if(!space.free(left+offsets[i][0],bottom+offsets[i][1],parts[i])) continue units;
                }
                if(plans.size+parts.length>limit){
                    plans.clear();
                    return false;
                }
                for(int i=0;i<parts.length;i++){
                    BuildPlan plan=new BuildPlan(left+offsets[i][0],bottom+offsets[i][1],0,parts[i]);
                    plan.animScale=1f;
                    plans.add(plan);
                }
            }
        }
        return true;
    }
}
