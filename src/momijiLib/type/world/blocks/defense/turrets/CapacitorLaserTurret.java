/* 作者: teku191, deepseek-flash */
package momijiLib.type.world.blocks.defense.turrets;

import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.bullet.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.defense.turrets.LaserTurret;
import mindustry.world.blocks.defense.turrets.PowerTurret;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.world.consumers.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/**
 * 带电容量的激光炮塔: {@link CapacitorPowerTurret} + 原版 {@code LaserTurret} 的持续光束逻辑.
 *
 * <p>原版 LaserTurret 直接 extends PowerTurret, Java 单继承没法再继承我们的 CapacitorPowerTurret,
 * 所以这里把 LaserTurret 的字段 / setStats / init / LaserTurretBuild 的持续光束逻辑整份搬过来, 只把父类换成
 * {@link CapacitorPowerTurret}、建筑父类换成 {@link CapacitorPowerTurret.CapacitorPowerTurretBuild}.</p>
 *
 * <p>建筑类 {@link CapacitorLaserTurretBuild} 是 static 的, 取外层方块字段时统一用 {@code (Turret)block}
 * (以及 {@link #shootDuration()} / {@link #firingMoveFract()} 两个小取值方法) —— 这样同一个建筑类既能用于本模组的
 * {@link CapacitorLaserTurret}, 也能用于原地改造过的原版 meltdown ({@code LaserTurret}).</p>
 */
public class CapacitorLaserTurret extends CapacitorPowerTurret{
    public float firingMoveFract = 0.25f;
    public float shootDuration = 100f;

    public CapacitorLaserTurret(String name){
        super(name);

        coolantMultiplier = 1f;

        buildType = () -> new CapacitorLaserTurretBuild(this);
    }

    @Override
    public void setStats(){
        super.setStats();

        stats.remove(Stat.booster);
        if(coolant != null){
            stats.add(Stat.input, StatValues.boosters(reload, coolant.amount, coolantMultiplier, false, this::consumesLiquid));
        }
    }

    @Override
    public void init(){
        super.init();

        if(coolant == null){
            coolant = findConsumer(c -> c instanceof ConsumeLiquidBase);
        }
    }

    public static class CapacitorLaserTurretBuild extends CapacitorPowerTurretBuild{
        public final Seq<Turret.BulletEntry> bullets = new Seq<>();

        public CapacitorLaserTurretBuild(PowerTurret outer){
            super(outer);
        }

        protected Turret turret(){
            return (Turret)block;
        }

        protected float shootDuration(){
            if(block instanceof CapacitorLaserTurret c) return c.shootDuration;
            if(block instanceof LaserTurret l) return l.shootDuration;
            return 100f;
        }

        protected float firingMoveFract(){
            if(block instanceof CapacitorLaserTurret c) return c.firingMoveFract;
            if(block instanceof LaserTurret l) return l.firingMoveFract;
            return 0.25f;
        }

        @Override
        protected void updateCooling(){
            //do nothing, cooling is irrelevant here
        }

        @Override
        public boolean shouldConsume(){
            //still consumes power when bullet is around
            if(bullets.any() || isActive()) return true;
            return isShooting;
        }

        @Override
        public void placed(){
            super.placed();

            reloadCounter = turret().reload;
        }

        @Override
        public void updateTile(){
            super.updateTile();

            bullets.removeAll(b -> !b.bullet.isAdded() || b.bullet.type == null || b.life <= 0f || b.bullet.owner != this);

            if(bullets.any()){

                for(var entry : bullets){
                    Turret t = turret();
                    float
                    bulletX = x + Angles.trnsx(rotation - 90, t.shootX + entry.x, t.shootY + entry.y),
                    bulletY = y + Angles.trnsy(rotation - 90, t.shootX + entry.x, t.shootY + entry.y),
                    angle = rotation + entry.rotation;

                    entry.bullet.rotation(angle);
                    entry.bullet.set(bulletX, bulletY);
                    entry.bullet.time = entry.bullet.type.lifetime * entry.bullet.type.optimalLifeFract;
                    entry.bullet.keepAlive = true;
                    entry.life -= Time.delta * timeScale / Math.max(efficiency, 0.00001f);
                }

                wasShooting = true;
                heat = 1f;
                curRecoil = 1f;
            }else if(reloadCounter > 0){
                Turret t = turret();

                if(t.coolant != null){
                    //TODO does not handle multi liquid req?
                    Liquid liquid = liquids.current();
                    float maxUsed = t.coolant.amount;
                    float used = (cheating() ? maxUsed : Math.min(liquids.get(liquid), maxUsed)) * delta();
                    reloadCounter -= used * liquid.heatCapacity * t.coolantMultiplier;
                    liquids.remove(liquid, used);

                    if(Mathf.chance(0.06 * used)){
                        t.coolEffect.at(x + Mathf.range(t.size * tilesize / 2f), y + Mathf.range(t.size * tilesize / 2f));
                    }
                }else{
                    reloadCounter -= edelta();
                }
            }
        }

        @Override
        public float progress(){
            return 1f - Mathf.clamp(reloadCounter / turret().reload);
        }

        @Override
        protected void updateReload(){
            //updated in updateTile() depending on coolant
        }

        @Override
        protected void updateShooting(){
            if(bullets.any()){
                return;
            }

            if(reloadCounter <= 0 && efficiency > 0 && !charging() && shootWarmup >= turret().minWarmup){
                BulletType type = peekAmmo();

                shoot(type);

                reloadCounter = turret().reload;
            }
        }

        @Override
        protected void turnToTarget(float targetRot){
            rotation = Angles.moveToward(rotation, targetRot, efficiency * turret().rotateSpeed * delta() * (bullets.any() ? firingMoveFract() : 1f));
        }

        @Override
        protected void handleBullet(@Nullable Bullet bullet, float offsetX, float offsetY, float angleOffset){
            if(bullet != null){
                bullets.add(new Turret.BulletEntry(bullet, offsetX, offsetY, angleOffset, shootDuration()));
            }
        }

        @Override
        public float activeSoundVolume(){
            return 1f;
        }

        @Override
        public boolean shouldActiveSound(){
            return bullets.any();
        }
    }
}
