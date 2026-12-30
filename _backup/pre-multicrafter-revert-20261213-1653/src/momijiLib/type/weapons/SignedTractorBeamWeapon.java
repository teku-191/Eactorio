package momijiLib.type.weapons;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.TextureRegion;
import arc.math.Angles;
import arc.math.Mathf;
import arc.scene.ui.layout.Table;
import arc.util.Strings;
import arc.util.Time;
import arc.util.Tmp;
import mindustry.content.Fx;
import mindustry.content.StatusEffects;
import mindustry.entities.Units;
import mindustry.entities.bullet.BulletType;
import mindustry.entities.units.AIController;
import mindustry.entities.units.WeaponMount;
import mindustry.gen.Sounds;
import mindustry.gen.Teamc;
import mindustry.gen.Unit;
import mindustry.graphics.Drawf;
import mindustry.graphics.Layer;
import mindustry.type.StatusEffect;
import mindustry.type.UnitType;
import mindustry.type.Weapon;
import mindustry.world.meta.Stat;
import mindustry.world.meta.StatUnit;
import momijiLib.LibLoad;

import static mindustry.Vars.*;

/**
 * 单位用的“带符号差扰武器”最小可用版。
 *
 * <p>原版差扰是 {@code TractorBeamTurret}（Block），不能直接挂到 {@code UnitType.weapons}；
 * 这里把它最核心的东西搬进 {@link Weapon} 子类：索敌、转向、带符号冲量、激光绘制。</p>
 *
 * <p>冲量规则和 {@code SignedTractorBeamTurret} 一致:</p>
 * <pre>
 * signed = force + (1 - dist / range) * scaledForce
 * signed &gt; 0  -> 拉向炮口
 * signed &lt; 0  -> 推离炮口
 * 幅度 = abs(signed)
 * </pre>
 *
 * <p>当前版本做：AI 自动索敌、转向、推/拉、激光、可选持续伤害/状态。
 * 不再包含玩家手动瞄准; 不包含原版差扰的冷却液、效率、激活时间等 Block 机制。</p>
 *
 * <p><b>索敌:</b> {@code controllable = false}, 由 {@link Weapon#autoTarget} + {@link #findTarget}
 * 自动选择最近的敌方单位; 只作用于单位, 不对建筑施加冲量。</p>
 *
 * <p><b>同步:</b> 冲量/伤害/状态只在服务端执行（{@code net.client()} 时只画激光），
 * 避免客户端和服务端各推一次。</p>
 *
 * @since 2026-12-06
 * @author Momiji142857 (with DeepSeek)
 */
public class SignedTractorBeamWeapon extends Weapon{

    /** 武器有效距离。会同步到占位 BulletType 的 range，供 Weapon 的索敌/距离判断使用。 */
    public float beamRange = 200f;

    /** 恒定拉/推力; 负数表示推。 */
    public float force = 16f;
    /** 近距离额外拉/推力; 负数表示推。 */
    public float scaledForce = 9f;
    /** 每秒持续伤害; 0 表示纯推/拉。 */
    public float damage = 0f;

    /** 可选状态。 */
    public StatusEffect status = StatusEffects.none;
    public float statusDuration = 300f;
    public float statusChance = 1f;

    /** 索敌类型。 */
    public boolean targetAir = true, targetGround = true;

    /** 激光参数。 */
    public float laserWidth = 0.6f;
    public Color laserColor = Color.white.cpy();
    public TextureRegion laser, laserEnd;

    /** 光束贴图名; 默认原版 laser-white。自定义时在 assets/sprites/ 放同名 png。 */
    public String laserSprite = "laser-white";
    /** 光束末端贴图名; 留空则自动用 laserSprite + "-end"; 找不到时会退回 laserSprite。 */
    public String laserEndSprite = "";

    public SignedTractorBeamWeapon(){
        this("signed-tractor-beam");
    }

