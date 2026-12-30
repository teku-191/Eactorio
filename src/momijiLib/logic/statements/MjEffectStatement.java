/* 作者: teku191, deepseek-flash */
package momijiLib.logic.statements;

import arc.math.Mathf;
import arc.scene.ui.Button;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Nullable;
import arc.util.Tmp;
import mindustry.core.World;
import mindustry.logic.LAssembler;
import mindustry.logic.LCategory;
import mindustry.logic.LExecutor;
import mindustry.logic.LExecutor.LInstruction;
import mindustry.logic.LVar;
import mindustry.logic.LogicFx;
import mindustry.logic.LogicFx.EffectEntry;
import mindustry.ui.Styles;
import momijiLib.logic.EffectSpawn;
import momijiLib.logic.MomijiCategories;
import momijiLib.logic.MomijiDirection;
import momijiLib.logic.MomijiPattern;
import momijiLib.logic.MomijiStatement;

/**
 * {@code mjeffect effect count x:y shape size height arc:offset aimX:aimY direction color effectSize data result}
 *
 * <p>{@code mjbullet} 的特效版本: 一帧内生成任意数量的特效. 特效来自原版的 {@link LogicFx} 列表,
 * 面板会按特效支持的能力显示额外选项:</p>
 * <ul>
 *   <li>特效支持颜色 ({@code color}) → 显示颜色输入框和取色器;</li>
 *   <li>特效支持尺寸 ({@code size}) → 显示"特效大小";</li>
 *   <li>特效支持朝向 ({@code rotate}) → 显示朝向选择与目标点 (与 {@code mjbullet} 一致);</li>
 *   <li>特效需要附加数据 ({@code data}) → 显示数据输入框.</li>
 * </ul>
 *
 * <p>分布与 {@code mjbullet} 共用 {@link MomijiPattern}, 因此同样支持圆/方/环/线段六种模式.</p>
 */
public class MjEffectStatement extends MomijiStatement{
    /** 单条指令一次最多生成的特效数. */
    public static int maxCount = 500;

    //参数顺序即写入顺序, 共 13 个, 加上关键字是 14 个 token
    public String effect = "warn", count = "1", x = "x", y = "y";
    public int shape = MomijiPattern.CIRCLE;
    public String dist = "4", height = "0", arc = "360", offset = "0", aimX = "-1", aimY = "-1";
    public String direction = "out";
    public String color = "%ffffffff", effectSize = "2", data = "null";
    /** 输出: 本次生成的记录组成的组 (可以用 size/read 读取). */
    public String result = "result";

    public MjEffectStatement(){}

    public MjEffectStatement(String[] tokens){
        if(tokens.length > 1 && tokens[1] != null) effect = tokens[1];
        if(tokens.length > 2 && tokens[2] != null) count = tokens[2];

        //第 3 个参数是 "x:y" 合并写法 -> 新格式; 否则按旧格式 (x、y 分开) 解析
        String posToken = tokens.length > 3 ? tokens[3] : null;

        if(posToken != null && posToken.indexOf(':') >= 0){
            String[] pos = posToken.split(":", 2);
            x = pos[0].isEmpty() ? "x" : pos[0];
            y = pos.length > 1 && !pos[1].isEmpty() ? pos[1] : "y";

            if(tokens.length > 4 && tokens[4] != null) shape = MomijiPattern.indexOf(tokens[4], MomijiPattern.CIRCLE);
            if(tokens.length > 5 && tokens[5] != null) dist = tokens[5];

            //tokens[6] 是 "弧角:偏移" -> 之前没有 height 的布局; 否则 tokens[6] 是 height
            int base = 6;
            String maybeHeight = tokens.length > 6 ? tokens[6] : null;

            if(maybeHeight != null && maybeHeight.indexOf(':') < 0 && !maybeHeight.isEmpty()){
                height = maybeHeight;
                base = 7;
            }

            String packedArc = tokens.length > base ? tokens[base] : null;
            if(packedArc != null && packedArc.indexOf(':') >= 0){
                String[] parts = packedArc.split(":", 2);
                arc = parts[0].isEmpty() ? "360" : parts[0];
                offset = parts.length > 1 && !parts[1].isEmpty() ? parts[1] : "0";
            }

            String packedAim = tokens.length > base + 1 ? tokens[base + 1] : null;
            if(packedAim != null && packedAim.indexOf(':') >= 0){
                String[] parts = packedAim.split(":", 2);
                aimX = parts[0].isEmpty() ? "-1" : parts[0];
                aimY = parts.length > 1 && !parts[1].isEmpty() ? parts[1] : "-1";
            }

            if(tokens.length > base + 2 && tokens[base + 2] != null) direction = tokens[base + 2];
            if(tokens.length > base + 3 && tokens[base + 3] != null) color = tokens[base + 3];
            if(tokens.length > base + 4 && tokens[base + 4] != null) effectSize = tokens[base + 4];
            if(tokens.length > base + 5 && tokens[base + 5] != null) data = tokens[base + 5];

            //可选尾部: 输出组变量名 (只在带 height 的新格式里存在)
            int resultIndex = base + 6;
            if(base == 7 && resultIndex < tokens.length && isVarName(tokens[resultIndex])) result = tokens[resultIndex];
            return;
        }

        // ---- 旧格式: x、y 分开 ----
        if(tokens.length > 3 && tokens[3] != null) x = tokens[3];
        if(tokens.length > 4 && tokens[4] != null) y = tokens[4];
        if(tokens.length > 5 && tokens[5] != null) shape = MomijiPattern.indexOf(tokens[5], MomijiPattern.CIRCLE);
        if(tokens.length > 6 && tokens[6] != null) dist = tokens[6];

        String packed = tokens.length > 7 ? tokens[7] : null;
        if(packed != null && packed.indexOf(':') >= 0){
            String[] parts = packed.split(":", 2);
            arc = parts[0].isEmpty() ? "360" : parts[0];
            offset = parts.length > 1 && !parts[1].isEmpty() ? parts[1] : "0";
        }else if(packed != null && !packed.isEmpty()){
            //容错: 只写了弧角没写偏移
            arc = packed;
        }

        if(tokens.length > 8 && tokens[8] != null) aimX = tokens[8];
        if(tokens.length > 9 && tokens[9] != null) aimY = tokens[9];
        if(tokens.length > 10 && tokens[10] != null) direction = tokens[10];
        if(tokens.length > 11 && tokens[11] != null) color = tokens[11];
        if(tokens.length > 12 && tokens[12] != null) effectSize = tokens[12];
        if(tokens.length > 13 && tokens[13] != null) data = tokens[13];
    }

