/* 作者: teku191, deepseek-flash */
package momijiLib.logic;

import arc.Core;
import arc.Events;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.GlyphLayout;
import arc.math.geom.Point2;
import arc.struct.IntSet;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Interval;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.pooling.Pools;
import mindustry.entities.Units;
import mindustry.entities.bullet.BulletType;
import mindustry.game.EventType;
import mindustry.game.EventType.Trigger;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.gen.TimedKillc;
import mindustry.gen.Unit;
import mindustry.ui.Bar;
import mindustry.ui.Fonts;
import mindustry.world.Block;
import mindustry.world.blocks.defense.turrets.TractorBeamTurret;
import mindustry.world.blocks.defense.turrets.Turret;
import momijiLib.type.world.blocks.logic.LogicRadar;

import java.lang.reflect.Field;

import static mindustry.Vars.*;

/**
 * 逻辑雷达对炮塔的控制: 全局钩子 + 炮塔信息栏提示 + 目标搜索计时器的反射工具.
 *
 * <p>多个雷达连接同一炮塔时: 只统计<b>正在工作</b> (存在, 未禁用, 有电) 的雷达,
 * 把它们选中的单位类型取<b>并集</b>. 不工作的雷达完全不参与 (它独有的目标会被剔除);
 * 全部雷达都不工作时炮塔回到原版目标选择.</p>
 */
public final class RadarControl{
    /** 炮塔 -> 控制它的雷达 (供信息栏显示). */
    public static final ObjectMap<Building, LogicRadar.LogicRadarBuild> controllerOf = new ObjectMap<>();
    /** 合并后的"炮塔 -> 选中单位类型 id 集合". */
    private static final ObjectMap<Building, IntSet> mergedSelections = new ObjectMap<>();
    private static final Seq<IntSet> setPool = new Seq<>();

    private static boolean installed;
    private static boolean barsInstalled;
    private static boolean timerSearched;

    private RadarControl(){
    }

    public static void install(){
        if(installed) return;
        installed = true;

        Events.run(Trigger.beforeGameUpdate, RadarControl::update);
        Events.on(EventType.ResetEvent.class, e -> {
            controllerOf.clear();
            mergedSelections.clear();
            setPool.clear();
        });

        // 注意: 不能在这里直接装 bars —— 本游戏(MindustryX)的 Hooks.init 在 content.init() 之前,
        // 此时 block.init()/setBars() 还没跑; 现在加进去, 我们的条会排到原版所有条 (弹药/装填等) 的前面.
        // 改由 ContentInitEvent 或第一帧 beforeGameUpdate 延迟安装, 那时原版条都已入表, 我们自然在最后.
        Events.on(EventType.ContentInitEvent.class, e -> installBars());

        Log.info("[momiji-lib] 逻辑雷达控制已安装");
    }

    private static void update(){
        if(!barsInstalled) installBars();

        controllerOf.clear();

        // 归还上次的集合对象
        for(IntSet set : mergedSelections.values()){
            set.clear();
            setPool.add(set);
        }
        mergedSelections.clear();

        // 1) 汇总所有"工作"雷达的选中类型 -> 每个连接的炮塔
        for(Building build : Groups.build){
            if(!(build instanceof LogicRadar.LogicRadarBuild radar)) continue;
            if(!radar.working()) continue;
            if(radar.selectedUnits.isEmpty() || radar.linkedTurrets.isEmpty()) continue;

            for(IntSet.IntSetIterator it = radar.linkedTurrets.iterator(); it.hasNext;){
                int pos = it.next();
                Building b = world.build(Point2.x(pos), Point2.y(pos));

                //普通炮塔是 Turret.TurretBuild; 差扰(parallax)这类是 TractorBeamTurret (BaseTurret 的子类, 不是 Turret)
                if(!(b instanceof Turret.TurretBuild) && !(b instanceof TractorBeamTurret.TractorBeamBuild)) continue;
                if(b.team != radar.team || !b.isValid()) continue;

                IntSet set = mergedSelections.get(b);
                if(set == null){
                    set = setPool.size > 0 ? setPool.pop() : new IntSet();
                    mergedSelections.put(b, set);
                }

                for(IntSet.IntSetIterator ids = radar.selectedUnits.iterator(); ids.hasNext;){
                    set.add(ids.next());
                }

                if(!controllerOf.containsKey(b)){
                    controllerOf.put(b, radar);
                }
            }
        }

        // 2) 把合并后的目标注入各炮塔
        for(ObjectMap.Entry<Building, IntSet> entry : mergedSelections){
            if(entry.value.size == 0) continue;

            if(entry.key instanceof Turret.TurretBuild turret){
                applySelection(turret, entry.value);
            }else if(entry.key instanceof TractorBeamTurret.TractorBeamBuild beam){
                applySelection(beam, entry.value);
            }
        }
    }

