/* 作者: teku191, deepseek-flash */
package momijiLib.entities.abilities;

import arc.Core;
import arc.audio.Sound;
import arc.func.Cons;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import arc.math.Angles;
import arc.math.Mathf;
import arc.math.geom.Intersector;
import arc.scene.ui.layout.Table;
import arc.util.Nullable;
import arc.util.Strings;
import arc.util.Time;
import arc.util.Tmp;
import mindustry.Vars;
import mindustry.content.Fx;
import mindustry.entities.Effect;
import mindustry.entities.Units;
import mindustry.entities.abilities.ForceFieldAbility;
import mindustry.gen.Bullet;
import mindustry.gen.Groups;
import mindustry.gen.Sounds;
import mindustry.gen.Unit;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.type.UnitType;
import mindustry.ui.Bar;

/**
 * 可配置的全身多边形护盾, 基于 {@link ForceFieldAbility}.
 *
 * <p>在保留原版力场(吸收/破盾/回复/护盾条)的前提下, 额外支持:</p>
 * <ul>
 *   <li>护盾中心相对单位的偏移 {@link #x}/{@link #y};</li>
 *   <li>基准角度 {@code rotation}, 以及是否叠加单位朝向 {@link #followRotation};</li>
 *   <li>自转速度 {@link #spinSpeed} (开火时可用 {@link #attackSpinMultiplier} 变速);</li>
 *   <li>像 ShieldArcAbility 一样推开敌方单位 {@link #pushUnits};</li>
 *   <li>反弹子弹 {@link #chanceDeflect} 及配套参数.</li>
 * </ul>
 *
 * <p>注意: 本类沿用原版 ForceFieldAbility 的 {@code unit.shield} 护盾池, 所以同一个单位上
 * 不要叠加多个使用共享池的力场; 需要每个实例独立容量时用
 * {@link IndependentForceFieldAbility}.</p>
 */
public class OffsetForceFieldAbility extends ForceFieldAbility{

    /**
     * 护盾中心偏移 (像素): x = 单位右侧, y = 单位正前方.
     *
     * <p>与原版完全一致: 等价于 {@code Angles.trns(unit.rotation - 90, x, y)},
     * 和原版 {@code ForceFieldAbility} 系列、{@code EnergyFieldAbility.x/y} 是同一套语义
     * (y 为正 = 朝向前方, x 为正 = 朝向的右手边).</p>
     */
    public float x = 0f, y = 0f;
    /** 偏移是否随单位朝向旋转. false 时 x/y 按世界坐标轴计算. */
    public boolean offsetFollowsRotation = true;

    /** 多边形角度是否叠加单位朝向. 原版 ForceFieldAbility 等价于 false. */
    public boolean followRotation = false;
    /** 自转速度, 度/秒. 负值反向. */
    public float spinSpeed = 0f;
    /** 开火时的自转速度倍率. */
    public float attackSpinMultiplier = 1f;
    /** 转速平滑系数. <= 0 表示立即切换. */
    public float spinSmooth = 0.15f;

    /** 是否把敌方单位推出护盾. */
    public boolean pushUnits = false;
    /** 推开时是否允许地面/空中互相推. */
    public boolean pushDiffLayer = true;
    /** 推开特效每 tick 的触发概率. */
    public float pushEffectChance = 0.3f;
    public Effect pushEffect = Fx.circleColorSpark;

    /** 反弹概率. -1 表示不反弹, 只吸收. */
    public float chanceDeflect = -1f;
    /** 反弹后切向速度倍率. */
    public float reflectVel = 1f;
    /** 反弹后剩余存活时间倍率. */
    public float reflectTime = 0.5f;
    /** 反弹后对建筑的伤害倍率. -1 表示不修改. */
    public float reflectBuildingDamage = 1f;
    public Sound deflectSound = Sounds.none;

    /** 护盾颜色覆盖. null = 使用单位阵营色 (与原版一致). */
    public @Nullable Color color;
    /** 受击闪光强度 0..1. 原版固定为 1 (整块变白). */
    public float hitFlashStrength = 1f;
    /** 受击闪光从满强度衰减到 0 的时间 (秒). 原版约 0.167 秒. */
    public float hitFlashDuration = 10f / 60f;

    /** 配置里的基准角度; 运行时 rotation 会被改写. */
    protected transient float baseRotation;
    protected transient float spinAngle;
    protected transient float currentSpeed;
    protected transient boolean initialized;

    private static Unit paramUnit;
    private static OffsetForceFieldAbility paramField;
    private static float paramX, paramY, paramRot, paramRad;

