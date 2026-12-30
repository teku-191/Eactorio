/* 作者: teku191, deepseek-flash */
package momijiLib.type.world.blocks.defense.turrets;

import mindustry.world.blocks.defense.turrets.ItemTurret;
import mindustry.world.meta.Stat;
import momijiLib.type.bullets.ArcBulletType;
import momijiLib.type.bullets.ArcStats;

/** ItemTurret + ArcBulletType 的额外信息面板。 */
public class ArcItemTurret extends ItemTurret{

    public ArcItemTurret(String name){
        super(name);
    }

    @Override
    public void setStats(){
        super.setStats();

        boolean hasArc = false;
        for(var entry : ammoTypes.entries()){
            if(entry.value instanceof ArcBulletType){
                hasArc = true;
                break;
            }
        }

        if(!hasArc) return;

        //追加到 Ammo 区块里, 和原版 StatValues.ammo 的样式/位置保持一致
        stats.add(Stat.ammo, table -> {
            for(var entry : ammoTypes.entries()){
                if(entry.value instanceof ArcBulletType arc){
                    ArcStats.add(table, arc, entry.key.localizedName);
                    table.row();
                }
            }
        });
    }
}
