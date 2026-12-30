package momijiLib;

import arc.Core;
import arc.Events;
import arc.util.Log;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.content.Items;
import mindustry.content.Liquids;
import mindustry.content.Planets;
import mindustry.content.UnitTypes;
import mindustry.game.EventType;
import mindustry.mod.ClassMap;
import mindustry.mod.Mod;
import momijiLib.ai.HangarAI;
import momijiLib.ai.RepairCommandSupport;
import momijiLib.ai.RepairSupportAI;
import momijiLib.audio.PauseSound;
import momijiLib.ui.DirectionPad;
import momijiLib.content.BlockTweaks;
import momijiLib.content.DerelictRepair;
import momijiLib.content.HealthPartAudit;
import momijiLib.content.TurretCoolants;
import momijiLib.content.UnitTweaks;
import momijiLib.entities.abilities.EnemyStatusFieldAbility;
import momijiLib.entities.abilities.HangarAbility;
import momijiLib.entities.abilities.IndependentForceFieldAbility;
import momijiLib.entities.abilities.OffsetForceFieldAbility;
import momijiLib.entities.abilities.SegmentedShieldArcAbility;
import momijiLib.entities.abilities.ShockwaveAbility;
import momijiLib.entities.abilities.SpinningShieldArcAbility;
import momijiLib.entities.part.ArcPart;
import momijiLib.entities.part.HealthArcPart;
import momijiLib.entities.part.HealthHaloPart;
import momijiLib.entities.part.HealthRegionPart;
import momijiLib.entities.part.HealthShapePart;
import momijiLib.entities.part.StatefulRegionPart;
import momijiLib.entities.part.TubePart;
import momijiLib.entities.part.WorldRegionPart;
import momijiLib.io.HangarSaveManager;
import momijiLib.io.LinkedGroupSave;
import momijiLib.input.LinePlacementFix;
import momijiLib.logic.MomijiCamera;
import momijiLib.logic.MomijiLogic;
import momijiLib.logic.MomijiProps;
import momijiLib.net.HangarNet;
import momijiLib.planet.AsteroidSetup;
import momijiLib.planet.DysonCloudSetup;
import momijiLib.planet.PlanetContentSetup;
import momijiLib.planet.PlanetLab;
import momijiLib.planet.PlanetLaunchSetup;
import momijiLib.planet.LabPlanetDialog;
import momijiLib.planet.LabSettings;
import momijiLib.planet.PlanetCache;
import momijiLib.planet.PlanetUnwrap;
import momijiLib.planet.PlanetUtil;
import momijiLib.planet.PlanetViewRange;
import momijiLib.planet.SectorColorSetup;
import momijiLib.planet.SkyboxSetup;
import momijiLib.type.bullets.ArcBulletType;
import momijiLib.type.bullets.LustreBeamBulletType;
import momijiLib.type.bullets.ShieldMultBullets;
import momijiLib.type.units.HealthUnitType;
import momijiLib.type.weapons.StatefulWeapon;
import momijiLib.type.weapons.SignedTractorBeamWeapon;
import momijiLib.type.weapons.LustreWeapon;
import momijiLib.type.world.blocks.defense.turrets.SignedTractorBeamTurret;
import momijiLib.type.world.blocks.distribution.BatchDumpBridge;
import momijiLib.type.world.blocks.distribution.ItemLiquidJunction;
import momijiLib.type.world.blocks.distribution.PackedConveyor;
import momijiLib.type.world.blocks.distribution.PackedConveyorPatch;
import momijiLib.type.world.blocks.distribution.PackedJunctionCompat;
import momijiLib.type.world.blocks.distribution.StackConveyorJunction;
import momijiLib.type.world.blocks.logic.LeverBlock;
import momijiLib.type.world.blocks.production.LinkedDrill;
import momijiLib.type.world.blocks.production.MultiCrafter;
import momijiLib.type.world.blocks.production.OmniCrafter;
import momijiLib.type.world.blocks.storage.LinkedBlock;
import momijiLib.type.world.blocks.terrain.TerrainReclaimer;
import momijiLib.type.world.blocks.units.MultiAssembler;
import momijiLib.achievement.AchievementRegistry;
import momijiLib.ui.AchievementMenu;
import momijiLib.ui.HangarCommandSection;
import momijiLib.ui.PortraitText;
import momijiLib.ui.SettingHeader;
import momijiLib.ui.UnitPortrait;
import momijiLib.world.draw.HealthDrawBlockParts;
import momijiLib.world.draw.HealthDrawTurret;
import polyblock.PolyBlockLib;

