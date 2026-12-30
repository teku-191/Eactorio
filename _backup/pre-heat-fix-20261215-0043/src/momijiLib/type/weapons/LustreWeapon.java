package momijiLib.type.weapons;

import arc.Core;
import arc.graphics.Color;
import arc.math.Angles;
import arc.math.Mathf;
import arc.scene.ui.layout.Table;
import arc.struct.ObjectMap;
import arc.util.Strings;
import arc.util.Time;
import mindustry.entities.Sized;
import mindustry.entities.UnitSorts;
import mindustry.entities.Units;
import mindustry.entities.bullet.PointLaserBulletType;
import mindustry.entities.units.AIController;
import mindustry.entities.units.WeaponMount;
import mindustry.gen.Building;
import mindustry.gen.Sounds;
import mindustry.gen.Teamc;
import mindustry.gen.Unit;
import mindustry.type.UnitType;
import mindustry.type.Weapon;
import mindustry.ui.Styles;
import mindustry.world.meta.Stat;
import mindustry.world.meta.StatUnit;
import mindustry.world.meta.StatValues;
import momijiLib.type.bullets.LustreBeamBulletType;

import static mindustry.Vars.*;

/**
 * 单位版“光辉”(lustre) 连续点激光武器。
 *
 * <p>原版光辉是 {@code ContinuousTurret} + {@code PointLaserBulletType}，
 * 并且用 {@code UnitSorts.strongest} 优先打最大生命值最高的目标。
 * 这里用 {@link Weapon} 的 {@code continuous/alwaysContinuous} 机制复刻：</p>
 * <ul>
 *     <li>持续点激光，伤害按 {@link PointLaserBulletType#damageInterval} 结算；</li>
 *     <li>AI 控制时自动索敌，优先最大生命值最高的单位；</li>
 *     <li>玩家控制时手动瞄准，参考原版 evoke 的 {@code controllable=true, autoTarget=false}；</li>
 *     <li>没有装填/弹药/冷却液；</li>
 *     <li>{@code shootCone = 15}，炮口转向目标/光标后才真正开火。</li>
 * </ul>
 *
 * <p>UI 只显示 DPS、射程、索敌类型和目标优先级，不显示装填/弹药等无关项。</p>
 *
 * <p><b>手动瞄准:</b> 玩家控制时 {@code mount.aimX/aimY} 由输入系统写入(光标位置)，
 * {@code mount.shoot} 由开火键控制；AI 控制时由 {@link #update} 自己选最强目标并写入 aim。
 * 因此同一个武器既能玩家手瞄，也能 AI 自动索敌。</p>
 *
 * @since 2026-12-07
 * @author Momiji142857 (with DeepSeek)
 */
public class LustreWeapon extends Weapon{

    /** 武器射程。会同步到 PointLaserBulletType 的 range。 */
    public float beamRange = 250f;
    /** 每次伤害结算的数值; 原版光辉是 210。 */
    public float damage = 210f;
    /** 对建筑伤害倍率; 原版光辉是 0.3。 */
    public float buildingDamageMultiplier = 0.3f;
    /** 伤害结算间隔 (tick); 原版是 5。 */
    public float damageInterval = 5f;
    /** 光束/命中颜色。 */
    public Color hitColor = Color.valueOf("fda981");
    /** 光束宽度倍率; 1 = 原版, 只有 bullet 是 LustreBeamBulletType 时生效。 */
    public float beamWidth = 1f;

    /**
     * 覆盖单位类型的 {@link UnitType#aimDst}: 玩家手动瞄准时的最小瞄准距离。
     * <0 = 不覆盖; 0 = 允许光束指向炮口位置。
     * 注意: aimDst 是单位类型级, 只有该单位类型的武器全部是 LustreWeapon 时才应用, 避免影响其他武器。
     */
    public float aimDst = -1f;

    /** 索敌类型。 */
    public boolean targetAir = true, targetGround = true;
    /** 是否把建筑作为目标并造成伤害; false 时 AI 不索敌建筑, 且建筑伤害为 0。 */
    public boolean targetBuildings = true;

