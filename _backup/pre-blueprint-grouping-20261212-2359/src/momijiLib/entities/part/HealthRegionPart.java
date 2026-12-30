package momijiLib.entities.part;

import arc.graphics.Color;
import mindustry.entities.part.RegionPart;

/**
 * 所有可变化的属性都跟随主体生命值的 {@link RegionPart}, 并且可以按"进度源"分别混合控制.<p>
 * 与 {@link HealthShapePart} / {@link HealthHaloPart} 同一套语义: 满血 (比例 >= {@link #maxHealth})
 * 时取起始值, 空血 (比例 <= {@link #minHealth}) 时取目标值, 中间线性过渡.<p>
 * RegionPart 的成对属性分散在三个独立进度源上, 本类也按源接管:
 * <ul>
 *     <li>{@link #progress}: {@link #moveX} / {@link #moveY} / {@link #moveRot} (0 → 字段值)</li>
 *     <li>{@link #growProgress}: {@link #growX} / {@link #growY} (0 → 字段值, 即缩放增量)</li>
 *     <li>每个 {@link #moves} 项自己的 progress: 该项的 x / y / rot / gx / gy</li>
 *     <li>颜色始终跟随生命值: {@link #color} / {@link #colorTo}、{@link #mixColor} / {@link #mixColorTo}</li>
 * </ul>
 * 三个开关 ({@link #useHealthProgress} / {@link #useHealthGrow} / {@link #useHealthMoves}) 默认都是 true,
 * 即全部跟随生命值. 想混合时关掉其中一个即可, 例如"缩放跟血量、后坐跟开火":
 * <pre>{@code
 * new HealthRegionPart("-barrel"){{
 *     useHealthProgress = false;  // moveX/moveY/moveRot 回到 progress (warmup/reload)
 *     useHealthGrow = true;       // growX/growY 跟生命值
 *     moveY = -4f;                // 开火后坐
 *     growX = growY = -0.2f;      // 受伤后缩小
 *     color = Color.valueOf("9ef0c0");
 *     colorTo = Color.valueOf("ff4040");
 *     minHealth = 0.3f;
 * }};
 * }</pre>
 * 没有"起始/目标"对的字段不受影响: {@link #x} / {@link #y} / {@link #rotation} / {@link #xScl} / {@link #yScl}
 * 是固定值, {@link #heatProgress} 控制的是热量透明度 (没有目标值), 保持原样.<p>
 * 上下限都是 0~1 的百分比, 不是实际生命值. 需要 {@link PartContext} 里有当前主体:
 * 单位武器用 {@link momijiLib.type.weapons.StatefulWeapon}, 单位本体用
 * {@link momijiLib.type.units.HealthUnitType}, 炮塔用 {@link momijiLib.world.draw.HealthDrawTurret},
 * 普通方块用 {@link momijiLib.world.draw.HealthDrawBlockParts}; 没有上下文时按满血处理.<p>
 * 进度源在 {@link #load(String)} 时替换成生命值源, 而阈值在每次绘制时实时读取,
 * 所以运行期修改 {@link #minHealth} / {@link #maxHealth} 也会立即生效.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see PartContext
 * @see HealthShapePart
 * @see HealthHaloPart
 * @since 2026-11-09
 */
public class HealthRegionPart extends RegionPart{

    /** 生命值比例上限 (0~1): 高于/等于该值时取起始值 */
    public float maxHealth = 1f;

    /** 生命值比例下限 (0~1): 低于/等于该值时取目标值 */
    public float minHealth = 0f;

    /** 是否让 progress (moveX/moveY/moveRot) 跟随生命值; false 时仍由原 progress 驱动 */
    public boolean useHealthProgress = true;

    /** 是否让 growProgress (growX/growY 缩放) 跟随生命值; false 时仍由原 growProgress 驱动 */
    public boolean useHealthGrow = true;

    /** 是否让 moves 里每项的 progress 跟随生命值; false 时保留每项自己的 progress */
    public boolean useHealthMoves = true;

    /** 调试用: 打开后每秒向日志打印一次当前生命值比例与上下文来源 */
    public boolean debug = false;

    /** 生命值进度源: 每次都实时读取 minHealth/maxHealth, 满血 0, 空血 1 */
    private final PartProgress healthDrive = p -> {
        float fin = PartContext.healthLerp(minHealth, maxHealth);
        return fin < 0f ? 0f : 1f - fin;
    };

    /** 颜色插值结果载体: 用自有 Color 而不是共享的 Tmp.c1, 避免与官方内部绘制相互覆盖 */
    private final Color dynamicColor = new Color();
    private final Color dynamicMix = new Color();

    @Override
    public void load(String name){
        super.load(name);

        //按开关替换进度源. 这里只换引用, lambda 在绘制时才读取生命值,
        //所以 load 早于单位实例存在也没有影响
        if(useHealthProgress) progress = healthDrive;
        if(useHealthGrow) growProgress = healthDrive;

        if(useHealthMoves){
            for(var move : moves){
                move.progress = healthDrive;
            }
        }
    }

    @Override
    public void draw(PartParams params){
        float fin = PartContext.healthLerp(minHealth, maxHealth);

        if(debug) PartContext.debug("HealthRegionPart", fin);

        //没有上下文时按满血处理, 否则会退化成随 progress 变化, 与部件语义不符
        if(fin < 0f){
            PartContext.warnIfNoContext(this);
            fin = 1f;
        }

        Color originalColor = color, originalColorTo = colorTo,
            originalMix = mixColor, originalMixTo = mixColorTo;

        //颜色始终跟随生命值, 与 useHealthProgress 无关; 这样混合模式下也仍然是血量色
        if(originalColor != null && originalColorTo != null){
            color = dynamicColor.set(originalColorTo).lerp(originalColor, fin);
            colorTo = null;
        }

        if(originalMix != null && originalMixTo != null){
            mixColor = dynamicMix.set(originalMixTo).lerp(originalMix, fin);
            mixColorTo = null;
        }

        try{
            super.draw(params);
        }finally{
            color = originalColor;
            colorTo = originalColorTo;
            mixColor = originalMix;
            mixColorTo = originalMixTo;
        }
    }
}
