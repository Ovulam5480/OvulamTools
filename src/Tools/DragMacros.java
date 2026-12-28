package Tools;

import arc.Core;
import arc.Events;
import arc.input.KeyCode;
import arc.math.geom.Point2;
import arc.struct.Seq;
import mindustry.content.Blocks;
import mindustry.core.World;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType.Trigger;
import mindustry.input.Binding;
import mindustry.input.DesktopInput;
import mindustry.input.PlaceMode;
import mindustry.world.Block;
import mindustry.world.blocks.defense.Wall;

import static mindustry.Vars.*;

/** 仅在本次拖拽中接管计划内容，提交和合法性判断交给 DesktopInput。 */
final class DragMacros {
    private static final int limit = 2048;
    enum Mode {
        line("原版直线"), fill("矩形填充"), border("矩形边框"),
        checker("交错密铺（隔一格）"), sparse("交错疏铺（隔三格）"),
        horizontalEnd("带桥 · 横向收尾"), verticalEnd("带桥 · 纵向收尾"),
        routerHorizontal("双元件＋路由器 · 横向收尾"), routerVertical("双元件＋路由器 · 纵向收尾"),
        drillHorizontal("钻阵 · 横向优先"), drillVertical("钻阵 · 纵向优先"),
        largeDry("钻阵 · 直接开采"), largeWet("钻阵 · 水冷开采"),
        waterH("横向 · ≥100%"), waterV("纵向 · ≥100%"),
        bestWaterH("横向 · 最高效率"), bestWaterV("纵向 · 最高效率"),
        nodeLine("鼠标侧长边直线"), pumpLine("机械泵 · 短边汇流"),
        shore("强化泵 · 岸边双管"), shoreTank("强化泵 · 容器双管"),
        curved("墙壁粉碎机 · 曲墙集运"), bore("等离子 · 曲墙集运"), gas("等离子 · 供氢集运"),
        thermal("热能发电 · 节材布局"), tankH("储罐 · 横向优先"), tankV("储罐 · 纵向优先"),
        steamHorizontal("蒸汽单元 · 横向 4×3"), steamVertical("蒸汽单元 · 纵向 3×4");
        final String title;
        Mode(String title){ this.title = title; }
        String title(Block b){
            if(b == Blocks.junction && (this == routerHorizontal || this == routerVertical)){
                return this == routerHorizontal ? "双交叉器＋反向溢流门 · 横向收尾" : "双交叉器＋反向溢流门 · 纵向收尾";
            }
            return title;
        }
        boolean supports(Block b){
            if(b == null) return false;
            if(this == steamHorizontal || this == steamVertical)
                return b == Blocks.steamGenerator || b == Blocks.cultivator;
            if(b == Blocks.duo) return this == checker || this == sparse;
            if(b == Blocks.battery || b == Blocks.solarPanel || b == Blocks.mender) return this == fill;
            if(this == tankH || this == tankV) return b != null && (b == Blocks.liquidContainer ||
                b == Blocks.liquidTank || b == Blocks.reinforcedLiquidContainer || b == Blocks.reinforcedLiquidTank);
            if(this == thermal) return b != null && b == Blocks.thermalGenerator;
            if(this == curved) return b != null && b == Blocks.cliffCrusher;
            if(this == bore || this == gas) return b != null && b == Blocks.plasmaBore;
            if(this == shoreTank) return b != null && b == Blocks.reinforcedPump;
            if(this == shore) return b != null && (b == Blocks.reinforcedPump || b == Blocks.reinforcedConduit);
            if(this == nodeLine) return b != null && (b == Blocks.powerNode || b == Blocks.beamNode);
            if(this == pumpLine) return b != null && (b == Blocks.conduit || b == Blocks.mechanicalPump);
            if(this == waterH || this == waterV || this == bestWaterH || this == bestWaterV)
                return b != null && b == Blocks.waterExtractor;
            if(this == largeDry || this == largeWet) return b == Blocks.laserDrill || b == Blocks.blastDrill;
            if(this == drillHorizontal || this == drillVertical){
                return b != null && (b == Blocks.mechanicalDrill || b == Blocks.pneumaticDrill);
            }
            if(this == routerHorizontal || this == routerVertical){
                return b != null && (b == Blocks.invertedSorter || b == Blocks.overflowGate ||
                    b == Blocks.underflowGate || b == Blocks.junction);
            }
            if(this == horizontalEnd || this == verticalEnd) return b != null && b == Blocks.itemBridge;
            if(b != null && (b == Blocks.conveyor || b == Blocks.duct)){
                return this == fill || this == checker || this == sparse;
            }
            return b instanceof Wall && this != line && (b.size == 1 || this == fill || this == border);
        }
    }

