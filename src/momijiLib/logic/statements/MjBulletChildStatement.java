/* 作者: teku191, deepseek-flash */
package momijiLib.logic.statements;

import arc.math.Mathf;
import arc.scene.ui.Button;
import arc.scene.ui.layout.Table;
import arc.struct.IntSet;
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
import momijiLib.logic.MomijiStatement;

import java.util.Locale;

/**
 * {@code mjbulletchild source from index direction aimX:aimY team lifeScl velocityScl result}
 *
 * <p>派生子弹生成: 轮询来源组 (或单个子弹), 在来源寿命只剩最后几帧时, 在它的位置再生成一颗子弹.</p>
 *
 * <ul>
 *   <li>{@code source}: {@code mjbullet} / {@code spawnBullet} 的输出, 可以是组也可以是单个子弹;</li>
 *   <li>{@code from} + {@code index}: 派生子弹的弹药来源, 和 {@code mjbullet} 一致;</li>
 *   <li>{@code direction}: {@code in} 朝向这组来源的中心 / {@code out} 相反 / {@code random} /
 *       {@code auto} 朝目标 / {@code none} 保持来源朝向 / 数字或变量为固定角度.</li>
 * </ul>
 */
public class MjBulletChildStatement extends MomijiStatement{
    /** 来源还剩多少帧寿命时触发派生. */
    public static float triggerFrames = 5f;

    //参数顺序即写入顺序: source from index direction aim team lifeScl velocityScl result
    public String source = "null", from = "@dagger", index = "0";
    public String direction = "none";
    public String aimX = "-1", aimY = "-1";
    public String team = "null", lifeScl = "1", velocityScl = "1";
    public String result = "result";

    public MjBulletChildStatement(){}

    public MjBulletChildStatement(String[] tokens){
        if(tokens.length > 1 && tokens[1] != null) source = tokens[1];
        if(tokens.length > 2 && tokens[2] != null) from = tokens[2];
        if(tokens.length > 3 && tokens[3] != null) index = tokens[3];

        if(tokens.length > 4 && tokens[4] != null) direction = tokens[4];

        String aim = tokens.length > 5 ? tokens[5] : null;
        if(aim != null && aim.indexOf(':') >= 0){
            String[] parts = aim.split(":", 2);
            aimX = parts[0].isEmpty() ? "-1" : parts[0];
            aimY = parts.length > 1 && !parts[1].isEmpty() ? parts[1] : "-1";
        }

        if(tokens.length > 6 && tokens[6] != null) team = tokens[6];
        if(tokens.length > 7 && tokens[7] != null) lifeScl = tokens[7];
        if(tokens.length > 8 && tokens[8] != null) velocityScl = tokens[8];
        if(tokens.length > 9 && tokens[9] != null) result = tokens[9];
    }

