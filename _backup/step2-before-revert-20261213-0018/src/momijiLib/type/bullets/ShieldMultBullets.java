package momijiLib.type.bullets;

import mindustry.entities.bullet.*;
import mindustry.gen.Bullet;
import mindustry.gen.Hitboxc;
import mindustry.mod.ClassMap;

/**
 * 原版每一个子弹类对应的"护盾倍率"分支版本.
 *
 * <p>用法: 把这些类注册进 {@link ClassMap} 之后, JSON 里就能直接写它们的短名,
 * 例如 {@code {"type": "ShieldMultBasicBulletType", "damage": 10, "shieldDamageMultiplier": 0.2}}.
 * 它们和原版子弹类的字段完全一致, 只是命中单位时会让护盾吃倍率 (语义见 {@link ShieldDamageHandler}).</p>
 *
 * <p>注意: 命中判定走 {@code hitEntity} 的类型才会生效 (见文件下半部分"生效"区域);
 * 原版用 {@code Damage.collideLine} / {@code collidePoint} / {@code Lightning} 一次性结算的类型
 * (激光、轨道炮、霰片、点弹、持续光束等), 原版本身就不吃这个倍率, 子类同样无法介入,
 * 这些类仅作为类型对应保留.</p>
 *
 * @since 2026-10-31
 * @author Momiji142857 (with DeepSeek)
 */
public final class ShieldMultBullets{

    private ShieldMultBullets(){
    }

    /** 把全部分支类型注册进 {@link ClassMap}, 供 JSON 的 {@code type} 字段使用. 可重复调用. */
    public static void register(){
        ClassMap.classes.put("ShieldMultBulletType", ShieldMultBulletType.class);
        ClassMap.classes.put("ShieldMultBasicBulletType", ShieldMultBasicBulletType.class);
        ClassMap.classes.put("ShieldMultArtilleryBulletType", ShieldMultArtilleryBulletType.class);
        ClassMap.classes.put("ShieldMultMissileBulletType", ShieldMultMissileBulletType.class);
        ClassMap.classes.put("ShieldMultFlakBulletType", ShieldMultFlakBulletType.class);
        ClassMap.classes.put("ShieldMultLaserBoltBulletType", ShieldMultLaserBoltBulletType.class);
        ClassMap.classes.put("ShieldMultFireBulletType", ShieldMultFireBulletType.class);
        ClassMap.classes.put("ShieldMultInterceptorBulletType", ShieldMultInterceptorBulletType.class);
        ClassMap.classes.put("ShieldMultEmpBulletType", ShieldMultEmpBulletType.class);
        ClassMap.classes.put("ShieldMultBombBulletType", ShieldMultBombBulletType.class);
        ClassMap.classes.put("ShieldMultExplosionBulletType", ShieldMultExplosionBulletType.class);
        ClassMap.classes.put("ShieldMultLiquidBulletType", ShieldMultLiquidBulletType.class);
        ClassMap.classes.put("ShieldMultSpaceLiquidBulletType", ShieldMultSpaceLiquidBulletType.class);
        ClassMap.classes.put("ShieldMultMultiBulletType", ShieldMultMultiBulletType.class);
        ClassMap.classes.put("ShieldMultEmptyBulletType", ShieldMultEmptyBulletType.class);

        //下面这些类型原版不走 hitEntity, 保留只是为了 JSON 里的类型对应
        ClassMap.classes.put("ShieldMultContinuousBulletType", ShieldMultContinuousBulletType.class);
        ClassMap.classes.put("ShieldMultContinuousFlameBulletType", ShieldMultContinuousFlameBulletType.class);
        ClassMap.classes.put("ShieldMultContinuousLaserBulletType", ShieldMultContinuousLaserBulletType.class);
        ClassMap.classes.put("ShieldMultLaserBulletType", ShieldMultLaserBulletType.class);
        ClassMap.classes.put("ShieldMultRailBulletType", ShieldMultRailBulletType.class);
        ClassMap.classes.put("ShieldMultPointBulletType", ShieldMultPointBulletType.class);
        ClassMap.classes.put("ShieldMultPointLaserBulletType", ShieldMultPointLaserBulletType.class);
        ClassMap.classes.put("ShieldMultSapBulletType", ShieldMultSapBulletType.class);
        ClassMap.classes.put("ShieldMultShrapnelBulletType", ShieldMultShrapnelBulletType.class);
        ClassMap.classes.put("ShieldMultLightningBulletType", ShieldMultLightningBulletType.class);
        ClassMap.classes.put("ShieldMultMassDriverBolt", ShieldMultMassDriverBolt.class);
    }