    static boolean supports(Block b){
        return Mode.fill.supports(b) || Mode.checker.supports(b) || Mode.horizontalEnd.supports(b) || Mode.routerHorizontal.supports(b)
            || Mode.largeDry.supports(b) || Mode.drillHorizontal.supports(b) || Mode.waterH.supports(b) || Mode.nodeLine.supports(b)
            || Mode.pumpLine.supports(b) || Mode.shore.supports(b) || Mode.curved.supports(b) || Mode.bore.supports(b)
            || Mode.thermal.supports(b) || Mode.tankH.supports(b) || Mode.steamHorizontal.supports(b);
    }

    static String key(Block b){ return "ovulam-drag-order-" + b.name; }

    static Seq<Mode> enabled(Block b){
        Seq<Mode> result = new Seq<>();
        if(!Core.settings.has(key(b))){
            for(Mode m : Mode.values()) if(m.supports(b)) result.add(m);
        }else{
            for(String name : Core.settings.getString(key(b)).split(",")){
                for(Mode m : Mode.values()) if(m.name().equals(name) && m.supports(b)) result.addUnique(m);
            }
        }
        return result;
    }

    static void save(Block b, Seq<Mode> order){
        Core.settings.put(key(b), order.map(Mode::name).toString(","));
    }

    static Mode next(Block b, Mode current){
        Seq<Mode> order = enabled(b);
        int index = order.indexOf(current, true) + 1;
        return index < order.size ? order.get(index) : Mode.line;
    }

    private Mode mode = Mode.line;
    private Block block;
    private int startX, startY, endX, endY, lastRotation;
    private boolean handledTap, overflow;
    private BuildPlan first;
    private boolean emptyDrill;

    DragMacros(){
        Events.run(Trigger.update, () -> {
            handledTap = false;
            update(true);
        });
        // 按下鼠标的第一帧才会得到起点，旋转或斜线键也可能重建计划。
        Events.run(Trigger.preDraw, () -> update(false));
    }

    private void update(boolean before){
        boolean blocked = state.isGame() && PlacementMacros.blocked(PlacementMacros.disableDrag);
        if(blocked && mode != Mode.line && control.input instanceof DesktopInput active &&
            active.mode == PlaceMode.placing && active.block == block){
            // 规则在拖拽中改变时，撤回宏预览并让原版重新生成放置线。
            if(first != null && active.linePlans.any() && active.linePlans.first() == first){
                active.linePlans.clear();
            }
            active.lastLineX = Integer.MIN_VALUE;
        }
        if(!state.isGame() || blocked || !(control.input instanceof DesktopInput in) ||
            in.mode != PlaceMode.placing || !supports(in.block)){
            block = null;
            emptyDrill = false;
            mode = Mode.line;
            first = null;
            overflow = false;
            return;
        }
        if(block != in.block || startX != in.selectX || startY != in.selectY){
            block = in.block;
            emptyDrill = false;
            startX = in.selectX;
            startY = in.selectY;
            mode = Mode.line;
            first = null;
            overflow = false;
        }
        if(!handledTap && (Core.input.keyTap(KeyCode.shiftLeft) || Core.input.keyTap(KeyCode.shiftRight)) &&
            !Core.input.keyDown(Binding.pan) && !Core.scene.hasKeyboard() && !Core.scene.hasDialog() &&
            !ui.chatfrag.shown() && ui.hudfrag.shown() && !in.locked()){
            handledTap = true;
            Mode next = next(block, mode);
            if(next == mode) return;
            mode = next;
            emptyDrill = false;
            first = null;
            overflow = false;
            ui.showInfoToast("放置宏 · " + mode.title(block), 0.8f);
            // 使原版即使在光标未移动时也重新生成直线。
            if(mode == Mode.line) in.lastLineX = Integer.MIN_VALUE;
        }
        if(mode == Mode.line) return;

        // 与 InputHandler.tileX/tileY 相同，偶数尺寸建筑需减去半格偏移。
        int x = before ? World.toTile(Core.input.mouseWorld(Core.input.mouseX(), 0).x - block.offset) : in.lastLineX;
        int y = before ? World.toTile(Core.input.mouseWorld(0, Core.input.mouseY()).y - block.offset) : in.lastLineY;
        in.lastLineX = x;
        in.lastLineY = y;
        if(x == endX && y == endY && lastRotation == in.rotation && (overflow || emptyDrill ? in.linePlans.isEmpty() :
            first != null && in.linePlans.any() && first == in.linePlans.first())) return;
        endX = x;
        endY = y;
        lastRotation = in.rotation;
        boolean wasOver = overflow;
        overflow = !generate(in.linePlans, block, mode, startX, startY, x, y, in.rotation);
        emptyDrill = !overflow && in.linePlans.isEmpty();
        first = in.linePlans.isEmpty() ? null : in.linePlans.first();
        if(overflow && !wasOver) ui.showInfoToast("超过 " + limit + " 个建筑，请缩小范围", 1.5f);
    }

