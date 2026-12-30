/* 作者: teku191, deepseek-flash */
package momijiLib.entities.abilities;

import arc.func.Cons;
import arc.graphics.g2d.Lines;
import arc.math.Angles;
import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.scene.ui.layout.Table;
import arc.util.Time;
import arc.util.Tmp;
import mindustry.Vars;
import mindustry.content.Fx;
import mindustry.entities.Effect;
import mindustry.entities.Units;
import mindustry.entities.abilities.ShieldArcAbility;
import mindustry.gen.Bullet;
import mindustry.gen.Call;
import mindustry.gen.Groups;
import mindustry.gen.Unit;
import mindustry.type.UnitType;

/**
 * 单个"旋转护盾段". 逻辑沿用 {@link ShieldArcAbility}, 额外做两件事:
 *
 * <ul>
 *   <li>把 {@code angleOffset} 改成"基准角 + 自转角 - 单位朝向", 让弧段脱离单位朝向、独立旋转;</li>
 *   <li>按 {@link #spinSpeed} 累计自转角, 开火时乘 {@link #attackSpinMultiplier}.</li>
 * </ul>
 *
 * <p>破碎特效没有走原版的 {@code Fx.arcShieldBreak}: 那个特效会用
 * {@code Structs.find(u.abilities, ...)} 取单位身上第一个 ShieldArcAbility,
 * 多段护盾时会全部用同一段的几何参数(位置/弧度), 所以这里自带一个按"破碎段快照"
 * 播放的 {@link #arcBreak}.</p>
 *
 * <p>每个实例的护盾值就是原版的 {@code data}, 所以 N 个段天然拥有 N 份独立护盾值、
 * 独立的破盾冷却和回复, 联机同步也不需要额外处理.</p>
 */
public class SpinningShieldArcAbility extends ShieldArcAbility{

    /** 自转速度, 度/秒. 负值反向. */
    public float spinSpeed = 0f;
    /** 开火时的转速倍率. 1 = 不变. */
    public float attackSpinMultiplier = 1f;
    /** 转速平滑系数 (每 tick 逼近目标的比例). <= 0 表示立即切换. */
    public float spinSmooth = 0.15f;

    /** 段的基准角 (世界坐标, 度), 不含自转. 由父能力写入. */
    public transient float baseOffset;
    /** 所属组合能力的 id, 用于汇总护盾条时只统计自己的段. */
    public transient int group;
    /** 当前累计自转角. */
    protected transient float spinAngle;
    /** 当前实际转速, 用于平滑. */
    protected transient float currentSpeed;
    protected transient boolean initialized;

    /**
     * 破碎特效: 参数里带的是"破碎那一刻"的段几何.
     *
     * <p>{@code e.x/e.y} 是段中心, {@code e.rotation} 是段中心角,
     * {@code e.data} 是段本身 (只读它的 radius/width/angle).</p>
     */
    public static final Effect arcBreak = new Effect(40f, e -> {
        if(!(e.data instanceof SpinningShieldArcAbility ab)) return;

        Lines.stroke(3f * e.fout(), e.color);
        Lines.arc(e.x, e.y, ab.radius + ab.width/2f, ab.angle / 360f, e.rotation - ab.angle/2f);
        Lines.arc(e.x, e.y, ab.radius - ab.width/2f, ab.angle / 360f, e.rotation - ab.angle/2f);

        //两端的封口线, 和原版保持一致.
        for(int i : Mathf.signs){
            float angle = e.rotation - ab.angle/2f * i;
            float px = e.x + Angles.trnsx(angle, ab.radius + ab.width/2f);
            float py = e.y + Angles.trnsy(angle, ab.radius + ab.width/2f);
            float px1 = e.x + Angles.trnsx(angle, ab.radius - ab.width/2f);
            float py1 = e.y + Angles.trnsy(angle, ab.radius - ab.width/2f);
            Lines.line(px, py, px1, py1);
        }
    });

    private static Unit paramUnit;
    private static SpinningShieldArcAbility paramField;
    private static final Vec2 paramPos = new Vec2();

