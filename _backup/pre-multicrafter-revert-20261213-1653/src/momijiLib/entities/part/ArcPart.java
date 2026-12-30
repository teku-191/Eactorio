package momijiLib.entities.part;

import arc.graphics.Color;
import arc.graphics.g2d.*;
import arc.math.Mathf;
import arc.util.*;
import mindustry.entities.part.DrawPart;

/**
 * 以部件中心为圆心、按进度扫出扇形的程序化部件.<p>
 * 进度 0 时什么也不画, 进度 1 时扫过 {@link #startAngle} 到 {@link #endAngle} 的整个范围;
 * 例如 {@code startAngle = 0, endAngle = 360} 时, 进度 0.5 正好是一个半圆, 进度 1 是一个整圆.<p>
 * 角度约定 (与 {@code params.rotation} 一致, 屏幕上角度增大为顺时针):
 * <ul>
 *     <li>{@link #angle}: 朝向角, 扇形 0 度基准相对"前方"(部件贴图朝上的方向)的旋转</li>
 *     <li>{@link #startAngle}: 进度为 0 时的角度 (相对朝向角)</li>
 *     <li>{@link #endAngle}: 进度为 1 时的角度 (相对朝向角), 可以小于 {@link #startAngle} 表示反向扫</li>
 * </ul>
 * 实际扫过的角度 = {@code (endAngle - startAngle) * progress}, 并被夹到 ±360 度以内.<p>
 * 半径与颜色也支持随进度变化: {@link #radiusTo} / {@link #strokeTo} 为负表示不插值,
 * 颜色在 {@link #color} 与 {@link #colorTo} 之间按进度过渡.<p>
 * {@link #hollow} 为 true 时只画圆弧 (进度环), 线宽由 {@link #stroke} 控制.<p>
 * 位置与朝向: {@link #moveX} / {@link #moveY} / {@link #moveRot} 是进度驱动的位移与旋转 (0 → 字段值),
 * {@link #rotateSpeed} 是持续的旋转速度; {@link #followRotation} 控制扇形是否跟随主体朝向一起转.<p>
 * {@link #holdAtTarget} 开启后, 进度打满会保持住, 回退时按 {@link #releaseTime} 逐渐落回,
 * 适合 charge / reload 这类"打满瞬间归零"的进度源.
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-11-09
 */
public class ArcPart extends DrawPart{

    /** 圆心相对主体的偏移, 处于部件的局部坐标系 (会跟随 {@code params.rotation}) */
    public float x, y;

    /** 进度驱动的位移, 与 ShapePart 相同: 0 → 字段值 */
    public float moveX, moveY;

    /** 进度驱动的旋转 (度): 0 → 字段值 */
    public float moveRot;

    /** 持续旋转速度 (度/秒), 正数在屏幕上表现为顺时针 */
    public float rotateSpeed = 0f;

    /**
     * 是否跟随主体朝向旋转.<p>
     * true (默认) 时扇形以"前方"为 0 度基准, 单位/炮塔转向时一起转;
     * false 时角度固定以世界 0 度 (屏幕右侧) 为基准, 但 {@link #x} / {@link #y} 和
     * {@link #moveX} / {@link #moveY} 的位置偏移仍然跟着主体走 (与 FlarePart 的 followRotation 一致).
     */
    public boolean followRotation = true;

    /** 朝向角 (度): 扇形 0 度基准的旋转; {@link #followRotation} 为 true 时相对"前方", false 时相对世界 0 度 */
    public float angle = 0f;

    /** 初始角度 (度): 进度为 0 时的角度 (相对朝向角) */
    public float startAngle = 0f;

    /** 结束角度 (度): 进度为 1 时的角度 (相对朝向角) */
    public float endAngle = 360f;

    /** 半径; {@link #radiusTo} >= 0 时随进度从 radius 插值到 radiusTo */
    public float radius = 8f, radiusTo = -1f;

    /** 是否只画圆弧 (进度环), false 时画实心扇形 */
    public boolean hollow = false;

    /** hollow 时的线宽; {@link #strokeTo} >= 0 时随进度插值 */
    public float stroke = 1f, strokeTo = -1f;

    public @Nullable Color color = Color.white, colorTo;

    /** 是否在两侧各画一个 (关于"前方"轴镜像) */
    public boolean mirror = false;

    /**
     * 圆弧每段的目标角度 (度), 越小越圆滑.<p>
     * 实际每段角度 = 360 / ceil(360 / segmentAngle), 所以不会超过该值 (不能被 360 整除也没关系);
     * <= 0 或 NaN 时按 10 度处理; 大于 180 时按"至少 2 段"处理 (每段最大 180 度).
     */
    public float segmentAngle = 10f;

    public boolean clampProgress = true;

    /** 扫过角度所用的进度 */
    public PartProgress progress = PartProgress.warmup;

    /**
     * 到达目标进度后保持, 不随进度源立刻回退.<p>
     * 开启后: 进度源上升时立即跟随; 回退时按 {@link #releaseTime} 逐渐回落,
     * 而不是像默认那样跟着进度源瞬间缩回去. 适合 {@code charge}、{@code reload}
     * 这类"打满后瞬间归零"的进度源. 默认关闭 (完全跟随进度源).
     */
    public boolean holdAtTarget = false;

