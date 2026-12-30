/* 作者: teku191, deepseek-flash */
package momijiLib.logic.statements;

import arc.math.Mathf;
import arc.scene.ui.Button;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Nullable;
import mindustry.core.World;
import mindustry.entities.bullet.BulletType;
import mindustry.game.Team;
import mindustry.gen.Bullet;
import mindustry.logic.LAssembler;
import mindustry.logic.LCategory;
import mindustry.logic.LExecutor;
import mindustry.logic.LExecutor.LInstruction;
import mindustry.logic.LVar;
import mindustry.type.Item;
import mindustry.type.Liquid;
import mindustry.type.UnitType;
import mindustry.ui.Styles;
import mindustry.world.blocks.defense.turrets.*;
import momijiLib.logic.MomijiCategories;
import momijiLib.logic.MomijiDirection;
import momijiLib.logic.MomijiPattern;
import momijiLib.logic.MomijiStatement;

/**
 * {@code mjbullet from index count x:y shape size height arc:offset aimX:aimY direction team lifeScl velocityScl result}
 *
 * <p>原版 {@code spawnBullet} 的批量版本: 一条指令在一帧内生成任意数量的子弹,
 * 支持多种分布与朝向控制. 需要世界处理器 (特权指令).</p>
 *
 * <ul>
 *   <li>{@code from} + {@code index}: 与原版一致 —— 单位类型 + 武器序号, 或炮塔 + 弹药/冷却液,
 *       也可以直接给一个 {@link BulletType};</li>
 *   <li>{@code count}: 生成数量 (上限 {@link #maxCount});</li>
 *   <li>{@code x}/{@code y}: 分布中心, 格坐标;</li>
 *   <li>{@code shape}: {@code circle} 圆内随机 / {@code square} 矩形内随机 / {@code randring} 随机环形 /
 *       {@code ring} 环形等距 / {@code line} 线段等距 / {@code randline} 线段随机;</li>
 *   <li>{@code size}: 圆/环半径、矩形宽、线段长度, 单位都是格;</li>
 *   <li>{@code height}: 矩形高; 小于等于 0 时按正方形处理;</li>
 *   <li>{@code arc:offset}: 弧角与朝向偏移 (环形)、线段角度 (线段)、旋转角 (矩形);</li>
 *   <li>{@code aimX}/{@code aimY}: {@code auto} 朝向的目标点, 格坐标, 都为 -1 时视为未设置;</li>
 *   <li>{@code direction}: 预设或自定义角度/变量, 见 {@link MomijiDirection};</li>
 *   <li>{@code team}: 子弹队伍, {@code null} 表示跟随处理器队伍;</li>
 *   <li>{@code lifeScl}/{@code velocityScl}: 存在时间 / 速度倍率.</li>
 * </ul>
 */
public class MjBulletStatement extends MomijiStatement{
    /** 单条指令一次最多生成的子弹数, 防止误写数字把游戏卡死. */
    public static int maxCount = 1000;

    //参数顺序即写入顺序, 共 14 个, 加上关键字是 15 个 token (上限 15)
    public String from = "@dagger", index = "0", count = "1", x = "x", y = "y";
    public int shape = MomijiPattern.CIRCLE;
    public String size = "4", height = "0", arc = "360", offset = "0", aimX = "-1", aimY = "-1";
    /** 预设关键字 (in/out/random/auto) 或角度数字/变量. */
    public String direction = "out";
    public String team = "null", lifeScl = "1", velocityScl = "1";
    /** 输出: 本次生成的子弹组成的组 (可以用 size/read 读取). */
    public String result = "result";

    public MjBulletStatement(){}