    /**
     * true: 用本类的 beamRange/damage/buildingDamageMultiplier/damageInterval/hitColor 覆盖 bullet。
     * false: 完全使用 "bullet": { ... } 里的 PointLaserBulletType 字段; 此时射程用 bullet.range。
     */
    public boolean applyBulletStats = true;

    /**
     * true: 光束长度以当前炮口为基准, 用 mount 自己的 beamLength 平滑, 不再使用上一帧世界落点;
     * false: 使用 Weapon 默认的世界坐标落点平滑 (原版 ContinuousTurret 行为)。
     */
    public boolean relativeAim = true;

    public LustreWeapon(){
        this("lustre-weapon");
    }

    public LustreWeapon(String name){
        super(name);

        bullet = new LustreBeamBulletType();

        continuous = true;
        alwaysContinuous = true;
        reload = 1f;

        autoTarget = false;
        controllable = true;
        predictTarget = false;
        rotate = true;
        rotateSpeed = 0.9f;
        shootCone = 15f;
        shootWarmupSpeed = 0.08f;
        aimChangeSpeed = 0.9f;
        shootY = 0.5f;

        targetInterval = 10f;
        targetSwitchInterval = 20f;
        mountType = LustreMount::new;

        activeSound = Sounds.beamLustre;
        activeSoundVolume = 1f;
        shootSound = Sounds.none;
        recoil = 0f;
        useAttackRange = true;
        display = true;
        showStatSprite = false;
    }

    @Override
    public void init(){
        super.init();

        if(bullet instanceof PointLaserBulletType laser){
            if(applyBulletStats){
                laser.damage = damage;
                laser.buildingDamageMultiplier = buildingDamageMultiplier;
                laser.damageInterval = damageInterval;
                laser.hitColor = hitColor;
                laser.range = beamRange;
                laser.maxRange = beamRange;

                if(laser instanceof LustreBeamBulletType beam){
                    beam.beamWidth = beamWidth;
                }
            }

            //即使 bullet 自己配了建筑伤害, targetBuildings=false 也强制归零
            if(!targetBuildings){
                laser.buildingDamageMultiplier = 0f;
            }
        }
    }

    @Override
    public float range(){
        return applyBulletStats || bullet == null ? beamRange : bullet.range;
    }

    @Override
    public void update(Unit unit, WeaponMount mount){
        //玩家输入在 WeaponsComp.aim() 里会按 UnitType.aimDst 夹取 mount.aim;
        //这里覆盖它, 让光束能落到最小瞄准圈内部. 为避免影响同单位的其他武器, 只在全武器都是本类时应用.
        if(aimDst >= 0f && unit.isPlayer()){
            boolean allLustre = true;
            for(Weapon weapon : unit.type.weapons){
                if(!(weapon instanceof LustreWeapon)){
                    allLustre = false;
                    break;
                }
            }

            if(allLustre){
                unit.type.aimDst = aimDst;
            }
        }

        if(!unit.isPlayer()){
            //AI: 自己做索敌, 因为 controllable=true 时 Weapon.update 不会走 autoTarget 分支
            float mountX = unit.x + Angles.trnsx(unit.rotation - 90f, x, y);
            float mountY = unit.y + Angles.trnsy(unit.rotation - 90f, x, y);

            if((mount.retarget -= Time.delta) <= 0f){
                mount.target = findTarget(unit, mountX, mountY, range(), bullet.collidesAir, bullet.collidesGround);
                mount.retarget = mount.target == null ? targetInterval : targetSwitchInterval;
            }

            if(mount.target != null && checkTarget(unit, mount.target, mountX, mountY, range())){
                mount.target = null;
            }

            if(!targetBuildings && mount.target instanceof Building){
                mount.target = null;
            }

            if(mount.target != null){
                mount.aimX = mount.target.x();
                mount.aimY = mount.target.y();
                mount.shoot = mount.rotate = mount.target.within(mountX, mountY,
                    range() + Math.abs(shootY) + (mount.target instanceof Sized s ? s.hitSize() / 2f : 0f)) && unit.canShoot();
            }else{
                mount.shoot = mount.rotate = false;
            }
        }

        //指挥模式的停火姿态: 立即切断持续光束
        if(!commandAllowsFire(unit)){
            if(mount.bullet != null){
                mount.bullet.remove();
                mount.bullet = null;
            }
            mount.shoot = false;
        }

        super.update(unit, mount);

        if(mount.bullet != null){
            float bx = mount.bullet.x, by = mount.bullet.y;

            if(relativeAim && mount instanceof LustreMount lm){
                //相对炮口的长度: 每帧从当前炮口和当前 aim 重新计算, 不读取上一帧世界落点
                float desired = Math.min(Mathf.dst(bx, by, mount.aimX, mount.aimY), range());

                if(lm.beamLength <= 0f){
                    lm.beamLength = desired;
                }else{
                    lm.beamLength = Mathf.approachDelta(lm.beamLength, desired, aimChangeSpeed);
                }

                lm.beamLength = Math.min(lm.beamLength, range());

                //mount.bullet.rotation() 已经是世界角度; 不要再 -90
                float angle = rotate ? mount.bullet.rotation() : Angles.angle(bx, by, mount.aimX, mount.aimY);
                mount.bullet.aimX = bx + Angles.trnsx(angle, lm.beamLength);
                mount.bullet.aimY = by + Angles.trnsy(angle, lm.beamLength);
                mount.lastLength = lm.beamLength;
            }else{
                //关闭 relativeAim 时至少保证世界落点不会超出射程
                float dx = mount.bullet.aimX - bx, dy = mount.bullet.aimY - by;
                float len = Mathf.dst(dx, dy);
                float max = range();

                if(len > max && len > 0.0001f){
                    float scl = max / len;
                    mount.bullet.aimX = bx + dx * scl;
                    mount.bullet.aimY = by + dy * scl;
                    mount.lastLength = max;
                }
            }
        }
    }