    @Override
    public String key(){
        return "mjeffect";
    }

    @Override
    public boolean privileged(){
        return true;
    }

    @Override
    public LCategory category(){
        return MomijiCategories.world;
    }

    @Override
    public void build(Table table){
        table.clearChildren();

        EffectEntry entry = LogicFx.get(effect);

        table.add(label()).padLeft(3f);
        table.button(b -> {
            b.label(() -> bundle(effect)).growX().wrap().labelAlign(Align.center);
            b.clicked(() -> mindustry.Vars.ui.effects.show(e -> {
                effect = e.name;
                build(table);
            }));
        }, Styles.logict, () -> {}).size(160f, 40f).margin(4f).pad(4f).color(table.color).colspan(2);
        table.row();

        fields(table, "count", count, s -> count = s);
        fields(table, "x", x, s -> x = s);
        fields(table, "y", y, s -> y = s);
        table.row();

        table.table(t -> t.button(b -> {
            b.label(() -> localize("shape." + MomijiPattern.names[shape]));
            b.clicked(() -> showSelect(b, MomijiPattern.names, MomijiPattern.names[shape], o -> {
                shape = MomijiPattern.indexOf(o, MomijiPattern.CIRCLE);
                rebuild(table);
            }));
        }, Styles.logict, () -> {}).size(150f, 40f).pad(4f).color(table.color));

        //只显示当前分布用得上的参数
        switch(shape){
            case MomijiPattern.SQUARE -> {
                fields(table, "size", dist, s -> dist = s);
                fields(table, "height", height, s -> height = s);
                fields(table, "offset", offset, s -> offset = s);
            }
            case MomijiPattern.LINE, MomijiPattern.RAND_LINE -> {
                fields(table, "size", dist, s -> dist = s);
                fields(table, "offset", offset, s -> offset = s);
            }
            default -> {
                fields(table, "size", dist, s -> dist = s);
                fields(table, "arc", arc, s -> arc = s);
                fields(table, "offset", offset, s -> offset = s);
            }
        }
        table.row();

        if(entry != null && entry.rotate){
            table.table(t -> {
                Button btn = new Button(Styles.logict);
                btn.label(() -> MomijiDirection.label(direction)).growX();
                btn.clicked(() -> directionPicker(btn, direction, s -> {
                    boolean wasAuto = "auto".equals(direction);
                    direction = s;
                    //只在"是否需要目标点"变化时重建, 避免自定义角输入时输入框被销毁
                    if(wasAuto != "auto".equals(direction)){
                        rebuild(table);
                    }
                }));
                t.add(btn).size(150f, 40f).pad(4f);
            });

            //目标点只在 auto 朝向时才有意义
            if("auto".equals(direction)){
                fields(table, "aimX", aimX, s -> aimX = s);
                fields(table, "aimY", aimY, s -> aimY = s);
            }
        }

        if(entry != null && entry.color){
            fields(table, "color", color, s -> color = s).width(120f);
            col(table, color, res -> {
                color = "%" + res.toString().substring(0, res.a >= 1f ? 6 : 8);
                build(table);
            });
            table.row();
        }

        if(entry != null && entry.size){
            fields(table, "effectSize", effectSize, s -> effectSize = s);
            table.row();
        }

        if(entry != null && entry.data != null){
            fields(table, "data", data, s -> data = s);
            table.row();
        }

        fields(table, "output", result, s -> result = s);
    }

