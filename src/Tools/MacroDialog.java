package Tools;

import arc.Core;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Strings;
import mindustry.game.Schematic;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.SchematicsDialog.SchematicImage;
import mindustry.world.Block;
import Tools.DragMacros.Mode;
import mindustry.world.meta.BuildVisibility;

import static mindustry.Vars.*;

public class MacroDialog extends BaseDialog {
    private final Table blocks = new Table(), details = new Table();
    private Block selected;
    private Seq<Schematic> order;

    private static String key(Block b){
        return "ovulam-macro-" + b.name;
    }

    private static String id(Schematic s){
        return s.file == null ? "name:" + s.name() : "file:" + s.file.absolutePath();
    }

    static Seq<Schematic> bindings(Block b){
        if(!Core.settings.has(key(b))){
            String a = "宏:" + b.name, c = "宏:" + b.localizedName;
            return schematics.all().select(s -> s.labels.contains(a) || s.labels.contains(c));
        }
        Seq<Schematic> result = new Seq<>();
        for(String path : Core.settings.getString(key(b)).split("\n")){
            if(path.isEmpty()) continue;
            Schematic match = schematics.all().find(s -> id(s).equals(path));
            if(match != null) result.addUnique(match);
        }
        return result;
    }

    private final boolean dragOnly;

    public MacroDialog(){
        this(false);
    }

    public MacroDialog(boolean dragOnly){
        super(dragOnly ? "连续放置" : "蓝图宏");
        this.dragOnly = dragOnly;
        addCloseButton();
        selected = control.input.block;
        if(dragOnly && !DragMacros.supports(selected)) selected = mindustry.content.Blocks.copperWall;
        cont.table(left -> {
            left.field("", this::filter).growX().height(48).get().setMessageText("搜索建筑 / 内部名");
            left.row();
            left.pane(blocks.top().left()).scrollX(false).grow();
        }).width(250).growY();
        cont.image().color(Pal.accent).width(2).growY().pad(12);
        cont.add(details.top()).grow();
        filter("");
        refresh();
    }

    private void filter(String query){
        blocks.clearChildren();
        for(Block b : content.blocks()){
            if(dragOnly && !DragMacros.supports(b)) continue;
            if(!b.placeablePlayer || b.buildVisibility == BuildVisibility.hidden) continue;
            if(!Strings.stripColors(b.localizedName).contains(query) && !b.name.contains(query)) continue;
            blocks.button(b.localizedName, new arc.scene.style.TextureRegionDrawable(b.uiIcon), Styles.flatTogglet, 32f, () -> {
                selected = b;
                refresh();
            }).checked(button -> selected == b).height(50).growX().row();
        }
        if(blocks.getChildren().size == 0) blocks.add("[lightgray]没有匹配的建筑");
    }

    private void save(){
        Core.settings.put(key(selected), order.map(MacroDialog::id).toString("\n"));
        refresh();
    }

    private void refresh(){
        details.clearChildren();
        if(selected == null){
            details.add("[lightgray]请从左侧选择建筑").grow();
            return;
        }
        if(dragOnly){
            details.add(selected.localizedName, Pal.accent).padBottom(12).row();
            dragControls(details);
            return;
        }
        order = bindings(selected);
        details.table(header -> {
            header.image(selected.uiIcon).size(40).padRight(10);
            header.add(selected.localizedName, Pal.accent).left().growX();
            if(DragMacros.supports(selected)) header.button("连续放置", Icon.settings, this::dragSettings).height(48).padRight(6);
            header.button("添加蓝图", Icon.add, this::pick).height(48);
        }).growX().row();
        details.add("蓝图宏 · 未拖拽时按 Shift 依次切换，最后回到原建筑。修改自动保存。").color(arc.graphics.Color.lightGray)
            .wrap().growX().left().padTop(12).padBottom(12).row();
        details.pane(list -> {
            list.top();
            if(order.isEmpty()) list.add("[lightgray]暂无绑定，点击「添加蓝图」开始").padTop(40);
            for(int i = 0; i < order.size; i++){
                int index = i;
                Schematic s = order.get(i);
                list.table(Styles.black6, row -> {
                    row.add(String.valueOf(index + 1), Pal.accent).width(36);
                    row.add(new SchematicImage(s)).size(76);
                    row.add(s.name() + "\n[lightgray]" + s.width + " × " + s.height).ellipsis(true).growX().left().pad(10);
                    row.button(Icon.upOpen, Styles.clearNonei, () -> {
                        order.swap(index, index - 1);
                        save();
                    }).size(44).disabled(index == 0);
                    row.button(Icon.downOpen, Styles.clearNonei, () -> {
                        order.swap(index, index + 1);
                        save();
                    }).size(44).disabled(index + 1 == order.size);
                    row.button(Icon.cancel, Styles.clearNonei, () -> {
                        order.remove(index);
                        save();
                    }).size(44).tooltip("解除绑定，保留蓝图");
                }).growX().padBottom(5).row();
            }
        }).scrollX(false).grow().row();
        details.table(footer -> {
            footer.add((Core.settings.has(key(selected)) ? "自定义顺序" : "按宏标签") + " · " + order.size + " 张").growX().left();
            footer.button("恢复标签绑定", Icon.refresh, () -> ui.showConfirm("恢复标签绑定",
                "清除该建筑的自定义顺序，重新读取宏标签？", () -> {
                    Core.settings.remove(key(selected));
                    refresh();
                })).height(44).disabled(!Core.settings.has(key(selected)));
        }).growX().padTop(8);
    }

