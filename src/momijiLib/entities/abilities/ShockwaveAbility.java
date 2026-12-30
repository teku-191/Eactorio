/* 作者: teku191, deepseek-flash */
package momijiLib.entities.abilities;

import arc.Core;
import arc.audio.Sound;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.TextureRegion;
import arc.math.Angles;
import arc.math.Mathf;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Strings;
import arc.util.Time;
import mindustry.Vars;
import mindustry.content.Fx;
import mindustry.entities.Effect;
import mindustry.entities.abilities.Ability;
import mindustry.gen.Bullet;
import mindustry.gen.Groups;
import mindustry.gen.Sounds;
import mindustry.gen.Unit;
import mindustry.graphics.Drawf;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.type.UnitType;

/**
 * 震爆塔能力的单位版.
 *
 * <p>逻辑与 {@code ShockwaveTower} 一致: 每隔 {@link #checkInterval} 检查一次范围内
 * 敌方的可命中子弹, 有目标时进入 {@link #reload} 冷却, 播放波纹/音效/震屏,
 * 并按目标数分摊伤害 ({@code min(bulletDamage, bulletDamage * falloffCount / count)}).</p>
 *
 * <p>不消耗电力/液体, 也不触发战役里的 {@code shockwaveTowerUse} 触发器.</p>
 *
 * <p>顶部旋转方块和原版一样始终绘制; 贴图化的 additive 光晕默认关闭,
 * 需要时把 {@link #drawHeat} 打开.</p>
 */
public class ShockwaveAbility extends Ability{

    /**
     * 效果中心偏移 (像素): x = 单位右侧, y = 单位正前方.
     *
     * <p>与原版完全一致: 等价于 {@code Angles.trns(unit.rotation - 90, x, y)},
     * 和原版 {@code EnergyFieldAbility.x/y}、{@code MoveEffectAbility.x/y}、{@code Weapon.x/y}
     * 是同一套语义 (y 为正 = 朝向前方, x 为正 = 朝向的右手边).</p>
     */
    public float x = 0f, y = 0f;
    /** 偏移是否随单位朝向旋转. false 时按世界坐标轴计算. */
    public boolean offsetFollowsRotation = true;

    public float range = 170f;
    public float reload = 80f;
    public float bulletDamage = 160f;
    public float falloffCount = 20f;
    public float shake = 2f;
    /** 检查子弹的间隔 (tick); 每帧扫描太贵. */
    public float checkInterval = 8f;
    public float cooldownMultiplier = 1f;

    public Sound shootSound = Sounds.shockwaveTower;
    public Color waveColor = Pal.accent, heatColor = Pal.turretHeat, shapeColor = Color.valueOf("f29c83");
    public Effect hitEffect = Fx.hitSquaresColor;
    public Effect waveEffect = Fx.pointShockwave;

    /** 是否绘制原版的 additive 光晕贴图. */
    public boolean drawHeat = false;
    /** 光晕贴图名, 原版震爆塔是 "shockwave-tower-heat". */
    public String heatRegionName = "shockwave-tower-heat";
    /** 顶部多边形的自转速度 (度/tick, 原版即 1). */
    public float shapeRotateSpeed = 1f;
    public float shapeRadius = 6f;
    public int shapeSides = 4;

    /** 冷却计时. */
    protected transient float reloadCounter;
    /** 子弹检查节流计时. */
    protected transient float checkTimer;
    protected transient Seq<Bullet> targets;
    protected transient TextureRegion heatRegion;
    /** 客户端用来检测"热值突然上升"的上一帧 heat. */
    protected transient float lastData;
    /** 客户端第一帧只记录初始值, 避免刚进入地图时误触发一次. */
    protected transient boolean primed;

    public ShockwaveAbility(){
    }

    @Override
    public void init(UnitType type){
        shapeSides = Math.max(3, shapeSides);
        reload = Math.max(1f, reload);
        checkInterval = Math.max(1f, checkInterval);
    }

