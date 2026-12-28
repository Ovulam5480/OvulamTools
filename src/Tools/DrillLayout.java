package Tools;

import arc.math.geom.Point2;
import arc.struct.Seq;
import mindustry.content.Blocks;
import mindustry.entities.units.BuildPlan;
import mindustry.type.Item;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.production.Drill;

import java.util.*;
import static mindustry.Vars.*;

final class DrillLayout {
    // 6×6 周期中的 2×2 左下角。孔位在两轴均为 2 (mod 3) 的格子。
    private static final int[][] anchors = {{2,4},{0},{3},{1,5},{3},{0}};
    record Mine(int x, int y, Item item, int count, boolean overlay){}
    private static final class Group {
        final ArrayList<Mine> mines = new ArrayList<>();
        int score;
        boolean overlay;
        void add(Mine m){
            mines.add(m);
            score += m.count;
            overlay |= m.overlay;
        }
    }

    // 与 Drill.countOre 的优先级一致，先决定真实产物，再应用两格门槛。
    static Mine dominant(int x, int y, Item[] drops, int overlays){
        Item best = null;
        int count = 0;
        boolean overlay = false;
        for(Item item : drops){
            if(item == null || item == best) continue;
            int n = 0, mask = 0;
            for(int i = 0; i < drops.length; i++) if(drops[i] == item){
                n++;
                mask |= 1 << i;
            }
            if(best == null || (best.lowPriority != item.lowPriority ? !item.lowPriority :
                n > count || n == count && item.id > best.id)){
                best = item;
                count = n;
                overlay = (mask & overlays) != 0;
            }
        }
        return count < 2 ? null : new Mine(x, y, best, count, overlay);
    }

    static boolean generate(Seq<BuildPlan> plans, Block block, int x, int y, int tx, int ty,
                            boolean horizontal, int limit){
        Drill drill = (Drill)block;
        int left = Math.min(x, tx), bottom = Math.min(y, ty);
        int w = Math.abs(tx - x) + 2, h = Math.abs(ty - y) + 2;
        if((long)w * h > limit * 6L) return false;
        Mine[] candidates = new Mine[w * h];
        Item[] drops = new Item[4];
        for(int j = 0; j < h - 1; j++) for(int i = 0; i < w - 1; i++){
            int ax = left + i, ay = bottom + j, overlays = 0;
            for(int k = 0; k < 4; k++){
                Tile t = world.tile(ax + k % 2, ay + k / 2);
                drops[k] = drill.canMine(t) ? drill.getDrop(t) : null;
                if(drops[k] != null && t.overlay() != Blocks.air && t.overlay().itemDrop != null) overlays |= 1 << k;
            }
            Mine m = dominant(i, j, drops, overlays);
            if(m != null && free(ax, ay, drill)) candidates[i + j * w] = m;
        }
        return arrange(plans, block, candidates, left, bottom, w, h, tx >= x, ty >= y, horizontal,
            limit, (i,j) -> free(left + i, bottom + j, Blocks.itemBridge));
    }

    static boolean free(int x, int y, Block block){
        Tile t = world.tile(x, y);
        return t != null && t.build == null && control.input.validPlace(x, y, block, 0, null, true);
    }

    interface Space {
        boolean free(int x, int y);
        default boolean node(int x,int y){ return free(x,y); }
    }

