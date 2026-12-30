package momijiLib.type.units;

import arc.struct.ObjectSet;
import arc.util.Log;
import mindustry.gen.Unit;
import mindustry.type.UnitType;
import momijiLib.entities.part.PartContext;

/**
 * 在 draw 期间注入 {@link PartContext} 的 {@link UnitType}, 让三种 Health 部件能用在单位本体部件
 * ({@link #parts}) 上.<p>
 * 为什么需要换类型: {@link UnitType#draw(Unit)} 是唯一能拿到单位实例的入口, 而 {@code parts} 的
 * {@code draw(PartParams)} 只有浮点参数, 没有单位引用; 原版绘制流程里没有任何可挂载的钩子.<p>
 * 单位武器部件由 {@link momijiLib.type.weapons.StatefulWeapon} 自己注入, 与本类互不影响:
 * 武器绘制结束会恢复上一层上下文, 完整绘制流程是
 * {@code HealthUnitType.draw -> drawWeapons -> StatefulWeapon.draw -> super.draw -> 恢复}.<p>
 * JSON 单位用 {@code "template": "HealthUnitType"} 指定本类; Java 直接
 * {@code new HealthUnitType("name"){...}}.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see PartContext
 * @see momijiLib.entities.part.HealthShapePart
 * @since 2026-11-09
 */
public class HealthUnitType extends UnitType{

    /** 已经打印过"生效"日志的单位类型, 每种只打一次 */
    private static final ObjectSet<String> loggedTypes = new ObjectSet<>();

    public HealthUnitType(String name){
        super(name);
    }

    @Override
    public void draw(Unit unit){
        if(loggedTypes.add(unit.type.name)){
            Log.info("[health] HealthUnitType 绘制生效: @", unit.type.name);
        }

        Unit prev = PartContext.begin(unit);
        try{
            super.draw(unit);
        }finally{
            PartContext.end(prev);
        }
    }
}