    private static final Cons<Bullet> shieldConsumer = b -> {
        if(b.team != paramUnit.team && b.type.absorbable && paramField.data > 0 &&
            !(b.within(paramPos, paramField.radius - paramField.width) && paramPos.within(b.x - b.deltaX, b.y - b.deltaY, paramField.radius - paramField.width)) &&
            (Tmp.v1.set(b).add(b.deltaX, b.deltaY).within(paramPos, paramField.radius + paramField.width) || b.within(paramPos, paramField.radius + paramField.width)) &&
            (Angles.within(paramPos.angleTo(b), paramUnit.rotation + paramField.angleOffset, paramField.angle / 2f) || Angles.within(paramPos.angleTo(b.x + b.deltaX, b.y + b.deltaY), paramUnit.rotation + paramField.angleOffset, paramField.angle / 2f))){

            if(paramField.chanceDeflect > 0f && b.vel.len() >= 0.1f && b.type.reflectable && Mathf.chance(paramField.chanceDeflect)){

                paramField.deflectSound.at(paramPos, Mathf.random(0.9f, 1.1f));

                //把子弹退回到碰撞前, 再按法线反射.
                b.trns(-b.vel.x, -b.vel.y);

                float nx = b.x - paramPos.x, ny = b.y - paramPos.y;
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

            //破碎: 用当前段的几何播特效, 而不是原版"取第一个 ShieldArcAbility"的写法.
            if(paramField.data <= b.damage()){
                paramField.data -= paramField.cooldown * paramField.regen;

                paramField.spawnBreak(paramUnit);
                paramField.breakSound.at(paramPos.x, paramPos.y);
            }

            paramField.data -= b.type.shieldDamage(b);
            paramField.alpha = 1f;
        }
    };

    private static final Cons<Unit> unitConsumer = unit -> {
        if(paramField.data > 0 && unit.targetable(paramUnit.team) &&
            !(unit.within(paramPos, paramField.radius - paramField.width) && paramPos.within(unit.x - unit.deltaX, unit.y - unit.deltaY, paramField.radius - paramField.width)) &&
            (Tmp.v1.set(unit).add(unit.deltaX, unit.deltaY).within(paramPos, paramField.radius + paramField.width) || unit.within(paramPos, paramField.radius + paramField.width)) &&
            (Angles.within(paramPos.angleTo(unit), paramUnit.rotation + paramField.angleOffset, paramField.angle / 2f) || Angles.within(paramPos.angleTo(unit.x + unit.deltaX, unit.y + unit.deltaY), paramUnit.rotation + paramField.angleOffset, paramField.angle / 2f))){

            if(unit.isMissile() && paramField.missileUnitMultiplier >= 0f){
                Call.unitSafeDeath(unit);
                Fx.absorb.at(unit);
                paramField.pushEffect.at(unit.x, unit.y, paramUnit.team.color);

                paramField.data -= unit.health() * paramField.missileUnitMultiplier * Vars.state.rules.unitDamage(unit.team);
                paramField.alpha = 1f;

            }else if(paramField.pushUnits && (paramField.pushDiffLayer || paramUnit.isFlying() == unit.isFlying())){

                float reach = paramField.radius + paramField.width;
                float overlapDst = reach - unit.dst(paramPos);

                if(overlapDst > 0){
                    if(Angles.angleDist(unit.angleTo(paramPos), unit.vel.angle()) < 90f){
                        unit.vel.setZero();
                    }
                    unit.move(Tmp.v1.set(unit).sub(paramPos).setLength(overlapDst + 0.01f));

                    if(Mathf.chanceDelta(0.3f * Time.delta)){
                        paramField.pushEffect.at(unit.x, unit.y, paramUnit.team.color);
                    }
                }
            }
        }
    };

    public SpinningShieldArcAbility(){
    }

    @Override
    public void init(UnitType type){
        //baseOffset 默认取配置的 angleOffset; 父能力会显式覆盖成计算出的段中心角.
        if(!initialized){
            baseOffset = angleOffset;
            initialized = true;
        }
    }

    @Override
    public void created(Unit unit){
        super.created(unit);
        spinAngle = 0f;
        currentSpeed = spinSpeed;
    }

    @Override
    public void update(Unit unit){
        float target = spinSpeed * (unit.isShooting ? attackSpinMultiplier : 1f);

        if(spinSmooth <= 0.0001f){
            currentSpeed = target;
        }else{
            currentSpeed += (target - currentSpeed) * Mathf.clamp(spinSmooth * Time.delta);
        }

        spinAngle += currentSpeed * Time.delta / 60f;
        //保持在 (-360, 360) 内, 避免长时间运行后浮点精度下降.
        if(spinAngle >= 360f || spinAngle <= -360f){
            spinAngle %= 360f;
        }

        //原版所有判定都读 unit.rotation + angleOffset, 这里把它替换成世界坐标的基准角 + 自转角.
        angleOffset = baseOffset + spinAngle - unit.rotation;

        // === 以下逻辑复制自 ShieldArcAbility.update, 只把破碎特效换成 spawnBreak ===
        if(data < scaledMax(unit)){
            data += Time.delta * regen;
        }

        boolean active = data > 0 && (unit.isShooting || !whenShooting);
        alpha = Math.max(alpha - Time.delta/10f, 0f);

        if(active){
            widthScale = Mathf.lerpDelta(widthScale, 1f, 0.06f);
            paramUnit = unit;
            paramField = this;
            paramPos.set(x, y).rotate(unit.rotation - 90f).add(unit);

            float reach = radius + width;
            Groups.bullet.intersect(paramPos.x - reach, paramPos.y - reach, reach * 2f, reach * 2f, shieldConsumer);
            Units.nearbyEnemies(paramUnit.team, paramPos.x - reach, paramPos.y - reach, reach * 2f, reach * 2f, unitConsumer);
        }else{
            widthScale = Mathf.lerpDelta(widthScale, 0f, 0.11f);
        }
    }

    /** 用当前段的"破碎瞬间"几何播放特效. */
    protected void spawnBreak(Unit unit){
        arcBreak.at(paramPos.x, paramPos.y, baseOffset + spinAngle,
            color == null ? unit.type.shieldColor(unit) : color, this);
    }

    @Override
    public void displayBars(Unit unit, Table bars){
        //由父能力统一显示一条汇总护盾条, 避免每个段各占一行.
    }
}
