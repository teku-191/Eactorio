/* 作者: teku191, deepseek-flash */
package momijiLib;

import arc.Core;
import arc.Events;
import arc.math.Mathf;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.content.Items;
import mindustry.content.Liquids;
import mindustry.content.Planets;
import mindustry.content.UnitTypes;
import mindustry.game.EventType;
import mindustry.mod.ClassMap;
import mindustry.mod.Mod;
import mindustry.type.ItemStack;
import mindustry.type.LiquidStack;
import mindustry.type.Planet;
import mindustry.world.Block;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.blocks.defense.turrets.LaserTurret;
import mindustry.world.blocks.defense.turrets.PowerTurret;
import mindustry.world.consumers.Consume;
import mindustry.world.consumers.ConsumeItems;
import mindustry.world.consumers.ConsumeLiquid;
import mindustry.world.consumers.ConsumeLiquids;
import mindustry.world.consumers.ConsumePower;
import momijiLib.ai.CrawlOrbitAI;
import momijiLib.ai.HangarAI;
import momijiLib.ai.RepairCommandSupport;
import momijiLib.ai.RepairSupportAI;
import momijiLib.audio.PauseSound;
import momijiLib.ui.DirectionPad;
import momijiLib.content.BlockTweaks;
import momijiLib.content.DerelictRepair;
import momijiLib.content.HealthPartAudit;
import momijiLib.content.RegenProjectorStacking;
import momijiLib.content.TurretCoolants;
import momijiLib.content.UnitTweaks;
import momijiLib.entities.abilities.EnemyStatusFieldAbility;
import momijiLib.entities.abilities.HangarAbility;
import momijiLib.entities.abilities.IndependentForceFieldAbility;
import momijiLib.entities.abilities.OffsetForceFieldAbility;
import momijiLib.entities.abilities.SegmentedShieldArcAbility;
import momijiLib.entities.abilities.ShockwaveAbility;
import momijiLib.entities.abilities.SpinningShieldArcAbility;
import momijiLib.entities.abilities.StatusInfluenceAbility;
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
import momijiLib.logic.RadarControl;
import momijiLib.logic.MomijiLogic;
import momijiLib.logic.MomijiProps;
import momijiLib.net.HangarNet;
import momijiLib.planet.AsteroidSetup;
import momijiLib.planet.DysonCloudSetup;
import momijiLib.planet.PlanetContentSetup;
import momijiLib.planet.PlanetLaunchSetup;
import momijiLib.planet.PlanetViewRange;
import momijiLib.planet.SkyboxSetup;
import momijiLib.type.bullets.ArcBulletType;
import momijiLib.type.bullets.LustreBeamBulletType;
import momijiLib.type.bullets.ShieldMultBullets;
import momijiLib.type.units.HealthUnitType;
import momijiLib.type.weapons.StatefulWeapon;
import momijiLib.type.weapons.SignedTractorBeamWeapon;
import momijiLib.type.weapons.LustreWeapon;
import momijiLib.type.world.blocks.defense.turrets.CapacitorLaserTurret;
import momijiLib.type.world.blocks.defense.turrets.CapacitorPowerTurret;
import momijiLib.type.world.blocks.defense.turrets.SignedTractorBeamTurret;
import momijiLib.type.world.blocks.distribution.BatchDumpBridge;
import momijiLib.type.world.blocks.distribution.ItemLiquidJunction;
import momijiLib.type.world.blocks.distribution.PackedConveyor;
import momijiLib.type.world.blocks.distribution.PackedConveyorPatch;
import momijiLib.type.world.blocks.distribution.PackedJunctionCompat;
import momijiLib.type.world.blocks.distribution.StackConveyorJunction;
import momijiLib.type.world.blocks.logic.LeverBlock;
import momijiLib.type.world.blocks.logic.LogicRadar;
import momijiLib.type.world.blocks.production.LinkedDrill;
import momijiLib.type.world.blocks.production.MultiCrafter;
import momijiLib.type.world.blocks.production.OmniCrafter;
import momijiLib.type.world.blocks.storage.LinkedBlock;
import momijiLib.type.world.blocks.terrain.TerrainReclaimer;
import momijiLib.type.world.blocks.units.MultiAssembler;
import momijiLib.ui.HangarCommandSection;
import momijiLib.ui.PortraitText;
import momijiLib.ui.SettingHeader;
import momijiLib.ui.UnitPortrait;
import momijiLib.world.draw.HealthDrawBlockParts;
import momijiLib.world.draw.HealthDrawTurret;
import polyblock.PolyBlockLib;

