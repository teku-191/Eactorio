package momijiLib.planet;

import arc.Core;
import arc.util.Log;
import mindustry.Vars;
import mindustry.gen.Icon;

/**
 * 设置里的"星球实验室"分栏.
 *
 * <p>原版的设置分栏是在 {@code SettingsMenuDialog} 构造时按 {@code categories} 列表生成的
 * ({@code rebuildMenu()} 里从那之后开始追加按钮), 所以模组用 {@code addCategory} 加进去的分栏
 * 会排在"开发者选项"后面, 和内置分栏并列.</p>
 *
 * <p>开关本身只是写进 {@code Core.settings} 的布尔值; 真正的行为由各处读取.
 * 注意: 这些开关目前只有"开发者模式"完全生效, 四个"界面替换"先留作占位(见 README/对话记录里的分阶段计划).</p>
 *
 * @since 2026-11-27
 * @author Momiji142857 (with DeepSeek)
 */
public final class LabSettings{
    /** 开发者模式: 展开图的调试按钮 + 星球实验室的额外信息. */
    public static final String devMode = "mj-lab-dev-mode";
    /** 用星球实验室替换原版的战役星球界面. */
    public static final String replaceCampaign = "mj-lab-replace-campaign";
    /** 用星球实验室替换发射台的目标选择界面. */
    public static final String replaceLaunchPad = "mj-lab-replace-launchpad";
    /** 用星球实验室替换游戏内的行星地图. */
    public static final String replaceMap = "mj-lab-replace-map";
    /** 用星球实验室替换行星际加速器的目标选择界面. */
    public static final String replaceAccelerator = "mj-lab-replace-accelerator";

    private LabSettings(){
    }

    /** 在 {@code ClientLoadEvent} 里调用(此时 {@code Vars.ui.settings} 已存在). */
    public static void init(){
        if(Vars.ui == null || Vars.ui.settings == null) return;

        Vars.ui.settings.addCategory("@mj.settings.lab", Icon.settings, table -> {
            table.checkPref(devMode, false);
            table.checkPref(replaceCampaign, false);
            table.checkPref(replaceLaunchPad, false);
            table.checkPref(replaceMap, false);
            table.checkPref(replaceAccelerator, false);
        });

        Log.info("[MomijiLib] 设置中已加入'星球实验室'分栏.");
    }

    /** 读取某个开关. */
    public static boolean enabled(String key){
        return Core.settings != null && Core.settings.getBool(key, false);
    }
}