    // 前段不含折点，末段含折点和鼠标终点，保证每格只有一个计划。
    private static void bridgeSegment(Seq<BuildPlan> plans, Block block, int x, int y,
                                      int tx, int ty, boolean last){
        int dx = Integer.compare(tx, x), dy = Integer.compare(ty, y);
        int length = Math.abs(tx - x) + Math.abs(ty - y);
        for(int i = 0; i < length + (last ? 1 : 0); i++){
            int distance = Math.min(4, length - i);
            Point2 link = distance > 0
                ? new Point2(dx * distance, dy * distance) : null;
            BuildPlan plan = new BuildPlan(x + i * dx, y + i * dy, 0, block, link);
            plan.animScale = 1f;
            plans.add(plan);
        }
    }

    private static void bridgeCorner(Seq<BuildPlan> plans, Block block, int cx, int cy, int tx, int ty){
        int incoming = plans.size;
        int dx = Integer.compare(tx, cx), dy = Integer.compare(ty, cy);
        int remaining = Math.abs(tx - cx) + Math.abs(ty - cy);
        // 距折点 d 格的入桥，先沿出段方向走 4-d 格，再由中继接回出段。
        for(int d = Math.min(3, incoming); d > 0; d--){
            BuildPlan from = plans.get(incoming - d);
            int step = Math.min(4 - d, remaining);
            from.config = new Point2(dx * step, dy * step);
            BuildPlan relay = new BuildPlan(from.x + dx * step, from.y + dy * step,
                0, block, new Point2(cx - from.x, cy - from.y));
            relay.animScale = 1f;
            plans.add(relay);
        }
    }

    private static void pipePart(Seq<BuildPlan> plans, int x, int y, Block part, int direction){
        BuildPlan plan = new BuildPlan(x, y, direction, part);
        plan.animScale = 1f;
        plans.add(plan);
    }

