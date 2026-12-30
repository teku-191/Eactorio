/* 作者: teku191, deepseek-flash */
package momijiLib.content;

import arc.func.Prov;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.math.Mathf;
import arc.struct.IntFloatMap;
import arc.util.Log;
import arc.util.Time;
import arc.util.Tmp;
import mindustry.content.Blocks;
import mindustry.ctype.Content;
import mindustry.gen.Building;
import mindustry.graphics.Drawf;
import mindustry.graphics.Pal;
import mindustry.world.Block;
import mindustry.world.blocks.defense.RegenProjector;
import mindustry.world.blocks.defense.RegenProjector.RegenProjectorBuild;
import mindustry.world.consumers.Consume;
import mindustry.world.draw.DrawBlock;
import mindustry.world.draw.DrawMulti;
import mindustry.world.draw.DrawShape;
import momijiLib.LibLoad;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import static mindustry.Vars.*;

/**
 * 让原版再生投影仪 (regen-projector, 埃雷克尔) 的修复量可以像赛普罗的修复投影一样叠加,
 * 并让它强化(可选消耗, 相织布)时的修复范围也变大.
 *
 * <p>原版 {@link RegenProjector.RegenProjectorBuild#updateTile()} 把每帧的修复量记进一个所有投影仪共享的
 * {@code IntFloatMap} (目标位置 → 修复量), 然后一帧结算一次; 但写入时用的是
 * {@code Math.max(已有值, 自己的量)} —— 多个投影仪照同一个目标时只取最大, 不会相加.</p>
 *
 * <p>这里通过 {@link Block#buildType} 把原版再生投影仪的建筑换成 {@link StackingRegenBuild}:
 * 逻辑照搬原版, 只把"取最大"改成"相加"(仍按目标缺失的血量封顶);
 * 另外强化时范围会按 {@link #rangeBoost} 增加 (原版强化只加修复倍率, 不加范围).</p>
 *
 * <p>Block 实例也换成了 {@link StackingRegenProjector} (原版匿名子类没法覆盖 setStats / drawPlace):
 * 详情面板里能看到强化增加的范围, 放置预览里也能看到强化范围. 原 id / 名字 / 科技树节点都保留,
 * 存档格式不变.</p>
 *
 * <p>开关: {@code LibLoad.regenProjectorStacking} (同时受总开关 {@code LibLoad.vanillaContentTweaks} 控制).</p>
 */
public final class RegenProjectorStacking{

    /**
     * 强化(可选消耗, 相织布)时额外增加的范围, 单位是格, 语义和原版 {@code range} 一样是"边长".
     * 原版 regen-projector 的 range 是 28, 强化时变成 28 + 7 = 35. 0 = 不增加.
     */
    public static float rangeBoost = 7f;

    /** 强化范围的平滑速度 (和赛普罗修复投影的 phaseHeat 一样用 lerpDelta). */
    public static float rangeBoostLerp = 0.1f;

    /** 强化范围框 / 闪烁用的颜色 (黄色, 和基础范围的蓝色区分开). */
    public static Color boostedColor = Pal.accent;

    /** 放置预览: 是否画出强化后的范围. */
    public static boolean placementPreview = true;

    /** 抽屉里"旋转的方形"特效 (DrawShape) 和它原来的颜色. 强化时这个方块会渐变成 {@link #boostedColor}. */
    public static DrawShape rotatingSquare;
    public static Color squareBaseColor;

    /** 本类自己的每帧修复量表 (和原版 RegenProjector 里的那个静态表互不干扰). */
    private static final IntFloatMap mendMap = new IntFloatMap();
    private static long lastUpdateFrame = -1;

    private RegenProjectorStacking(){
    }