    @Override
    public void created(Unit unit){
        reloadCounter = Mathf.random(reload);
        checkTimer = 0f;
        targets = new Seq<>();
        heatRegion = null;
        lastData = 0f;
        primed = false;
        data = 0f;
    }

    @Override
    public void update(Unit unit){
        //客户端: 伤害/移除由服务端负责, 这里只在同步的 heat 突然上升时补播一次特效.
        if(Vars.net.client()){
            if(!primed){
                primed = true;
                lastData = data;
                return;
            }

            if(data > lastData + 0.0001f){
                playEffects(unit);
            }
            lastData = data;
            return;
        }

        reloadCounter += Time.delta;
        checkTimer = Math.min(checkTimer + Time.delta, checkInterval);

        if(reloadCounter >= reload && checkTimer >= checkInterval){
            checkTimer = 0f;
            fire(unit);
        }

        //与原版一致: heat 线性衰减, 并直接作为同步字段.
        data = Mathf.clamp(data - Time.delta / reload * cooldownMultiplier, 0f, 1f);
    }

    protected void fire(Unit unit){
        float cx = centerX(unit), cy = centerY(unit);

        if(targets == null) targets = new Seq<>();
        targets.clear();

        Groups.bullet.intersect(cx - range, cy - range, range * 2f, range * 2f, b -> {
            if(b.team != unit.team && b.type.hittable && b.within(cx, cy, range + 1f)){
                targets.add(b);
            }
        });

        if(targets.size == 0) return;

        data = 1f;
        reloadCounter = 0f;

        playEffects(unit);

        float waveDamage = Math.min(bulletDamage, bulletDamage * falloffCount / targets.size);

        for(Bullet target : targets){
            if(target.damage > waveDamage){
                target.damage -= waveDamage;
            }else{
                target.remove();
            }
            hitEffect.at(target.x, target.y, waveColor);
        }
    }

    /** 波纹/音效/震屏. 服务端开火时播放, 联机客户端检测到 heat 上升时补播. */
    protected void playEffects(Unit unit){
        float cx = centerX(unit), cy = centerY(unit);

        waveEffect.at(cx, cy, range, waveColor);
        shootSound.at(cx, cy, 1f + Mathf.range(0.15f), 1f);
        Effect.shake(shake, shake, unit);
    }

    @Override
    public void draw(Unit unit){
        float cx = centerX(unit), cy = centerY(unit);
        float heat = Mathf.clamp(data);

        if(drawHeat){
            if(heatRegion == null) heatRegion = Core.atlas.find(heatRegionName);
            if(heatRegion != null && heatRegion.found()){
                Drawf.additive(heatRegion, heatColor, heat, cx, cy, 0f, Layer.blockAdditive);
            }
        }

        //和原版一样: 方块始终存在, heat 只影响颜色.
        Draw.z(Layer.effect);
        Draw.color(shapeColor, waveColor, Mathf.pow(heat, 2f));
        Fill.poly(cx, cy, shapeSides, shapeRadius, Time.time * shapeRotateSpeed);
        Draw.color();
        Draw.reset();
    }

    @Override
    public void addStats(Table t){
        super.addStats(t);

        t.row();
        t.add(Core.bundle.format("bullet.range", Strings.autoFixed(range / Vars.tilesize, 2)));
        t.row();
        t.add(abilityStat("firingrate", Strings.autoFixed(60f / reload, 2)));
        t.row();
        t.add(Core.bundle.format("bullet.damage", Strings.autoFixed(bulletDamage, 1)));
        t.row();
        t.add(abilityStat("falloff", (int)falloffCount));
    }

    protected float centerX(Unit unit){
        if(!offsetFollowsRotation) return unit.x + x;
        return unit.x + Angles.trnsx(unit.rotation - 90f, x, y);
    }

    protected float centerY(Unit unit){
        if(!offsetFollowsRotation) return unit.y + y;
        return unit.y + Angles.trnsy(unit.rotation - 90f, x, y);
    }
}
