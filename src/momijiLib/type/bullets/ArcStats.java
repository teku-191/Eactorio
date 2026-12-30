/* 作者: teku191, deepseek-flash */
package momijiLib.type.bullets;

import arc.Core;
import arc.scene.ui.layout.Table;
import arc.util.Nullable;
import arc.util.Strings;
import mindustry.ui.Styles;
import mindustry.world.meta.StatUnit;

import static mindustry.Vars.*;

/** ArcBulletType 的额外信息面板; 只显示实际游玩相关字段, 视觉参数不显示。 */
public final class ArcStats{

    private ArcStats(){}

    public static void add(Table table, ArcBulletType arc, @Nullable String title){
        table.table(Styles.grayPanel, bt -> {
            bt.left().top().defaults().padRight(3).left();

            if(title != null){
                bt.add("[lightgray]" + title);
                bt.row();
            }

            bt.add("[lightgray]" + Core.bundle.get("mj.arc.nodeDamage") + ": [stat]"
                + Strings.autoFixed(arc.arcDamage, 2));
            bt.row();

            bt.add("[lightgray]" + Core.bundle.get("mj.arc.nodeRadius") + ": [stat]"
                + Strings.autoFixed(arc.arcDamageRadius / tilesize, 2) + " " + StatUnit.blocks.localized());
            bt.row();

            bt.add("[lightgray]" + Core.bundle.get("mj.arc.strands") + ": [stat]" + arc.boltNum);
            bt.row();

            bt.add("[lightgray]" + Core.bundle.get("mj.arc.chains") + ": [stat]" + arc.chains);

            if(arc.chains > 1){
                bt.row();
                bt.add("[lightgray]" + Core.bundle.get("mj.arc.distribute") + ": [stat]" + arc.distributeTargets);

                if(arc.distributeTargets){
                    bt.row();
                    bt.add("[lightgray]" + Core.bundle.get("mj.arc.searchRadius") + ": [stat]"
                        + Strings.autoFixed(arc.targetSearchRadius / tilesize, 2) + " " + StatUnit.blocks.localized());

                    bt.row();
                    bt.add("[lightgray]" + Core.bundle.get("mj.arc.avoidPrimary") + ": [stat]" + arc.avoidPrimaryTarget);
                }
            }

            bt.row();
            bt.add("[lightgray]" + Core.bundle.get("mj.arc.maxRange") + ": [stat]"
                + Strings.autoFixed(arc.maxRange / tilesize, 2) + " " + StatUnit.blocks.localized());

            bt.row();
            bt.add("[lightgray]" + Core.bundle.get("mj.arc.targetBuildings") + ": [stat]" + arc.targetBuildings);
            bt.row();
            bt.add("[lightgray]" + Core.bundle.get("mj.arc.damageBuildings") + ": [stat]" + arc.damageBuildings);

            bt.row();
            bt.add("[lightgray]" + Core.bundle.get("mj.arc.blockable") + ": [stat]" + arc.blockable);
            bt.row();
            bt.add("[lightgray]" + Core.bundle.get("mj.arc.damageBlockers") + ": [stat]" + arc.damageBlockers);

            if(arc.collidesTeam && arc.heals()){
                bt.row();
                String heal = Strings.autoFixed(arc.healPercent, 2) + "%";
                if(arc.healAmount > 0f){
                    heal += " + " + Strings.autoFixed(arc.healAmount, 2);
                }
                bt.add("[lightgray]" + Core.bundle.get("mj.arc.heal") + ": [stat]" + heal);
            }
        }).padLeft(5).padTop(5).padBottom(0).growX().margin(0);
    }
}