public class LibLoad extends Mod{

    /** 构建标记: 每次重要改动递增, 方便从日志确认装的是哪一版. */
    public static final String BUILD = "2026-12-29-crawl-orbit-ai+capacitor-shared-grid+erekir-restore+verilus";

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
     * 是否启用戴森云层 (dysonClouds.json).
     *
     * <p>这个开关只是总闸: 真正决定"给哪颗星球加、加几层"的是配置文件,
     * 没有配置文件时不会有任何改动.</p>
     */
    public boolean dysonClouds = true;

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

    /** 是否把所有星球的行星际加速器候选改成"所有星球" (可用 planetLaunchSetup.json 细调). */
    public boolean allPlanetLaunches = true;

    /** 是否把原版隐藏星球 (坦特罗斯) 设成"可见但不可直接着陆": 不在侧边栏行星列表里, 也不能点进去着陆. */
    public boolean revealHiddenPlanets = true;

    /** 是否解除 Erekir 的数字扇区锁定 (没有预设的扇区也能发射核心过去). */
    public boolean unlockErekirNumberedSectors = true;

    /** 是否让 Erekir 也支持核心蓝图与发射资源配置 (原版只有 Serpulo 开了这两个开关). */
    public boolean erekirLaunchLoadout = true;

    /** 是否把 verilus 改成 Serpulo 的卫星 (轨道半径/周期照抄 gier). */
    public boolean verilusAroundSerpulo = true;

    /** PolyBlock 支持是否可用. jar 里缺少 polyblock 包时为 false: 只跳过相关功能, 不影响整局启动. */
    public static boolean polyBlockAvailable = true;

    /**
     * 修改原版内容的总开关（默认开）。
     *
     * <p>关掉后，下面这些"改原版内容"的 Java 调整全部不执行（各子开关也一并失效）：
     * 星球可见性 / 发射配置 / 扇区解锁 / 卫星轨道、Erekir 炮台冷却、硅冶炼厂 / 冲击钻 / 解离机 /
     * 矿渣制热机 的消耗、crawler 腿、原版粉碎机换 MultiCrafter、原版打包带建筑类补丁、维修指令。</p>
     */
    public boolean vanillaContentTweaks = true;

    /** 是否把 Erekir 科技树里物品炮台的固定冷却液换成"任意冷却液" (ConsumeCoolant). */
    public boolean erekirTurretCoolant = true;

    /** 是否修改硅冶炼厂: 移除电力消耗, 沙子消耗改为 1. */
    public boolean siliconSmelterTweak = true;

    /** 是否把冲击钻的臭氧消耗改为 2/s (游戏内数值). */
    public boolean impactDrillOzoneTweak = true;

    /** 是否修改解离机: 矿渣消耗改为 9/s, 并移除废料消耗. */
    public boolean disassemblerTweak = true;

    /** 是否修改矿渣制热机: 矿渣消耗 40/s -> 20/s (热量输出 8 不变). */
    public boolean slagHeaterTweak = true;

    /** 是否把 crawler 的单位类型改成 legs. */
    public boolean crawlerLegs = true;

    /** 是否把原版隐藏毛毛虫 latum / renale 的 AI 换成会绕圈碾压建筑的 {@link CrawlOrbitAI}. */
    public boolean crawlerOrbitAI = true;

    /** 是否把原版"锁定横屏"(landscape) 设置项的默认值改成开启, 并在启动时应用. */
    public boolean lockLandscapeByDefault = true;

    /** 是否让未解锁科技的废墟也能被修复 (临时置 alwaysUnlocked, 其余走原版修复流程). */
    public boolean derelictRepairCompat = true;

    /** 是否把原版粉碎机 (pulverizer) 的类换成 {@link MultiCrafter}. */
    public boolean pulverizerAsMultiCrafter = true;

    /** 是否把原版雷达 (radar) 的类换成 {@link LogicRadar}. */
    public boolean radarAsLogicRadar = true;

