package momijiLib.entities.part;

import arc.graphics.Color;
import arc.math.Mathf;

/**
 * 跟随主体生命值的 {@link ArcPart}; 没有主体上下文时 (子弹) 改用子弹存在时间.<p>
 * 与其它 Health 部件同一套语义: 满血取起始值, 空血取目标值, 中间线性过渡.
 * 对扇形来说"起始值"就是扫过角度为 0 (什么都不画), "目标值"是扫满
 * {@link #startAngle} → {@link #endAngle}, 所以默认是**受伤时扇形逐渐长满**;
 * 想反过来 (满血扫满 / 空血为空) 把 {@link #invertHealth} 设为 true.<p>
 * 颜色与扫过角度是分开的: 颜色始终按"满血 = {@link #color}, 空血 = {@link #colorTo}"插值,
 * 不受 {@link #invertHealth} 影响, 所以把扇形反过来也不会把颜色一起翻过来.<p>
 * 子弹: 没有单位/建筑上下文, 进度改用 {@code params.life}
 * (原版 {@code BulletType.drawParts} 里就是 {@code b.fin()}), 扇形随存在时间从空长到满,
 * 颜色从 {@link #color} 过渡到 {@link #colorTo}; {@link #radiusTo} / {@link #strokeTo} 也按存在时间插值.<p>
 * 适用位置: 单位武器 ({@link momijiLib.type.weapons.StatefulWeapon})、单位本体
 * ({@link momijiLib.type.units.HealthUnitType})、炮塔 ({@link momijiLib.world.draw.HealthDrawTurret})、
 * 普通方块 ({@link momijiLib.world.draw.HealthDrawBlockParts}) 都直接可用;
 * 子弹部件挂在 {@code BulletType.parts} 即可, 不需要额外类型或注入器.<p>
 * 把 {@link #useHealthProgress} 设为 false 可以让它退回普通 {@link ArcPart} 的行为
 * (进度和颜色都回到 {@link #progress}).<p>
 * 上下限都是 0~1 的百分比, 不是实际生命值.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see ArcPart
 * @see PartContext
 * @since 2026-11-09
 */
public class HealthArcPart extends ArcPart{

    /** 生命值比例上限 (0~1): 高于/等于该值时取起始值 */
    public float maxHealth = 1f;

    /** 生命值比例下限 (0~1): 低于/等于该值时取目标值 */
    public float minHealth = 0f;

    /**
     * 是否用"生命值"作为进度源 (子弹则用存在时间).<p>
     * <b>默认 true</b>: 扫过角度与颜色都按生命值/存在时间走.<p>
     * 设为 false 时退回普通 {@link ArcPart} 的行为: 进度由 {@link #progress} 驱动,
     * 也就是原版部件在不同位置上的默认值 (单位本体 = 对应武器的攻击预热,
     * 单位武器 / 炮塔 = 开火预热, 子弹 = 存活时间比例), 颜色也按进度插值.
     */
    public boolean useHealthProgress = true;

    /** true 时满血扫满、空血为空 (默认相反); 只影响扫过角度, 不影响颜色, 也不影响子弹 */
    public boolean invertHealth = false;

    /** 调试用: 打开后每秒向日志打印一次当前生命值比例与上下文来源 */
    public boolean debug = false;

    /**
     * 生命值/存在时间进度源: 满血 (或出生) 0, 空血 (或消亡) 1,
     * 与 {@link ArcPart} "起始角 → 目标角"的方向一致.
     */
    private final PartProgress drive = p -> {
        float fin = PartContext.healthLerp(minHealth, maxHealth);

        if(fin >= 0f){
            return invertHealth ? fin : 1f - fin;
        }

        //没有单位/建筑上下文, 按子弹存在时间
        return Mathf.clamp(p.life);
    };

    /** 颜色插值结果载体: 用自有 Color 而不是共享的 Tmp.c1, 避免与官方内部绘制相互覆盖 */
    private final Color dynamicColor = new Color();

    @Override
    public void load(String name){
        super.load(name);

        //只换引用, lambda 在绘制时才读取生命值/存在时间, 所以 load 早于实例存在也没有影响
        if(useHealthProgress) progress = drive;
    }

    @Override
    public void draw(PartParams params){
        //默认与原版 ArcPart 完全一致: progress 决定扫过角度和颜色
        if(!useHealthProgress){
            super.draw(params);
            return;
        }

        float fin = PartContext.healthLerp(minHealth, maxHealth);

        if(debug) PartContext.debug("HealthArcPart", fin);

        //颜色单独插值: t = 0 对应色为 color, t = 1 对应色为 colorTo
        float t = fin >= 0f ? 1f - fin : Mathf.clamp(params.life);

        Color originalColor = color, originalColorTo = colorTo;

        if(originalColor != null && originalColorTo != null){
            color = dynamicColor.set(originalColor).lerp(originalColorTo, t);
            colorTo = null;
        }

        try{
            super.draw(params);
        }finally{
            color = originalColor;
            colorTo = originalColorTo;
        }
    }
}
