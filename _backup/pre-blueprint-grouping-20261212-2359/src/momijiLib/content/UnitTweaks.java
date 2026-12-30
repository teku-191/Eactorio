package momijiLib.content;

import arc.util.Log;
import mindustry.ai.ControlPathfinder;
import mindustry.ai.Pathfinder;
import mindustry.gen.LegsUnit;
import mindustry.type.UnitType;

/**
 * 运行期修改单位类型的小工具.
 *
 * <p>单位的实体类由 {@code UnitType.constructor} 决定 (vanilla 按 {@code @EntityDef} 通过
 * {@code EntityMapping} 查到具体是 {@code MechUnit} / {@code LegsUnit} / {@code TankUnit} 等).
 * 直接给 {@code constructor} 换一个工厂函数就能改变单位的移动/动画逻辑.</p>
 *
 * <p>但 {@code UnitType.init()} 里有几项是按"用当前 constructor 造一个样例单位"推导出来的,
 * 运行期换构造器后必须手动补:</p>
 * <ul>
 *     <li>{@code allowLegStep}: 腿类单位能踏过部分方块, 碰撞/物理层/载荷判定都看它;</li>
 *     <li>{@code flowfieldPathType} / {@code pathCost} / {@code pathCostId}:
 *     {@code initPathType()} 也是按 {@code allowLegStep} 算的.</li>
 * </ul>
 *
 * @since 2026-11-06
 * @author Momiji142857 (with DeepSeek)
 */
public final class UnitTweaks{

    private UnitTweaks(){
    }

    /**
     * 把单位改成"legs"类型: 使用 {@link LegsUnit} 的移动、腿部动画与踏障逻辑.
     *
     * <p>腿的数量/长度/速度用的是 {@link UnitType} 的默认值 ({@code legCount = 4},
     * {@code legLength = 10}, {@code legSpeed = 0.1} 等), 需要的话自行调整这些字段.</p>
     */
    public static void convertToLegs(UnitType type){
        if(type == null) return;

        type.constructor = LegsUnit::create;

        //这两项在 UnitType.init() 里是按样例单位的类型推导的, 运行期换构造器不会自动重算
        type.allowLegStep = true;

        type.flowfieldPathType = Pathfinder.costLegs;
        type.pathCost = ControlPathfinder.costTypes.get(ControlPathfinder.costIdLegs);
        type.pathCostId = ControlPathfinder.costIdLegs;

        Log.info("[unit-tweak] '@': 已改为 legs 类型.", type.name);
    }
}