    /**
     * 是否把原版用 PowerTurret / LaserTurret 的炮塔换成带电容量的版本
     * (lancer / arc → {@link CapacitorPowerTurret}, meltdown → {@link CapacitorLaserTurret}).
     * afflict / malign 虽然也是 PowerTurret 的实例, 但它们是热量炮塔, 不转换.
     */
    public boolean turretAsCapacitor = true;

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
     * 是否让原版再生投影仪 (regen-projector, 埃雷克尔) 的修复量可以叠加、强化范围变大
     * (见 {@link momijiLib.content.RegenProjectorStacking}).
     *
     * <p>原版的修复量是"取最大", 多个投影仪重叠不叠加; 打开后改成相加(仍按缺失血量封顶),
     * 像赛普罗的修复投影一样. 另外强化(相织布)时范围 +7 格、详情面板显示强化范围、放置预览用黄色画出强化范围.
     * 换的是 Block 实例 + {@code buildType} (原 id / 名字 / 存档格式不变).</p>
     */
    public boolean regenProjectorStacking = true;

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

    /**
     * 把原版 pulverizer (GenericCrafter) 换成 {@link MultiCrafter} 实例.
     *
     * <p>原版方块上的配方相关字段在 MultiCrafter 里都是"每条配方各自"的, 所以这里把原版的
     * outputItems / craftTime / craftEffect / updateEffect / warmupSpeed, 以及 consumeBuilder 里的
     * 物品/液体/电力消耗搬成一条默认 Recipe; 方块级那几个 GenericCrafter 配方字段不复制,
     * 保持 MultiCrafter 的默认值, 避免和它的统计/绘制混在一起.</p>
     *
     * <p>必须在 JSON 解析之前 (loadContent()) 调用: 模组的同名补丁 pulverizer.json 不能写 type,
     * 否则会被 ContentParser 当成新方块 momiji-lib-pulverizer; 不写 type 时它会按名字找到这里换好的
     * MultiCrafter 实例, 把 recipes 等字段补上去.</p>
     *
     * <p>新实例是在"currentMod 置空"的状态下构造的, 这样它的名字保持 {@code pulverizer}、
     * {@code minfo.mod} 为 null (仍是原版内容), 而不是变成带模组前缀的新方块.</p>
     */
    private static void convertPulverizerToMultiCrafter(){
        Block old = Blocks.pulverizer;
        if(old == null || old instanceof MultiCrafter) return;

        if(!(old instanceof GenericCrafter gc)){
            Log.warn("[MomijiLib] pulverizer 不是 GenericCrafter, 跳过 MultiCrafter 转换.");
            return;
        }

        // 注意: 构造新实例前必须先摘掉旧方块, 并临时把 currentMod 置空.
        // MappableContent 的构造会调用 content.transformName(name) (currentMod 不为空时自动加 "momiji-lib-" 前缀)
        // 和 handleMappableContent (把 minfo.mod 设成当前模组).
        // 直接 new MultiCrafter("pulverizer") 的话, 它会以 "momiji-lib-pulverizer" 的名字被注册成模组内容,
        // 而原位置被填进这个名字的模组方块 —— 游戏里看起来就是"粉碎机变成了模组内容", 而且同名 JSON 补丁也找不上它.
        int oldId = old.id;
        var currentMod = Vars.mods.getMod(LibLoad.class);

        Vars.content.remove(old);

        MultiCrafter mc;
        try{
            Vars.content.setCurrentMod(null);
            mc = new MultiCrafter("pulverizer");
        }finally{
            Vars.content.setCurrentMod(currentMod);
        }

        // 构造时它被追加到了内容表末尾; 挪回原来的槽位并恢复原 id,
        // 保证后面的方块 id 不变 (存档、科技树、蓝图都按 id 引用内容).
        Vars.content.blocks().remove(mc);
        Vars.content.blocks().insert(oldId, mc);
        mc.id = (short)oldId;

        // 标记为"原版转换方块": 旧存档里它是原版建筑数据(没有 MultiCrafter 的额外字段),
        // MultiCrafterBuild.read() 靠这个标记在 revision 0 时跳过额外字段的读取.
        mc.convertedFromVanilla = true;

        // ---- 方块级定义字段 ----
        mc.size = old.size;
        mc.health = old.health;
        mc.armor = old.armor;
        mc.buildTime = old.buildTime;
        mc.buildCostMultiplier = old.buildCostMultiplier;
        mc.requirements = old.requirements;
        mc.category = old.category;
        mc.buildVisibility = old.buildVisibility;
        mc.placeablePlayer = old.placeablePlayer;
        mc.group = old.group;
        mc.priority = old.priority;
        mc.flags = old.flags;
        mc.hideDetails = old.hideDetails;
        mc.alwaysUnlocked = old.alwaysUnlocked;
        mc.itemCapacity = old.itemCapacity;
        mc.liquidCapacity = old.liquidCapacity;
        mc.hasPower = old.hasPower;
        mc.destructible = old.destructible;
        mc.update = old.update;
        mc.solid = old.solid;
        mc.rotate = old.rotate;
        mc.ambientSound = old.ambientSound;
        mc.ambientSoundVolume = old.ambientSoundVolume;
        mc.placeEffect = old.placeEffect;
        mc.placeSound = old.placeSound;
        mc.breakEffect = old.breakEffect;
        mc.breakSound = old.breakSound;
        mc.offset = old.offset;
        mc.sizeOffset = old.sizeOffset;

        // ---- 原版单配方 -> 一条默认 Recipe ----
        MultiCrafter.Recipe rec = new MultiCrafter.Recipe();
        rec.outputItems = gc.outputItems;
        rec.outputLiquids = gc.outputLiquids;
        rec.liquidOutputDirections = gc.liquidOutputDirections;
        rec.craftTime = gc.craftTime;
        rec.craftEffect = gc.craftEffect;
        rec.updateEffect = gc.updateEffect;
        rec.updateEffectChance = gc.updateEffectChance;
        rec.updateEffectSpread = gc.updateEffectSpread;
        rec.warmupSpeed = gc.warmupSpeed;

        // 输入: 此时 init() 还没跑, consumers 数组是空的, 要读 consumeBuilder.
        // 注意不能用 arc 的 Reflect.get(Object, name): 它只在对象自身的类上 findDeclaredField,
        // 而 Blocks 里的方块都是匿名子类, consumeBuilder 声明在 Block 上, 会直接抛 NoSuchFieldException.
        // 这里手动沿继承链查找, 并兼容旧版本的 consumers 字段 (Seq 或数组).
        Object builder = findField(old, "consumeBuilder");
        if(builder == null) builder = findField(old, "consumers");

        if(builder instanceof Seq<?> seq){
            for(Object o : seq){
                applyConsume(rec, o);
            }
        }else if(builder instanceof Consume[] arr){
            for(Consume c : arr){
                applyConsume(rec, c);
            }
        }else{
            Log.warn("[MomijiLib] 读不到 pulverizer 的消费者字段, 默认配方的输入可能为空.");
        }

        mc.recipes = new MultiCrafter.Recipe[]{ rec };

        // ---- 替换引用 (id / 内容表 / 科技树) ----
        BlockTweaks.replaceBlock(old, mc);
        Blocks.pulverizer = mc;

        Log.info("[MomijiLib] 原版 pulverizer 已换成 MultiCrafter (默认配方沿用原版; 同名 JSON 补丁可覆盖 recipes).");
    }