    /** {@link #holdAtTarget} 时, 从满进度回落到 0 需要的时间 (秒); <= 0 表示永不回落 (一直保持到进度源重新上升) */
    public float releaseTime = 0.5f;

    /** {@link #holdAtTarget} 当前保持的进度 */
    private float heldProgress = 0f;

    /** 上一次推进保持进度的时间, 用于避免同一帧 mirror 两次绘制重复累加 */
    private float lastHoldTime = -1f;

    public float layer = -1f, layerOffset = 0f;

    @Override
    public void draw(PartParams params){
        float z = Draw.z();
        if(layer > 0) Draw.z(layer);
        if(under && turretShading) Draw.z(z - 0.0001f);
        Draw.z(Draw.z() + layerOffset);

        float
            rawProg = progress.getClamp(params, clampProgress),
            prog = holdAtTarget ? updateHeld(rawProg) : rawProg,
            span = Mathf.clamp((endAngle - startAngle) * prog, -360f, 360f),
            rad = radiusTo < 0 ? radius : Mathf.lerp(radius, radiusTo, prog),
            str = strokeTo < 0 ? stroke : Mathf.lerp(stroke, strokeTo, prog),
            //位置偏移始终使用部件的局部坐标系
            bodyRot = params.rotation - 90f,
            //角度基准: 跟随主体朝向, 或固定为世界 0 度
            rot = followRotation ? bodyRot : 0f,
            //持续旋转: 取模避免 Time.time 很大时三角函数丢精度
            baseRot = Mathf.mod(Time.time * rotateSpeed, 360f);

        //进度为 0 或半径无效时不画任何东西
        if(Math.abs(span) < 0.01f || rad <= 0.0001f){
            Draw.z(z);
            return;
        }

        if(color != null && colorTo != null){
            Draw.color(color, colorTo, prog);
        }else if(color != null){
            Draw.color(color);
        }

        int len = mirror && params.sideOverride == -1 ? 2 : 1;

        for(int i = 0; i < len; i++){
            //与 ShapePart 相同: sideOverride 由父部件指定, sideMultiplier 用于翻转贴图的武器
            int side = params.sideOverride == -1 ? i : params.sideOverride;
            float sign = (side == 0 ? 1 : -1) * params.sideMultiplier;

            Tmp.v1.set((x + moveX * prog) * sign, y + moveY * prog).rotate(bodyRot);

            //镜像时角度整体取反, 扇形关于基准轴对称; 旋转在镜像下同样取反以保持对称
            float angleOffset = angle + baseRot + moveRot * prog,
                a1 = rot + sign * (angleOffset + startAngle),
                a2 = rot + sign * (angleOffset + startAngle + span),
                lo = Math.min(a1, a2),
                sweep = Math.abs(a2 - a1);

            if(hollow){
                Lines.stroke(Math.max(str, 0.01f));
                arc(params.x + Tmp.v1.x, params.y + Tmp.v1.y, rad, lo, sweep, true);
                Lines.stroke(1f);
            }else{
                arc(params.x + Tmp.v1.x, params.y + Tmp.v1.y, rad, lo, sweep, false);
            }
        }

        if(color != null) Draw.color();
        Draw.z(z);
    }

    /**
     * 保持模式: 进度源上升时立即跟随, 下降时按 {@link #releaseTime} 逐渐回落.
     *
     * @param raw 进度源当前值
     * @return 实际用于绘制的进度
     */
    private float updateHeld(float raw){
        //同一帧内 mirror 会调用两次 draw, 只推进一次
        if(Time.time != lastHoldTime){
            lastHoldTime = Time.time;

            if(raw >= heldProgress){
                heldProgress = raw;
            }else if(releaseTime > 0f){
                //Time.delta 以 1 表示 60fps 的一帧, /60 换算成秒
                heldProgress = Math.max(raw, heldProgress - (Time.delta / 60f) / releaseTime);
            }
        }

        return heldProgress;
    }

    /**
     * 画出一段扇形/圆弧.
     *
     * @param start 起始角 (度)
     * @param sweep 扫过的角度 (度), 已保证非负
     */
    private void arc(float cx, float cy, float radius, float start, float sweep, boolean hollow){
        //整圆用 circle, 避免 arc 在 360 度处的接缝合不拢
        if(sweep >= 359.99f){
            if(hollow){
                Lines.circle(cx, cy, radius);
            }else{
                Fill.circle(cx, cy, radius);
            }
            return;
        }

        float seg = segmentAngle > 0f ? segmentAngle : 10f;

        //至少 2 段: Fill/Lines.arc 内部按 i = ceil(fraction * sides) 取段数,
        //如果只有 1 段, 扫过 180 度时两个端点与圆心共线, 面积为 0, 会直接看不见
        int segments = Math.max(2, (int)Math.ceil(sweep / seg));

        //sides 的含义是"整圆分成多少段", 内部会按 fraction 折算, 这里换算成目标段数;
        //上限 200 防止 segmentAngle 过小导致顶点爆炸
        int sides = Mathf.clamp((int)Math.ceil(segments * 360f / sweep), 2, 200);

        if(hollow){
            Lines.arc(cx, cy, radius, sweep / 360f, start, sides);
        }else{
            Fill.arc(cx, cy, radius, sweep / 360f, start, sides);
        }
    }
}
