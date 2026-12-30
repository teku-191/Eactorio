/* 作者: teku191, deepseek-flash */
package momijiLib.io;

import arc.Core;
import arc.Events;
import arc.files.Fi;
import arc.util.Log;
import arc.util.Time;
import mindustry.Vars;
import mindustry.entities.abilities.Ability;
import mindustry.game.EventType.SaveLoadEvent;
import mindustry.game.EventType.SaveWriteEvent;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.gen.Groups;
import mindustry.gen.Unit;
import momijiLib.entities.abilities.HangarAbility;

import java.io.*;

/**
 * 单机存档扩展.
 *
 * <p>原版 Ability 只持久化 data 一个 float, 装不下多槽位健康/物品/活动单位 id.
 * 这里用与存档同目录的 sidecar 文件保存 HangarAbility 的运行时状态:
 * {@code <save-file>.hangar}.</p>
 *
 * <p>覆盖普通存档、战役 sector 存档、自动存档和退出存档:
 * SaveWriteEvent 会拿到当前 SaveSlot 的 file; SaveLoadEvent 后延迟一帧,
 * 等 SaveSlot.load 设置 current 后再按同一个 file 读取 sidecar.</p>
 */
public final class HangarSaveManager{

    private static final int MAGIC = 0x4D4F4D49; // MOMI
    private static final int VERSION = 1;

    private static boolean pendingLoad;

    private HangarSaveManager(){
    }

    public static void init(){
        Events.on(SaveWriteEvent.class, e -> {
            if(Vars.headless || Vars.net.client() || !Vars.state.isGame() || Vars.control == null || Vars.control.saves == null) return;

            var slot = Vars.control.saves.getCurrent();

            // 自动/战役/退出存档在 SaveWriteEvent 时 current 已经是目标槽位.
            // 手动新存档通过 post 在 SaveSlot.save() 设置 current 后补写.
            Fi immediate = null;
            if(Vars.state.isCampaign() && Vars.state.rules.sector != null && Vars.state.rules.sector.save != null){
                immediate = Vars.state.rules.sector.save.file;
            }else if(slot != null && (slot.isAutosave() || slot.getSector() != null)){
                immediate = slot.file;
            }

            if(immediate != null){
                save(immediate);
            }

            final Fi immediateTarget = immediate;
            Core.app.post(() -> {
                var current = Vars.control.saves.getCurrent();
                if(current != null && (immediateTarget == null || current.file != immediateTarget)){
                    save(current.file);
                }
            });
        });

        Events.on(SaveLoadEvent.class, e -> {
            if(Vars.headless || Vars.net.client() || e.isMap) return;

            // 等 SaveSlot.load() 执行完并设置 current 后再读 sidecar.
            pendingLoad = true;
            Core.app.post(HangarSaveManager::loadPending);

            // 兜底: 极端情况下 current 一直未设置, 不能永久暂停机库 AI.
            Time.runTask(60f, () -> pendingLoad = false);
        });

        // SaveLoadEvent 发生时 SaveSlot.current 还没设置; WorldLoadEvent 作为兜底.
        Events.on(WorldLoadEvent.class, e -> loadPending());
    }

    private static void loadPending(){
        if(!pendingLoad || Vars.control == null || Vars.control.saves == null) return;

        var slot = Vars.control.saves.getCurrent();
        if(slot == null) return;

        try{
            load(slot.file);
        }finally{
            pendingLoad = false;
        }
    }

    /** 读档期间暂停机库/舰载机 AI 更新, 避免在恢复槽位前被 validateSlots 移除. */
    public static boolean pendingLoad(){
        return pendingLoad;
    }

    private static Fi sidecar(Fi saveFile){
        return saveFile.sibling(saveFile.name() + ".hangar");
    }

    private static void save(Fi saveFile){
        if(saveFile == null || !Vars.state.isGame()) return;

        try(DataOutputStream out = new DataOutputStream(new BufferedOutputStream(sidecar(saveFile).write(false)))){
            out.writeInt(MAGIC);
            out.writeInt(VERSION);

            int count = 0;
            for(Unit parent : Groups.unit){
                for(Ability ability : parent.abilities){
                    if(ability instanceof HangarAbility hangar && hangar.aircraftType != null) count++;
                }
            }
            out.writeInt(count);

            for(Unit parent : Groups.unit){
                if(!parent.isValid()) continue;

                int index = 0;
                for(Ability ability : parent.abilities){
                    if(ability instanceof HangarAbility hangar && hangar.aircraftType != null){
                        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                        try(DataOutputStream state = new DataOutputStream(bytes)){
                            hangar.writeState(state);
                        }

                        out.writeInt(parent.id);
                        out.writeInt(index);
                        out.writeUTF(hangar.aircraftType.name);
                        out.writeInt(bytes.size());
                        out.write(bytes.toByteArray());
                    }
                    index++;
                }
            }

            Log.info("[hangar-save] 已写入 @", sidecar(saveFile).path());
        }catch(Throwable t){
            Log.err("[hangar-save] 写入存档失败", t);
        }
    }

    private static void load(Fi saveFile){
        if(saveFile == null) return;

        Fi sidecar = sidecar(saveFile);
        if(!sidecar.exists()) return;

        try(DataInputStream in = new DataInputStream(new BufferedInputStream(sidecar.read()))){
            if(in.readInt() != MAGIC || in.readInt() != VERSION){
                Log.warn("[hangar-save] sidecar 版本不匹配, 跳过: @", sidecar.path());
                return;
            }

            int count = in.readInt();
            for(int i = 0; i < count; i++){
                int parentId = in.readInt();
                int abilityIndex = in.readInt();
                String aircraftName = in.readUTF();
                int length = in.readInt();
                byte[] bytes = new byte[length];
                in.readFully(bytes);

                Unit parent = Groups.unit.getByID(parentId);
                if(parent == null) continue;

                HangarAbility hangar = findAbility(parent, abilityIndex, aircraftName);
                if(hangar == null) continue;

                try(DataInputStream state = new DataInputStream(new ByteArrayInputStream(bytes))){
                    hangar.readState(state);
                    hangar.restoreBindings(parent);
                }
            }

            Log.info("[hangar-save] 已读取 @", sidecar.path());
        }catch(Throwable t){
            Log.err("[hangar-save] 读取存档失败: @", sidecar.path(), t);
        }
    }

    private static HangarAbility findAbility(Unit parent, int index, String aircraftName){
        if(index >= 0 && index < parent.abilities.length
            && parent.abilities[index] instanceof HangarAbility hangar
            && hangar.aircraftType != null && hangar.aircraftType.name.equals(aircraftName)){
            return hangar;
        }

        for(Ability ability : parent.abilities){
            if(ability instanceof HangarAbility hangar
                && hangar.aircraftType != null && hangar.aircraftType.name.equals(aircraftName)){
                return hangar;
            }
        }

        return null;
    }
}