    /**
     * 把原版雷达 (radar) 的类换成 {@link LogicRadar}.
     *
     * <p>做法和 pulverizer 转换一致: 摘掉旧方块 -> currentMod 置空构造新实例 (名字仍是 radar,
     * 不是模组内容) -> 放回原 id 槽位 -> 迁移原版字段 -> 更新科技树引用 -> Blocks.radar 指向新实例.</p>
     *
     * <p>存档/蓝图兼容: id 和名字都没变, 蓝图按 id 引用方块; 旧存档里 radar 的 Building 版本号是 0
     * (原版 RadarBuild 没覆盖 version()), LogicRadarBuild.read 只在 revision >= 1 时读新字段,
     * 所以旧存档照常加载. 原版雷达本来没有配置 (config() 为 null), 旧蓝图也不会带配置.</p>
     */
    private static void convertRadarToLogicRadar(){
        Block old = Blocks.radar;
        if(old == null || old instanceof LogicRadar) return;

        if(!(old instanceof mindustry.world.blocks.defense.Radar radar)){
            Log.warn("[MomijiLib] radar 不是 Radar 类型, 跳过 LogicRadar 转换.");
            return;
        }

        int oldId = old.id;
        var currentMod = Vars.mods.getMod(LibLoad.class);

        Vars.content.remove(old);

        LogicRadar lr;
        try{
            Vars.content.setCurrentMod(null);
            lr = new LogicRadar("radar");
        }finally{
            Vars.content.setCurrentMod(currentMod);
        }

        Vars.content.blocks().remove(lr);
        Vars.content.blocks().insert(oldId, lr);
        lr.id = (short)oldId;

        // ---- 方块级定义字段 ----
        lr.size = old.size;
        lr.health = old.health;
        lr.armor = old.armor;
        lr.buildTime = old.buildTime;
        lr.buildCostMultiplier = old.buildCostMultiplier;
        lr.requirements = old.requirements;
        lr.category = old.category;
        lr.buildVisibility = old.buildVisibility;
        lr.placeablePlayer = old.placeablePlayer;
        lr.group = old.group;
        lr.priority = old.priority;
        lr.flags = old.flags;
        lr.hideDetails = old.hideDetails;
        lr.alwaysUnlocked = old.alwaysUnlocked;
        lr.itemCapacity = old.itemCapacity;
        lr.liquidCapacity = old.liquidCapacity;
        lr.hasPower = old.hasPower;
        lr.destructible = old.destructible;
        lr.update = old.update;
        lr.solid = old.solid;
        lr.rotate = old.rotate;
        lr.ambientSound = old.ambientSound;
        lr.ambientSoundVolume = old.ambientSoundVolume;
        lr.placeEffect = old.placeEffect;
        lr.placeSound = old.placeSound;
        lr.breakEffect = old.breakEffect;
        lr.breakSound = old.breakSound;
        lr.offset = old.offset;
        lr.sizeOffset = old.sizeOffset;
        lr.outlineColor = old.outlineColor;
        lr.outlineIcon = old.outlineIcon;
        lr.fogRadius = old.fogRadius;

        // ---- 雷达自己字段 ----
        lr.discoveryTime = radar.discoveryTime;
        lr.rotateSpeed = radar.rotateSpeed;
        lr.glowColor = radar.glowColor;
        lr.glowScl = radar.glowScl;
        lr.glowMag = radar.glowMag;
        lr.baseRegion = radar.baseRegion;
        lr.glowRegion = radar.glowRegion;
        lr.linkRadius = 8f;

        // ---- 耗电 ----
        // 此时 init() 还没跑, consumers 数组是空的, 要读 consumeBuilder.
        Object builder = findField(old, "consumeBuilder");
        Object newBuilder = findField(lr, "consumeBuilder");
        if(builder instanceof Seq<?> seq && newBuilder instanceof Seq<?> target){
            ((Seq)target).addAll(seq);
        }else{
            Log.warn("[MomijiLib] 读不到 radar 的消费者字段, 耗电可能丢失.");
        }

        // ---- 替换引用 ----
        BlockTweaks.replaceBlock(old, lr);
        Blocks.radar = lr;

        Log.info("[MomijiLib] 原版 radar 已换成 LogicRadar (id/名称不变).");
    }