    static boolean generate(Seq<BuildPlan> plans, Block block, Mode mode,
                            int x, int y, int tx, int ty, int rotation){
        plans.clear();
        if(mode == Mode.largeDry || mode == Mode.largeWet)
            return LargeDrillLayout.generate(plans,block,x,y,tx,ty,mode == Mode.largeWet,limit);
        if(mode == Mode.steamHorizontal || mode == Mode.steamVertical)
            return SteamLayout.generate(plans,x,y,tx,ty,mode == Mode.steamHorizontal,limit,SteamLayout::free);
        if(mode == Mode.tankH || mode == Mode.tankV)
            return TankLayout.generate(plans,block,x,y,tx,ty,mode==Mode.tankH,limit);
        if(mode == Mode.thermal) return ThermalLayout.generate(plans,x,y,tx,ty,limit);
        if(mode == Mode.curved || mode == Mode.bore || mode == Mode.gas)
            return CurvedLayout.generate(plans,x,y,tx,ty,limit,mode!=Mode.curved,mode==Mode.gas);
        if(mode == Mode.shore || mode == Mode.shoreTank)
            return ShoreLayout.generate(plans, block, x, y, tx, ty, limit, mode == Mode.shoreTank);
        if(mode == Mode.pumpLine){
            int width = Math.abs(tx - x), height = Math.abs(ty - y);
            int length = Math.max(width, height), span = Math.min(width, height);
            if(length == 0){
                pipePart(plans, x, y, block, rotation);
                return true;
            }
            if(length + 2 * span + 1 > limit) return false;
            boolean horizontal = width >= height;
            int dx = Integer.compare(tx, x), dy = Integer.compare(ty, y);
            int lx = horizontal ? dx : 0, ly = horizontal ? 0 : dy;
            int sx = dx - lx, sy = dy - ly;
            int rx = dx > 0 ? 0 : 2, ry = dy > 0 ? 1 : 3;
            for(int i = 0; i <= span; i++){
                pipePart(plans, x + sx*i, y + sy*i, Blocks.mechanicalPump, 0);
            }
            // 集水管不含折点，折点由长边生成，出口方向与长边一致。
            for(int i = 0; i < span; i++){
                pipePart(plans, x + lx + sx*i, y + ly + sy*i, Blocks.conduit, horizontal ? ry : rx);
            }
            for(int i = 1; i <= length; i++){
                pipePart(plans, x + sx*span + lx*i, y + sy*span + ly*i, Blocks.conduit, horizontal ? rx : ry);
            }
            return true;
        }
        if(mode == Mode.nodeLine){
            // 将起点投影到鼠标所在的长边，复用逐格填充逻辑。
            if(Math.abs(tx - x) >= Math.abs(ty - y)) y = ty;
            else x = tx;
        }
        if(mode == Mode.waterH || mode == Mode.waterV || mode == Mode.bestWaterH || mode == Mode.bestWaterV){
            return WaterLayout.generate(plans, x, y, tx, ty, mode == Mode.waterH || mode == Mode.bestWaterH,
                mode == Mode.bestWaterH || mode == Mode.bestWaterV, limit);
        }
        if(mode == Mode.drillHorizontal || mode == Mode.drillVertical){
            return DrillLayout.generate(plans, block, x, y, tx, ty, mode == Mode.drillHorizontal, limit);
        }
        if(mode == Mode.routerHorizontal || mode == Mode.routerVertical){
            int width = Math.abs(tx - x), height = Math.abs(ty - y);
            if(width + height + 1 > limit) return false;
            boolean horizontal = mode == Mode.routerHorizontal;
            int dx = Integer.compare(tx, x), dy = Integer.compare(ty, y);
            // 直通元件在真正转弯时以折点为中继基准，向两侧每三格放一个。
            boolean fixedCorner = width > 0 && height > 0 &&
                (block == Blocks.junction || block == Blocks.invertedSorter);
            Block relay = block == Blocks.junction ? Blocks.underflowGate : Blocks.router;
            int relayIndex = fixedCorner ? (horizontal ? height : width) : 2;
            for(int i = 0; i <= width + height; i++){
                int sx = horizontal ? Math.max(0, i - height) : Math.min(i, width);
                Block part = (i - relayIndex) % 3 == 0 ? relay : block;
                BuildPlan plan = new BuildPlan(x + dx * sx, y + dy * (i - sx), rotation, part, part.nextConfig());
                plan.animScale = 1f;
                plans.add(plan);
            }
            return true;
        }
        if(mode == Mode.horizontalEnd || mode == Mode.verticalEnd){
            if(Math.abs(tx - x) + Math.abs(ty - y) + 1 > limit) return false;
            boolean horizontal = mode == Mode.horizontalEnd;
            int cx = horizontal ? x : tx, cy = horizontal ? ty : y;
            if(cx == tx && cy == ty){
                bridgeSegment(plans, block, x, y, tx, ty, true);
            }else{
                bridgeSegment(plans, block, x, y, cx, cy, false);
                bridgeCorner(plans, block, cx, cy, tx, ty);
                if(plans.size + Math.abs(tx - cx) + Math.abs(ty - cy) + 1 > limit){
                    plans.clear();
                    return false;
                }
                bridgeSegment(plans, block, cx, cy, tx, ty, true);
            }
            return true;
        }
        int size = block.size;
        int cols = Math.abs(tx - x) / size + 1, rows = Math.abs(ty - y) / size + 1;
        int dx = tx < x ? -size : size, dy = ty < y ? -size : size;
        long count = (long)cols * rows;
        if(mode == Mode.checker) count = (count + 1) / 2;
        // 首行从第 3 格开始，次行从第 1 格开始。窄选区仍允许空行。
        if(mode == Mode.sparse) count = (long)((rows + 1) / 2) * ((cols + 1) / 4)
            + (long)(rows / 2) * ((cols + 3) / 4);
        if(mode == Mode.border) count -= (long)Math.max(0, cols - 2) * Math.max(0, rows - 2);
        if(count > limit) return false;
        for(int row = 0; row < rows; row++){
            boolean edges = mode == Mode.border && row > 0 && row < rows - 1;
            int step = edges ? Math.max(1, cols - 1) : 1;
            int offset = 0;
            if(mode == Mode.checker){
                offset = row % 2;
                step = 2;
            }else if(mode == Mode.sparse){
                offset = row % 2 == 0 ? 2 : 0;
                step = 4;
            }
            for(int col = offset; col < cols; col += step){
                BuildPlan plan = new BuildPlan(x + col * dx, y + row * dy, rotation, block, block.nextConfig());
                plan.animScale = 1f;
                plans.add(plan);
            }
        }
        return true;
    }
}