    private static void applySelection(Turret.TurretBuild turret, IntSet types){
        // 逻辑控制优先级更高; 玩家手控时也不插手
        if(turret.logicControlled() || turret.controlled()) return;

        if(!(turret.block instanceof Turret t)) return;

        BulletType ammo = turret.peekAmmo();
        if(ammo == null) return;

        Unit current = turret.target instanceof Unit u ? u : null;
        Unit best = null;

        if(current != null && canHit(t, turret, ammo, types, current)){
            best = current;
        }

        if(best == null){
            best = Units.bestEnemy(turret.team, turret.x, turret.y, turret.range(),
            u -> canHit(t, turret, ammo, types, u), t.unitSort);
        }

        if(best != null){
            turret.target = best;
            // 阻止这一帧的 findTarget 用普通目标把它盖掉
            resetTargetTimer(turret);
        }
        // 没有可选目标: 不干预, 炮台走原版的目标选择
    }

    /** 这个单位能不能被这门炮塔打 (沿用原版 findEnemy 的过滤条件). */
    private static boolean canHit(Turret t, Turret.TurretBuild turret, BulletType ammo, IntSet types, Unit u){
        if(u == null || u.dead() || u.team == turret.team) return false;
        if(!types.contains(u.type.id)) return false;
        if(!t.unitFilter.get(u)) return false;

        boolean grounded = u.isGrounded();
        if(grounded && !t.targetGround) return false;
        if(!grounded && !t.targetAir) return false;

        if(!ammo.targetMissiles && u instanceof TimedKillc) return false;

        if(!u.within(turret.x, turret.y, turret.range() + u.hitSize / 2f)) return false;
        if(!u.targetable(turret.team)) return false;
        if(u.inFogTo(turret.team)) return false;

        return true;
    }

    /**
     * 差扰 (TractorBeamTurret) 的目标注入.
     *
     * <p>它不属于 {@link Turret}: {@code TractorBeamTurret extends BaseTurret}, 建筑是 {@code TractorBeamBuild}
     * (同样不是 TurretBuild), 没有弹药/unitSort/unitFilter/controlled() 这些. 它的 {@code updateTile()} 每
     * {@code retargetTime} 用 {@code timer(timerTarget, retargetTime)} 触发一次
     * {@code target = Units.closestEnemy(team, x, y, range, u -> u.checkTarget(targetAir, targetGround))}.
     * 所以这里直接给 public 的 {@code target} 字段赋值, 并重置 {@code timerTarget} 计时器, 让它不要立刻重选.</p>
     */
    private static void applySelection(TractorBeamTurret.TractorBeamBuild beam, IntSet types){
        if(!(beam.block instanceof TractorBeamTurret t)) return;

        Unit current = beam.target;
        Unit best = null;

        if(current != null && canHitTractor(t, beam, types, current)){
            best = current;
        }

        if(best == null){
            best = Units.closestEnemy(beam.team, beam.x, beam.y, t.range,
                u -> canHitTractor(t, beam, types, u));
        }

        if(best != null){
            beam.target = best;
            resetTargetTimer(beam, t.timerTarget);
        }
        // 没有可选目标: 不干预, 差扰走原版的目标选择
    }

