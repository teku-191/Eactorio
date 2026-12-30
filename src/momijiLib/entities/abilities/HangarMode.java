/* 作者: teku191, deepseek-flash */
package momijiLib.entities.abilities;

import arc.Core;

/**
 * 舰载机库的运作模式.
 *
 * <p>{@link #initial} 是内部值, 不作为按钮显示: 它表示"使用能力里配置的初始模式",
 * 当玩家没有开启任何模式时生效. 真正的自动判断是 {@link #auto}.</p>
 */
public enum HangarMode{
    /** 内部值: 回落到 ability.initialMode 配置的模式. 不显示为按钮. */
    initial,
    /** 自动判断: 敌人 -> 攻击; 父单位建造且舰载机能建造 -> 辅助/助推辅助; 否则闲置. */
    auto,
    /** 全部返航进库, 继续补建. */
    idle,
    /** 释放并索敌攻击; 没有目标时在机库附近待命. */
    attack,
    /** 只跟随父单位, 保持距离. */
    follow,
    /** 复制父单位的建造计划, 靠近帮忙建造/拆除. */
    assist,
    /** 同辅助, 但让可助推的舰载机保持助推状态. */
    boostAssist;

    /** 是否是玩家可以直接选择的模式 (initial 不是). */
    public boolean selectable(){
        return this != initial;
    }

    public String localized(){
        return Core.bundle.get("hangar.mode." + name());
    }

    /** 指挥模式界面使用的图标名 (Icon.icons 的 key). */
    public String icon(){
        return switch(this){
            case auto -> "settings";
            case idle -> "pause";
            case attack -> "modeAttack";
            case follow -> "commandRally";
            case assist -> "hammer";
            case boostAssist -> "up";
            default -> "cancel";
        };
    }
}