public class LibLoad extends Mod{

    /** 构建标记: 每次重要改动递增, 方便从日志确认装的是哪一版. */
    public static final String BUILD = "2026-12-11-junction-compat";

    static{
        //尽早替换内容解析器: 让 JSON 里可以直接写 "buildVisibility": "unstable"
        //(必须早于任何 JSON 内容被解析, 所以放在静态块里而不是 init())
        UnstableContent.install();
    }

    /** 是否启用测试内容. */
    public boolean test = false;

    /**
     * 强制开启"开发者界面"(展开图里的颜色/反光/灯光/校准按钮).
     *
     * <p>平时只要在游戏设置里启用开发者相关的"控制台"就会自动显示; 这里是给不方便改设置时用的开关.</p>
     */
    public boolean devMode = false;

    /**
     * 是否在主菜单显示"成就"入口 (见 {@link AchievementMenu}).
     *
     * <p>入口本身只是一个按钮, 点开后是空的全屏界面; 关掉它不影响其它功能.</p>
     */
    public boolean achievements = true;

    /**
     * 是否启用成就触发器 (见 {@code AchievementRegistry}).
     *
     * <p>关掉后不会读取 {@code achievements.json}, 也不会挂任何事件监听.</p>
     */
    public boolean achievementTriggers = true;

    /**
     * 是否启用星球实验室: 4 颗纯外观示例星球 + 独立预览界面 + 星球界面底部入口按钮.
     *
     * <p>开启后会: 创建 4 颗纯外观示例星球(默认 visible=false, 只在实验室里点亮),
     * 并在原版星球界面底部挂一个"星球实验室"入口.</p>
     */
    public boolean planetLab = true;

    /**
     * 是否启用戴森云层 (dysonClouds.json).
     *
     * <p>这个开关只是总闸: 真正决定"给哪颗星球加、加几层"的是配置��件,
     * 没有配置文件时不会有任何改动.</p>
     */
    public boolean dysonClouds = true;

    /**
     * 是否启用扇区边框自定义配色 (sectorColors.json).
     *
     * <p>没有配置文件时不会有任何改动: 包装器只在解析出颜色之后才会挂上去.</p>
     */
    public boolean sectorColors = true;

    /**
     * 是否允许 JSON 星球通过 {@code "asteroid"} 段声明小行星外观 (见 AsteroidSetup).
     *
     * <p>只对"单扇区且无网格"的 JSON 星球生效; 写了 sectorSize 的星球即使配了该段也会被忽略并打警告.</p>
     */
    public boolean jsonAsteroids = true;

    /**
     * 是否允许用 skybox.json 替换原版天空盒 (见 SkyboxSetup).
     *
     * <p>没有配置或 {@code enable=false} 时完全不接管, 原版天空盒照旧.</p>
     */
    public boolean skybox = true;

    /**
     * 是否按整个星系的尺度放宽星球相机的远平面 (见 PlanetViewRange).
     *
     * <p>原版 {@code cam.far} 写死 150, 大轨道天体(例如轨道半径 140 的小行星带)会整颗被裁掉.</p>
     */
    public boolean farPlaneTweak = true;

    /** PolyBlock 支持是否可用. jar 里缺少 polyblock 包时为 false: 只跳过相关功能, 不影响整局启动. */
    public static boolean polyBlockAvailable = true;

    /** 是否把原版隐藏星球(坦特罗斯)设为"可见但不可直接着陆". */
    public boolean revealHiddenPlanets = true;

    /** 是否把所有星球的行星际加速器候选改成"所有星球" (可用 planetLaunchSetup.json 细调). */
    public boolean allPlanetLaunches = true;

