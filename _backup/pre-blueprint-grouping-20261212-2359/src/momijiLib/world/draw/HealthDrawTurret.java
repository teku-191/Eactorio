package momijiLib.world.draw;

import mindustry.gen.Building;
import mindustry.world.draw.DrawTurret;
import momijiLib.entities.part.PartContext;

/**
 * 在 draw 期间注入 {@link PartContext} 的 {@link DrawTurret}, 让三种 Health 部件能用在炮塔部件上.<p>
 * 注入的是建筑本身, 所以部件跟随的是炮塔的血量 ({@code build.healthf()}), 与建造它的单位无关.<p>
 * 只包住 {@code draw(Building)}, 蓝图预览 {@code drawPlan} 等不涉及建筑的流程保持原样.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see PartContext
 * @see momijiLib.entities.part.HealthRegionPart
 * @since 2026-11-09
 */
public class HealthDrawTurret extends DrawTurret{

    public HealthDrawTurret(String basePrefix){
        super(basePrefix);
    }

    public HealthDrawTurret(){
        super();
    }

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