    /** CommandAI 的“停火”姿态会让 shouldFire() 返回 false; 玩家控制时没有 AI, 不拦截。 */
    private boolean commandAllowsFire(Unit unit){
        return !(unit.controller() instanceof AIController ai) || ai.shouldFire();
    }

    @Override
    protected Teamc findTarget(Unit unit, float x, float y, float range, boolean air, boolean ground){
        //原版光辉的索敌: 优先最大生命值最高的单位, 没有单位时再考虑建筑
        return Units.bestTarget(unit.team, x, y, range,
            u -> u.checkTarget(targetAir, targetGround),
            b -> targetGround && targetBuildings,
            UnitSorts.strongest);
    }

    @Override
    public void addStats(UnitType u, Table t){
        //保留我们之前加的单位武器信息, 但放进和 StatValues.ammo 一样的灰色面板
        t.table(Styles.grayPanel, bt -> {
            bt.left().top().defaults().padRight(3).left();

            bt.add("[lightgray]" + Core.bundle.get("mj.weapon.type") + ": [stat]"
                + Core.bundle.get("mj.weapon.lustre"));
            bt.row();

            bt.add("[lightgray]" + Stat.shootRange.localized() + ": [stat]"
                + Strings.autoFixed(range() / tilesize, 2) + " " + StatUnit.blocks.localized());
            bt.row();

            bt.add("[lightgray]" + Stat.targetsAir.localized() + ": [stat]" + targetAir
                + " [lightgray]/ " + Stat.targetsGround.localized() + ": [stat]" + targetGround);
            bt.row();

            bt.add("[lightgray]" + Core.bundle.get("mj.weapon.buildings") + ": [stat]" + targetBuildings);

            bt.row();
            bt.add("[lightgray]" + Core.bundle.get("mj.weapon.targetPriority") + ": [stat]"
                + Core.bundle.get("mj.weapon.strongest"));
        }).padLeft(5).padTop(5).padBottom(0).growX().margin(0);

        //原版 ContinuousTurret/Lustre 的子弹字段表: 伤害、建筑伤害乘数、护盾倍率、穿透、状态等
        if(bullet != null){
            StatValues.ammo(ObjectMap.of(u, bullet)).display(t);
        }
    }

    @Override
    public float dps(){
        return bullet == null ? 0f : bullet.continuousDamage();
    }

    /** 保存相对炮口的光束长度, 让移动中的单位不会用旧世界落点做平滑。 */
    public static class LustreMount extends WeaponMount{
        public float beamLength;

        public LustreMount(Weapon weapon){
            super(weapon);
        }
    }
}