    //region 生效: 命中走 hitEntity

    public static class ShieldMultBulletType extends BulletType{
        public ShieldMultBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    public static class ShieldMultBasicBulletType extends BasicBulletType{
        public ShieldMultBasicBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    public static class ShieldMultArtilleryBulletType extends ArtilleryBulletType{
        public ShieldMultArtilleryBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    public static class ShieldMultMissileBulletType extends MissileBulletType{
        public ShieldMultMissileBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    public static class ShieldMultFlakBulletType extends FlakBulletType{
        public ShieldMultFlakBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    public static class ShieldMultLaserBoltBulletType extends LaserBoltBulletType{
        public ShieldMultLaserBoltBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    public static class ShieldMultFireBulletType extends FireBulletType{
        public ShieldMultFireBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    public static class ShieldMultInterceptorBulletType extends InterceptorBulletType{
        public ShieldMultInterceptorBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    public static class ShieldMultEmpBulletType extends EmpBulletType{
        public ShieldMultEmpBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    public static class ShieldMultBombBulletType extends BombBulletType{
        public ShieldMultBombBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    public static class ShieldMultExplosionBulletType extends ExplosionBulletType{
        public ShieldMultExplosionBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    public static class ShieldMultLiquidBulletType extends LiquidBulletType{
        public ShieldMultLiquidBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    public static class ShieldMultSpaceLiquidBulletType extends SpaceLiquidBulletType{
        public ShieldMultSpaceLiquidBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    public static class ShieldMultMultiBulletType extends MultiBulletType{
        public ShieldMultMultiBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    public static class ShieldMultEmptyBulletType extends EmptyBulletType{
        public ShieldMultEmptyBulletType(){}
        @Override
        public void hitEntity(Bullet b, Hitboxc entity, float health){
            super.hitEntity(b, entity, ShieldDamageHandler.prepare(this, b, entity, health));
        }
    }

    //endregion

    //region 不生效: 原版用 collideLine / collidePoint / Lightning 结算

    /** 原版在 {@code update()} 里用 {@code Damage.collideLine} 结算. */
    public static class ShieldMultContinuousBulletType extends ContinuousBulletType{
        public ShieldMultContinuousBulletType(){}
    }

    /** 原版用 {@code Damage.collideLine} 结算. */
    public static class ShieldMultContinuousFlameBulletType extends ContinuousFlameBulletType{
        public ShieldMultContinuousFlameBulletType(){}
    }

    /** 原版用 {@code Damage.collideLine} 结算. */
    public static class ShieldMultContinuousLaserBulletType extends ContinuousLaserBulletType{
        public ShieldMultContinuousLaserBulletType(){}
    }

    /** 原版在 {@code init()} 里用 {@code Damage.collideLaser} 结算. */
    public static class ShieldMultLaserBulletType extends LaserBulletType{
        public ShieldMultLaserBulletType(){}
    }

    /** 原版在 {@code init()} 里用 {@code Damage.collideLine} 结算. */
    public static class ShieldMultRailBulletType extends RailBulletType{
        public ShieldMultRailBulletType(){}
    }

    /** 原版在 {@code init()} 里自己做 linecast 结算. */
    public static class ShieldMultPointBulletType extends PointBulletType{
        public ShieldMultPointBulletType(){}
    }

    /** 原版在 {@code update()} 里用 {@code Damage.collidePoint} 结算. */
    public static class ShieldMultPointLaserBulletType extends PointLaserBulletType{
        public ShieldMultPointLaserBulletType(){}
    }

    /** 原版在 {@code init()} 里自己做 linecast 结算. */
    public static class ShieldMultSapBulletType extends SapBulletType{
        public ShieldMultSapBulletType(){}
    }

    /** 原版在 {@code init()} 里用 {@code Damage.collideLaser} 结算. */
    public static class ShieldMultShrapnelBulletType extends ShrapnelBulletType{
        public ShieldMultShrapnelBulletType(){}
    }

    /** 原版通过 {@code Lightning.create} 结算. */
    public static class ShieldMultLightningBulletType extends LightningBulletType{
        public ShieldMultLightningBulletType(){}
    }

    /** 原版用 {@code Damage.dynamicExplosion} 结算. */
    public static class ShieldMultMassDriverBolt extends MassDriverBolt{
        public ShieldMultMassDriverBolt(){}
    }

    //endregion
}