    @Override
    public void write(StringBuilder builder){
        builder.append(key());
        token(builder, effect);
        token(builder, count);
        token(builder, pack2(x, y));
        token(builder, MomijiPattern.names[shape]);
        token(builder, dist);
        token(builder, height);
        token(builder, arcToken(arc, offset));
        token(builder, pack2(aimX, aimY));
        token(builder, direction);
        token(builder, color);
        token(builder, effectSize);
        token(builder, data);
        token(builder, result);
    }

    @Override
    public LInstruction build(LAssembler builder){
        EffectEntry entry = LogicFx.get(effect);

        int dir = MomijiDirection.indexOf(direction);
        LVar angleVar = dir == MomijiDirection.CUSTOM ? builder.var(direction) : null;

        return new MjEffectI(entry,
        builder.var(count), builder.var(x), builder.var(y), builder.var(dist), builder.var(height), builder.var(arc), builder.var(offset),
        builder.var(aimX), builder.var(aimY), builder.var(color), builder.var(effectSize), builder.var(data), builder.var(result),
        shape, dir, angleVar);
    }

    public static class MjEffectI implements LInstruction{
        public @Nullable EffectEntry type;
        public @Nullable LVar count, x, y, dist, height, arc, offset, aimX, aimY, color, effectSize, data;
        /** 输出组: 每次生成的记录 (坐标/朝向). */
        public @Nullable LVar result;
        public int shape, direction;
        public @Nullable LVar angleVar;

        private final float[] pos = new float[2];
        private final Seq<EffectSpawn> results = new Seq<>();

        public MjEffectI(){}

        public MjEffectI(@Nullable EffectEntry type, LVar count, LVar x, LVar y, LVar dist, LVar height, LVar arc, LVar offset,
                         LVar aimX, LVar aimY, LVar color, LVar effectSize, LVar data, LVar result,
                         int shape, int direction, @Nullable LVar angleVar){
            this.type = type;
            this.count = count;
            this.x = x;
            this.y = y;
            this.dist = dist;
            this.height = height;
            this.arc = arc;
            this.offset = offset;
            this.aimX = aimX;
            this.aimY = aimY;
            this.color = color;
            this.effectSize = effectSize;
            this.data = data;
            this.result = result;
            this.shape = shape;
            this.direction = direction;
            this.angleVar = angleVar;
        }

        @Override
        public void run(LExecutor exec){
            results.clear();

            if(type != null){
                int amount = Mathf.clamp(Math.abs(count.numi()), 0, maxCount);

                if(amount > 0){
                    float cx = World.unconv(x.numf()), cy = World.unconv(y.numf());
                    float radius = Mathf.clamp(Math.abs(World.unconv(dist.numf())), 0f, 16000f);
                    float rectHeight = Mathf.clamp(Math.abs(World.unconv(height.numf())), 0f, 16000f);
                    float arcDeg = Mathf.clamp(Math.abs(arc.numf()), 0f, 360f);
                    float offsetDeg = offset.numf();

                    //-1 是"未设置"; 输入框被清空时是 null, 也不能当成目标 (0,0)
                    boolean hasAim = !(aimX.numf() == -1f && aimY.numf() == -1f)
                        && !(aimX.isobj && aimX.objval == null && aimY.isobj && aimY.objval == null);
                    float aimWX = hasAim ? World.unconv(aimX.numf()) : -1f;
                    float aimWY = hasAim ? World.unconv(aimY.numf()) : -1f;

                    float sizeVal = Mathf.clamp(Math.abs(effectSize.numf()), 0f, 1000f);
                    double col = color.num();
                    Object dataVal = data.obj();

                    for(int i = 0; i < amount; i++){
                        MomijiPattern.position(shape, i, amount, cx, cy, radius, rectHeight, arcDeg, offsetDeg, pos);

                        //支持朝向的特效读旋转角; 否则第三个参数是尺寸 (与原版 effect 指令一致)
                        float third = type.rotate
                            ? MomijiDirection.rotation(direction, angleVar, pos[0], pos[1], cx, cy, hasAim, aimWX, aimWY)
                            : Math.min(sizeVal, 1000f);

                        type.effect.at(pos[0], pos[1], third, Tmp.c1.fromDouble(col), dataVal);

                        //特效不是实体, 只能记录这次生成的坐标/朝向供逻辑读取
                        results.add(new EffectSpawn(pos[0], pos[1], third, i, type.effect.lifetime));
                    }
                }
            }

            //输出组: 和 query 一样, 每次执行都会清空重填
            if(result != null) result.setobj(results);
        }
    }
}