    @Override
    public String key(){
        return "mjbulletchild";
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
        fields(table, "source", source, s -> source = s);
        fields(table, "from", from, s -> from = s);
        fields(table, "index", index, s -> index = s);
        table.row();

        table.table(t -> {
            Button btn = new Button(Styles.logict);
            btn.label(() -> MomijiDirection.label(direction)).growX();
            btn.clicked(() -> directionPicker(btn, direction, s -> {
                direction = s;
                rebuild(table);
            }, true));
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
        token(builder, source);
        token(builder, from);
        token(builder, index);
        token(builder, direction);
        token(builder, pack2(aimX, aimY));
        token(builder, team);
        token(builder, lifeScl);
        token(builder, velocityScl);
        token(builder, result);
    }

    @Override
    public LInstruction build(LAssembler builder){
        int dir = MomijiDirection.indexOf(direction);
        LVar angleVar = dir == MomijiDirection.CUSTOM ? builder.var(direction) : null;

        return new MjBulletChildI(
        builder.var(source), builder.var(from), builder.var(index),
        builder.var(aimX), builder.var(aimY), builder.var(team),
        builder.var(lifeScl), builder.var(velocityScl), builder.var(result),
        dir, angleVar);
    }

    public static class MjBulletChildI implements LInstruction{
        public @Nullable LVar source, from, index, aimX, aimY, team, lifeScl, velocityScl, result;
        public int direction;
        public @Nullable LVar angleVar;

        /** 正在监视的来源子弹 (按 id 去重, 每次执行时吸收来源组里的新子弹). */
        private final Seq<Watch> watched = new Seq<>();
        private final IntSet watchedIds = new IntSet();
        private final Seq<Bullet> fresh = new Seq<>();
        private final Seq<Bullet> outputs = new Seq<>();

        /** 一条监视记录: 子弹 + 它的 id (对象被池复用时 id 会变, 用来识别) + 所属批次的中心. */
        private static class Watch{
            final Bullet bullet;
            final int id;
            final float batchX, batchY;
            boolean done;

            Watch(Bullet bullet, int id, float batchX, float batchY){
                this.bullet = bullet;
                this.id = id;
                this.batchX = batchX;
                this.batchY = batchY;
            }
        }

        public MjBulletChildI(){}

        public MjBulletChildI(LVar source, LVar from, LVar index, LVar aimX, LVar aimY, LVar team,
                              LVar lifeScl, LVar velocityScl, LVar result, int direction, @Nullable LVar angleVar){
            this.source = source;
            this.from = from;
            this.index = index;
            this.aimX = aimX;
            this.aimY = aimY;
            this.team = team;
            this.lifeScl = lifeScl;
            this.velocityScl = velocityScl;
            this.result = result;
            this.direction = direction;
            this.angleVar = angleVar;
        }

        @Override
        public void run(LExecutor exec){
            outputs.clear();

            //1) 吸收来源组里的新子弹: 输出组每帧会被清空重填, 所以必须自己记住见过的对象
            Object src = source.obj();
            fresh.clear();

            if(src instanceof Seq<?> seq){
                for(Object o : seq){
                    if(o instanceof Bullet b && b.isAdded()) fresh.add(b);
                }
            }else if(src instanceof Bullet b && b.isAdded()){
                fresh.add(b);
            }

            //当前这一批的中心
            float bx = 0f, by = 0f;
            for(Bullet b : fresh){
                bx += b.x;
                by += b.y;
            }
            if(!fresh.isEmpty()){
                bx /= fresh.size;
                by /= fresh.size;
            }

            for(Bullet b : fresh){
                watch(b, bx, by);
            }

            //2) 丢掉已经死亡或被对象池复用的
            for(int i = watched.size - 1; i >= 0; i--){
                Watch w = watched.get(i);
                if(w.bullet.id != w.id || !w.bullet.isAdded()){
                    watched.remove(i);
                    watchedIds.remove(w.id);
                }
            }

            BulletType type = watched.isEmpty() ? null : resolveType();

            if(type != null){
                boolean hasAim = !(aimX.numf() == -1f && aimY.numf() == -1f)
                    && !(aimX.isobj && aimX.objval == null && aimY.isobj && aimY.objval == null);
                float aimWX = hasAim ? World.unconv(aimX.numf()) : -1f;
                float aimWY = hasAim ? World.unconv(aimY.numf()) : -1f;

                Team teamVal = team.team();
                if(teamVal == null) teamVal = exec.team == null ? Team.derelict : exec.team;

                float lifeScale = Mathf.clamp(Math.abs(lifeScl.numf()), 0f, 100f);
                float velScale = Mathf.clamp(Math.abs(velocityScl.numf()), 0f, 100f);

                float window = triggerFrames / 60f;

                for(Watch w : watched){
                    if(w.done) continue;

                    Bullet b = w.bullet;
                    //只在寿命最后几帧派生
                    if(b.lifetime - b.time > window) continue;

                    w.done = true;

                    float rot = MomijiDirection.rotation(direction, angleVar, b.x, b.y, w.batchX, w.batchY,
                    hasAim, aimWX, aimWY, b.rotation());

                    Bullet made = type.create(null, teamVal, b.x, b.y, rot, -1f, velScale, lifeScale, null, null,
                    hasAim ? aimWX : -1f, hasAim ? aimWY : -1f);

                    if(made != null) outputs.add(made);
                }
            }

            if(result != null) result.setobj(outputs);
        }

        /** 把来源里的子弹加入监视表 (按 id 去重). */
        private void watch(Bullet b, float cx, float cy){
            if(!b.isAdded()) return;
            if(watchedIds.add(b.id)){
                watched.add(new Watch(b, b.id, cx, cy));
            }
        }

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
