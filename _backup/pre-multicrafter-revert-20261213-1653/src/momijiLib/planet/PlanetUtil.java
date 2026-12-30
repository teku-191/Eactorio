package momijiLib.planet;

import arc.math.Mathf;
import arc.util.Log;
import arc.util.Nullable;
import mindustry.type.Planet;

/**
 * 星球可见性/可选中性调整.
 *
 * <p>原版这几个开关各管各的, 很容易搞混:</p>
 * <ul>
 *     <li>{@code visible} —— 只是"当前视角是该星球时要不要渲染它" ({@code PlanetRenderer} 里的判断),
 *     不影响任何列表, 也不影响着陆;</li>
 *     <li>{@code accessible} —— 只被编辑器/自定义规则/地图筛选这些对话框使用
 *     ({@code CustomRulesDialog}、{@code MapListDialog}、{@code SettingsMenuDialog}、{@code SectorGenerateDialog}),
 *     <b>不参与</b>"玩家能不能着陆"的判定;</li>
 *     <li>{@code alwaysUnlocked} 以及 "有没有已建基地的扇区" —— 这两个才是
 *     {@code PlanetDialog.selectable()} 的依据, 侧边栏行星列表、3D 视图里悬停选中、着陆入口全都走它.</li>
 * </ul>
 *
 * @since 2026-11-01
 * @author Momiji142857 (with DeepSeek)
 */
public final class PlanetUtil{

    private PlanetUtil(){
    }

    /**
     * 把一个隐藏星球变成"存在且可见, 但不出现在侧边栏行星列表里, 玩家也不能直接着陆".
     *
     * <p>具体是: {@code visible = true} (能被正常渲染), {@code accessible = true}
     * (编辑器/自定义规则里能选到), {@code alwaysUnlocked = false} 保持原样
     * (不满足 {@code selectable()} 的第一条, 又还没有基地, 所以不进侧边栏).</p>
     *
     * <p>注意: 原版 {@code selectable()} 还有一条 {@code sectors.contains(Sector::hasBase)} ——
     * 一旦玩家在这颗星球上建立了基地 (例如通过你自己的着陆方式), 它会自动出现在侧边栏里,
     * 之后再打开星球界面也不会被踢回 Serpulo. 如果想彻底不让它出现, 需要另行处理
     * (例如在 {@code PlanetDialog.show()} 前把 {@code alwaysUnlocked} 临时改回来, 或自建界面).</p>
     */
    public static void revealButNotSelectable(Planet planet){
        if(planet == null) return;

        planet.visible = true;
        planet.accessible = true;
        planet.alwaysUnlocked = false;

        Log.info("[MomijiLib] 星球 '@' 已设为可见但不可直接着陆.", planet.name);
    }

    /**
     * 解除某颗星球的"数字扇区锁定".
     *
     * <p>原版 Erekir 设了 {@code allowLaunchToNumbered = false}, 只能落在带预设的扇区;
     * 打开之后:</p>
     * <ul>
     *     <li>{@code PlanetGenerator.allowLanding} 会允许从已有基地发射核心到相邻的数字扇区;</li>
     *     <li>{@code PlanetGenerator.allowAcceleratorLanding} 会允许行星际加速器直接选任意数字扇区.</li>
     * </ul>
     */
    public static void unlockNumberedSectors(Planet planet){
        if(planet == null) return;

        planet.allowLaunchToNumbered = true;

        Log.info("[MomijiLib] 星球 '@' 已解除数字扇区锁定.", planet.name);
    }

    /**
     * 让一颗星球支持"核心蓝图"与"发射资源配置" (原版只有 Serpulo 打开了这两个开关).
     *
     * <p>{@code allowLaunchSchematics} 控制着陆/发射时能不能选核心蓝图 ——
     * {@code LaunchLoadoutDialog} 的蓝图页、{@code PlanetDialog} 里用蓝图里的核心替换 {@code defaultCore}
     * 都要看它; {@code allowLaunchLoadout} 控制能不能配置发射时携带的资源与核心等级.</p>
     *
     * <p>注意 {@code Sector.allowLaunchSchematics()/allowLaunchLoadout()} 会先看扇区预设的
     * {@code overrideLaunchDefaults}: 预设扇区(例如 Serpulo 的教学关 groundZero)可以单独例外,
     * 这里只改星球级的默认值.</p>
     */
    public static void enableLaunchLoadout(Planet planet){
        if(planet == null) return;

        planet.allowLaunchSchematics = true;
        planet.allowLaunchLoadout = true;

        Log.info("[MomijiLib] 星球 '@' 已启用核心蓝图与发射资源配置.", planet.name);
    }

    /**
     * 改变一颗星球的环绕对象 (变成另一颗星球的卫星), 并可选地照抄另一颗星球的轨道半径/周期.
     *
     * <p>原版 {@code Planet} 的轨道参数是在构造函数里一次性算好的
     * ({@code orbitRadius = parent.totalRadius + parent.orbitSpacing + totalRadius},
     * {@code orbitTime = orbitRadius^1.5 * 1000}), 运行期换父级必须自己重算,
     * 同时维护两边的 {@code children} 和整条父链的 {@code totalRadius},
     * 否则 {@code Universe.updatePlanet} 算出来的世界坐标会是错的.</p>
     *
     * @param planet       要移动的星球
     * @param newParent    新的环绕对象; {@code null} 表示放到星系中心
     * @param orbitTemplate 可选: 照抄这颗星球的轨道半径与周期 (例如让它和某颗已有卫星同轨)
     */
    public static void setParent(Planet planet, @Nullable Planet newParent, @Nullable Planet orbitTemplate){
        if(planet == null) return;

        Planet oldParent = planet.parent;

        //先从旧父级摘掉, 避免 children 里出现两份
        if(oldParent != null) oldParent.children.remove(planet);

        planet.parent = newParent;

        //按原版构造函数的方式重算轨道
        planet.orbitRadius = newParent == null ? 0f : (newParent.totalRadius + newParent.orbitSpacing + planet.totalRadius);
        planet.orbitTime = Mathf.pow(planet.orbitRadius, 1.5f) * 1000f;

        //照抄模板星球的轨道参数
        if(orbitTemplate != null){
            planet.orbitRadius = orbitTemplate.orbitRadius;
            planet.orbitTime = orbitTemplate.orbitTime;
        }

        //solarSystem 是"沿 parent 一直往上找到的根", 换父级后要重算
        planet.solarSystem = newParent == null ? planet : newParent.solarSystem;

        if(newParent != null && !newParent.children.contains(planet)){
            newParent.children.add(planet);
        }

        //totalRadius 依赖子星球的 orbitRadius, 所以要自底向上刷新整条链
        for(Planet p = newParent; p != null; p = p.parent) p.updateTotalRadius();
        for(Planet p = oldParent; p != null; p = p.parent) p.updateTotalRadius();

        Log.info("[MomijiLib] 星球 '@' 已改为环绕 '@'.", planet.name, newParent == null ? "<center>" : newParent.name);
    }
}