    /** 替换原版再生投影仪 (Block 实例 + 建筑类). 必须在 content.init() 之后 (Mod.init) 调用. 可重复调用. */
    public static void install(){
        Block block = Blocks.regenProjector;
        if(!(block instanceof RegenProjector)) return;

        swapBlock();

        block = Blocks.regenProjector;
        if(!(block instanceof RegenProjector projector)) return;

        findRotatingSquare(projector);

        // 已经是我们的建筑类就不再重复替换 (别的模组也可能改 buildType)
        if(projector.buildType instanceof StackingProv) return;

        projector.buildType = new StackingProv(projector);
    }

    /** 在抽屉 (可能是 DrawMulti 嵌套) 里找 DrawShape —— 原版 regen-projector 中心那个旋转的方形. */
    private static DrawShape findShape(DrawBlock drawer){
        if(drawer instanceof DrawShape shape) return shape;
        if(drawer instanceof DrawMulti multi){
            for(DrawBlock d : multi.drawers){
                DrawShape r = findShape(d);
                if(r != null) return r;
            }
        }
        return null;
    }

    private static void findRotatingSquare(RegenProjector block){
        if(rotatingSquare != null) return;

        DrawShape shape = findShape(block.drawer);
        if(shape == null) return;

        rotatingSquare = shape;
        squareBaseColor = shape.color.cpy();
        //换成自己的 Color 对象: 原版这个 col 和 DrawPulseShape 共用, 直接改会把脉冲菱形也染黄
        shape.color = new Color(squareBaseColor);
    }

    /**
     * 把原版 regen-projector 换成 {@link StackingRegenProjector} 实例 (为了能覆盖 setStats / drawPlace).
     *
     * <p>和粉碎机转 MultiCrafter 一样: 先摘掉旧实例释放名字和槽位, 在 currentMod 置空的状态下构造新实例
     * (名字保持 regen-projector、仍是原版内容), 再从旧实例把所有实例字段浅拷过来
     * (旧实例此时是 init() 之后的完整状态), 最后放回原 id 的槽位并把科技树节点改指向新实例.</p>
     */
    private static void swapBlock(){
        Block old = Blocks.regenProjector;
        if(!(old instanceof RegenProjector) || old instanceof StackingRegenProjector) return;

        int oldId = old.id;
        var currentMod = mods.getMod(LibLoad.class);

        content.remove(old);

        StackingRegenProjector replacement;
        try{
            content.setCurrentMod(null);
            replacement = new StackingRegenProjector(old.name);
        }finally{
            content.setCurrentMod(currentMod);
        }

        copyFields(old, replacement);

        content.blocks().remove(replacement);
        content.blocks().insert(oldId, replacement);
        replacement.id = (short)oldId;

        BlockTweaks.replaceBlock(old, replacement);
        Blocks.regenProjector = replacement;

        Log.info("[MomijiLib] 原版 regen-projector 已换成 StackingRegenProjector (强化范围 / 详情显示).");
    }

    /** 把旧方块的所有非 static / 非 final 实例字段浅拷到新方块. */
    private static void copyFields(Block from, Block to){
        for(Class<?> c = from.getClass(); c != null && c != Object.class && c != Content.class; c = c.getSuperclass()){
            for(Field f : c.getDeclaredFields()){
                int mod = f.getModifiers();
                if(Modifier.isStatic(mod) || Modifier.isFinal(mod)) continue;

                String n = f.getName();
                // techNode / techNodes 由 BlockTweaks.replaceBlock 处理 (否则两边共享同一个 Seq 会被 clear 掉)
                if(n.equals("techNode") || n.equals("techNodes")) continue;

                try{
                    f.setAccessible(true);
                    f.set(to, f.get(from));
                }catch(Throwable ignored){
                    //个别合成字段拷不了也不影响
                }
            }
        }
    }

