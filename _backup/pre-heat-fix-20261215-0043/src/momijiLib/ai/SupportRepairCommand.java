package momijiLib.ai;

import arc.Core;
import mindustry.ai.UnitCommand;

/**
 * 非飞行单位用的"维修"指令.
 *
 * <p>原版 {@link UnitCommand#repairCommand} 的控制器是写死的 {@code u -> new RepairAI()},
 * 只能给空军用. 这里单独注册一个指令, 只加给"非飞行 + 有治疗武器"的单位类型,
 * 所以不会和空军原有的维修按钮重复.</p>
 *
 * <p>{@link UnitCommand#localized()} 默认用 {@code "command." + name},
 * 而模组内容名会被加上模组前缀 (momiji-lib-...), 所以这里固定用
 * {@code command.supportRepair} 这个 key, 方便翻译.</p>
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-11-16
 */
public class SupportRepairCommand extends UnitCommand{

    public SupportRepairCommand(){
        //图标沿用原版维修指令的 modeSurvival
        super("supportRepair", "modeSurvival", u -> new RepairSupportAI());
    }

    @Override
    public String localized(){
        return Core.bundle.get("command.supportRepair");
    }
}