    /** 这个单位能不能被这门差扰打到 (沿用原版 TractorBeamBuild.updateTile 里的条件). */
    private static boolean canHitTractor(TractorBeamTurret t, TractorBeamTurret.TractorBeamBuild beam, IntSet types, Unit u){
        if(u == null || u.dead() || u.team == beam.team) return false;
        if(!types.contains(u.type.id)) return false;
        if(!u.checkTarget(t.targetAir, t.targetGround)) return false;
        if(!u.within(beam.x, beam.y, t.range + u.hitSize / 2f)) return false;
        if(!u.targetable(beam.team)) return false;
        if(u.inFogTo(beam.team)) return false;
        return true;
    }

    /** 给所有炮塔的信息栏挂一条 "由逻辑雷达控制 (x, y)" 的提示条. */
    private static void installBars(){
        if(barsInstalled) return;
        if(content == null || content.blocks().size == 0) return;

        barsInstalled = true;
        int count = 0;

        for(Block block : content.blocks()){
            //普通炮塔 + 差扰这类 TractorBeamTurret
            if(!(block instanceof Turret) && !(block instanceof TractorBeamTurret)) continue;

            block.addBar("momiji-radar-control", (Building b) -> {
                LogicRadar.LogicRadarBuild radar = controllerOf.get(b);
                if(radar == null || !radar.isValid()) return null;

                String text = Core.bundle.format("momiji.radar.controlled", radar.tileX(), radar.tileY());
                return new RadarBar(text);
            });

            count++;
        }

        Log.info("[momiji-lib] 已给 @ 种炮塔挂上雷达控制提示条", count);
    }

    /** 只画文字 (不画进度条), 模仿原版 "Processor Controlled (x, y)" 的信息行. */
    private static class RadarBar extends Bar{
        private final String text;

        RadarBar(String text){
            this.text = text;
        }

        @Override
        public void draw(){
            Font font = Fonts.outline;
            GlyphLayout lay = Pools.obtain(GlyphLayout.class, GlyphLayout::new);
            lay.setText(font, text);

            font.setColor(1f, 1f, 1f, 1f);
            font.getCache().clear();
            font.getCache().addText(text, x + width / 2f - lay.width / 2f, y + height / 2f + lay.height / 2f + 1);
            font.getCache().draw(parentAlpha);

            Pools.free(lay);
        }
    }

    /**
     * 让炮塔这一帧不要调用 findTarget (它会把我们的目标换成普通敌人).
     */
    public static void resetTargetTimer(Turret.TurretBuild turret){
        resetTargetTimer((Building)turret, ((Turret)turret.block).timerTarget);
    }

    /**
     * 差扰 (TractorBeamBuild) 等非 Turret 炮塔用: 按它 block 的 timerTarget 索引重置目标搜索计时器,
     * 让它这一轮不要用 Units.closestEnemy 把我们注入的 target 换掉.
     */
    private static void resetTargetTimer(Building build, int timerIndex){
        Interval interval = timerOf(build);
        if(interval == null) return;
        interval.reset(timerIndex, 0f);
    }

    /** 缓存: 建筑类 -> 它的 timer (Interval) 字段. TurretBuild / TractorBeamBuild 的类层级不同, 要分别找. */
    private static final ObjectMap<Class<?>, Field> timerFields = new ObjectMap<>();

    private static @Nullable Interval timerOf(Building build){
        Class<?> clazz = build.getClass();
        Field field = timerFields.get(clazz);

        if(field == null){
            for(Class<?> type = clazz; type != null && field == null; type = type.getSuperclass()){
                try{
                    Field f = type.getDeclaredField("timer");
                    if(Interval.class.isAssignableFrom(f.getType())){
                        f.setAccessible(true);
                        field = f;
                    }
                }catch(NoSuchFieldException ignored){
                }
            }

            if(field == null && !timerSearched){
                timerSearched = true;
                try{
                    Class<?> comp = Class.forName("mindustry.entities.comp.TimerComp");
                    Field f = comp.getDeclaredField("timer");
                    f.setAccessible(true);
                    field = f;
                }catch(Throwable t){
                    Log.err("[momiji-lib] 找不到炮塔计时器字段, 无法阻止 findTarget 覆盖目标", t);
                }
            }

            if(field != null) timerFields.put(clazz, field);
        }

        if(field == null) return null;

        try{
            Object value = field.get(build);
            return value instanceof Interval interval ? interval : null;
        }catch(Throwable t){
            return null;
        }
    }
}
