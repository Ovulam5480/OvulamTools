package Tools;

import arc.Core;
import arc.Events;
import arc.input.KeyCode;
import arc.struct.Seq;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType.Trigger;
import mindustry.game.Schematic;
import mindustry.input.Binding;
import mindustry.input.DesktopInput;
import mindustry.input.PlaceMode;
import mindustry.world.Block;

import static mindustry.Vars.*;

/** 原版蓝图标签「宏:conveyor」或「宏:传送带」，按蓝图库顺序切换。 */
final class PlacementMacros {
    static final String disableSchematics = "在禁用蓝图的地图中禁用蓝图宏";
    static final String disableDrag = "在禁用蓝图的地图中禁用连续放置宏";

    static boolean blocked(String setting){
        return !state.rules.schematicsAllowed && Core.settings.getBool(setting, true);
    }

    private Block source;
    private Schematic current;
    private BuildPlan first;

    PlacementMacros(){
        new DragMacros();
        // Trigger.update 早于 Control，等桌面输入处理完本帧的 Shift 再切换。
        Events.run(Trigger.uiDrawBegin, this::update);
    }

    private void reset(){
        source = null;
        current = null;
        first = null;
    }

    private void update(){
        if(!state.isGame() || !(control.input instanceof DesktopInput in)){
            reset();
            return;
        }
        if(blocked(disableSchematics)){
            if(first != null && in.selectPlans.any() && in.selectPlans.first() == first){
                in.selectPlans.clear();
                if(in.block == null) in.block = source;
            }
            reset();
            return;
        }

        // 移动、翻转和旋转保留计划对象，取消或另选蓝图会替换它。
        if(source != null && (in.block != null || in.selectPlans.isEmpty() || in.selectPlans.first() != first)){
            reset();
        }
        if(source == null && (in.block == null || in.selectPlans.any())) return;
        if(!ui.hudfrag.shown() || ui.chatfrag.shown() || ui.minimapfrag.shown() ||
            Core.scene.hasKeyboard() || Core.scene.hasDialog() || in.locked() ||
            (in.mode != null && in.mode != PlaceMode.none) || in.schemX != -1 ||
            Core.input.keyDown(Binding.select) || Core.input.keyRelease(Binding.select) ||
            Core.input.keyDown(Binding.breakBlock) || Core.input.keyRelease(Binding.breakBlock)) return;

        // 鼠标控制镜头时，Shift 留给原版镜头加速。
        if(Core.input.keyDown(Binding.pan)) return;
        boolean tap = Core.input.keyTap(KeyCode.shiftLeft) || Core.input.keyTap(KeyCode.shiftRight);
        KeyCode command = Binding.commandMode.value.key;
        if(source != null && (command == KeyCode.shiftLeft || command == KeyCode.shiftRight) &&
            Core.input.keyDown(command)) in.commandMode = false;
        if(!tap) return;

        Block block = source == null ? in.block : source;
        Seq<Schematic> choices = MacroDialog.bindings(block);
        int start = current == null ? 0 : choices.indexOf(current, true) + 1;
        for(int i = start; i < choices.size; i++){
            Schematic next = choices.get(i);
            in.useSchematic(next);
            in.lastSchematic = null;
            // 让原版按当前地图和解锁状态过滤，跳过没有可用建筑的蓝图。
            if(in.selectPlans.isEmpty()) continue;
            source = block;
            current = next;
            first = in.selectPlans.first();
            return;
        }
        if(source != null){
            in.selectPlans.clear();
            reset();
        }
        in.block = block;
    }
}
