/* 作者: teku191, deepseek-flash */
package momijiLib.logic.statements;

import arc.graphics.Color;
import arc.math.Mathf;
import arc.scene.ui.Button;
import arc.scene.ui.layout.Table;
import arc.struct.IntSet;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Nullable;
import arc.util.Tmp;
import mindustry.core.World;
import mindustry.gen.Bullet;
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
import momijiLib.logic.MomijiStatement;

/**
 * {@code mjeffectchild source effect direction aimX:aimY color effectSize data result}
 *
 * <p>派生特效生成: 轮询来源 (特效生成记录组 / 子弹组 / 单个子弹), 在来源寿命只剩最后几帧时,
 * 在它的位置生成一个特效.</p>
 *
 * <p>朝向语义: {@code in} 朝向整组来源的中心, {@code out} 相反, {@code none} 保持来源朝向,
 * 其余 ({@code random}/{@code auto}/自定义角度) 与批量生成一致.</p>
 */
public class MjEffectChildStatement extends MomijiStatement{
    /** 来源还剩多少帧寿命时触发派生. */
    public static float triggerFrames = 5f;
    public static int trackedLimit = 4096;

    //参数顺序即写入顺序: source effect direction aim color effectSize data result
    public String source = "null", effect = "warn";
    public String direction = "none";
    public String aimX = "-1", aimY = "-1";
    public String color = "%ffffffff", effectSize = "2", data = "null";
    public String result = "result";

    public MjEffectChildStatement(){}

    public MjEffectChildStatement(String[] tokens){
        if(tokens.length > 1 && tokens[1] != null) source = tokens[1];
        if(tokens.length > 2 && tokens[2] != null) effect = tokens[2];
        if(tokens.length > 3 && tokens[3] != null) direction = tokens[3];

        String aim = tokens.length > 4 ? tokens[4] : null;
        if(aim != null && aim.indexOf(':') >= 0){
            String[] parts = aim.split(":", 2);
            aimX = parts[0].isEmpty() ? "-1" : parts[0];
            aimY = parts.length > 1 && !parts[1].isEmpty() ? parts[1] : "-1";
        }

        if(tokens.length > 5 && tokens[5] != null) color = tokens[5];
        if(tokens.length > 6 && tokens[6] != null) effectSize = tokens[6];
        if(tokens.length > 7 && tokens[7] != null) data = tokens[7];
        if(tokens.length > 8 && tokens[8] != null) result = tokens[8];
    }

    @Override
    public String key(){
        return "mjeffectchild";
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
        fields(table, "source", source, s -> source = s);
        table.row();

        table.button(b -> {
            b.label(() -> bundle(effect)).growX().wrap().labelAlign(Align.center);
            b.clicked(() -> mindustry.Vars.ui.effects.show(e -> {
                effect = e.name;
                build(table);
            }));
        }, Styles.logict, () -> {}).size(160f, 40f).margin(4f).pad(4f).color(table.color).colspan(2);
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
        token(builder, source);
        token(builder, effect);
        token(builder, direction);
        token(builder, pack2(aimX, aimY));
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

        return new MjEffectChildI(entry,
        builder.var(source), builder.var(aimX), builder.var(aimY), builder.var(color),
        builder.var(effectSize), builder.var(data), builder.var(result),
        dir, angleVar);
    }

    public static class MjEffectChildI implements LInstruction{
        public @Nullable EffectEntry type;
        public @Nullable LVar source, aimX, aimY, color, effectSize, data, result;
        public int direction;
        public @Nullable LVar angleVar;

        /** 正在监视的来源 (子弹或特效记录), 每次执行时吸收来源组里的新元素. */
        private final Seq<Watch> watched = new Seq<>();
        private final IntSet watchedBulletIds = new IntSet();
        private final ObjectSet<EffectSpawn> watchedEffects = new ObjectSet<>();
        private final Seq<Object> fresh = new Seq<>();
        private final Seq<EffectSpawn> outputs = new Seq<>();

        /** 一条监视记录 (附带所属批次的中心). */
        private static class Watch{
            final Object src;
            final int id;
            final float batchX, batchY;
            boolean done;

            Watch(Object src, int id, float batchX, float batchY){
                this.src = src;
                this.id = id;
                this.batchX = batchX;
                this.batchY = batchY;
            }
        }

        public MjEffectChildI(){}

