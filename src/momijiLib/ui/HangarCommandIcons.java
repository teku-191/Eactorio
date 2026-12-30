/* 作者: teku191, deepseek-flash */
package momijiLib.ui;

import arc.util.Nullable;
import momijiLib.entities.abilities.HangarMode;

/**
 * 指挥模式里舰载机库按钮的贴图配置.
 *
 * <p>贴图名就是 {@code Core.atlas} 里的 region 名. 如果你把图片放在自己的模组
 * {@code assets/sprites/...} 下, 可以直接写不带模组前缀的名字, UI 会依次尝试
 * {@code name} 和 {@code <当前模组名>-name}.</p>
 *
 * <p>示例 (放在模组 init()/loadContent() 里):</p>
 * <pre>
 * HangarCommandIcons.auto = "hangar-icon-auto";
 * HangarCommandIcons.attack = "hangar-icon-attack";
 * HangarCommandIcons.all = "hangar-icon-all";
 * HangarCommandIcons.cycle = "hangar-icon-cycle";
 * // 或者
 * HangarCommandIcons.set(HangarMode.boostAssist, "hangar-icon-boost");
 * </pre>
 *
 * <p>“切换机库”按钮的优先级: {@link momijiLib.entities.abilities.HangarAbility#commandIcon} (每个机库单独配置)
 * → {@link #cycle} (全局) → 舰载机 {@code uiIcon}.</p>
 *
 * <p>不写任何字段也可以: 没配置时会按 {@link #defaultNames(HangarMode)} 等约定名自动查找,
 * 且每个按钮独立查找、独立回退. 例如贴图名为 {@code hangar-icon-auto}、{@code hangar-auto}、
 * {@code icon-auto} 或 {@code auto} 都能被自动识别.</p>
 */
public final class HangarCommandIcons{

    // 注意: 如果是 UI 已经加载之后直接改这些字段, 需要再调用
    // HangarCommandSection.reloadIcons(); 用下面的 set/reset 方法会自动刷新.

    /** “切换机库”按钮的全局兜底图标; 单个机库可用 HangarAbility.commandIcon 覆盖. */
    public static @Nullable String cycle;
    /** “全部机库”按钮图标; null = 原版 Icon.units. */
    public static @Nullable String all;
    /** “返航维修”开关按钮图标; null = 原版 refresh. */
    public static @Nullable String repair;

    public static @Nullable String auto;
    public static @Nullable String idle;
    public static @Nullable String attack;
    public static @Nullable String follow;
    public static @Nullable String assist;
    public static @Nullable String boostAssist;

    private HangarCommandIcons(){
    }

    /** @return 该模式的自定义贴图名; 没有配置时返回 null. */
    public static @Nullable String get(HangarMode mode){
        if(mode == null) return null;

        return switch(mode){
            case auto -> HangarCommandIcons.auto;
            case idle -> HangarCommandIcons.idle;
            case attack -> HangarCommandIcons.attack;
            case follow -> HangarCommandIcons.follow;
            case assist -> HangarCommandIcons.assist;
            case boostAssist -> HangarCommandIcons.boostAssist;
            default -> null;
        };
    }

    /**
     * 没有显式配置时按约定名自动查找. 每个按钮独立查找:
     * 某一个模式没有对应贴图, 只会让那一个按钮回退到原版图标, 不会影响其他按钮.
     */
    public static String[] defaultNames(HangarMode mode){
        if(mode == null) return new String[0];

        return switch(mode){
            case auto -> new String[]{
                "hangar-icon-auto", "hangar-auto-icon", "hangar-auto",
                "hangar-command-auto", "command-auto", "icon-auto", "auto"
            };
            case idle -> new String[]{
                "hangar-icon-idle", "hangar-idle-icon", "hangar-idle",
                "hangar-command-idle", "command-idle", "icon-idle", "idle"
            };
            case attack -> new String[]{
                "hangar-icon-attack", "hangar-attack-icon", "hangar-attack",
                "hangar-command-attack", "command-attack", "icon-attack", "attack"
            };
            case follow -> new String[]{
                "hangar-icon-follow", "hangar-follow-icon", "hangar-follow",
                "hangar-command-follow", "command-follow", "icon-follow", "follow"
            };
            case assist -> new String[]{
                "hangar-icon-assist", "hangar-assist-icon", "hangar-assist",
                "hangar-command-assist", "command-assist", "icon-assist",
                "hangar-icon-build", "hangar-build", "assist", "build"
            };
            case boostAssist -> new String[]{
                "hangar-icon-boostassist", "hangar-icon-boost-assist",
                "hangar-icon-boost", "hangar-boost-icon", "hangar-boost",
                "hangar-command-boost", "command-boost", "icon-boost", "boost"
            };
            default -> new String[0];
        };
    }

    /** “全部机库”按钮的约定名. */
    public static String[] defaultAllNames(){
        return new String[]{
            "hangar-icon-all", "hangar-all-icon", "hangar-all",
            "hangar-command-all", "command-all", "icon-all", "all"
        };
    }

    /** “切换机库”按钮的约定名. */
    public static String[] defaultCycleNames(){
        return new String[]{
            "hangar-icon-cycle", "hangar-cycle-icon", "hangar-cycle",
            "hangar-command-cycle", "command-cycle", "icon-cycle", "cycle"
        };
    }

    /** “返航维修”按钮的约定名. */
    public static String[] defaultRepairNames(){
        return new String[]{
            "hangar-icon-repair", "hangar-repair-icon", "hangar-repair",
            "hangar-command-repair", "command-repair", "icon-repair", "repair"
        };
    }

    /** 设置某个模式的按钮贴图并刷新指挥栏. */
    public static void set(HangarMode mode, @Nullable String region){
        if(mode == null) return;

        switch(mode){
            case auto -> HangarCommandIcons.auto = region;
            case idle -> HangarCommandIcons.idle = region;
            case attack -> HangarCommandIcons.attack = region;
            case follow -> HangarCommandIcons.follow = region;
            case assist -> HangarCommandIcons.assist = region;
            case boostAssist -> HangarCommandIcons.boostAssist = region;
            default -> {
            }
        }

        HangarCommandSection.reloadIcons();
    }

    public static void setCycle(@Nullable String region){
        cycle = region;
        HangarCommandSection.reloadIcons();
    }

    public static void setAll(@Nullable String region){
        all = region;
        HangarCommandSection.reloadIcons();
    }

    public static void setRepair(@Nullable String region){
        repair = region;
        HangarCommandSection.reloadIcons();
    }

    /** 恢复全部默认图标. */
    public static void reset(){
        cycle = all = repair = auto = idle = attack = follow = assist = boostAssist = null;
        HangarCommandSection.reloadIcons();
    }
}
