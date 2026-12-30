/* 作者: teku191, deepseek-flash */
package momijiLib.type.weapons;

import arc.scene.ui.layout.Table;
import mindustry.type.UnitType;
import mindustry.type.Weapon;
import momijiLib.type.bullets.ArcBulletType;
import momijiLib.type.bullets.ArcStats;

/** 单位武器用的 ArcBulletType 信息面板。 */
public class ArcWeapon extends Weapon{

    public ArcWeapon(){
        this("arc-weapon");
    }

    public ArcWeapon(String name){
        super(name);
    }

    @Override
    public void addStats(UnitType u, Table t){
        super.addStats(u, t);

        if(bullet instanceof ArcBulletType arc){
            ArcStats.add(t, arc, null);
        }
    }
}