    /** 是否解除 Erekir 的数字扇区锁定 (允许把核心发射到没有预设的数字扇区). */
    public boolean unlockErekirNumberedSectors = true;

    /** 是否让 Erekir 像 Serpulo 一样支持核心蓝图 (allowLaunchSchematics) 与发射资源配置 (allowLaunchLoadout). */
    public boolean erekirLaunchLoadout = true;

    /** 是否把 verilus 改成 Serpulo 的卫星, 轨道参数与 gier 一致. */
    public boolean verilusAroundSerpulo = true;

    /** 是否把 Erekir 科技树里物品炮台的固定冷却液换成"任意冷却液" (ConsumeCoolant). */
    public boolean erekirTurretCoolant = true;

    /** 是否修改硅冶炼厂: 移除电力消耗, 沙子消耗改为 1. */
    public boolean siliconSmelterTweak = true;

    /** 是否把冲击钻的臭氧消耗改为 2/s (游戏内数值). */
    public boolean impactDrillOzoneTweak = true;

    /** 是否修改解离机: 矿渣消耗改为 9/s, 并移除废料消耗. */
    public boolean disassemblerTweak = true;

    /** 是否把 crawler 的单位类型改成 legs. */
    public boolean crawlerLegs = true;

    /** 是否把原版"锁定横屏"(landscape) 设置项的默认值改成开启, 并在启动时应用. */
    public boolean lockLandscapeByDefault = true;

    /** 是否让未解锁科技的废墟也能被修复 (临时置 alwaysUnlocked, 其余走原版修复流程). */
    public boolean derelictRepairCompat = true;

    /**
     * 是否修正"长按拖拽放线时末端朝向被手指下方的传送带覆盖"的原版问题 (见 {@link momijiLib.input.LinePlacementFix}).
     *
     * <p>关掉即完全不挂那个 {@code Trigger.draw} 钩子, 恢复原版行为.</p>
     */
    public boolean linePlacementFix = true;

    /**
     * 是否给原版打包传送带(塑钢/ surge)换上我们的建筑类, 让它们和打包带交叉器用"按方向握手"的新协议
     * (见 {@link momijiLib.type.world.blocks.distribution.PackedConveyorPatch}).
     *
     * <p>只替换 {@code Block.buildType}, Block 类与存档格式都不变. 关掉则交叉器退回兼容模式
     * (伪装成原版打包带, 靠 {@code link} 推送).</p>
     */
    public boolean packedConveyorPatch = true;

    /**
     * 是否启用<b>原版打包带</b>的自动交叉器兼容层.<p>
     *
     * <p>只影响原版 {@code plastanium-conveyor} / {@code surge-conveyor} 这类
     * "没有 {@code junctionReplacement} 字段"的打包带; 由 {@link PackedConveyor} 铺的线
     * 一律走原版流程, 与这里无关.</p>
     */
    public boolean packedJunctionCompat = true;

    /**
     * 把原版 {@code landscape} (锁定横屏) 设置项的默认值改成开启.
     *
     * <p>不能只用 {@code settings.defaults("landscape", true)}: 原版 {@code SettingsMenuDialog} 的
     * {@code checkPref(name, def, ...)} 每次构建设置页都会调用 {@code settings.defaults(name, def)},
     * 会把默认值重新写回 {@code false}, 覆盖掉模组注册的值.</p>
     *
     * <p>所以这里改成: 设置文件里没有这个键时直接写入 {@code true} (玩家手动改过就尊重玩家的值),
     * 再在启动时调用一次 {@code platform.beginForceLandscape()} —— 原版只在打开设置页或切换开关时
     * 才会应用方向, 单纯改存储值不会立刻生效.</p>
     */
    public static void applyLandscapeDefault(){
        if(!Core.settings.has("landscape")){
            Core.settings.put("landscape", true);
            Log.info("[MomijiLib] 已把原版 landscape (锁定横屏) 的默认值设为开启.");
        }

        if(Core.settings.getBool("landscape")){
            Core.app.post(() -> Vars.platform.beginForceLandscape());
        }
    }

