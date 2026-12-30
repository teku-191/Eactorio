/* 作者: teku191, deepseek-flash */
package momijiLib.logic;

import arc.Core;
import arc.func.Cons;
import arc.scene.ui.Button;
import arc.scene.ui.Tooltip;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.logic.LCategory;
import mindustry.logic.LStatement;
import mindustry.ui.Styles;
import mindustry.world.Block;

/**
 * 模组自定义逻辑语句的基类.
 *
 * <p>原版的语句是通过 {@code @RegisterStatement} 注解在编译期生成 {@code LogicIO} 的,
 * 模组无法使用注解处理器, 因此这里改用运行期的
 * {@link mindustry.logic.LAssembler#customParsers} + 手写 {@link #write(StringBuilder)} 配合:</p>
 * <ul>
 *   <li>读取: {@code LParser} 在 {@code LogicIO.read} 返回 null 后回退到 customParsers;</li>
 *   <li>写入: 必须自己重写 {@link #write(StringBuilder)}, 否则生成的 {@code LogicIO.write}
 *       不认识自定义类, 会静默写出空行, 导致保存后指令丢失.</li>
 * </ul>
 */
public abstract class MomijiStatement extends LStatement{

    /** 解析用的关键字 (语句第一个 token), 例如 {@code mjget}. */
    public abstract String key();

    /** 用于本地化与提示的键, 同时作为 {@code instruction.<key>} 的查找名. */
    @Override
    public String statementKey(){
        return key();
    }

    @Override
    public String localizedName(){
        return Core.bundle.get("instruction." + key(), name());
    }

    @Override
    public LCategory category(){
        return MomijiCategories.general;
    }

    /** 分栏/取值用的本地化键, 前缀 {@code momiji.logic.}. */
    protected static String localize(String key){
        return Core.bundle.get("momiji.logic." + key, key);
    }

    @Override
    public String name(){
        return key();
    }

    /** 语句内部显示用的名字 (带本地化回退). */
    protected String label(){
        return Core.bundle.get("instruction." + key(), key());
    }

    /** 写一个 token, 空值统一写成 {@code null}, 避免行内出现两个连续空格. */
    protected void token(StringBuilder builder, String value){
        builder.append(' ').append(value == null || value.isEmpty() ? "null" : value);
    }

    /** 把弧角和偏移合成一个 token (例如 {@code 180:90}), 空值用默认值. */
    protected static String arcToken(String arc, String offset){
        String a = arc == null || arc.isEmpty() || arc.equals("null") ? "360" : arc;
        String o = offset == null || offset.isEmpty() || offset.equals("null") ? "0" : offset;
        return a + ":" + o;
    }

    /** 把两个值合成一个 token (例如坐标 {@code 100:50}), 省一个 token. */
    protected static String pack2(String a, String b){
        String left = a == null || a.isEmpty() ? "null" : a;
        String right = b == null || b.isEmpty() ? "null" : b;
        return left + ":" + right;
    }

    /** 判断一个 token 是否像合法的变量名 (用于可选尾部参数, 避免把旧存档里的残留 token 当成变量). */
    protected static boolean isVarName(@Nullable String value){
        if(value == null || value.isEmpty()) return false;

        char first = value.charAt(0);
        if(!(Character.isLetter(first) || first == '_')) return false;

        for(int i = 1; i < value.length(); i++){
            char c = value.charAt(i);
            if(!(Character.isLetterOrDigit(c) || c == '_')) return false;
        }
        return true;
    }

    /** 供子类复用: 把任意对象转成字符串, null 视为空串. */
    protected static String raw(@arc.util.Nullable Object value){
        return value == null ? "" : value.toString();
    }

    /** 延迟一帧重建语句界面, 避免在按钮回调里直接销毁正在显示的选择面板. */
    protected void rebuild(Table table){
        Core.app.post(() -> {
            if(table.parent != null) build(table);
        });
    }

    /** 属性选择按钮: 两级面板 —— 先按方块类型分组, 再选该类型下的属性;
     * 选中后把带引号的属性名写回 {@code mjget}/{@code mjset} 的 {@code prop} 字段.
     *
     * @param field 语句里的属性输入框; 选中后同步刷新它的文本, 否则界面看起来"没填进去"
     */
    protected void propPicker(Table table, arc.scene.ui.TextField field, Cons<String> setter){
        table.button(b -> {
            b.image(Icon.pencilSmall);
            b.clicked(() -> showSelectTable(b, (t, hide) -> showTypeList(t, hide, field, setter)));
        }, Styles.logict, () -> {}).size(40f).padLeft(-1f).color(table.color);
    }