    static boolean arrange(Seq<BuildPlan> plans, Block drill, Mine[] candidates, int left, int bottom,
                           int w, int h, boolean right, boolean up, boolean horizontal, int limit, Space space){
        Group best = null;
        int holeX = 0, holeY = 0;
        // 此模板的水平和垂直镜像均等价于平移。交换两轴再枚举全部相位。
        for(int swap = 0; swap < 2; swap++){
            int width = swap == 0 ? w : h, height = swap == 0 ? h : w;
            for(int oy = 0; oy < 6; oy++) for(int ox = 0; ox < 6; ox++){
                Map<Item,Group> groups = new LinkedHashMap<>();
                for(int j = 0; j < height - 1; j++) for(int a : anchors[(j + oy) % 6]){
                    for(int i = (a + 6 - ox) % 6; i < width - 1; i += 6){
                        Mine m = candidates[swap == 0 ? i + w*j : j + w*i];
                        if(m != null) groups.computeIfAbsent(m.item, k -> new Group()).add(m);
                    }
                }
                for(Group g : groups.values()){
                    if(best == null || (g.overlay != best.overlay ? g.overlay : g.score > best.score)){
                        best = g;
                        holeX = (8 - (swap == 0 ? ox : oy)) % 3;
                        holeY = (8 - (swap == 0 ? oy : ox)) % 3;
                    }
                }
            }
        }
        if(best == null) return true;
        if(best.mines.size() > limit) return false;
        for(Mine m : best.mines) add(plans, left + m.x, bottom + m.y, drill, null);
        if(drill == Blocks.waterExtractor){
            return WaterLayout.route(plans, left, bottom, w, h, right, up, horizontal, holeX, holeY, limit, space);
        }

        // 从鼠标侧开始生成无环连接，只保留钻头旁的孔位及其通往出口的路径。
        int dx = right ? 3 : -3, dy = up ? 3 : -3;
        if(holeX >= w || holeY >= h) return true;
        int lastX = right ? holeX + (w - 1 - holeX) / 3 * 3 : holeX;
        int lastY = up ? holeY + (h - 1 - holeY) / 3 * 3 : holeY;
        int[] next = new int[w*h];
        Arrays.fill(next, -1);
        int root = -1, nearest = Integer.MAX_VALUE;
        for(int j = lastY; j >= 0 && j < h; j -= dy) for(int i = lastX; i >= 0 && i < w; i -= dx){
            if(!space.free(i,j)) continue;
            next[i + w*j] = -2;
            int distance = Math.abs(lastX-i) + Math.abs(lastY-j);
            if(distance < nearest){
                nearest = distance;
                root = i + w*j;
            }
        }
        if(root < 0) return true;
        next[root] = root;
        for(int j = lastY; j >= 0 && j < h; j -= dy) for(int i = lastX; i >= 0 && i < w; i -= dx){
            int p = i + w*j;
            if(next[p] != -2) continue;
            int a = i == lastX ? -1 : p + dx, b = j == lastY ? -1 : p + dy*w;
            if(!horizontal){ int temp = a; a = b; b = temp; }
            next[p] = a >= 0 && next[a] >= 0 ? a : b >= 0 && next[b] >= 0 ? b : -1;
        }
        boolean[] used = new boolean[w*h];
        for(Mine m : best.mines){
            for(int k = 0; k < 8; k++){
                int i = m.x + (k < 4 ? k % 2 : k < 6 ? -1 : 2);
                int j = m.y + (k >= 4 ? k % 2 : k < 2 ? -1 : 2);
                if(i < 0 || j < 0 || i >= w || j >= h) continue;
                int p = i + j*w;
                if(next[p] < 0) continue;
                while(!used[p]){
                    used[p] = true;
                    p = next[p];
                }
            }
        }
        // 图示外侧汇流排。末桥没有输出时无法直接接收钻头，故把终点放在阵列外一格。
        int outX = right ? w : -1, outY = up ? h : -1;
        int edge = horizontal ? outX - lastX : outY - lastY;
        boolean trunk = used[root] && nearest == 0;
        int span = 0;
        for(int p = 0; p < used.length; p++) if(used[p]){
            int distance = horizontal ? Math.abs(lastY - p/w) : Math.abs(lastX - p%w);
            span = Math.max(span, distance);
        }
        for(int t = 0; trunk && t <= span; t += 3){
            trunk = space.free(horizontal ? outX : lastX - dx*(t/3), horizontal ? lastY - dy*(t/3) : outY);
        }
        for(int p = 0; p < used.length; p++) if(used[p]){
            if(plans.size == limit){ plans.clear(); return false; }
            int q = next[p];
            Point2 link = q == p ? null : new Point2(q%w - p%w, q/w - p/w);
            if(trunk && (horizontal ? p%w == lastX : p/w == lastY)){
                link = horizontal ? new Point2(edge,0) : new Point2(0,edge);
            }
            add(plans, left + p%w, bottom + p/w, Blocks.itemBridge, link);
        }
        for(int t = span; trunk && t >= 0; t -= 3){
            if(plans.size == limit){ plans.clear(); return false; }
            add(plans, left + (horizontal ? outX : lastX - dx*(t/3)),
                bottom + (horizontal ? lastY - dy*(t/3) : outY), Blocks.itemBridge,
                t == 0 ? null : horizontal ? new Point2(0,dy) : new Point2(dx,0));
        }
        return true;
    }

    private static void add(Seq<BuildPlan> plans, int x, int y, Block block, Point2 config){
        BuildPlan plan = new BuildPlan(x,y,0,block,config);
        plan.animScale = 1f;
        plans.add(plan);
    }
}
