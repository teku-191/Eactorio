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

        //移动端专用的"区块信息界面"尺寸/位置配置.
        //默认隐藏: 尺寸已经按 95% 界面缩放实测调好了, 不需要玩家去动.
        //需要重新暴露时把 showMobileLayoutSettings 改成 true 即可.
        if(showMobileLayoutSettings){
            Vars.ui.settings.addCategory("@mj.settings.sectorinfo", Icon.settingsSmall, table -> {
                if(!Core.app.isMobile()){
                    table.add("@mj.settings.sectorinfo.desktop").wrap().left().row();
                    return;
                }

                table.sliderPref(sectorWidth, 50, 20, 100, 2, value -> "宽度 " + value + "%");
                table.sliderPref(sectorHeight, 40, 20, 95, 2, value -> "高度 " + value + "%");
                table.sliderPref(sectorInset, 10, 0, 20, 1, value -> "上下留白 " + value + "%");
                table.sliderPref(sectorLeft, 50, 25, 75, 5, value -> "左栏占比 " + value + "%");
            });

            Log.info("[MomijiLib] 设置中已加入'星球实验室'与'区块信息界面'分栏.");
        }else{
            Log.info("[MomijiLib] 设置中已加入'星球实验室'分栏(区块信息界面的调节项已隐藏).");
        }
    }

    /**
     * 是否在设置里显示移动端的"区块信息界面"调节分栏.
     *
     * <p>默认关闭: 尺寸按 95% 界面缩放的实测值定好了; 需要再调时改成 true 重进游戏即可.</p>
     */
    public static boolean showMobileLayoutSettings = false;

    /** 移动端: 区块信息界面的宽度(占屏幕百分比). */
    public static final String sectorWidth = "mj-sectorinfo-width";
    /** 移动端: 区块信息界面的高度(占屏幕百分比). */
    public static final String sectorHeight = "mj-sectorinfo-height";
    /** 移动端: 上下留白(各占屏幕百分比). */
    public static final String sectorInset = "mj-sectorinfo-inset";
    /** 移动端: 左栏宽度占比(百分比). */
    public static final String sectorLeft = "mj-sectorinfo-left";

    /** 读一个整数配置(带默认值). */
    public static int intValue(String key, int def){
        return Core.settings == null ? def : Core.settings.getInt(key, def);
    }

    /** 读取某个开关. */
    public static boolean enabled(String key){
        return Core.settings != null && Core.settings.getBool(key, false);
    }
}