    /** 第一级: 方块类型列表 (外加"全部属性"). */
    private void showTypeList(Table t, Runnable hide, arc.scene.ui.TextField field, Cons<String> setter){
        t.clearChildren();
        t.defaults().size(260f, 40f).left();

        entry(t, localize("picker.all"), null).clicked(() -> showNameList(t, hide, field, setter, null));

        for(Class<?> type : MomijiProps.types()){
            if(MomijiProps.namesFor(type).isEmpty()) continue;
            //整类名作为悬停提示, 方便区分同名类
            entry(t, typeName(type), type.getName()).clicked(() -> showNameList(t, hide, field, setter, type));
        }
    }

    /** 第二级: 某个方块类型的属性列表; {@code type} 为 null 时列出全部属性. */
    private void showNameList(Table t, Runnable hide, arc.scene.ui.TextField field, Cons<String> setter, @Nullable Class<?> type){
        t.clearChildren();
        t.defaults().size(260f, 40f).left();

        entry(t, localize("picker.back"), null).clicked(() -> showTypeList(t, hide, field, setter));

        Seq<String> names = type == null ? MomijiProps.allNames() : MomijiProps.namesFor(type);

        if(names.isEmpty()){
            t.add("@none.found").left().row();
            return;
        }

        for(String name : names){
            String value = "\"" + name + "\"";
            String desc = Core.bundle.get("momiji.prop." + name + ".desc", "");

            entry(t, propName(name), desc).clicked(() -> {
                setter.get(value);
                field.setText(value);
                hide.run();
            });
        }
    }

    /** 往面板里加一行按钮 (左对齐), 有说明就挂悬停提示. */
    private Button entry(Table t, String text, @Nullable String desc){
        Button btn = new Button(Styles.flatt);
        btn.add(text).left();
        t.add(btn).size(260f, 40f).left().row();

        if(desc != null && !desc.isEmpty()){
            btn.addListener(new Tooltip(tip -> tip.background(Styles.black8).margin(4f)
            .add("[lightgray]" + desc).style(Styles.outlineLabel).wrap().width(320f)));
        }

        return btn;
    }

    /**
     * 朝向选择面板: 4 个预设 + 自定义角度/变量输入框.
     * 输入实时写回, 回车或点面板外面关闭都不会丢值.
     */
    protected void directionPicker(Button button, String current, Cons<String> setter){
        directionPicker(button, current, setter, false);
    }

    /**
     * 朝向选择面板.
     *
     * @param allowNone 是否提供"不变"选项 (派生语句用: 保持来源朝向)
     */
    protected void directionPicker(Button button, String current, Cons<String> setter, boolean allowNone){
        showSelectTable(button, (t, hide) -> {
            t.defaults().size(130f, 40f).pad(2f);

            int shown = 0;

            for(int i = 0; i < MomijiDirection.names.length; i++){
                String key = MomijiDirection.names[i];
                if(!allowNone && key.equals("none")) continue;

                Button btn = new Button(Styles.logict);
                btn.add(MomijiDirection.label(key));
                btn.clicked(() -> {
                    setter.get(key);
                    hide.run();
                });
                t.add(btn).size(130f, 40f).pad(2f);

                if(++shown % 2 == 0) t.row();
            }

            t.row();
            t.add(Core.bundle.get("momiji.logic.dir.custom", "custom")).padRight(6f);

            arc.scene.ui.TextField field = t.field(MomijiDirection.isPreset(current) ? "0" : current,
                s -> setter.get(MomijiDirection.sanitize(s))).size(120f, 40f).padRight(2f).get();

            field.keyDown(arc.input.KeyCode.enter, () -> {
                setter.get(MomijiDirection.sanitize(field.getText()));
                hide.run();
            });
        });
    }

    /** 属性的显示名 (未汉化时回退到原名). */
    private static String propName(String name){
        return Core.bundle.get("momiji.prop." + name, name);
    }

    /** 方块类型的显示名: 优先用 {@code momiji.type.<类名>} 的本地化文本, 没有就用类名. */
    private static String typeName(Class<?> type){
        return Core.bundle.get("momiji.type." + type.getSimpleName(), type.getSimpleName());
    }
}
