package momijiLib.planet;

import arc.util.Log;
import mindustry.Vars;
import mindustry.type.Planet;

/**
 * 按整个星系的尺度放宽星球渲染相机的远平面.
 *
 * <p>{@code PlanetRenderer} 构造时把 {@code cam.far} 写死成 150, 对原版够用, 但一旦出现
 * 大轨道(例如轨道半径 140 的小行星带)就会出问题——相机的距离是
 * {@code (planet.radius + planet.camRadius) * 4}(变焦拉满再乘约 1.7 倍), 目标本身就可能
 * 落在远平面之外, 整颗星球直接消失.</p>
 *
 * <p>这里在启动时按最坏情况算一次: 把"相机距离 + 星系尺度"累加起来, 取
 * {@code max(150, 需求值)}. 放远平面会牺牲一点深度精度, 但 {@code cam.near} 很小,
 * 我们依赖的 0.005 半径级偏移仍然绰绰有余.</p>
 *
 * @since 2026-11-22
 * @author Momiji142857 (with DeepSeek)
 */
public final class PlanetViewRange{
    /** 变焦拉满时相机距离相对 {@code (radius + camRadius)} 的倍率: 4 + (2.4 - 1) * 2 ≈ 6.8. */
    private static final float maxZoomFactor = 6.8f;

    /**
     * 手动指定远平面, 单位与世界坐标一致. {@code 0} = 只用自动计算值.
     *
     * <p>想调就在 Java 里直接改这个常量(或者 {@code LibLoad} 里赋值), 不需要写 JSON:
     * 加载时机上它必须在 {@code content.load()} 之后、第一次渲染之前, 也就是
     * {@code ClientLoadEvent} 里, 用它做 JSON 反而麻烦.</p>
     *
     * <p>最终值 = {@code max(150, 自动值, overrideFar)}, 只增不减.</p>
     */
    public static float overrideFar = 3000f;

    private PlanetViewRange(){
    }

    /** 在 {@code ClientLoadEvent} 里调用(要早于自定义天空盒的安装, 它要用这里的 far 来钳制尺寸). */
    public static void apply(){
        if(Vars.headless || Vars.renderer == null || Vars.renderer.planets == null) return;

        float maxStarDistance = 0f, maxExtent = 0f, maxCamDistance = 0f;

        for(Planet planet : Vars.content.planets()){
            if(planet == null || planet.removed) continue;

            //到星系根的累计距离(轨道半径都是相对父级的)
            float distance = 0f;
            for(Planet current = planet; current != null; current = current.parent){
                distance += current.orbitRadius;
            }
            maxStarDistance = Math.max(maxStarDistance, distance);

            //这颗天体自身的"体积": 相机能拉多远 / 网格能铺多广
            maxExtent = Math.max(maxExtent, Math.max(planet.radius + planet.camRadius, planet.clipRadius));
            maxCamDistance = Math.max(maxCamDistance, (planet.radius + planet.camRadius) * maxZoomFactor);
        }

        //最坏情况: 相机在 maxCamDistance 处, 看向最远的两个天体
        float needed = (maxCamDistance + 2f * maxStarDistance) * 1.2f + maxExtent;
        float far = Math.max(150f, needed);

        if(overrideFar > 0f){
            far = Math.max(far, overrideFar);
        }

        var cam = Vars.renderer.planets.cam;

        if(cam.far < far){
            float old = cam.far;
            cam.far = far;
            Log.info("[view] 远平面 @ -> @ (最大轨道 @, 最大相机距离 @, 最大范围 @, 手动覆盖 @).",
                old, far, maxStarDistance, maxCamDistance, maxExtent, overrideFar);
        }
    }
}
