/* 作者: teku191, deepseek-flash */
package momijiLib.net;

import arc.util.Nullable;
import mindustry.Vars;
import mindustry.net.Net;
import momijiLib.entities.abilities.HangarAbility;
import momijiLib.entities.abilities.HangarMode;

/** 舰载机库的联机包注册与客户端发送入口. */
public final class HangarNet{

    private static boolean initialized;

    private HangarNet(){
    }

    public static void init(){
        if(initialized) return;
        initialized = true;

        Net.registerPacket(HangarConfigPacket::new);
    }

    public static void sendMode(HangarAbility ability, @Nullable HangarMode mode){
        if(!Vars.net.client() || ability == null || ability.owner == null) return;

        int index = abilityIndex(ability);
        if(index < 0) return;

        Vars.net.send(new HangarConfigPacket(ability.owner.id, index,
            mode == null ? HangarConfigPacket.CLEAR_MODE : mode.ordinal(),
            HangarConfigPacket.UNCHANGED), true);
    }

    public static void sendRepair(HangarAbility ability, boolean enabled){
        if(!Vars.net.client() || ability == null || ability.owner == null) return;

        int index = abilityIndex(ability);
        if(index < 0) return;

        Vars.net.send(new HangarConfigPacket(ability.owner.id, index,
            HangarConfigPacket.UNCHANGED, enabled ? 1 : 0), true);
    }

    private static int abilityIndex(HangarAbility ability){
        if(ability == null || ability.owner == null) return -1;

        for(int i = 0; i < ability.owner.abilities.length; i++){
            if(ability.owner.abilities[i] == ability) return i;
        }
        return -1;
    }
}