    public OffsetForceFieldAbility(){
        //原版无参构造是包私有的, 这里显式给一套和 ForceFieldAbility 默认值相同的参数.
        super(60f, 0.1f, 200f, 60f * 5f, 6, 0f);
    }

    @Override
    public void init(UnitType type){
        sides = Math.max(3, sides);
        if(!initialized){
            baseRotation = rotation;
            initialized = true;
        }
    }

    @Override
    public void created(Unit unit){
        //原版这里直接写 unit.shield; 走 setShield 让子类可以改成独立存储.
        setShield(unit, scaledMax(unit));
        baseRotation = rotation;
        spinAngle = 0f;
        currentSpeed = spinSpeed;
    }

    @Override
    public void update(Unit unit){
        float cx, cy;
        if(offsetFollowsRotation){
            cx = unit.x + Angles.trnsx(unit.rotation - 90f, x, y);
            cy = unit.y + Angles.trnsy(unit.rotation - 90f, x, y);
        }else{
            cx = unit.x + x;
            cy = unit.y + y;
        }

        float target = spinSpeed * (unit.isShooting ? attackSpinMultiplier : 1f);
        if(spinSmooth <= 0.0001f){
            currentSpeed = target;
        }else{
            currentSpeed += (target - currentSpeed) * Mathf.clamp(spinSmooth * Time.delta);
        }

        spinAngle += currentSpeed * Time.delta / 60f;
        if(spinAngle >= 360f || spinAngle <= -360f){
            spinAngle %= 360f;
        }

        rotation = baseRotation + (followRotation ? unit.rotation : 0f) + spinAngle;

        // === 与原版 ForceFieldAbility.update 一致, 只是中心换成 (cx, cy), 护盾值走访问器 ===
        if(getShield(unit) <= 0f && !wasBroken){
            setShield(unit, getShield(unit) - cooldown * regen);

            Fx.shieldBreak.at(cx, cy, radius, shieldColor(unit), this);
            breakSound.at(cx, cy);
        }

        if(getShield(unit) < scaledMax(unit)){
            setShield(unit, getShield(unit) + Time.delta * regen);
        }

        wasBroken = getShield(unit) <= 0f;

        //原版是 alpha -= Time.delta/10f; 这里按"强度 + 时长"换算, 默认值等价于原版.
        float flashTicks = Math.max(0.01f, hitFlashDuration) * 60f;
        alpha = Math.max(0f, alpha - Time.delta * Math.max(hitFlashStrength, 0.001f) / flashTicks);

        if(getShield(unit) > 0f){
            radiusScale = Mathf.lerpDelta(radiusScale, 1f, 0.06f);

            paramX = cx;
            paramY = cy;
            paramRot = rotation;
            paramRad = radiusScale * radius;
            paramUnit = unit;
            paramField = this;

            Groups.bullet.intersect(cx - paramRad, cy - paramRad, paramRad * 2f, paramRad * 2f, shieldConsumer);

            if(pushUnits){
                float reach = paramRad + 24f;
                Units.nearbyEnemies(unit.team, cx - reach, cy - reach, reach * 2f, reach * 2f, pushConsumer);
            }
        }else{
            radiusScale = 0f;
        }
    }

    @Override
    public void draw(Unit unit){
        float rad = radiusScale * radius;
        if(getShield(unit) <= 0f || rad <= 0.01f) return;

        float cx = offsetFollowsRotation ? unit.x + Angles.trnsx(unit.rotation - 90f, x, y) : unit.x + x;
        float cy = offsetFollowsRotation ? unit.y + Angles.trnsy(unit.rotation - 90f, x, y) : unit.y + y;

        Draw.color(shieldColor(unit), Color.white, Mathf.clamp(alpha));

        if(Vars.renderer.animateShields){
            Draw.z(Layer.shields + 0.001f * alpha);
            Fill.poly(cx, cy, sides, rad, rotation);
        }else{
            Draw.z(Layer.shields);
            Lines.stroke(1.5f);
            Draw.alpha(0.09f);
            Fill.poly(cx, cy, sides, radius, rotation);
            Draw.alpha(1f);
            Lines.poly(cx, cy, sides, radius, rotation);
        }

        Draw.reset();
    }

    @Override
    public void death(Unit unit){
        //自毁单位死亡时护盾还在: 在护盾中心而不是单位中心播放破碎.
        if(getShield(unit) > 0f && !wasBroken){
            float cx = offsetFollowsRotation ? unit.x + Angles.trnsx(unit.rotation - 90f, x, y) : unit.x + x;
            float cy = offsetFollowsRotation ? unit.y + Angles.trnsy(unit.rotation - 90f, x, y) : unit.y + y;

            Fx.shieldBreak.at(cx, cy, radius, shieldColor(unit), sides);
            breakSound.at(cx, cy);
        }
    }