    /**
     * 把原版用 PowerTurret / LaserTurret 的炮塔改成带电容量的版本.
     * lancer / arc → {@link CapacitorPowerTurret}, meltdown → {@link CapacitorLaserTurret} 的激光建筑逻辑.
     *
     * <p>这次是<b>原地改</b>原版方块 (不替换 Block 实例): 只改 consPower/buffered/capacity、outputsPower、
     * conductivePower、buildType, 再补一个只用于详情面板显示的 consumer. Block 对象/id/名字/科技树引用全都不动.
     * (之前"换 Block 实例 + 反射整份拷字段"在实测里出现贴图错位/不需要电/面板没容量等怪问题, 已弃用.)</p>
     *
     * <p>必须在 content.init() 之前 (loadContent) 调用: init() 会按这些值重建 consumers 数组和电池条.</p>
     */
    private static void convertPowerTurretsToCapacitor(){
        convertTurretToCapacitor(Blocks.lancer);
        convertTurretToCapacitor(Blocks.arc);
        convertTurretToCapacitor(Blocks.meltdown);
    }

    private static void convertTurretToCapacitor(Block block){
        if(!(block instanceof PowerTurret pt)) return;

        if(CapacitorPowerTurret.convertVanilla(pt)){
            // 建筑类: 普通 PowerTurret → CapacitorPowerTurretBuild; 激光炮塔 (meltdown / LaserTurret) → 带持续光束逻辑的
            // CapacitorLaserTurretBuild
            if(block instanceof LaserTurret lt){
                pt.buildType = () -> new CapacitorLaserTurret.CapacitorLaserTurretBuild(lt);
            }else{
                pt.buildType = () -> new CapacitorPowerTurret.CapacitorPowerTurretBuild(pt);
            }

            Log.info("[MomijiLib] 原版 @ 已改成带电容量的版本 (原地修改 Block, id/名字不变).", block.name);
        }
    }