    private void dragSettings(){
        BaseDialog dialog = new BaseDialog("连续放置 · " + selected.localizedName);
        dialog.addCloseButton();
        dragControls(dialog.cont);
        dialog.show();
    }

    private void dragControls(Table parent){
        parent.add("每次拖拽从原版直线开始，按 Shift 依次切换，最后回到直线。")
            .wrap().width(520).padBottom(14).row();
        Table rows = new Table().top();
        parent.pane(rows).scrollX(false).width(540).height(300).row();
        parent.button("恢复默认顺序并全部启用", Icon.refresh, () -> {
            Core.settings.remove(DragMacros.key(selected));
            dragRows(rows);
        }).height(46).padTop(10);
        dragRows(rows);
    }

    private void dragRows(Table rows){
        rows.clearChildren();
        Seq<Mode> active = DragMacros.enabled(selected);
        Seq<Mode> all = active.copy();
        for(Mode m : Mode.values()) if(m.supports(selected)) all.addUnique(m);
        Runnable save = () -> {
            DragMacros.save(selected, active);
            dragRows(rows);
        };
        for(Mode m : all){
            int i = active.indexOf(m, true);
            rows.table(Styles.black6, row -> {
                row.add(i < 0 ? "[gray]已停用" : "[accent]第 " + (i + 1) + " 次").width(86);
                row.add(m.title(selected)).left().growX();
                row.button(Icon.upOpen, Styles.clearNonei, () -> {
                    active.swap(i, i - 1);
                    save.run();
                }).size(42).disabled(i <= 0);
                row.button(Icon.downOpen, Styles.clearNonei, () -> {
                    active.swap(i, i + 1);
                    save.run();
                }).size(42).disabled(i < 0 || i + 1 >= active.size);
                row.button(i < 0 ? "启用" : "停用", () -> {
                    if(i < 0) active.add(m);
                    else active.remove(i);
                    save.run();
                }).size(82, 46).pad(6);
            }).growX().padBottom(6).row();
        }
    }

    private void pick(){
        BaseDialog dialog = new BaseDialog("添加蓝图 · " + selected.localizedName);
        dialog.addCloseButton();
        Table grid = new Table().top();
        dialog.cont.field("", q -> populate(grid, dialog, q)).height(48).growX().get().setMessageText("搜索蓝图名称");
        dialog.cont.row();
        dialog.cont.pane(grid).scrollX(false).grow();
        populate(grid, dialog, "");
        dialog.show();
    }

    private void populate(Table grid, BaseDialog dialog, String query){
        grid.clearChildren();
        int count = 0;
        int columns = Math.max(1, (int)((Core.graphics.getWidth() / arc.scene.ui.layout.Scl.scl() - 100) / 186));
        for(Schematic s : schematics.all()){
            if(order.contains(s, true) || !Strings.stripColors(s.name()).contains(query)) continue;
            grid.button(button -> {
                button.add(new SchematicImage(s)).size(126).row();
                button.add(s.name()).width(150).ellipsis(true).row();
                button.add("[lightgray]" + s.width + " × " + s.height);
            }, Styles.flatt, () -> {
                order.add(s);
                save();
                dialog.hide();
            }).size(176, 196).pad(4);
            if(++count % columns == 0) grid.row();
        }
        if(count == 0) grid.add("[lightgray]没有匹配的未绑定蓝图").pad(30);
    }
}