        public MjEffectChildI(@Nullable EffectEntry type, LVar source, LVar aimX, LVar aimY, LVar color,
                              LVar effectSize, LVar data, LVar result, int direction, @Nullable LVar angleVar){
            this.type = type;
            this.source = source;
            this.aimX = aimX;
            this.aimY = aimY;
            this.color = color;
            this.effectSize = effectSize;
            this.data = data;
            this.result = result;
            this.direction = direction;
            this.angleVar = angleVar;
        }

        @Override
        public void run(LExecutor exec){
            outputs.clear();

            //1) 吸收来源组里的新元素 (输出组每帧会被清空重填)
            Object src = source.obj();
            fresh.clear();

            if(src instanceof Seq<?> seq){
                for(Object o : seq){
                    if(liveSource(o)) fresh.add(o);
                }
            }else if(liveSource(src)){
                fresh.add(src);
            }

            //当前这一批的中心
            float bx = 0f, by = 0f;
            for(Object o : fresh){
                bx += xOf(o);
                by += yOf(o);
            }
            if(!fresh.isEmpty()){
                bx /= fresh.size;
                by /= fresh.size;
            }

            for(Object o : fresh){
                absorb(o, bx, by);
            }

            //2) 丢掉已经死亡/失效的
            for(int i = watched.size - 1; i >= 0; i--){
                Watch w = watched.get(i);
                if(!alive(w)){
                    watched.remove(i);

                    if(w.src instanceof Bullet b){
                        watchedBulletIds.remove(w.id);
                    }else{
                        watchedEffects.remove((EffectSpawn)w.src);
                    }
                }
            }

            if(type != null && !watched.isEmpty()){
                boolean hasAim = !(aimX.numf() == -1f && aimY.numf() == -1f)
                    && !(aimX.isobj && aimX.objval == null && aimY.isobj && aimY.objval == null);
                float aimWX = hasAim ? World.unconv(aimX.numf()) : -1f;
                float aimWY = hasAim ? World.unconv(aimY.numf()) : -1f;

                float sizeVal = Mathf.clamp(Math.abs(effectSize.numf()), 0f, 1000f);
                double col = color.num();
                Object dataVal = data.obj();

                float window = triggerFrames / 60f;

                for(Watch w : watched){
                    if(w.done) continue;

                    Object o = w.src;
                    if(remainingOf(o) > window) continue;

                    w.done = true;

                    float px = xOf(o), py = yOf(o), ownRot = rotationOf(o);

                    float third = type.rotate
                        ? MomijiDirection.rotation(direction, angleVar, px, py, w.batchX, w.batchY, hasAim, aimWX, aimWY, ownRot)
                        : Math.min(sizeVal, 1000f);

                    type.effect.at(px, py, third, Tmp.c1.fromDouble(col), dataVal);

                    outputs.add(new EffectSpawn(px, py, third, outputs.size, type.effect.lifetime));
                }
            }

            if(result != null) result.setobj(outputs);
        }

        /** 把来源里的元素加入监视表. */
        private void absorb(@Nullable Object o, float cx, float cy){
            if(o instanceof Bullet b){
                if(b.isAdded() && watchedBulletIds.add(b.id)){
                    watched.add(new Watch(b, b.id, cx, cy));
                }
            }else if(o instanceof EffectSpawn s){
                if(s.remaining() > -1f && watchedEffects.add(s)){
                    watched.add(new Watch(s, -1, cx, cy));
                }
            }
        }

        private boolean liveSource(@Nullable Object o){
            if(o instanceof Bullet b) return b.isAdded();
            if(o instanceof EffectSpawn s) return s.remaining() > -1f;
            return false;
        }

        private boolean alive(Watch w){
            if(w.src instanceof Bullet b){
                //id 变了说明对象被池复用, 已经不是同一颗子弹
                return b.id == w.id && b.isAdded();
            }
            return ((EffectSpawn)w.src).remaining() > -1f;
        }

        private float xOf(Object o){
            return o instanceof Bullet b ? b.x : ((EffectSpawn)o).x;
        }

        private float yOf(Object o){
            return o instanceof Bullet b ? b.y : ((EffectSpawn)o).y;
        }

        private float rotationOf(Object o){
            return o instanceof Bullet b ? b.rotation() : ((EffectSpawn)o).rotation;
        }

        private float remainingOf(Object o){
            if(o instanceof Bullet b) return b.lifetime - b.time;
            return ((EffectSpawn)o).remaining();
        }
    }
}
