package momijiLib.entities.part;

import arc.graphics.Color;
import mindustry.entities.part.HaloPart;
import mindustry.gen.Unit;

/**
 * 所有可变化的属性都跟随主体生命值的 {@link HaloPart}.<p>
 * 与 {@link HealthShapePart} 同一套机制: 把 HaloPart 全部"起始值 → 目标值"的成对属性接到生命值上,
 * 满血 (比例 >= {@link #maxHealth}) 时取起始值, 空血 (比例 <= {@link #minHealth}) 时取目标值, 中间线性过渡:
 * <ul>
 *     <li>{@link #radius} → {@link #radiusTo} (每个小图形的半径)</li>
 *     <li>{@link #stroke} → {@link #strokeTo} ({@link #hollow} 时的描边粗细)</li>
 *     <li>{@link #triLength} → {@link #triLengthTo} ({@link #tri} 时的三角长度)</li>
 *     <li>{@link #haloRadius} → {@link #haloRadiusTo} (小图形环绕的轨道半径)</li>
 *     <li>0 → {@link #moveX} / {@link #moveY} / {@link #shapeMoveRot} (整体位移与每个图形的旋转)</li>
 *     <li>{@link #color} → {@link #colorTo}</li>
 * </ul>
 * 没有"起始/目标"对的属性不受影响: {@link #x} / {@link #y} / {@link #shapeRotation} / {@link #haloRotation}
 * 是固定偏移, {@link #rotateSpeed} / {@link #haloRotateSpeed} 是持续旋转速度.<p>
 * 上下限都是 0~1 的百分比, 不是实际生命值.<p>
 * 需要 {@link PartContext} 里有当前主体: 单位武器用 {@link momijiLib.type.weapons.StatefulWeapon},
 * 单位本体用 {@link momijiLib.type.units.HealthUnitType}, 炮塔用 {@link momijiLib.world.draw.HealthDrawTurret},
 * 普通方块用 {@link momijiLib.world.draw.HealthDrawBlockParts}; 也可以在自定义 draw 里调用
 * {@link PartContext#begin(Unit)}. 没有上下文时按满血处理, 即全部取起始值.<p>
 * 几何属性由 {@link #useHealthProgress} 控制, 关掉后仍由 {@link #progress} 驱动, 但颜色始终跟随生命值.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see PartContext
 * @see HealthShapePart
 * @since 2026-11-09
 */
public class HealthHaloPart extends HaloPart{

    /** 生命值比例上限 (0~1): 高于/等于该值时取起始值 */
    public float maxHealth = 1f;

    /** 生命值比例下限 (0~1): 低于/等于该值时取目标值 */
    public float minHealth = 0f;

    /** 是否让几何属性 (radius/stroke/triLength/haloRadius/move/shapeMoveRot) 也跟随生命值; false 时仍由 {@link #progress} 驱动 */
    public boolean useHealthProgress = true;

    /** 调试用: 打开后每秒向日志打印一次当前生命值比例与上下文来源 */
    public boolean debug = false;

    /** 几何进度: 满血 0 (起始值), 空血 1 (目标值), 与颜色插值方向一致 */
    private float healthProgress;

    /** 几何进度源: 用实例字段而不是每次 draw 新建 lambda */
    private final PartProgress healthDrive = p -> healthProgress;

    /** 插值结果载体: 用自有 Color 而不是共享的 Tmp.c1, 避免与官方内部绘制相互覆盖 */
    private final Color dynamicColor = new Color();

    @Override
    public void draw(PartParams params){
        float fin = PartContext.healthLerp(minHealth, maxHealth);

        if(debug) PartContext.debug("HealthHaloPart", fin);

        //没有上下文时按满血处理, 否则会退化成随 progress 变化, 与部件语义不符
        if(fin < 0f){
            PartContext.warnIfNoContext(this);
            fin = 1f;
        }

        PartProgress originalProgress = progress;
        Color originalColor = color, originalColorTo = colorTo;

        //几何: 用 1-fin 作为 progress. 满血 progress=0 取起始值, 空血 progress=1 取目标值
        if(useHealthProgress){
            healthProgress = 1f - fin;
            progress = healthDrive;
        }

        //颜色: 满血取 color, 空血取 colorTo; colorTo 置空后父类只按单一颜色绘制
        if(originalColor != null && originalColorTo != null){
            color = dynamicColor.set(originalColorTo).lerp(originalColor, fin);
            colorTo = null;
        }

        try{
            super.draw(params);
        }finally{
            progress = originalProgress;
            color = originalColor;
            colorTo = originalColorTo;
        }
    }
}
