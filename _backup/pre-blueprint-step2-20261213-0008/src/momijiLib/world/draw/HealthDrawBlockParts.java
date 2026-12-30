package momijiLib.world.draw;

import mindustry.gen.Building;
import mindustry.world.draw.DrawBlockParts;
import momijiLib.entities.part.PartContext;

/**
 * 在 draw 期间注入 {@link PartContext} 的 {@link DrawBlockParts}, 让三种 Health 部件能用在普通方块的部件上.<p>
 * 注入的是建筑本身, 部件跟随方块血量 ({@code build.healthf()}).<p>
 * 与 {@link HealthDrawTurret} 的区别只在父类: 炮塔有独立的 turret/base/heat 绘制流程, 普通方块没有.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see PartContext
 * @since 2026-11-09
 */
public class HealthDrawBlockParts extends DrawBlockParts{

    @Override
    public void draw(Building build){
        Building prev = PartContext.begin(build);
        try{
            super.draw(build);
        }finally{
            PartContext.end(prev);
        }
    }
}
