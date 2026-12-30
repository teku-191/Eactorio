package momijiLib.entities.part;

import arc.math.Mathf;
import arc.struct.ObjectSet;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Strings;
import arc.util.Time;
import mindustry.entities.part.DrawPart;
import mindustry.entities.part.DrawPart.*;
import mindustry.gen.Building;
import mindustry.gen.Unit;

/**
 * 部件绘制期上下文: 记录当前正在绘制的单位/建筑, 供需要"主体状态"(生命值等)的部件在 draw 中读取.<p>
 * 本类只保存状态, 不参与绘制. 设置与清除成对出现, 并且支持嵌套:
 * 把 begin(...) 的返回值原样交给对应的 end(...) 就能恢复上一层上下文,
 * 因此建筑里绘制载荷单位、单位里绘制其它单位时都不会把外层主体冲掉.<p>
 * 注入点:
 * <ul>
 *     <li>{@link momijiLib.type.weapons.StatefulWeapon}: 单位武器部件</li>
 *     <li>{@link momijiLib.type.units.HealthUnitType}: 单位本体部件 ({@code UnitType.parts})</li>
 *     <li>{@link momijiLib.world.draw.HealthDrawTurret}: 炮塔部件</li>
 *     <li>{@link momijiLib.world.draw.HealthDrawBlockParts}: 普通方块的部件</li>
 * </ul>
 * 自定义的 draw 也可以直接调用 {@link #begin(Unit)} / {@link #begin(Building)}.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see HealthShapePart
 * @since 2026-11-09
 */
public class PartContext{

    /** 当前正在绘制的单位, null 表示没有这一层上下文 */
    public static @Nullable Unit unit;

    /** 当前正在绘制的建筑 (炮塔/普通方块), null 表示没有这一层上下文 */
    public static @Nullable Building building;

    /**
     * 设置当前单位.
     *
     * @param u 正在绘制的单位
     * @return 上一层单位, 用于 {@link #end(Unit)} 恢复
     */
    public static @Nullable Unit begin(Unit u){
        Unit prev = unit;
        unit = u;
        return prev;
    }

    /** 恢复上一层单位 */
    public static void end(@Nullable Unit prev){
        unit = prev;
    }

    /**
     * 设置当前建筑.
     *
     * @param b 正在绘制的建筑
     * @return 上一层建筑, 用于 {@link #end(Building)} 恢复
     */
    public static @Nullable Building begin(Building b){
        Building prev = building;
        building = b;
        return prev;
    }

    /** 恢复上一层建筑 */
    public static void end(@Nullable Building prev){
        building = prev;
    }

    /**
     * @return 当前主体 (单位优先于建筑) 的生命值比例 (0~1); 没有上下文时返回 -1.<p>
     * 单位优先是为了处理"建筑/炮塔里绘制载荷单位"的情况: 内层单位绘制时应该用单位自己的血量.
     */
    public static float healthf(){
        if(unit != null) return sanitize(unit.healthf());
        if(building != null) return sanitize(building.healthf());
        return -1f;
    }

    /** NaN/Infinity 按空血处理, 其余夹到 0~1, 避免把非法值传给 Draw.color */
    private static float sanitize(float f){
        return Float.isNaN(f) || Float.isInfinite(f) ? 0f : Mathf.clamp(f);
    }

    /**
     * 按生命值阈值把生命值比例映射到 0~1 的插值系数.<p>
     * 比例 >= maxHealth 时固定为 1, <= minHealth 时固定为 0, 中间线性过渡.
     *
     * @param minHealth 判定下限 (0~1), 比例 <= 该值时为 0
     * @param maxHealth 判定上限 (0~1), 比例 >= 该值时为 1
     * @return 0~1 的插值系数; 没有上下文时返回 -1
     */
    public static float healthLerp(float minHealth, float maxHealth){
        float fin = healthf();
        if(fin < 0f) return -1f;

        //上下限写反时退化成阶跃, 不做除法
        if(maxHealth <= minHealth) return fin >= maxHealth ? 1f : 0f;

        return Mathf.clamp((fin - minHealth) / (maxHealth - minHealth));
    }

    /**
     * 生成一个"生命值进度源", 可以直接赋给任意接受 {@link PartProgress} 的字段,
     * 例如 ShapePart/HaloPart 的 progress, 或 RegionPart 的 progress / growProgress /
     * moves 里每项的 progress.<p>
     * 返回值满血 0, 空血 1, 与各部件"起始值 → 目标值"的方向一致; 没有上下文时返回 0 (取起始值).<p>
     * 想混合控制时把它只赋给其中一个源即可, 例如:
     * <pre>{@code
     * progress = PartProgress.warmup;                    // 后坐跟开火
     * growProgress = PartContext.healthProgress(0.2f, 1f); // 缩放跟血量
     * }</pre>
     *
     * @param minHealth 判定下限 (0~1)
     * @param maxHealth 判定上限 (0~1)
     */
    public static PartProgress healthProgress(float minHealth, float maxHealth){
        return p -> {
            float fin = healthLerp(minHealth, maxHealth);
            return fin < 0f ? 0f : 1f - fin;
        };
    }

    /** 上一次调试打印的时间 (全局节流, 免得每帧刷屏) */
    private static float lastDebugTime = -100f;

    /**
     * 调试输出: 打印某个 Health 部件当前的生命值比例以及上下文来源, 全局每秒最多一条.<p>
     * 由各 Health 部件的 {@code debug} 字段触发, 用来快速区分"根本没有上下文"(fin 为 -1,
     * context 为 none) 和"有上下文但部件本身没动"这两种情况.
     *
     * @param part 部件类名, 仅用于日志
     * @param fin  {@link #healthLerp(float, float)} 的原始结果 (-1 表示没有上下文)
     */
    public static void debug(String part, float fin){
        if(Time.time - lastDebugTime < 1f) return;
        lastDebugTime = Time.time;

        String context =
            unit != null ? "unit " + unit.type.name + " " + Strings.fixed(unit.healthf(), 3) :
            building != null ? "block " + building.block.name + " " + Strings.fixed(building.healthf(), 3) :
            "none";

        Log.info("[health-debug] @: fin=@, context=@", part, Strings.fixed(fin, 3), context);
    }

    /** 已经警告过"没有上下文"的部件, 避免每帧刷屏 */
    private static final ObjectSet<DrawPart> warnedParts = new ObjectSet<>();

    /**
     * 部件绘制时如果拿不到上下文就调用一次: 每个部件只警告一次.<p>
     * 这条警告说明是"注入器配置"出了问题, 而不是部件本身失效.
     */
    public static void warnIfNoContext(DrawPart part){
        if(!warnedParts.add(part)) return;

        Log.warn("[health] 部件 '@' 没有 PartContext, 会固定在初始值. 单位本体部件需要 \"template\": \"HealthUnitType\", " +
            "武器部件需要 \"type\": \"StatefulWeapon\", 炮塔需要 \"type\": \"HealthDrawTurret\", 普通方块需要 \"type\": \"HealthDrawBlockParts\"",
            part.getClass().getSimpleName());
    }
}