    /** 模组内部名, 用于内容名前缀与日志标签 */
    public static String modName(){
        return Vars.mods.getMod(LibLoad.class).name;
    }

    public static String addModName(String add){
        return modName() + "-" + add;
    }

    @Override
    public void init(){
        var mod = Vars.mods.getMod(LibLoad.class);
        Log.info("[@, v@] Initialized.", mod.name, mod.meta.version);
        Log.info("[MomijiLib] 构建标记: @", BUILD);

        //线路放置修正: 长按拖拽放线时, 末端计划会继承手指下方传送带/管道的朝向.
        //只挂一个 Trigger.draw 钩子, 不接管 Vars.control.input (避免被别的输入类模组覆盖而失效).
        if(linePlacementFix){
            LinePlacementFix.install();
        }

        //打包带补丁: 只替换原版塑钢/surge 打包带的建筑类(buildType), Block 类与存档格式都不变.
        //必须在 content.init() 之后、任何世界加载之前, Mod.init() 正好满足.
        if(packedConveyorPatch){
            PackedConveyorPatch.install();
            Events.on(EventType.ClientLoadEvent.class, e -> PackedConveyorPatch.verify());
        }

        //兼容层: 原版两条打包带没有 junctionReplacement 字段(Block 类不可换),
        //所以反过来在交叉器的 JSON 里用 replaces 声明, 只对"非 PackedConveyor"生效.
        if(packedJunctionCompat){
            PackedJunctionCompat.install();
        }

        //逻辑处理器自定义指令: mjget / mjset (注册到 LAssembler.customParsers, 并补进添加指令面板)
        MomijiLogic.install();

        //mjget / mjset 的属性注册表: MultiCrafter / MultiAssembler / TerrainReclaimer
        MomijiProps.install();

        //自定义视角控制: 相机跟随 + 交互/移动开关
        MomijiCamera.install();

        //屏幕左下角的操控单位立绘: 注册绘制回调 (实际贴图在客户端加载完成后读取)
        UnitPortrait.init();

        //只影响建筑选择器的可见性类型 menuSandboxOnly
        MenuVisibility.init();

        //舰载机库: 指挥模式控制栏
        HangarCommandSection.init();

        //成就系统: 主菜单入口(桌面左侧竖排 / 移动端图标格子自动适配), 目前打开的是空的全屏壳
        if(achievements){
            AchievementMenu.install();
        }

        //成就触发器: 客户端加载完成后解析 achievements.json (内容/数据补丁/UI 都已就绪)
        if(achievementTriggers){
            Events.on(EventType.ClientLoadEvent.class, e -> AchievementRegistry.load());
        }

        //舰载机库: 单机存档 sidecar (普通/战役/自动/退出存档)
        HangarSaveManager.init();

        //链接方块: 分组 sidecar. 读档时按放置时的真实分组恢复, 不改 .msav 格式
        LinkedGroupSave.init();

        //舰载机库: 联机模式/维修开关包
        HangarNet.init();

        //异形方块库: 拆除计划重定向到主方块
        if(polyBlockAvailable){
            try{
                PolyBlockLib.init();
            }catch(Throwable t){
                Log.err("[poly] PolyBlock 初始化失败, 相关功能已跳过.", t);
            }
        }

        //切换地图/返回菜单时清空旋转炮管的残留状态
        Events.on(EventType.WorldLoadEvent.class, e -> TubePart.clearAll());
        Events.on(EventType.ResetEvent.class, e -> TubePart.clearAll());

        //读档结束后统一重排一次分组 (读档期间方块是一个个读进来的, 中途重排会打乱物品)
        //必须延后一帧: WorldLoadEvent 在 SaveIO.load 内部触发, 此时 SaveSlot.current 还没指向新存档
        Events.on(EventType.WorldLoadEvent.class, e -> LinkedBlock.LinkedBuild.scheduleRegroupAll());

        //Health 部件注入审计: 客户端加载完成后扫描所有单位/武器/方块抽屉, 打印缺少注入器的配置
        Events.on(EventType.ClientLoadEvent.class, e -> HealthPartAudit.run());

        //设置 -> 开发者选项: 启用不稳定的开发内容
        Events.on(EventType.ClientLoadEvent.class, e -> {
            //屏幕左下角的操控单位立绘: 图形设置分栏 (贴图按需加载, 见 UnitPortrait)
            if(Vars.ui != null && Vars.ui.settings != null && Vars.ui.settings.graphics != null){
                Vars.ui.settings.graphics.pref(new SettingHeader("portrait-section"));
                Vars.ui.settings.graphics.checkPref(UnitPortrait.settingEnabled, UnitPortrait.defaultEnabled);
                Vars.ui.settings.graphics.sliderPref(UnitPortrait.settingOpacity, UnitPortrait.defaultOpacity, 0, 100, 5, value -> value + "%");
                Vars.ui.settings.graphics.sliderPref(UnitPortrait.settingSize, (int)UnitPortrait.portraitSize,
                    UnitPortrait.minSize, UnitPortrait.maxSize, 5, value -> value + "px");
                Vars.ui.settings.graphics.checkPref(UnitPortrait.settingCrossfade, true);
                Vars.ui.settings.graphics.checkPref(PortraitText.settingEnabled, true);
                Vars.ui.settings.graphics.sliderPref(PortraitText.settingUnit, PortraitText.defaultUnit,
                    PortraitText.minUnit, PortraitText.maxUnit, 5, value -> (value / 100f) + "s");

                if(Vars.mobile){
                    Vars.ui.settings.graphics.checkPref(DirectionPad.EDIT_SETTING, false, DirectionPad::setEditMode);
                }
            }

            if(Vars.mobile && Vars.ui != null && Vars.ui.settings != null && Vars.ui.settings.game != null){
                Vars.ui.settings.game.checkPref(DirectionPad.LONG_PRESS_SETTING, false);
            }

            //打包带交叉器: 是否在方块上显示物品贴图(默认关闭)
            StackConveyorJunction.initSettings();

            if(Vars.ui != null && Vars.ui.settings != null && Vars.ui.settings.dev != null){
                //多人游戏锁定: 暂时停用, 需要恢复时把下面注释掉的那段换回来
                //Vars.ui.settings.dev.checkPref(UnstableContent.setting, false, value -> {
                //    if(value && Vars.net.client()){
                //        Core.settings.put(UnstableContent.setting, false);
                //        Vars.ui.showInfoFade("@setting.unstable-content.locked", 2f);
                //    }
                //});
                Vars.ui.settings.dev.checkPref(UnstableContent.setting, false);
            }

            if(Vars.ui != null && Vars.ui.settings != null && Vars.ui.settings.sound != null){
                Vars.ui.settings.sound.pref(PauseSound.setting());
            }
            PauseSound.install();
            DirectionPad.install();
        });

        //读取各模组根目录的 planetContentSetup.json, 调整星球内容与方块放置规则
        PlanetContentSetup.apply();

        //把原版隐藏星球(坦特罗斯)变成"可见但不可直接着陆": 不出现在侧边栏行星列表, 也不能点进去着陆
        if(revealHiddenPlanets){
            PlanetUtil.revealButNotSelectable(Planets.tantros);
        }

        //把每颗星球的行星际加速器候选改成"所有星球", 让任意星球上的加速器都能去别的星球
        if(allPlanetLaunches){
            PlanetLaunchSetup.apply();
        }

        //解除 Erekir 的数字扇区锁定: 没有预设的扇区也能落核心
        if(unlockErekirNumberedSectors){
            PlanetUtil.unlockNumberedSectors(Planets.erekir);
        }

        //Erekir 也支持核心蓝图与发射资源配置 (原版只有 Serpulo 开了这两个开关)
        if(erekirLaunchLoadout){
            PlanetUtil.enableLaunchLoadout(Planets.erekir);
        }

        //verilus 改成 Serpulo 的卫星, 轨道半径/周期照抄 gier
        if(verilusAroundSerpulo){
            PlanetUtil.setParent(Planets.verilus, Planets.serpulo, Planets.gier);
        }

        //Erekir 科技树里的物品炮台: 固定水冷 -> 任意冷却液 (和 Serpulo 炮台一致)
        if(erekirTurretCoolant){
            TurretCoolants.convertPlanet(Planets.erekir);
        }

        //硅冶炼厂: 去掉电力, 沙子 2 -> 1
        if(siliconSmelterTweak){
            BlockTweaks.removePower(Blocks.siliconSmelter);
            BlockTweaks.setItemAmount(Blocks.siliconSmelter, Items.sand, 1);
        }

        //冲击钻: 臭氧 3/s -> 2/s (内部按每帧存, 这里传游戏内数值)
        if(impactDrillOzoneTweak){
            BlockTweaks.setLiquidPerSecond(Blocks.impactDrill, Liquids.ozone, 2f);
        }

        //解离机: 矿渣 7.2/s -> 9/s, 并去掉废料消耗 (原版 consumeLiquid(slag, 0.12f) + consumeItem(scrap))
        if(disassemblerTweak){
            BlockTweaks.setLiquidPerSecond(Blocks.disassembler, Liquids.slag, 9f);
            BlockTweaks.removeItem(Blocks.disassembler, Items.scrap);
        }

        //crawler: 单位实体类改成 LegsUnit (腿), 并补上 init 里按样例单位推导的两项
        if(crawlerLegs){
            UnitTweaks.convertToLegs(UnitTypes.crawler);
        }

        //原版"锁定横屏"默认是关的; 模组内容对竖屏兼容性差, 这里把默认值改成开
        if(lockLandscapeByDefault){
            applyLandscapeDefault();
        }

        //未解锁科技的废墟也能被修复: 只绕过解锁判定, 其余走原版修复流程
        if(derelictRepairCompat){
            DerelictRepair.install();
        }

        //星球实验室: 默认关闭. 打开后才会创建预览界面和在星球界面底部挂入口按钮.
        if(planetLab){
            PlanetLab.initUI();
        }

        //展开图的开发者按钮是否强制打开
        PlanetUnwrap.forceDevMode = devMode;

        //设置里的"星球实验室"分栏(开发者模式 + 四个界面替换开关)
        Events.on(EventType.ClientLoadEvent.class, e -> {
            LabSettings.init();

            //界面替换: 把 Vars.ui.planet 换成我们的子类, 只在选目标入口改道.
            //调用方(发射台/加速器)不用改任何代码.
            if(planetLab && Vars.ui != null && Vars.ui.planet != null
                && !(Vars.ui.planet instanceof LabPlanetDialog)){

                Vars.ui.planet = new LabPlanetDialog();
                Vars.ui.planet.shown(PlanetLab::onPlanetDialogShown);

                Log.info("[MomijiLib] 已启用星球实验室的界面替换入口(发射台/加速器).");
            }
        });

        //预先建好外部图片目录: momiji-images/unwrap 与 momiji-images/unwrap/map
        PlanetCache.ensureDirs();

        //扇区边框自定义配色: 配置解析要在 ContentInitEvent(所有内容建完, 含 JSON 星球),
        //而替换 ui.planet 的渲染回调要等 ClientLoadEvent(那时 UI 才存在).
        if(sectorColors){
            Events.on(EventType.ContentInitEvent.class, e -> SectorColorSetup.collect());
            Events.on(EventType.ClientLoadEvent.class, e -> SectorColorSetup.install());
        }

        //非飞行单位维修: 凡是带可控治疗武器的地面/海军单位(nova/pulsar/quasar/vela/corvus、
        //retusa 等海军、以及 JSON 单位)都补上维修指令.
        //必须在 content.init() 之后执行, 否则会打乱 UnitType 自动补默认指令的逻辑.
        RepairCommandSupport.install();
    }