    /**
     * 放置预览里, 除了原版 drawPlace 画的"基础范围"(range) 之外, 再把"强化后的范围"(range + rangeBoost)
     * 用黄色也画出来, 并把基础范围之外的额外目标高亮.
     *
     * <p>由 {@link StackingRegenProjector#drawPlace(int, int, int, boolean)} 在 super.drawPlace() 之后调用
     * (桌面光标预览 / 移动端 lastPlaced 预览都会走到这个 drawPlace).</p>
     */
    static void drawBoostedPlace(RegenProjector projector, int x, int y){
        if(!placementPreview || rangeBoost <= 0f) return;
        if(player == null) return;

        float cx = x * tilesize + projector.offset;
        float cy = y * tilesize + projector.offset;
        float base = projector.range;
        float boosted = base + rangeBoost;

        Drawf.dashSquare(boostedColor, cx, cy, boosted * tilesize);

        //基础范围内的目标原版 drawPlace 已经高亮过了, 这里只补基础范围之外的
        indexer.eachBlock(player.team(), Tmp.r1.setCentered(cx, cy, boosted * tilesize), b -> true, other -> {
            if(Math.abs(other.x - cx) <= base * tilesize / 2f && Math.abs(other.y - cy) <= base * tilesize / 2f) return;
            Drawf.selected(other, Tmp.c1.set(boostedColor).a(Mathf.absin(4f, 1f)));
        });
    }

    private static final class StackingProv implements Prov<Building>{
        private final RegenProjector projector;

        StackingProv(RegenProjector projector){
            this.projector = projector;
        }

        @Override
        public Building get(){
            return new StackingRegenBuild(projector);
        }
    }

    /** 原版再生投影仪建筑的子类: updateTile 和原版一致, 只有修复量从"取最大"改成"相加", 并支持强化范围. */
    public static class StackingRegenBuild extends RegenProjectorBuild{
        private final RegenProjector outer;

        /** 强化范围的热度 (0..1, 平滑跟踪强化状态, 和赛普罗修复投影的 phaseHeat 一个做法). */
        public float rangeHeat;
        /** 上一帧刷新目标时用的有效范围 (格), 用于范围变化时重新收集目标. */
        private float lastTargetRange = -1f;

        public StackingRegenBuild(RegenProjector outer){
            outer.super();
            this.outer = outer;
        }

        /** @return 当前有效范围 (边长, 单位格): 基础 range + 强化时额外的 rangeBoost. */
        public float currentRange(){
            return outer.range + rangeBoost * rangeHeat;
        }

        /**
         * 强化(可选消耗)的满足程度 0..1.
         *
         * <p>不能直接用 {@link #optionalEfficiency}: 原版 RegenProjector 的 shouldConsume() 是 anyTargets
         * (当前 targets 里有受损建筑才有消耗), 范围内没受损目标时 updateConsumption 会把
         * efficiency/optionalEfficiency 清零 —— 那样 rangeHeat 永远起不来, 强化范围外的受损建筑也永远
         * 进不了 targets, 死锁.</p>
         *
         * <p>也不能像 updateConsumption 那样把非可选消费者(电力/液氢)的 cons.efficiency 乘进来:
         * {@code ConsumeLiquid.efficiency()} 用的是 {@code build.edelta() = efficiency * delta},
         * 而 efficiency 正是在 shouldConsume()==false 时被清 0 的那个 —— 液氢检查会恒为 0, 死锁依旧.
         * 所以这里只看可选消费者 (相织布): 有就直接算满足; 电力/液氢是否够由原版 efficiency 自己管
         * (不够时本来也不会修复, 效率恢复后强化范围立即生效).</p>
         */
        private float boostTarget(){
            if(!enabled) return 0f;
            //原版 updateConsumption 的 cheating 分支: 沙盒/无限资源模式下强化直接视为满足
            if(cheating()) return 1f;

            float eff = 1f;
            for(Consume cons : block.optionalConsumers){
                eff = Math.min(eff, cons.efficiency(self()));
            }
            return eff;
        }