    /** 沿继承链查找实例字段 (含父类中声明的字段). 找不到返回 null. */
    private static Object findField(Object object, String name){
        for(Class<?> c = object.getClass(); c != null && c != Object.class; c = c.getSuperclass()){
            try{
                java.lang.reflect.Field field = c.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(object);
            }catch(NoSuchFieldException ignored){
                //继续往父类找
            }catch(Exception e){
                Log.warn("[MomijiLib] 读取字段 '@' 失败: @", name, e);
                return null;
            }
        }
        return null;
    }

    /** 把原版 GenericCrafter 的一个消费者翻译成 MultiCrafter 配方输入. */
    private static void applyConsume(MultiCrafter.Recipe rec, Object o){
        if(o instanceof ConsumeItems items){
            rec.inputItems = ItemStack.copy(items.items);
        }else if(o instanceof ConsumeLiquids liquids){
            rec.inputLiquids = new LiquidStack[liquids.liquids.length];
            for(int i = 0; i < liquids.liquids.length; i++){
                rec.inputLiquids[i] = new LiquidStack(liquids.liquids[i].liquid, liquids.liquids[i].amount);
            }
        }else if(o instanceof ConsumeLiquid liq){
            rec.inputLiquids = new LiquidStack[]{ new LiquidStack(liq.liquid, liq.amount) };
        }else if(o instanceof ConsumePower power){
            rec.inputPower = power.usage;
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
        if(vanillaContentTweaks && packedConveyorPatch){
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

        //逻辑雷达: 炮塔目标注入 + 炮塔信息栏提示
        RadarControl.install();

        //屏幕左下角的操控单位立绘: 注册绘制回调 (实际贴图在客户端加载完成后读取)
        UnitPortrait.init();

        //只影响建筑选择器的可见性类型 menuSandboxOnly
        MenuVisibility.init();

        //舰载机库: 指挥模式控制栏
        HangarCommandSection.init();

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
                    Vars.ui.settings.graphics.checkPref(DirectionPad.SHOW_SETTING, true);
                    Vars.ui.settings.graphics.sliderPref(DirectionPad.SCALE_SETTING, 100, 50, 200, 5, value -> value + "%");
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

        //原版内容修改的总开关: 关掉后下面这些"改原版内容"的 Java 调整全部不执行
        if(vanillaContentTweaks){
            applyVanillaContentTweaks();
        }

        //原版"锁定横屏"默认是关的; 模组内容对竖屏兼容性差, 这里把默认值改成开
        if(lockLandscapeByDefault){
            applyLandscapeDefault();
        }

        //未解锁科技的废墟也能被修复: 只绕过解锁判定, 其余走原版修复流程
        if(derelictRepairCompat){
            DerelictRepair.install();
        }

    }

    /**
     * 所有"修改原版内容"的 Java 调整都在这里.
     *
     * <p>统一受 {@link #vanillaContentTweaks} 总开关控制 (总开关关掉时整个方法都不执行);
     * 总开关开启时, 各个子开关仍然可以单独关掉某一项.</p>
     */
    private void applyVanillaContentTweaks(){
        //把原版隐藏星球(坦特罗斯)变成"可见但不可直接着陆"
        if(revealHiddenPlanets && Planets.tantros != null){
            Planets.tantros.visible = true;
            Planets.tantros.accessible = true;
            Planets.tantros.alwaysUnlocked = false;
            Log.info("[MomijiLib] 星球 '@' 已设为可见但不可直接着陆.", Planets.tantros.name);
        }

        //解除 Erekir 的数字扇区锁定: 没有预设的扇区也能发射核心过去
        if(unlockErekirNumberedSectors){
            Planets.erekir.allowLaunchToNumbered = true;
            Log.info("[MomijiLib] 星球 'erekir' 已解除数字扇区锁定.");
        }

        //Erekir 也支持核心蓝图与发射资源配置
        if(erekirLaunchLoadout){
            Planets.erekir.allowLaunchSchematics = true;
            Planets.erekir.allowLaunchLoadout = true;
            Log.info("[MomijiLib] 星球 'erekir' 已启用核心蓝图与发射资源配置.");
        }

        //verilus 改成 Serpulo 的卫星, 轨道半径/周期照抄 gier
        if(verilusAroundSerpulo){
            setPlanetParent(Planets.verilus, Planets.serpulo, Planets.gier);
        }

        //把每颗星球的行星际加速器候选改成"所有星球", 让任意星球上的加速器都能去别的星球
        if(allPlanetLaunches){
            PlanetLaunchSetup.apply();
        }

        //Erekir 科技树里的物品炮台: 固定水冷 -> 任意冷却液 (和 Serpulo 炮台一致)
        if(erekirTurretCoolant){
            TurretCoolants.convertPlanet(Planets.erekir);
        }

        //别的模组的 JSON 补丁改了 lancer/arc 的耗电 ("consumes": {"power": x}) 时, ContentParser 会 new 一个新的
        //ConsumePower(usage, 0, false) 并删掉我们 loadContent 时设成 buffered 的那个 → 炮塔又变回普通 PowerTurret 消费者.
        //content.init() 之后在这里重新变回电池 (容量按 JSON 改过之后的新 usage 算); meltdown 没被 JSON 动过, 这里是 no-op.
        if(turretAsCapacitor){
            if(Blocks.lancer instanceof PowerTurret pt && CapacitorPowerTurret.reapplyVanilla(pt)){
                Log.info("[MomijiLib] lancer 的 buffered 电力被 JSON 补丁改掉了, 已重新套用电容炮塔设置.");
            }
            if(Blocks.arc instanceof PowerTurret pt && CapacitorPowerTurret.reapplyVanilla(pt)){
                Log.info("[MomijiLib] arc 的 buffered 电力被 JSON 补丁改掉了, 已重新套用电容炮塔设置.");
            }
            if(Blocks.meltdown instanceof PowerTurret pt){
                CapacitorPowerTurret.reapplyVanilla(pt);
            }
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

        //矿渣制热机: 矿渣 40/s -> 20/s (热量输出 8 不受消耗速率影响)
        if(slagHeaterTweak){
            BlockTweaks.setLiquidPerSecond(Blocks.slagHeater, Liquids.slag, 20f);
        }

        //再生投影仪(埃雷克尔): 多个投影仪的修复量改成叠加 (原版是取最大, 不叠加)
        if(regenProjectorStacking){
            RegenProjectorStacking.install();
        }

        //crawler: 单位实体类改成 LegsUnit (腿), 并补上 init 里按样例单位推导的两项
        if(crawlerLegs){
            UnitTweaks.convertToLegs(UnitTypes.crawler);
        }

        //原版隐藏毛毛虫单位: HugAI 在目标旁经常绕不到目标身上, 换成持续绕圈/爬行的碾压 AI.
        //必须在这里(Mod.init, content.init 之后)改 aiController, 之后新建/读档的单位都会用新 AI.
        if(crawlerOrbitAI){
            CrawlOrbitAI.install(UnitTypes.latum, UnitTypes.renale);
        }

        //非飞行单位维修: 凡是带可控治疗武器的地面/海军单位(nova/pulsar/quasar/vela/corvus、
        //retusa 等海军、以及 JSON 单位)都补上维修指令.
        //必须在 content.init() 之后执行, 否则会打乱 UnitType 自动补默认指令的逻辑.
        RepairCommandSupport.install();
    }

    /**
     * 改变一颗星球的环绕对象 (变成另一颗星球的卫星), 可选照抄一颗模板星球的轨道半径/周期.
     *
     * <p>原版 {@code Planet} 的轨道参数是构造时一次算好的
     * ({@code orbitRadius = parent.totalRadius + parent.orbitSpacing + totalRadius},
     * {@code orbitTime = orbitRadius^1.5 * 1000}), 运行期换父级必须自己重算, 并维护两边的 {@code children}
     * 和整条父链的 {@code totalRadius}, 否则 Universe.updatePlanet 算出来的世界坐标会是错的.</p>
     *
     * <p>(星球功能拆分时 PlanetUtil.setParent 搬去了 teku-planetlab, 这里在本库按原实现恢复一份.)</p>
     */
    private static void setPlanetParent(Planet planet, @Nullable Planet newParent, @Nullable Planet orbitTemplate){
        if(planet == null) return;

        Planet oldParent = planet.parent;

        //先从旧父级摘掉, 避免 children 里出现两份
        if(oldParent != null) oldParent.children.remove(planet);

        planet.parent = newParent;

        //按原版构造函数的方式重算轨道
        planet.orbitRadius = newParent == null ? 0f : (newParent.totalRadius + newParent.orbitSpacing + planet.totalRadius);
        planet.orbitTime = Mathf.pow(planet.orbitRadius, 1.5f) * 1000f;

        //照抄模板星球的轨道参数
        if(orbitTemplate != null){
            planet.orbitRadius = orbitTemplate.orbitRadius;
            planet.orbitTime = orbitTemplate.orbitTime;
        }

        //solarSystem 是"沿 parent 一直往上找到的根", 换父级后要重算
        planet.solarSystem = newParent == null ? planet : newParent.solarSystem;

        if(newParent != null && !newParent.children.contains(planet)){
            newParent.children.add(planet);
        }

        //totalRadius 依赖子星球的 orbitRadius, 所以要自底向上刷新整条链
        for(Planet p = newParent; p != null; p = p.parent) p.updateTotalRadius();
        for(Planet p = oldParent; p != null; p = p.parent) p.updateTotalRadius();

        Log.info("[MomijiLib] 星球 '@' 已改为环绕 '@'.", planet.name, newParent == null ? "<center>" : newParent.name);
    }

    @Override
    public void loadContent(){
        //把原版粉碎机 (pulverizer) 换成 MultiCrafter 实例:
        //必须放在 JSON 解析之前, 这样模组的同名补丁 pulverizer.json (不要写 type) 才能写到新实例上.
        if(vanillaContentTweaks && pulverizerAsMultiCrafter){
            try{
                convertPulverizerToMultiCrafter();
            }catch(Throwable t){
                Log.err("[MomijiLib] 转换 pulverizer 为 MultiCrafter 失败, 保留原版方块.", t);
            }
        }

        //把原版雷达 (radar) 换成 LogicRadar 实例: 同样要在 JSON 解析之前, id / 名字保持不变
        if(vanillaContentTweaks && radarAsLogicRadar){
            try{
                convertRadarToLogicRadar();
            }catch(Throwable t){
                Log.err("[MomijiLib] 转换 radar 为 LogicRadar 失败, 保留原版方块.", t);
            }
        }

        //把原版用 PowerTurret / LaserTurret 的炮塔换成带电容量的 CapacitorPowerTurret / CapacitorLaserTurret
        if(vanillaContentTweaks && turretAsCapacitor){
            try{
                convertPowerTurretsToCapacitor();
            }catch(Throwable t){
                Log.err("[MomijiLib] 转换原版电力炮塔为带电容量版本失败, 保留原版方块.", t);
            }
        }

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
        //舰载机库: JSON 里可以用 "type": "HangarAbility" / "defaultController": "HangarAI"
        ClassMap.classes.put("HangarAbility", HangarAbility.class);
        ClassMap.classes.put("HangarAI", HangarAI.class);
        //非飞行单位维修 AI, JSON 里用 "controller": "RepairSupportAI"
        ClassMap.classes.put("RepairSupportAI", RepairSupportAI.class);
        //毛毛虫绕圈碾压 AI: JSON 里用 "controller": "CrawlOrbitAI" (或 "defaultController").
        //注意 160.7 的 ContentParser: 写 "aiController" 不会被 remove, readFields 会把
        //它当成 Prov 字段解析并报错; "controller" 键实际设置的才是 unit.aiController.
        ClassMap.classes.put("CrawlOrbitAI", CrawlOrbitAI.class);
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
        //状态影响: "type": "StatusInfluenceAbility"
        ClassMap.classes.put("StatusInfluenceAbility", StatusInfluenceAbility.class);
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
        //逻辑雷达: JSON 里用 "type": "LogicRadar"
        ClassMap.classes.put("LogicRadar", LogicRadar.class);
        //带符号拉力的差扰: JSON 里用 "type": "SignedTractorBeamTurret"
        ClassMap.classes.put("SignedTractorBeamTurret", SignedTractorBeamTurret.class);
        //带电容量的电力炮塔: JSON 里用 "type": "CapacitorPowerTurret" / "CapacitorLaserTurret"
        ClassMap.classes.put("CapacitorPowerTurret", CapacitorPowerTurret.class);
        ClassMap.classes.put("CapacitorLaserTurret", CapacitorLaserTurret.class);

        //原版每个子弹类的"护盾倍率"分支版本, JSON 里可直接当 type 用
        ShieldMultBullets.register();

        //瞬发电弧子弹: JSON 里用 "type": "ArcBulletType"
        ClassMap.classes.put("ArcBulletType", ArcBulletType.class);

        //非飞行单位的维修指令: 必须在 content.init() 之前创建 (这里仍在 loadContent 阶段)
        RepairCommandSupport.load();

        //戴森云层: 读各模组根目录的 dysonClouds.json, 把板片层挂到 planet.cloudMeshLoader.
        //时机: ContentInitEvent 正好(所有内容建完且 postInit 之后, 而 content.load() 在它之后).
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