    @Override
    public void loadContent(){
        //异形方块库: 注册 "PolyBlock" 类型 + 创建共用的 link / placeholder 方块.
        //必须早于任何 content/blocks/*.json 被解析, 所以放在最前面.
        //注意: 打包时必须包含顶层 polyblock 包; 缺少时只跳过 PolyBlock, 不能让整个游戏崩在启动阶段.
        try{
            PolyBlockLib.load();
        }catch(Throwable t){
            polyBlockAvailable = false;
            Log.err("[poly] 无法加载 PolyBlock 支持: 当前 jar 里没有 polyblock 包. " +
                "PolyBlock 相关方块会变成错误内容, 但游戏可以继续启动. " +
                "请确认打包包含 polyblock 包 (Gradle: gradlew jar / deploy; IDEA: Artifact 要包含整个模块输出).", t);
        }

        //静态块里如果没装上(比如那时 Vars.mods 还没就绪), 这里再试一次
        UnstableContent.install();

        //TerrainReclaimer 的 ItemCost 支持 "物品/数量" 简写; 必须在 JSON 解析之前注册
        TerrainReclaimer.installShorthandParser();

        //使用时把下面这几行加到自己模组的 loadContent() 函数里就好.
        ClassMap.classes.put("StatefulRegionPart", StatefulRegionPart.class);
        ClassMap.classes.put("TubePart", TubePart.class);
        ClassMap.classes.put("ArcPart", ArcPart.class);
        ClassMap.classes.put("HealthArcPart", HealthArcPart.class);
        ClassMap.classes.put("HealthShapePart", HealthShapePart.class);
        ClassMap.classes.put("HealthHaloPart", HealthHaloPart.class);
        ClassMap.classes.put("HealthRegionPart", HealthRegionPart.class);
        ClassMap.classes.put("WorldRegionPart", WorldRegionPart.class);
        ClassMap.classes.put("StatefulWeapon", StatefulWeapon.class);
        //单位用差扰武器: JSON 里用 "type": "SignedTractorBeamWeapon"
        ClassMap.classes.put("SignedTractorBeamWeapon", SignedTractorBeamWeapon.class);
        //单位用光辉武器: JSON 里用 "type": "LustreWeapon"
        ClassMap.classes.put("LustreWeapon", LustreWeapon.class);
        //可调宽度的点激光: LustreWeapon 的默认 bullet, JSON 里用 "type": "LustreBeamBulletType"
        ClassMap.classes.put("LustreBeamBulletType", LustreBeamBulletType.class);
        ClassMap.classes.put("HealthUnitType", HealthUnitType.class);
        //舰载机库: JSON 里可以用 "type": "HangarAbility" / "aiController": "HangarAI"
        ClassMap.classes.put("HangarAbility", HangarAbility.class);
        ClassMap.classes.put("HangarAI", HangarAI.class);
        //非飞行单位维修 AI, JSON 里可以用 "aiController": "RepairSupportAI"
        ClassMap.classes.put("RepairSupportAI", RepairSupportAI.class);
        //敌方状态力场: JSON 里可以用 "type": "EnemyStatusFieldAbility"
        ClassMap.classes.put("EnemyStatusFieldAbility", EnemyStatusFieldAbility.class);
        //分段旋转弧形护盾: "type": "SegmentedShieldArcAbility"
        ClassMap.classes.put("SegmentedShieldArcAbility", SegmentedShieldArcAbility.class);
        ClassMap.classes.put("SpinningShieldArcAbility", SpinningShieldArcAbility.class);
        //可配置多边形力场: "type": "OffsetForceFieldAbility"
        ClassMap.classes.put("OffsetForceFieldAbility", OffsetForceFieldAbility.class);
        //独立护盾池的力场: "type": "IndependentForceFieldAbility"
        ClassMap.classes.put("IndependentForceFieldAbility", IndependentForceFieldAbility.class);
        //震爆塔能力版: "type": "ShockwaveAbility"
        ClassMap.classes.put("ShockwaveAbility", ShockwaveAbility.class);
        ClassMap.classes.put("HealthDrawTurret", HealthDrawTurret.class);
        ClassMap.classes.put("HealthDrawBlockParts", HealthDrawBlockParts.class);
        ClassMap.classes.put("BatchDumpBridge", BatchDumpBridge.class);
        ClassMap.classes.put("ItemLiquidJunction", ItemLiquidJunction.class);
        //打包传送带专用直行交叉器: JSON 里用 "type": "StackConveyorJunction"
        ClassMap.classes.put("StackConveyorJunction", StackConveyorJunction.class);
        //可 JSON 定义的打包带(同一套握手协议): JSON 里用 "type": "PackedConveyor"
        ClassMap.classes.put("PackedConveyor", PackedConveyor.class);
        ClassMap.classes.put("LinkedDrill", LinkedDrill.class);
        ClassMap.classes.put("MultiCrafter", MultiCrafter.class);
        ClassMap.classes.put("OmniCrafter", OmniCrafter.class);
        ClassMap.classes.put("LinkedBlock", LinkedBlock.class);
        ClassMap.classes.put("MultiAssembler", MultiAssembler.class);
        ClassMap.classes.put("TerrainReclaimer", TerrainReclaimer.class);
        //逻辑拉杆: JSON 里用 "type": "LeverBlock"
        ClassMap.classes.put("LeverBlock", LeverBlock.class);
        //带符号拉力的差扰: JSON 里用 "type": "SignedTractorBeamTurret"
        ClassMap.classes.put("SignedTractorBeamTurret", SignedTractorBeamTurret.class);

        //原版每个子弹类的"护盾倍率"分支版本, JSON 里可直接当 type 用
        ShieldMultBullets.register();

        //瞬发电弧子弹: JSON 里用 "type": "ArcBulletType"
        ClassMap.classes.put("ArcBulletType", ArcBulletType.class);

        //非飞行单位的维修指令: 必须在 content.init() 之前创建 (这里仍在 loadContent 阶段)
        RepairCommandSupport.load();

        //星球实验室: 默认关闭. 打开后才会创建 4 颗纯外观示例星球;
        //必须在 loadContent() 里建, 这样星球名才会自动带 momiji-lib- 前缀.
        if(planetLab){
            PlanetLab.load();
        }

        //戴森云层: 读各模组根目录的 dysonClouds.json, 把板片层挂到 planet.cloudMeshLoader.
        //
        //时机是最容易踩错的地方, 三个候选点里只有一个能用:
        //  - loadContent(): 太早. Mods.loadContent() 分两阶段 —— 先跑各模组的 loadContent(),
        //    再批量解析 JSON 内容(ContentParser 那时才 new Planet), 所以在这里看不到 JSON 星球.
        //  - Mod.init(): 太晚. ClientLauncher 里 mods.eachClass(Mod::init) 排在 content.load() 之后,
        //    那时 Planet.load() 早就把原版云建好并赋给 Planet.cloudMesh, 换 loader 不会生效.
        //  - ContentInitEvent: 正好. 它在所有内容(Java + JSON)建完且 postInit 之后触发,
        //    而 content.load() 在它之后才跑.
        if(dysonClouds){
            Events.on(EventType.ContentInitEvent.class, e -> DysonCloudSetup.apply());
        }

        //JSON 小行星外观: 同样要等 JSON 内容建完(ContentInitEvent), 且必须早于 content.load()
        //(meshLoader 那时会被取走). 只处理 "asteroid" 段的星球, 没写就完全不碰.
        if(jsonAsteroids){
            Events.on(EventType.ContentInitEvent.class, e -> AsteroidSetup.apply());
        }

        //远平面: 必须在自定义天空盒之前注册(天空盒要用放宽后的 far 来钳制 scale),
        //事件监听器按注册顺序执行.
        if(farPlaneTweak){
            Events.on(EventType.ClientLoadEvent.class, e -> PlanetViewRange.apply());
        }

        //自定义天空盒: 需要 GL 上下文和 ui/renderer 都就绪, 所以放在 ClientLoadEvent.
        //没配置时什么都不做, 原版天空盒不动.
        if(skybox){
            Events.on(EventType.ClientLoadEvent.class, e -> SkyboxSetup.install());
        }

        //启用测试内容.
        if(test){
            // TestBlocks.load();
            // TestUnitType.load();
        }
    }
}