    public MjBulletStatement(String[] tokens){
        //LParser 传入的是定长 16 的数组且不带 token 数量, 因此按固定参数个数读取
        if(tokens.length > 1 && tokens[1] != null) from = tokens[1];
        if(tokens.length > 2 && tokens[2] != null) index = tokens[2];
        if(tokens.length > 3 && tokens[3] != null) count = tokens[3];

        //第 4 个参数是 "x:y" 合并写法 -> 新格式; 否则按旧格式 (x、y 分开) 解析
        String posToken = tokens.length > 4 ? tokens[4] : null;

        if(posToken != null && posToken.indexOf(':') >= 0){
            String[] pos = posToken.split(":", 2);
            x = pos[0].isEmpty() ? "x" : pos[0];
            y = pos.length > 1 && !pos[1].isEmpty() ? pos[1] : "y";

            if(tokens.length > 5 && tokens[5] != null) shape = MomijiPattern.indexOf(tokens[5], MomijiPattern.CIRCLE);
            if(tokens.length > 6 && tokens[6] != null) size = tokens[6];

            //tokens[7] 是 "弧角:偏移" -> 之前没有 height 的布局; 否则 tokens[7] 是 height
            int base = 7;
            String maybeHeight = tokens.length > 7 ? tokens[7] : null;

            if(maybeHeight != null && maybeHeight.indexOf(':') < 0 && !maybeHeight.isEmpty()){
                height = maybeHeight;
                base = 8;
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
            if(tokens.length > base + 3 && tokens[base + 3] != null) team = tokens[base + 3];
            if(tokens.length > base + 4 && tokens[base + 4] != null) lifeScl = tokens[base + 4];
            if(tokens.length > base + 5 && tokens[base + 5] != null) velocityScl = tokens[base + 5];

            //可选尾部: 输出组变量名 (旧存档没有这一项, 用名字校验避免误读残留 token)
            int resultIndex = base + 6;
            if(resultIndex < tokens.length && isVarName(tokens[resultIndex])) result = tokens[resultIndex];
            return;
        }

        // ---- 旧格式: x、y 分开 ----
        if(tokens.length > 4 && tokens[4] != null) x = tokens[4];
        if(tokens.length > 5 && tokens[5] != null) y = tokens[5];
        if(tokens.length > 6 && tokens[6] != null) shape = MomijiPattern.indexOf(tokens[6], MomijiPattern.CIRCLE);
        if(tokens.length > 7 && tokens[7] != null) size = tokens[7];

        //tokens[8] 是 "弧角:偏移" 的合并写法; 更老的存档里是分开的两个数, 这里做兼容
        String packed = tokens.length > 8 ? tokens[8] : null;
        boolean newLayout = packed != null && packed.indexOf(':') >= 0;

        if(newLayout){
            String[] parts = packed.split(":", 2);
            arc = parts[0].isEmpty() ? "360" : parts[0];
            offset = parts.length > 1 && !parts[1].isEmpty() ? parts[1] : "0";

            if(tokens.length > 9 && tokens[9] != null) aimX = tokens[9];
            if(tokens.length > 10 && tokens[10] != null) aimY = tokens[10];
            if(tokens.length > 11 && tokens[11] != null) direction = tokens[11];
            if(tokens.length > 12 && tokens[12] != null) team = tokens[12];
            if(tokens.length > 13 && tokens[13] != null) lifeScl = tokens[13];
            if(tokens.length > 14 && tokens[14] != null) velocityScl = tokens[14];
        }else{
            //更老的格式: arc / offset 各占一个 token, 且没有 velocityScl
            if(packed != null && !packed.isEmpty()) arc = packed;
            if(tokens.length > 9 && tokens[9] != null) offset = tokens[9];
            if(tokens.length > 10 && tokens[10] != null) aimX = tokens[10];
            if(tokens.length > 11 && tokens[11] != null) aimY = tokens[11];
            if(tokens.length > 12 && tokens[12] != null) direction = tokens[12];
            if(tokens.length > 13 && tokens[13] != null) team = tokens[13];
            if(tokens.length > 14 && tokens[14] != null) lifeScl = tokens[14];
        }
    }

    @Override
    public String key(){
        return "mjbullet";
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

        table.add(label()).padLeft(3f);
        fields(table, "from", from, s -> from = s);
        fields(table, "index", index, s -> index = s);
        table.row();

        fields(table, "count", count, s -> count = s);
        fields(table, "x", x, s -> x = s);
        fields(table, "y", y, s -> y = s);
        table.row();

        //分布按钮: 切换后重建界面, 只显示当前分布用得上的参数
        table.table(t -> t.button(b -> {
            b.label(() -> localize("shape." + MomijiPattern.names[shape]));
            b.clicked(() -> showSelect(b, MomijiPattern.names, MomijiPattern.names[shape], o -> {
                shape = MomijiPattern.indexOf(o, MomijiPattern.CIRCLE);
                rebuild(table);
            }));
        }, Styles.logict, () -> {}).size(150f, 40f).pad(4f).color(table.color));

        switch(shape){
            case MomijiPattern.SQUARE -> {
                //矩形: 宽、高、旋转角
                fields(table, "size", size, s -> size = s);
                fields(table, "height", height, s -> height = s);
                fields(table, "offset", offset, s -> offset = s);
            }
            case MomijiPattern.LINE, MomijiPattern.RAND_LINE -> {
                //线段: 长度、角度
                fields(table, "size", size, s -> size = s);
                fields(table, "offset", offset, s -> offset = s);
            }
            default -> {
                //圆/环: 半径、弧角、朝向偏移
                fields(table, "size", size, s -> size = s);
                fields(table, "arc", arc, s -> arc = s);
                fields(table, "offset", offset, s -> offset = s);
            }
        }
        table.row();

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

        fields(table, "team", team, s -> team = s);
        fields(table, "lifeScl", lifeScl, s -> lifeScl = s);
        fields(table, "velocityScl", velocityScl, s -> velocityScl = s);
        fields(table, "output", result, s -> result = s);
    }

    @Override
    public void write(StringBuilder builder){
        builder.append(key());
        token(builder, from);
        token(builder, index);
        token(builder, count);
        token(builder, pack2(x, y));
        token(builder, MomijiPattern.names[shape]);
        token(builder, size);
        token(builder, height);
        token(builder, arcToken(arc, offset));
        token(builder, pack2(aimX, aimY));
        token(builder, direction);
        token(builder, team);
        token(builder, lifeScl);
        token(builder, velocityScl);
        token(builder, result);
    }

    @Override
    public LInstruction build(LAssembler builder){
        int dir = MomijiDirection.indexOf(direction);
        //自定义角度走变量: 既支持数字, 也支持处理器里定义的变量 (包括负数)
        LVar angleVar = dir == MomijiDirection.CUSTOM ? builder.var(direction) : null;

        return new MjBulletI(
        builder.var(from), builder.var(index), builder.var(count), builder.var(x), builder.var(y),
        builder.var(size), builder.var(height), builder.var(arc), builder.var(offset), builder.var(aimX), builder.var(aimY),
        builder.var(team), builder.var(lifeScl), builder.var(velocityScl), builder.var(result),
        shape, dir, angleVar
        );
    }

    public static class MjBulletI implements LInstruction{
        public @Nullable LVar from, index, count, x, y;
        public @Nullable LVar size, height, arc, offset, aimX, aimY;
        public @Nullable LVar team, lifeScl, velocityScl;
        /** 输出组: 本次生成的子弹对象. */
        public @Nullable LVar result;
        public int shape, direction;
        /** 自定义朝向角, 运行时读取 (支持数字与变量). */
        public @Nullable LVar angleVar;

        private final float[] pos = new float[2];
        private final Seq<Bullet> results = new Seq<>();

        public MjBulletI(){}

        public MjBulletI(LVar from, LVar index, LVar count, LVar x, LVar y, LVar size, LVar height, LVar arc, LVar offset,
                         LVar aimX, LVar aimY, LVar team, LVar lifeScl, LVar velocityScl, LVar result,
                         int shape, int direction, @Nullable LVar angleVar){
            this.from = from;
            this.index = index;
            this.count = count;
            this.x = x;
            this.y = y;
            this.size = size;
            this.height = height;
            this.arc = arc;
            this.offset = offset;
            this.aimX = aimX;
            this.aimY = aimY;
            this.team = team;
            this.lifeScl = lifeScl;
            this.velocityScl = velocityScl;
            this.result = result;
            this.shape = shape;
            this.direction = direction;
            this.angleVar = angleVar;
        }

        @Override
        public void run(LExecutor exec){
            results.clear();

            BulletType type = resolveType();

            if(type != null){
                //数量 / 半径 / 弧角 / 倍率都不接受负数, 负数直接取绝对值
                int amount = Mathf.clamp(Math.abs(count.numi()), 0, maxCount);

                if(amount > 0){
                    float cx = World.unconv(x.numf()), cy = World.unconv(y.numf());
                    //size/height 与 x/y 同为格坐标, 转成世界坐标后使用
                    float radius = Mathf.clamp(Math.abs(World.unconv(size.numf())), 0f, 16000f);
                    float rectHeight = Mathf.clamp(Math.abs(World.unconv(height.numf())), 0f, 16000f);
                    float arcDeg = Mathf.clamp(Math.abs(arc.numf()), 0f, 360f);
                    float offsetDeg = offset.numf();

                    //-1 是"未设置"; 输入框被清空时是 null, 也不能当成目标 (0,0)
                    boolean hasAim = !(aimX.numf() == -1f && aimY.numf() == -1f)
                        && !(aimX.isobj && aimX.objval == null && aimY.isobj && aimY.objval == null);
                    float aimWX = hasAim ? World.unconv(aimX.numf()) : -1f;
                    float aimWY = hasAim ? World.unconv(aimY.numf()) : -1f;

                    Team teamVal = team.team();
                    if(teamVal == null) teamVal = exec.team == null ? Team.derelict : exec.team;

                    float lifeScale = Mathf.clamp(Math.abs(lifeScl.numf()), 0f, 100f);
                    float velScale = Mathf.clamp(Math.abs(velocityScl.numf()), 0f, 100f);

                    for(int i = 0; i < amount; i++){
                        MomijiPattern.position(shape, i, amount, cx, cy, radius, rectHeight, arcDeg, offsetDeg, pos);

                        float rot = MomijiDirection.rotation(direction, angleVar, pos[0], pos[1], cx, cy, hasAim, aimWX, aimWY);
                        Bullet bullet = type.create(null, teamVal, pos[0], pos[1], rot, -1f, velScale, lifeScale, null, null,
                        hasAim ? aimWX : -1f, hasAim ? aimWY : -1f);

                        if(bullet != null) results.add(bullet);
                    }
                }
            }

            //输出组: 和 query 一样, 每次执行都会清空重填
            if(result != null) result.setobj(results);
        }

        /** 与原版 spawnBullet 相同的子弹来源解析, 额外支持直接传入 BulletType. */
        private @Nullable BulletType resolveType(){
            Object value = from.obj();

            if(value instanceof BulletType type) return type;

            if(value instanceof UnitType unit){
                int idx = Math.abs(index.numi());
                return idx < 0 || idx >= unit.weapons.size ? null : unit.weapons.get(idx).bullet;
            }

            if(value instanceof ItemTurret turret){
                Item item = index.obj() instanceof Item i ? i : null;
                return item == null ? null : turret.ammoTypes.get(item);
            }

            if(value instanceof LiquidTurret turret){
                Liquid liquid = index.obj() instanceof Liquid l ? l : null;
                return liquid == null ? null : turret.ammoTypes.get(liquid);
            }

            if(value instanceof ContinuousLiquidTurret turret){
                Liquid liquid = index.obj() instanceof Liquid l ? l : null;
                return liquid == null ? null : turret.ammoTypes.get(liquid);
            }

            if(value instanceof PowerTurret turret) return turret.shootType;
            if(value instanceof ContinuousTurret turret) return turret.shootType;

            return null;
        }
    }
}