    public SignedTractorBeamWeapon(String name){
        super(name);

        //占位 BulletType: 不发射, 只给 Weapon 提供 range / collides 信息
        bullet = new BulletType(){{
            maxRange = beamRange;
            range = beamRange;
            damage = 0f;
            collidesAir = true;
            collidesGround = true;
            hitEffect = shootEffect = smokeEffect = despawnEffect = Fx.none;
        }};

        reload = 1f;
        predictTarget = false;
        autoTarget = true;
        controllable = false;
        rotate = true;
        rotateSpeed = 12f;
        shootCone = 6f;
        useAttackRange = false;
        targetInterval = 10f;
        targetSwitchInterval = 20f;

        activeSound = Sounds.beamParallax;
        activeSoundVolume = 0.9f;
        shootSound = Sounds.none;
        recoil = 0f;
    }

    @Override
    public void init(){
        //手动瞄准已移除; 强制走 Weapon 的 autoTarget 逻辑, 避免旧 JSON 里的 controllable=true 让武器完全不索敌
        controllable = false;

        super.init();

        if(bullet != null){
            bullet.range = beamRange;
            bullet.maxRange = beamRange;
        }
    }

    @Override
    public float range(){
        return beamRange;
    }

    @Override
    public void load(){
        super.load();

        String sprite = laserSprite == null || laserSprite.isEmpty() ? "laser-white" : laserSprite;
        String endSprite = laserEndSprite == null || laserEndSprite.isEmpty() ? sprite + "-end" : laserEndSprite;

        laser = findBeam(sprite);
        laserEnd = findBeam(endSprite);

        //末端贴图缺失时退回主贴图, 避免画不出光束
        if(!laserEnd.found() && laser.found()){
            laserEnd = laser;
        }
    }

    /**
     * 先按原版/完整 atlas 名找; 找不到时再尝试本模组的前缀。
     * 模组的 sprites/ 目录会被自动加上 "modname-" 前缀, 所以 assets/sprites/my-laser.png
     * 实际 region 是 "momiji-lib-my-laser"; 这里允许 JSON 里只写 "my-laser"。
     */
    private TextureRegion findBeam(String name){
        TextureRegion region = Core.atlas.find(name);
        if(region.found()) return region;

        String mod = null;
        try{
            mod = LibLoad.modName();
        }catch(Exception ignored){
            //模组信息未就绪时退回原版 atlas 查找结果
        }

        if(mod != null && !mod.isEmpty()){
            region = Core.atlas.find(mod + "-" + name);
        }

        return region;
    }

    @Override
    public void addStats(UnitType u, Table t){
        t.add("[lightgray]" + Core.bundle.get("mj.weapon.type") + ": [white]"
            + Core.bundle.get("mj.weapon.signedTractor"));
        t.row();

        if(damage > 0f){
            t.add("[lightgray]" + Stat.damage.localized() + ": [white]"
                + Strings.autoFixed(damage * 60f, 2) + " " + StatUnit.perSecond.localized());
            t.row();
        }

        float closeForce = force + scaledForce;
        String mode = Math.abs(closeForce) <= 0.0001f
            ? Core.bundle.get("mj.weapon.none")
            : closeForce > 0f ? Core.bundle.get("mj.weapon.pull") : Core.bundle.get("mj.weapon.push");

        t.add(Core.bundle.format("mj.weapon.forceLine",
            Core.bundle.get("mj.weapon.force"), Strings.autoFixed(force, 2),
            Core.bundle.get("mj.weapon.near"), Strings.autoFixed(scaledForce, 2),
            mode, Core.bundle.get("mj.weapon.closeRange")));
        t.row();

        t.add("[lightgray]" + Stat.shootRange.localized() + ": [white]"
            + Strings.autoFixed(beamRange / tilesize, 2) + " " + StatUnit.blocks.localized());
        t.row();

        t.add("[lightgray]" + Stat.targetsAir.localized() + ": [white]" + targetAir
            + " [lightgray]/ " + Stat.targetsGround.localized() + ": [white]" + targetGround);

        if(status != StatusEffects.none){
            t.row();
            t.add(Core.bundle.format("mj.weapon.statusLine",
                Stat.status.localized(), status.localizedName,
                Strings.autoFixed(statusDuration / 60f, 1),
                Strings.autoFixed(statusChance * 100f, 0)));
        }
    }

    @Override
    public float dps(){
        return damage * 60f;
    }