        /** 按给定范围(格, 边长)重新收集范围内的建筑 (原版 updateTargets 用的是固定 range). */
        public void updateTargets(float r){
            targets.clear();
            indexer.eachBlock(team, Tmp.r1.setCentered(x, y, r * tilesize), b -> true, targets::add);
        }

        @Override
        public void updateTile(){
            rangeHeat = Mathf.lerpDelta(rangeHeat, boostTarget(), rangeBoostLerp);
            float currentRange = currentRange();

            //目标列表: 世界变化时刷新, 或者有效范围还在变 (强化/取消强化过程中的平滑) 时也刷新
            if(lastChange != world.tileChanges || Math.abs(currentRange - lastTargetRange) > 0.01f){
                lastChange = world.tileChanges;
                lastTargetRange = currentRange;
                updateTargets(currentRange);
            }

            warmup = Mathf.approachDelta(warmup, didRegen ? 1f : 0f, 1f / 70f);
            totalTime += warmup * Time.delta;
            didRegen = false;
            anyTargets = false;

            //no healing when suppressed
            if(checkSuppression()){
                return;
            }

            anyTargets = targets.contains(b -> b.damaged());

            if(efficiency > 0){
                if((optionalTimer += edelta() * optionalEfficiency) >= outer.optionalUseTime){
                    consume();
                    optionalTimer = 0f;
                }

                float healAmount = Mathf.lerp(1f, outer.optionalMultiplier, optionalEfficiency) * outer.healPercent;

                for(var build : targets){
                    if(!build.damaged() || build.isHealSuppressed()) continue;

                    didRegen = true;

                    int pos = build.pos();
                    float value = mendMap.get(pos);
                    // 原版: Math.max(value, 自己的量) —— 取最大, 不叠加.
                    // 这里改成相加, 仍照旧按"目标缺失的血量"封顶.
                    mendMap.put(pos, Math.min(value + healAmount * edelta() * build.block.health / 100f, build.block.health - build.health));

                    if(value <= 0 && Mathf.chanceDelta(outer.effectChance * build.block.size * build.block.size)){
                        outer.effect.at(build.x + Mathf.range(build.block.size * tilesize / 2f - 1f), build.y + Mathf.range(build.block.size * tilesize / 2f - 1f));
                    }
                }
            }

            if(lastUpdateFrame != state.updateId){
                lastUpdateFrame = state.updateId;

                for(var entry : mendMap.entries()){
                    var build = world.build(entry.key);
                    if(build != null){
                        build.heal(entry.value);
                        build.recentlyHealed();
                    }
                }
                mendMap.clear();
            }
        }

        /**
         * 原版 drawSelect 画的是固定 range 的虚线圈和范围内的选中框; 这里用当前有效范围(强化后会变大),
         * 并像赛普罗修复投影那样在强化时改用黄色, 方便区分.
         */
        @Override
        public void drawSelect(){
            //原版 Building.drawSelect 里做的事 (block.drawOverlay(...) 等)
            block.drawOverlay(x, y, rotation);

            Color col = Tmp.c1.set(outer.baseColor).lerp(boostedColor, rangeHeat);

            Drawf.dashSquare(col, x, y, currentRange() * tilesize);
            for(var target : targets){
                Drawf.selected(target, Tmp.c2.set(col).a(Mathf.absin(4f, 1f)));
            }
        }

        /**
         * 原版 RegenProjectorBuild.draw() 就是 drawer.draw(this).
         * 强化时把中心那个"旋转的方形"特效 (DrawShape) 的颜色从原本的蓝灰渐变成黄色, 方便看出当前是否处于强化状态.
         * (drawer 是方块级共享对象, 但 draw() 每帧对每个建筑都会调, 这里先按本建筑的 rangeHeat 设好颜色再 super.draw().)
         */
        @Override
        public void draw(){
            if(rotatingSquare != null && squareBaseColor != null){
                rotatingSquare.color.set(squareBaseColor).lerp(boostedColor, rangeHeat);
            }
            super.draw();
        }
    }
}
