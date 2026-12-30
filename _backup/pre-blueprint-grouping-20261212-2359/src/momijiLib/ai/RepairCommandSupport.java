package momijiLib.ai;

import arc.util.Log;
import mindustry.ai.UnitCommand;
import mindustry.ai.UnitStance;
import mindustry.type.UnitType;
import mindustry.type.Weapon;

import static mindustry.Vars.*;

/**
 * 给"非飞行 + 有治疗武器"的单位类型补上维修指令.
 *
 * <p>原版 {@code UnitType.init()} 只在 {@code flying} 为 true 时添加
 * {@link UnitCommand#repairCommand}, 因为原版维修 AI 不会为地面单位寻路
 * (源码注释: "pathfinding to ambiguously reachable locations is hard").
 * 原版 nova / pulsar / quasar / vela 这些地面辅助机, 以及 retusa / oxynoe /
 * cyerce / navanax 这些海军单位都有治疗武器, 却因此没有维修选项.</p>
 *
 * <p>这里在 {@code Mod.init()} 里统一处理: 此时所有内容(含 JSON 单位)的
 * {@code UnitType.init()} 都已执行完, 直接往 {@code type.commands} 里插入
 * {@link SupportRepairCommand} 即可, 不会破坏原版"commands 为空时自动补默认指令"的逻辑.</p>
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-11-16
 */
public final class RepairCommandSupport{

    /** 模组自己的维修指令; 在 loadContent() 里创建, 以便参与 content.init(). */
    public static SupportRepairCommand command;

    private RepairCommandSupport(){
    }

    /** 创建指令与立场关系. 必须在 content.init() 之前调用 (loadContent 阶段). */
    public static void load(){
        if(command != null) return;

        command = new SupportRepairCommand();

        //与原版 rebuild / repair / assist 一样, 维修时可以选"坚守阵地"
        command.extraStances.add(UnitStance.holdPosition);

        //巡逻与维修互斥(和原版 repairCommand 一致).
        //助推立场保留: 是否升空由玩家自己决定, AI 默认不主动助推, 只在赶路且玩家打开助推时才升空.
        UnitStance.patrol.incompatibleCommands.add(command);
    }

    /** 给所有符合条件的单位类型插入指令. 必须在 content.init() 之后调用 (Mod.init 阶段). */
    public static void install(){
        if(command == null) load();

        int added = 0;
        StringBuilder names = new StringBuilder();

        for(UnitType type : content.units()){
            if(!canRepair(type)) continue;

            //已经有原版维修(空军)或本指令的单位不重复添加
            if(type.commands.contains(UnitCommand.repairCommand) || type.commands.contains(command)) continue;

            int moveIndex = type.commands.indexOf(UnitCommand.moveCommand);
            if(moveIndex >= 0){
                //放在"移动"后面, 和原版空军维修按钮的位置观感一致
                type.commands.insert(moveIndex + 1, command);
            }else{
                type.commands.add(command);
            }

            if(added > 0) names.append(", ");
            names.append(type.name);
            added++;
        }

        Log.info("[repair] 已为 @ 个单位类型添加维修指令: @", added, names.length() == 0 ? "无" : names);
    }

    /** 单位是否能靠维修指令修复建筑: 非飞行、非内部单位、且有可控的治疗武器. */
    public static boolean canRepair(UnitType type){
        if(type == null || type.internal || type.flying || type.weapons.isEmpty()) return false;

        for(Weapon weapon : type.weapons){
            if(isRepairWeapon(weapon)) return true;
        }

        return false;
    }

    /**
     * 是否是"能治疗建筑"的武器.
     *
     * <p>只要求 {@code bullet.heals()}. 不要额外要求 {@code collidesTeam}: 原版 pulsar 的
     * 治疗弹是 LightningBulletType, 外层弹体本身没有 collidesTeam, 真正带 collidesTeam 的是
     * 它生成的闪电弹; 按 collidesTeam 过滤会把 pulsar 漏掉.</p>
     */
    public static boolean isRepairWeapon(Weapon weapon){
        return weapon != null && weapon.controllable && weapon.bullet != null && weapon.bullet.heals();
    }
}