    @Override
    protected Teamc findTarget(Unit unit, float x, float y, float range, boolean air, boolean ground){
        return Units.closestEnemy(unit.team, x, y, range, u -> u != unit && u.checkTarget(targetAir, targetGround));
    }

    /** CommandAI 的“停火”姿态会让 shouldFire() 返回 false; 玩家控制时没有 AI, 不拦截。 */
    private boolean commandAllowsFire(Unit unit){
        return !(unit.controller() instanceof AIController ai) || ai.shouldFire();
    }

    @Override
    protected boolean checkTarget(Unit unit, Teamc target, float x, float y, float range){
        return !(target instanceof Unit u)
            || u.team == unit.team
            || !u.isValid()
            || !u.within(x, y, range + u.hitSize / 2f)
            || !u.checkTarget(targetAir, targetGround);
    }

    @Override
    protected void shoot(Unit unit, WeaponMount mount, float shootX, float shootY, float rotation){
        //不发射正常子弹; 持续效果在 update() 里处理
    }

    @Override
    public void update(Unit unit, WeaponMount mount){
        super.update(unit, mount);

        //指挥模式的停火姿态: 不要继续施加拉力/伤害, 也不要画光束
        if(!commandAllowsFire(unit)){
            mount.shoot = false;
            return;
        }

        if(!(mount.target instanceof Unit target) || !target.isValid() || target.team == unit.team) return;
        if(!unit.canShoot() || !mount.shoot) return;
        if(!target.checkTarget(targetAir, targetGround)) return;

        //mount 原点
        float wx = unit.x + Angles.trnsx(unit.rotation - 90f, x, y);
        float wy = unit.y + Angles.trnsy(unit.rotation - 90f, x, y);

        //武器朝向 (mount.rotation 是相对单位的角度)
        float weaponAngle = unit.rotation + (rotate ? mount.rotation : baseRotation);
        float dest = Angles.angle(wx, wy, target.x, target.y);

        if(!Angles.within(weaponAngle, dest, shootCone)) return;
        if(!target.within(wx, wy, range() + target.hitSize / 2f)) return;

        //只让服务端施加物理/伤害, 客户端只负责激光表现
        if(net.client()) return;

        float signed = force + (1f - target.dst(wx, wy) / range()) * scaledForce;
        float magnitude = Math.abs(signed);

        if(magnitude > 0.0001f){
            //目标 -> 炮口 = 拉拽方向
            Tmp.v1.set(wx, wy).sub(target.x, target.y);

            if(signed < 0f){
                Tmp.v1.scl(-1f); //负值翻成推力方向
            }

            target.impulseNet(Tmp.v1.limit(magnitude * Time.delta));
        }

        if(damage > 0f){
            target.damageContinuousPierce(damage * Time.delta * unit.damageMultiplier() * state.rules.unitDamage(unit.team));
        }

        if(status != StatusEffects.none && Mathf.chance(statusChance)){
            target.apply(status, statusDuration);
        }
    }

    @Override
    public void draw(Unit unit, WeaponMount mount){
        super.draw(unit, mount);

        if(!(mount.target instanceof Unit target) || !target.isValid() || !unit.canShoot() || !mount.shoot) return;
        if(mount.warmup <= 0.001f) return;

        float z = Draw.z();
        float rotation = unit.rotation - 90f;
        float wx = unit.x + Angles.trnsx(rotation, x, y);
        float wy = unit.y + Angles.trnsy(rotation, x, y);
        float weaponRotation = rotation + (rotate ? mount.rotation : baseRotation);
        float weaponAngle = unit.rotation + (rotate ? mount.rotation : baseRotation);

        if(!Angles.within(weaponAngle, Angles.angle(wx, wy, target.x, target.y), shootCone)) return;
        if(!target.within(wx, wy, range() + target.hitSize / 2f)) return;

        float sx = wx + Angles.trnsx(weaponRotation, shootX, shootY);
        float sy = wy + Angles.trnsy(weaponRotation, shootX, shootY);

        Draw.z(Layer.bullet);
        Draw.color(laserColor);
        Drawf.laser(laser, laserEnd, sx, sy, target.x, target.y, laserWidth * Mathf.clamp(mount.warmup));
        Draw.reset();
        Draw.z(z);
    }
}