    @Override
    public void addStats(Table t){
        super.addStats(t);

        if(pushUnits){
            t.row();
            t.add(Core.bundle.get("ability.stat.push"));
        }
        if(chanceDeflect > 0f){
            t.row();
            t.add(abilityStat("deflectchance", Strings.autoFixed(chanceDeflect * 100f, 2)));
        }
    }

    /** 护盾实际颜色: color 覆盖优先, 否则用单位阵营色. */
    protected Color shieldColor(Unit unit){
        return color == null ? unit.type.shieldColor(unit) : color;
    }

    /** 受击闪光: 把 alpha 提到配置强度, 之后按 hitFlashDuration 衰减. */
    protected void flash(){
        alpha = Mathf.clamp(hitFlashStrength, 0f, 1f);
    }

    /**
     * 当前护盾值. 默认是单位共享的 {@code unit.shield};
     * {@link IndependentForceFieldAbility} 会覆盖成能力自己的 {@code data}.
     */
    protected float getShield(Unit unit){
        return unit.shield;
    }

    protected void setShield(Unit unit, float value){
        unit.shield = value;
    }

    @Override
    public void displayBars(Unit unit, Table bars){
        bars.add(new Bar("stat.shieldhealth", Pal.accent, () -> {
            float max = scaledMax(unit);
            return max <= 0f ? 0f : Mathf.clamp(getShield(unit) / max);
        })).row();
    }

    private static final Cons<Bullet> shieldConsumer = b -> {
        if(b.team == paramUnit.team || !b.type.absorbable || paramField.getShield(paramUnit) <= 0f) return;
        if(!Intersector.isInRegularPolygon(paramField.sides, paramX, paramY, paramRad, paramRot, b.x(), b.y())) return;

        if(paramField.chanceDeflect > 0f && b.vel.len() >= 0.1f && b.type.reflectable && Mathf.chance(paramField.chanceDeflect)){
            paramField.deflectSound.at(paramX, paramY, Mathf.random(0.9f, 1.1f));

            //把子弹退回到碰撞前, 再按法线反射.
            b.trns(-b.vel.x, -b.vel.y);

            float nx = b.x - paramX, ny = b.y - paramY;
            float nlen = Mathf.len(nx, ny);
            if(nlen > 0.0001f){
                nx /= nlen;
                ny /= nlen;
            }

            float dot = b.vel.x * nx + b.vel.y * ny;
            float rx = b.vel.x - 2f * dot * nx;
            float ry = b.vel.y - 2f * dot * ny;
            float outDot = rx * nx + ry * ny;
            float normalX = outDot * nx, normalY = outDot * ny;
            float tangX = rx - normalX, tangY = ry - normalY;

            b.vel.set(normalX + tangX * paramField.reflectVel, normalY + tangY * paramField.reflectVel);

            b.owner = paramUnit;
            b.team = paramUnit.team;
            b.time = b.lifetime * paramField.reflectTime;
            if(paramField.reflectBuildingDamage > 0f){
                b.buildingDamageMultiplier = paramField.reflectBuildingDamage;
            }
        }else{
            b.absorb();
            Fx.absorb.at(b);

            paramField.hitSound.at(b.x, b.y, 1f + Mathf.range(0.1f), paramField.hitSoundVolume);
        }

        paramField.setShield(paramUnit, paramField.getShield(paramUnit) - b.type.shieldDamage(b));
        paramField.flash();
    };

    private static final Cons<Unit> pushConsumer = u -> {
        if(u.dead || !u.targetable(paramUnit.team)) return;
        if(!paramField.pushDiffLayer && paramUnit.isFlying() != u.isFlying()) return;
        if(!Intersector.isInRegularPolygon(paramField.sides, paramX, paramY, paramRad, paramRot, u.x, u.y)) return;

        float dst = Mathf.dst(u.x, u.y, paramX, paramY);
        float overlap = paramRad + u.hitSize/2f - dst;
        if(overlap <= 0f) return;

        //只清除朝向护盾的速度, 保留切向移动.
        if(Angles.angleDist(u.angleTo(paramX, paramY), u.vel.angle()) < 90f){
            u.vel.setZero();
        }

        Tmp.v1.set(u.x - paramX, u.y - paramY);
        if(Tmp.v1.len2() < 0.0001f){
            Tmp.v1.set(1f, 0f);
        }
        u.move(Tmp.v1.setLength(overlap + 0.01f));

        if(Mathf.chanceDelta(paramField.pushEffectChance)){
            paramField.pushEffect.at(u.x, u.y, paramField.shieldColor(paramUnit));
        }
    };
}
