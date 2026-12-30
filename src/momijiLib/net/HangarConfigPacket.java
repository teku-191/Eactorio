/* 作者: teku191, deepseek-flash */
package momijiLib.net;

import arc.util.io.Reads;
import arc.util.io.Writes;
import mindustry.gen.Groups;
import mindustry.gen.Unit;
import mindustry.net.NetConnection;
import mindustry.net.Packet;
import momijiLib.entities.abilities.HangarAbility;
import momijiLib.entities.abilities.HangarMode;

/**
 * 客户端 -> 服务端: 修改某个机库的模式和/或返航维修开关.
 *
 * <p>mode / repair 使用 -2 表示"本包不修改该字段"; mode 使用 -1 表示清除玩家模式.
 * 服务端按 (父单位 id, ability index) 定位 HangarAbility, 并校验队伍.</p>
 */
public class HangarConfigPacket extends Packet{

    public static final int UNCHANGED = -2;
    public static final int CLEAR_MODE = -1;

    public int unitId;
    public int abilityIndex;
    public int mode = UNCHANGED;
    public int repair = UNCHANGED;

    public HangarConfigPacket(){
    }

    public HangarConfigPacket(int unitId, int abilityIndex, int mode, int repair){
        this.unitId = unitId;
        this.abilityIndex = abilityIndex;
        this.mode = mode;
        this.repair = repair;
    }

    @Override
    public void write(Writes write){
        write.i(unitId);
        write.i(abilityIndex);
        write.b(mode);
        write.b(repair);
    }

    @Override
    public void read(Reads read){
        unitId = read.i();
        abilityIndex = read.i();
        mode = read.b();
        repair = read.b();
    }

    @Override
    public void handleServer(NetConnection con){
        if(con == null || con.player == null) return;

        Unit unit = Groups.unit.getByID(unitId);
        if(unit == null || !unit.isValid() || unit.team != con.player.team()) return;
        if(abilityIndex < 0 || abilityIndex >= unit.abilities.length) return;
        if(!(unit.abilities[abilityIndex] instanceof HangarAbility hangar)) return;

        if(mode >= 0){
            HangarMode[] values = HangarMode.values();
            if(mode < values.length){
                hangar.setPlayerMode(values[mode]);
            }
        }else if(mode == CLEAR_MODE){
            hangar.setPlayerMode(null);
        }

        if(repair >= 0){
            hangar.repairReturn = repair == 1;
        }
    }
}
