# MomijiLib

**MomijiLib 是在 [MomijiLib](https://github.com/Momiji142857)（作者 momiji）与 自适应核心数据库（Adaptive Core Database，作者 guiY）两者的基础上开发的 Mindustry 模组前置库。**
本库现由 **teku191** 与 **deepseek-flash** 维护与扩展，目标是把更多"原版就能做、但 JSON 做不了"的能力变成可直接在 JSON 中配置的内容类型。

- 面向 Mindustry **160.x**（`mod.json` 中 `minGameVersion: 160`，在 160.7 上开发与测试）
- 内部名 `momiji-lib`，入口类 `momijiLib.LibLoad`
- JSON 里直接写 `"type": "MultiCrafter"` 等名字即可创建对应内容
- 许可：GPL-3.0

> 成就系统与星球实验室已拆分为独立模组（`momiji-achievements` / `teku-planetlab`），**不在本库内**，这里不再介绍。

## 目录

- [安装与构建](#安装与构建)
- [快速开始](#快速开始)
- [方块类型](#方块类型)
  - [MultiCrafter 多配方工厂](#multicrafter-多配方工厂)
  - [OmniCrafter](#omnicrafter)
  - [MultiAssembler](#multiassembler)
  - [TerrainReclaimer](#terrainreclaimer)
  - [PolyBlock 异形方块](#polyblock-异形方块)
  - [LinkedBlock / LinkedDrill](#linkedblock--linkeddrill)
  - [BatchDumpBridge / ItemLiquidJunction](#batchdumpbridge--itemliquidjunction)
  - [PackedConveyor / StackConveyorJunction](#packedconveyor--stackconveyorjunction)
  - [LeverBlock 逻辑拉杆](#leverblock-逻辑拉杆)
  - [LogicRadar 逻辑雷达](#logicradar-逻辑雷达)
  - [CapacitorPowerTurret / CapacitorLaserTurret](#capacitorpowerturret--capacitorlaserturret)
  - [SignedTractorBeamTurret](#signedtractorbeamturret)
- [单位、部件与武器](#单位部件与武器)
- [能力](#能力)
- [舰载机库（Hangar）](#舰载机库hangar)
- [逻辑处理器自定义指令](#逻辑处理器自定义指令)
- [根目录配置文件](#根目录配置文件)
- [原版内容调整](#原版内容调整)
- [UI 与其他功能](#ui-与其他功能)
- [署名与来源](#署名与来源)

---

## 安装与构建

把一个（或同时安装桌面 + Android 的）jar 放进 Mindustry 的 `mods/` 目录即可。模组信息见 `mod.json`。

本仓库使用 Gradle 构建（需要 JDK 17+，依赖是放在 `libs/dependencies.jar` 的 160.7 依赖）：

```bash
# 桌面版
gradlew jar
# 桌面 + Android（合并 classes.dex；离线时加 --offline）
gradlew deploy
```

产物在 `build/libs/`：`momiji-tekuLibDesktop.jar`（桌面）和 `momiji-tekuLib.jar`（deploy，桌面 + Android）。

> **打包注意**：源码下有两个顶层包 —— `momijiLib` 和 `polyblock`。用 IDEA 的 Artifact 打包时必须包含**整个模块的编译输出**，不能只选 `momijiLib` 包；否则运行时会报 `NoClassDefFoundError: polyblock/PolyBlockLib`（`LibLoad` 现在会捕获它并跳过 PolyBlock 功能，但那样 PolyBlock 就不能用了）。

模组的 JSON 内容放在 `content/` 下，路径与原版一致，例如 `assets/content/blocks/xxx.json`、`assets/content/units/xxx.json`。本库自己带的示例内容在 `assets/content/`、`assets/portraits/`。

> 每种 JSON 可调用类的最小示例与字段注释见 [`examples/`](examples/README.md)（按 blocks / units / parts / weapons / bullets / abilities / drawers / configs 分类）。这些示例不在 `assets/` 里，不会被打包进 jar。

---

## 快速开始

下面这个方块会在运行时给出一个三格宽的"多配方工厂"，一个配方用铜炼硅，另一个用铅+沙炼玻璃（超简化的例子，所有字段都是默认值）：

```json
{
  "type": "MultiCrafter",
  "size": 3,
  "health": 400,
  "requirements": [{"item": "copper", "amount": 120}],
  "category": "crafting",
  "recipes": [
    {
      "inputItems": [{"item": "copper", "amount": 2}],
      "outputItems": [{"item": "silicon", "amount": 1}],
      "craftTime": 60
    },
    {
      "inputItems": [{"item": "lead", "amount": 2}, {"item": "sand", "amount": 1}],
      "outputItems": [{"item": "metaglass", "amount": 2}],
      "craftTime": 90
    }
  ]
}
```

---

## 方块类型

JSON 里可通过 `"type"` 直接使用以下名字（都在 `LibLoad.loadContent()` 的 `ClassMap` 注册）：

| JSON `type` | 说明 |
| --- | --- |
| `MultiCrafter` | 多配方切换工厂 |
| `OmniCrafter` | 单配方全能工厂（半成品） |
| `MultiAssembler` | 多配方组装厂 |
| `TerrainReclaimer` | 地形回收器 |
| `PolyBlock` | 异形（非方形）方块 |
| `LinkedBlock` | 链接方块基类 |
| `LinkedDrill` | 链接钻头 |
| `BatchDumpBridge` | 批量倾倒物品桥 |
| `ItemLiquidJunction` | 物品+液体交叉器 |
| `PackedConveyor` | 可 JSON 定义、带握手协议的打包传送带 |
| `StackConveyorJunction` | 打包传送带专用直行交叉器 |
| `LeverBlock` | 可读写的逻辑滑动拉杆 |
| `LogicRadar` | 逻辑雷达（原版 radar 的模组版本） |
| `SignedTractorBeamTurret` | 带符号拉力的差扰炮塔 |
| `CapacitorPowerTurret` | 带电容量的电力炮塔 |
| `CapacitorLaserTurret` | 带电容量的激光炮塔 |

> 源码里还有 `LinkedBeamDrill`（链接光束钻）、`ArcItemTurret`、`ArcWeapon`、`ArmorStatusEffect`，但**当前没有注册到 ClassMap，也没有被其它代码引用**，不能直接当 JSON `type` 用。

### MultiCrafter 多配方工厂

`MultiCrafter extends Block`，方块的 `recipes` 是 `Recipe[]`，运行时一次启用一个配方，支持物品、液体、电力、热量、载荷的任意组合，并尽量与原版 `GenericCrafter` / `HeatCrafter` / `UnitFactory` 的行为对齐（自动适配原版单位的建造速度与消耗规则）。

**方块字段**

| 字段 | 类型 | 默认 | 说明 |
| --- | --- | --- | --- |
| `recipes` | 数组 | `[]` | 全部配方（见下表） |
| `craftEffect` / `updateEffect` | Effect | `none` | 配方未配置时使用的默认特效 |
| `switchEffect` | Effect | `rotateBlock` | 配方未配置时切换配方的特效 |
| `dumpExtraLiquid` | 布尔 | `true` | 输出液体满了也允许生产（排空多余液体） |
| `ignoreLiquidFullness` | 布尔 | `false` | 忽略"液体满"导致的停产 |
| `maxEfficiency` | 浮点 | `1` | 热量效率上限（超过 1 的部分来自过热） |
| `overheatScale` | 浮点 | `1` | 过热倍率 |
| `drawer` | DrawBlock | `DrawDefault` | 方块级绘制器（也用于建造图标 / 放置预览） |
| `attribute` | 属性 | `null` | 加成属性（如 `water`），`null` 不启用 |
| `baseEfficiency` | 浮点 | `1` | 基础效率 |
| `boostScale` | 浮点 | `1` | 属性加成系数 |
| `maxBoost` | 浮点 | `1` | 属性加成上限 |

**`recipes[]` 字段**

| 字段 | 类型 | 默认 | 说明 |
| --- | --- | --- | --- |
| `inputItems` | ItemStack[] | `null` | 每周期消耗物品 |
| `inputLiquids` | LiquidStack[] | `null` | 每周期消耗液体 |
| `inputPower` | 浮点 | `0` | 每秒耗电（与原版 `consumePower` 同单位） |
| `inputHeat` | 浮点 | `0` | 每周期消耗热量 |
| `inputPayloads` | PayloadStack[] | `null` | 每周期消耗的载荷（方块/单位） |
| `outputItems` | ItemStack[] | `null` | 产出物品 |
| `outputLiquids` | LiquidStack[] | `null` | 产出液体 |
| `outputPower` | 浮点 | `0` | 发电输出 |
| `outputHeat` | 浮点 | `0` | 产热 |
| `outputPayloads` | PayloadStack[] | `null` | 产出载荷 |
| `craftTime` | 浮点 | `80` | 制作时间（帧，60 = 1 秒） |
| `allowOverdrive` | 布尔 | `true` | 是否允许超速 |
| `warmupSpeed` | 浮点 | `0.019` | 预热速度 |
| `craftEffect` | Effect | `null` | 制作完成特效（回退方块级） |
| `updateEffect` | Effect | `null` | 制作中特效（回退方块级） |
| `updateEffectChance` | 浮点 | `0.04` | 制作中特效概率 |
| `updateEffectSpread` | 浮点 | `4` | 特效散布 |
| `switchEffect` | Effect | `null` | 切换到本配方时的特效 |
| `craftSound` / `updateSound` | Sound | `null` | 制作音效 |
| `inputPayloadCapacity` | 整数 | `0` | 输入载荷缓存容量 |
| `inputPayloadMultiplier` | 浮点 | `2` | 输入载荷倍率 |
| `outputPayloadQueueLimit` | 整数 | `-1` | 输出载荷队列上限 |
| `drawer` | DrawBlock | `null` | 本配方自己的绘制器，见下 |
| `liquidOutputDirections` | 整数数组 | `[-1]` | 液体输出方向 |
| `inputItem` / `inputLiquid` / `outputItem` / `outputLiquid` | 单值 | — | 单个物品/液体的简写 |

**配方研究判断**：带载荷的配方会检查输入与输出载荷是否已研究（`unlockedNow()`）且未被规则禁用；含未研究载荷的配方不会出现在选择面板、不能被选中（`switchRecipe` 拒绝），读档时不可用会被清成无配方，`shouldConsume()` 也会兜底。非战役模式下不隐藏任何配方。

**按配方显示 draw（teku191、deepseek-flash 增加）**：每条配方可以带自己的 `drawer`，切换配方时已建成建筑的 `draw()` / `drawLight()` 随配方改变；写法与方块级 `drawer` 相同（字符串 / 数组 / `{"type": ...}`）。不写回退到方块级 `drawer`。建造栏图标、放置预览仍用方块级 `drawer`。

```json
{
  "type": "MultiCrafter",
  "size": 3,
  "health": 400,
  "drawer": {"type": "DrawDefault"},
  "recipes": [
    {
      "inputItems": [{"item": "copper", "amount": 2}],
      "outputItems": [{"item": "silicon", "amount": 1}],
      "craftTime": 60,
      "drawer": [
        {"type": "DrawRegion", "suffix": "-smelt-bottom"},
        {"type": "DrawLiquidTile", "drawLiquid": "water", "padLeft": 2, "padRight": 2, "padTop": 2, "padBottom": 2},
        {"type": "DrawRegion", "suffix": "-smelt-spinner", "spinSprite": true, "rotateSpeed": 2},
        {"type": "DrawDefault"}
      ]
    },
    {
      "inputItems": [{"item": "lead", "amount": 2}, {"item": "sand", "amount": 1}],
      "outputItems": [{"item": "metaglass", "amount": 2}],
      "craftTime": 90,
      "drawer": [
        {"type": "DrawRegion", "name": "my-block-glass-bottom"},
        {"type": "DrawDefault"}
      ]
    }
  ]
}
```

- `DrawRegion` 默认按"方块名 + `suffix`"找贴图，也可以用 `"name"` 直接指定区域名；
- `DrawLiquidTile` 的液体字段是 **`drawLiquid`**；
- 移动端可以直接在配方列表上滑动选择配方（修复了之前无法通过滑动选择的问题）。

### OmniCrafter

`OmniCrafter extends GenericCrafter`，继承原版 `outputItems`、`craftTime`、`consumes` 等字段。现状是**半成品**：已有输入输出热量、储存电力、随机产出物品等；还没有发电/载荷相关逻辑。

**额外字段**

| 字段 | 类型 | 默认 | 说明 |
| --- | --- | --- | --- |
| `randomResults` | ItemStack[] | `null` | 随机产出物品列表 |
| `randomItemCapacity` | 整数 | `-1` | 随机产出的容量上限（`-1` = 用 `itemCapacity`） |
| `emptyWeight` | 整数 | `0` | 随机产出为空的权重 |
| `dumpExtraItem` | 布尔 | `false` | 物品满时是否允许继续产出（排空多余） |
| `dumpRandomItem` | 布尔 | `false` | 是否自动倾倒随机产出 |
| `ignoreItemFullness` | 布尔 | `false` | 忽略物品满导致的停产 |
| `alternateRandomDump` | 布尔 | `true` | 一次 dump 内**固定产出与随机产出轮流优先**（避免随机产出永远抢不到输出口） |
| `splitHeat` | 布尔 | `false` | 热量是否分摊输出 |
| `heatRequirement` | 浮点 | `0` | 需要输入的热量 |
| `heatOutput` | 浮点 | `0` | 输出热量 |
| `maxEfficiency` | 浮点 | `4` | 热量效率上限 |
| `overheatScale` | 浮点 | `1` | 过热倍率 |
| `attribute` | 属性 | `null` | 加成属性 |
| `baseEfficiency` / `boostScale` / `maxBoost` | 浮点 | `1` | 属性效率加成 |
| `minEfficiency` | 浮点 | `-1` | 最低效率（`-1` = 不限制） |
| `displayEfficiency` | 布尔 | `true` | 是否在面板显示效率 |
| `displayEfficiencyScale` | 浮点 | `1` | 效率显示缩放 |
| `scaleLiquidConsumption` | 布尔 | `false` | 液体消耗是否随效率缩放 |
| `isPayloadRouter` | 布尔 | `false` | 是否作为载荷路由（未完成） |

**输出顺序**：`alternateRandomDump = true` 时，一次计时器内固定产出和随机产出**轮流优先**（随机产出会先把实际存着的类型 dump 一遍，下一轮轮到固定产出）；设为 `false` 退回"固定产出永远优先"。

### MultiAssembler

继承原版 `UnitAssembler`，装配模块等级逻辑与原版一致；配方不再按下标对应等级，而是每条配方自己声明 `moduleLevel`，并可在面板手选。

| 字段 | 类型 | 默认 | 说明 |
| --- | --- | --- | --- |
| `assemblerRecipes` | 数组 | `[]` | 全部配方 |
| `strictModuleLevel` | 布尔 | `true` | `true`：只显示等级 **等于** 当前装配等级的配方；`false`：显示 `<=` 当前等级的配方 |
| `recipeListHeight` | 浮点 | `150` | 选择面板最大高度（超出滚动） |
| `assemblerRecipes[].unit` | 字符串 | 必填 | 产出的单位名 |
| `assemblerRecipes[].time` | 浮点 | `1800` | 生产时间（帧） |
| `assemblerRecipes[].moduleLevel` | 整数 | `0` | 所需装配模块等级 |
| `assemblerRecipes[].requirements` | 字符串数组 | `[]` | 载荷需求，写法 `方块名/数量` 或 `单位名/数量` |

```json
{
  "type": "MultiAssembler",
  "strictModuleLevel": true,
  "assemblerRecipes": [
    {"unit": "dagger", "time": 1200, "moduleLevel": 0, "requirements": ["router/10", "conveyor/10"]},
    {"unit": "mace", "time": 1800, "moduleLevel": 1, "requirements": ["junction/10", "battery/5"]},
    {"unit": "fortress", "time": 2400, "moduleLevel": 2, "requirements": ["silicon-smelter/5", "mender/5"]}
  ]
}
```

- 点击方块打开面板，再点一次已选配方取消选择（回到自动）；无手选或手选不可用时自动挑当前可用的**最高等级**配方；
- 换配方、装配等级变化会清零进度；选中配方进存档、走配置包同步，蓝图粘贴/放置保留选择；
- 缺少 `-side1`/`-side2`/`-top` 贴图时回退缩略到原版组装厂贴图；移动端配方列表可直接拖动滚动。

### TerrainReclaimer

朝向前方有一块方形工作区（虚线框始终显示），面板里可以调整边长（步进 2，奇数对齐格子）。两种模式由是否配置 `floor` 决定：

- **清墙模式**（不配 `floor`）：只拆**环境方块**（`!isAir() && !hasBuilding() && !breakable`），自然墙、树、悬崖会拆；`Prop` 类石块和玩家建筑不动；
- **铺地板模式**（配了 `floor`）：把区域铺成指定地板。建筑/自然墙挡住的位置跳过并标红，已是目标地板标绿，其余铺设；压在区域上的 `Prop` 先移除再铺；液体地板（浅滩、矿渣等）默认跳过（`skipLiquidFloors`）；有可开采矿物的格子标橙并在面板警告。

```json
{
  "type": "TerrainReclaimer",
  "size": 3,
  "health": 800,
  "requirements": [{"item": "copper", "amount": 120}, {"item": "silicon", "amount": 80}],
  "floor": "stone",
  "skipLiquidFloors": true,
  "minAreaSize": 3,
  "maxAreaSize": 21,
  "defaultAreaSize": 5,
  "itemCosts": ["copper/0.5", "silicon/0.25"],
  "liquidCosts": ["water/0.1"],
  "startDelay": 120,
  "rowDelay": 30,
  "refundPercent": 1,
  "finishEffect": "breakBlock"
}
```

| 字段 | 类型 | 默认 | 说明 |
| --- | --- | --- | --- |
| `floor` | 方块名 | `null` | 要铺的地板（必须是地板类方块）；**不填就是清墙模式** |
| `minAreaSize` / `maxAreaSize` | 整数 | `3` / `21` | 工作区边长范围（格，强制奇数） |
| `defaultAreaSize` | 整数 | `5` | 放置时初始边长 |
| `itemCosts` | 数组 | `[]` | 每处理一格消耗物品，`"copper/0.5"` 或 `{"item":"copper","amount":0.5}`，可小数，总量向上取整 |
| `liquidCosts` | 数组 | `[]` | 每格液体消耗，`"water/0.1"` 或 `{"liquid":"water","amount":0.1}` |
| `startDelay` | 浮点 | `120` | 资源满足后到开始处理（帧） |
| `rowDelay` | 浮点 | `30` | 两排之间的停顿（帧） |
| `refundPercent` | 浮点 | `1` | 完成后回收返还建造资源的比例 |
| `clearEffect` / `clearSound` | Effect/Sound | `breakBlock` / `blockBreak1` | 清墙模式每拆一格播放 |
| `clearSoundVolume` / `clearSoundPitchMin` / `clearSoundPitchMax` | 浮点 | `0.5` / `0.8` / `1.2` | 清墙音效参数 |
| `placeEffect` / `placeSound` | Effect/Sound | `placeBlock` / `blockPlace1` | 铺地板模式每格播放 |
| `placeSoundVolume` / `placeSoundPitchMin` / `placeSoundPitchMax` | 浮点 | `0.4` / `0.8` / `1.2` | 铺地板音效参数 |
| `finishEffect` | Effect | `breakBlock` | 回收时在方块中央播放 |
| `outlineColor` / `outlineAlpha` | 颜色/浮点 | `accent` / `0.55` | 虚线框与"待处理"标记颜色 |
| `blockedColor` / `doneColor` / `oreColor` | 颜色 | `remove` / `heal` / `lightOrange` | 被挡住红 / 已完成绿 / 有矿物橙 |
| `skipLiquidFloors` | 布尔 | `true` | 不铺液体地板（浅滩、矿渣、水等） |
| `markerBlinkSpeed` / `markerSize` | 浮点 | `π/20` / `1` | 标记闪烁速度、相对格子缩放 |

行为：需求 = 待处理格数 × 每格消耗；满足后倒计时 `startDelay`；处理方向垂直于方块朝向、从靠近方块一排向远处；`itemCosts` 的 `"物品/数量"` 简写由 `TerrainReclaimer.installShorthandParser()` 在 `loadContent()` 注册（反射；失败只警告，对象写法仍可用）；完成后面板出现"回收"按钮；`areaSize` 走配置包、进度/排号/计时走建筑同步，支持存档/联机。

### PolyBlock 异形方块

`PolyBlock` 是"1 个 1x1 主方块 + N 个 1x1 附属方块（`PolyLink`）"组成的非方形方块；施工期间空格由 `PolyPlaceholder` 占住，所有交互转发给主方块。`shape` 用字符串描述形状：

- 按行优先排列，**第 0 行是最上面一行**；
- `0` = 空，`1` = 附属格，`2` = 主方块（恰好一个）；
- 支持旋转（以主方块为原点 +90° 逆时针）与镜像（`mirror`）。

```json
{
  "type": "PolyBlock",
  "shape": "010121010",
  "category": "distribution",
  "requirements": [{"item": "copper", "amount": 15}],
  "health": 240
}
```

`"1120"`、`"010121010"` 分别对应 L 形和十字形（见 `assets/content/blocks/poly-l.json`、`poly-plus.json`）。该方块在 `polyblock.PolyBlockLib` 中单独注册 `ClassMap`, 并把拆除计划重定向到主方块、绘制施工/拆除覆盖层。`LibLoad` 对 `PolyBlockLib` 的加载与 `init` 都做了异常保护：即使 jar 缺少 `polyblock` 包也不会崩启动（会打 `[poly]` 错误日志并跳过该功能）。

### LinkedBlock / LinkedDrill

**LinkedBlock**：相邻同类建筑共享物品库存的基类（`extends Block`，行为类似原版 StorageBlock 的共享库存：容量叠加、拆除按比例分配）；液体独立于组、每个建筑单独存储，由 `outputLiquids` 等字段控制输出行为。**teku191、deepseek-flash 在 momiji 的基础上改进了连接纹理与连接上限。**

| 字段 | 类型 | 默认 | 说明 |
| --- | --- | --- | --- |
| `outputLiquids` | 布尔 | `true` | 启用液体输出（需同时设置 `outputsLiquid` 为 true） |
| `linkLiquids` | 布尔 | `true` | 仅向同类建筑输出液体（`outputLiquids` 为 true 时生效） |
| `linkLimit` | 整数 | `0` | 单个共享组最多包含的方块数；`0` 不限制（连接上限） |
| `coreLink` | 布尔 | `false` | 整组接入同队核心：库存并入核心池、按组大小为核心扩容 |
| `unstable` | 布尔 | `false` | 不稳定内容标记（等价于 `"buildVisibility": "unstable"`） |
| `autotile` | 布尔 | `false` | 启用 47 格 blob 自动拼接贴图（按相邻同类方块） |
| `teamAutotile` | 布尔 | `false` | 阵营色图层也自动拼接（需 `@-team-autotile` 图集） |
| `autotileByGroup` | 布尔 | `false` | 按共享组拼接：只有同一组相邻方块才连成一片 |
| `autotileGroup` / `autotileGroupName` | 方块 / 字符串 | `null` | 拼接分组（JSON 用 `autotileGroupName`，填另一个方块名让两者互相拼接） |

`LinkedGroupSave` 在存档里额外保存分组（sidecar），读档后按放置时的真实分组恢复，不改 `.msav` 格式。

**LinkedDrill**（链接钻头）字段：`hardnessDrillMultiplier`（50）、`tier`、`drillTime`（300）、`liquidBoostIntensity`（1.6）、`warmupSpeed`（0.015）、`blockedItem`、`blockedItems`、`drawMineItem`（true）、`drillEffect`、`drillEffectChance`、`rotateSpeed`、`updateEffect`、`updateEffectChance`、`drillMultipliers`、`drawRim`、`drawSpinSprite`、`heatColor`、贴图字段 `rimRegion`/`rotatorRegion`/`topRegion`/`itemRegion` 等，形式同原版钻头。

### BatchDumpBridge / ItemLiquidJunction

- **BatchDumpBridge**：批量倾倒版物品桥（`extends ItemBridge`），相对原版两处改动：一次可倾倒多个物品/批量预算。字段：`speed`（`-1` = 自动）、`dumpBudget`（128）、`dumpPerSecond`（60）、`displayedSpeed`。
- **ItemLiquidJunction**：可同时传输物品与液体的交叉器（物品逻辑等价 `Junction`，液体等价 `LiquidJunction`）。字段：`speed`（26）、`capacity`（6）、`displayedSpeed`（13）。

### PackedConveyor / StackConveyorJunction

**PackedConveyor** 可被 JSON 定义的打包传送带：`extends StackConveyor`，速度/容量/贴图/三态/自动拼接全沿用原版，建筑类换成 `HandshakeConveyorBuild`（"按方向握手"新协议，与 `StackConveyorJunction` 配合，不走全局 `link` 标志）。可配置字段与原版打包带一致（`speed` / `recharge` / `itemCapacity` / `outputRouter` / ...）。换算关系：

```
每送出一包所需 tick ≈ recharge / speed
吞吐(件/秒)        ≈ itemCapacity × 60 ÷ (recharge / speed)
```

原版塑钢打包带：`speed = 4/60`、`recharge = 2`、`itemCapacity = 10` → 30 tick 一包 → 约 20 件/秒。另有拖动放置替换字段 `junctionReplacement`、`bridgeReplacement`（拖过垂直线/需要跨越时自动换方块）。

**StackConveyorJunction** 是打包带专用直行交叉器（四向独立入口槽），字段：`forwardDelay`、`idleSend`（30）、`slotPackages`（2）、`unpackToOthers`（true）、`allowSingleInput`（true）、`timeoutUnpack`（0）、`bounceWhenFull`（true）、`unpackInterval`（1）、`fallbackRegion`（`"junction"`）、`replaces`（兼容层：声明替换原版交叉器，只对非 `PackedConveyor` 生效）、`outputSlide`、`debug`。在图形设置里有 `junction-show-items`（是否在方块上显示物品贴图，默认关）。

### LeverBlock 逻辑拉杆

拉杆方块：点击打开配置面板（上限 / 下限 / 精度 / 滑条），数值可被模组逻辑用 `mjget "value"` / `mjset "value" v` 读写。字段：

| 字段 | 类型 | 默认 | 说明 |
| --- | --- | --- | --- |
| `defaultMin` / `defaultMax` / `defaultStep` / `defaultValue` | 浮点 | `0` / `100` / `1` / `0` | 滑条默认范围、步进、初值 |
| `handleSprite` | 字符串 | `""` | 拉杆贴图名 |
| `handleVertical` | 布尔 | `false` | 垂直方向拉杆 |
| `handleDistance` | 浮点 | `0.5` | 手柄距离 |
| `handleSmooth` | 布尔 | `true` | 手柄平滑移动 |
| `discreteSlider` | 布尔 | `false` | 是否用离散滑条 |
| `stepSound` / `centerSound` | Sound | `null` | 步进/中点音效 |
| `soundVolume` | 浮点 | `0.5` | 音效音量 |

### LogicRadar 逻辑雷达

原版雷达（`Radar`）的模组版本（`extends Radar`，原版 radar 通过 `radarAsLogicRadar` 会原地换成它）。每转一圈扫描并缓存范围内的建筑和单位，逻辑里可以这样读取：

```
mjget group radar "targets"
sensor count group @size
read obj group 0
```

`linkRadius`（默认 `8f`）：点击雷达打开配置界面，上方选单位类型（可多选、反选/清空），下方列出范围内同队炮台（以及差扰类 `TractorBeamTurret`）可连接；连接信息/选中单位编码进 `config()`，蓝图与存档保留。`RadarControl` 负责把雷达选择的目标注入炮塔（含 `SignedTractorBeamTurret` 这类差扰炮塔）并显示信息栏提示。

### CapacitorPowerTurret / CapacitorLaserTurret

`CapacitorPowerTurret extends PowerTurret`：在原版电力炮塔上加了一块"电池"。

| 字段 | 类型 | 默认 | 说明 |
| --- | --- | --- | --- |
| `powerCapacity` | 浮点 | `-1` | 电容量（电力单位）；`-1` = 自动（2 × 每秒耗电 = 2 × usage × 60）；`usage <= 0` 时容量 0 |
| `sharePowerToGrid` | 布尔 | `true` | 历史兼容字段；现在储能与电池统一进共享电网电池池 |

- `conductivePower = true` 默认传导电力；炮塔仍是电网消费者，断电后靠储量再撑一会儿（默认 2 秒满耗电量），电量不够按比例降速/停机；
- `"consumes": {"power": 2}` 即耗电配置（例：usage=2 → 容量 240）；
- `CapacitorLaserTurret extends CapacitorPowerTurret`：持续光束逻辑（`shootDuration = 100f`、`firingMoveFract = 0.25f`）；
- 存档由原版 `PowerModule` 的 `power.status` 保存/读取，旧档兼容；
- 原版炮塔原地转换（开关 `turretAsCapacitor`）：`lancer`/`arc` → `CapacitorPowerTurret`，`meltdown` → `CapacitorLaserTurret`；`afflict`/`malign`（热量炮塔）不转换。

### SignedTractorBeamTurret

原版差扰（`parallax`，`TractorBeamTurret`）的"带符号拉力"版本（`extends TractorBeamTurret`）：原版直接把拉力值塞给 `Vec2.limit(...)`，负数会被当成 0；这里支持正负值（正 = 拉、负 = 推）。JSON 字段与原版差扰一致。

---

## 单位、部件与武器

### ShieldMultBullets

原版单位护盾（`ShieldComp`）按 1:1 吸伤，不理会 `BulletType.shieldDamageMultiplier`；这些子类让倍率生效。把原版子弹 `type` 换成对应的 `ShieldMult*` 名字即可，其余字段完全一样：

```json
{
  "type": "ShieldMultBasicBulletType",
  "damage": 10,
  "speed": 5,
  "shieldDamageMultiplier": 0.2,
  "width": 5,
  "height": 9,
  "frontColor": "ffffff",
  "backColor": "cccccc"
}
```

伤害语义：对护盾造成 `伤害 × 倍率` 点护盾伤害；护盾击空后剩余部分按 `伤害 − 已吸盾量 / 倍率` 折算回血量。倍率 `0` → 完全免疫该子弹对护盾的伤害。

- 生效（命中走 `hitEntity`）：`ShieldMultBulletType`、`ShieldMultBasicBulletType`、`ShieldMultArtilleryBulletType`、`ShieldMultMissileBulletType`、`ShieldMultFlakBulletType`、`ShieldMultLaserBoltBulletType`、`ShieldMultFireBulletType`、`ShieldMultInterceptorBulletType`、`ShieldMultEmpBulletType`、`ShieldMultBombBulletType`、`ShieldMultExplosionBulletType`、`ShieldMultLiquidBulletType`、`ShieldMultSpaceLiquidBulletType`、`ShieldMultMultiBulletType`、`ShieldMultEmptyBulletType`
- 不生效（原版本来就不经过 `hitEntity`）：`ShieldMultContinuousBulletType`、`ShieldMultContinuousFlameBulletType`、`ShieldMultContinuousLaserBulletType`、`ShieldMultLaserBulletType`、`ShieldMultRailBulletType`、`ShieldMultPointBulletType`、`ShieldMultPointLaserBulletType`、`ShieldMultSapBulletType`、`ShieldMultShrapnelBulletType`、`ShieldMultLightningBulletType`、`ShieldMultMassDriverBolt`

### 生命值部件（Health Parts）

一组让"可变化的属性跟随主体生命值"的部件：`HealthShapePart`（继承 `ShapePart`）、`HealthHaloPart`（`HaloPart`）、`HealthRegionPart`（`RegionPart`）、`HealthArcPart`（`ArcPart`）。

| 类 | 跟随生命值的成对属性 |
| --- | --- |
| `HealthShapePart` | `radius → radiusTo`、`stroke → strokeTo`、`0 → moveX / moveY / moveRot`、`color → colorTo` |
| `HealthHaloPart` | `radius → radiusTo`、`stroke → strokeTo`、`triLength → triLengthTo`、`haloRadius → haloRadiusTo`、`0 → moveX / moveY / shapeMoveRot`、`color → colorTo` |
| `HealthRegionPart` | `0 → moveX / moveY / moveRot`、`0 → growX / growY`、`moves` 每项的 `x / y / rot / gx / gy`、`color → colorTo`、`mixColor → mixColorTo` |
| `HealthArcPart` | 进度 = 生命值（子弹则用存在时间）；`invertHealth` 控制满血时扫满还是为空 |

共同语义：生命值比例 `≥ maxHealth` 取起始值，`≤ minHealth` 取目标值，中间线性过渡；上下限是 0~1 的百分比（如 `0.3` = 30%）；没有注入上下文时按满血处理。`minHealth` / `maxHealth` 为部件字段（`maxHealth` 默认 1）。

**必须配合对应的注入类型才能读到主体血量：**

| 挂载位置 | 需要的 Java 类 |
| --- | --- |
| 单位武器 `Weapon.parts` | `StatefulWeapon` |
| 单位本体 `UnitType.parts` | `HealthUnitType`（JSON 用 `"template": "HealthUnitType"`） |
| 炮塔 `Turret.drawer` | `HealthDrawTurret` |
| 普通方块 `DrawBlockParts` | `HealthDrawBlockParts` |

> `template` 只对**新增单位**生效：用同名 JSON 覆盖/补丁已有单位时 `ContentParser` 会复用已有 `UnitType`，`template` 被忽略，部件只会显示初始值。必须用**新的单位名**。

`HealthRegionPart` 的混合控制开关：`useHealthProgress`（默认 `true`，控制位移/旋转）、`useHealthGrow`（`true`，控制 `growX/growY`）、`useHealthMoves`（`true`，控制 `moves`）；设为 `false` 该项交回原版 `progress` 驱动。颜色始终跟血量。

JSON 示例（新单位）：

```json
{
  "template": "HealthUnitType",
  "type": "flying",
  "name": "test-unit",
  "health": 1000,
  "speed": 1.2,
  "parts": [
    {
      "type": "HealthShapePart",
      "circle": true,
      "radius": 8,
      "radiusTo": 3,
      "color": "00ff88",
      "colorTo": "ff2200",
      "minHealth": 0.2,
      "maxHealth": 1
    }
  ]
}
```

炮塔：

```json
{
  "type": "ItemTurret",
  "name": "test-turret",
  "size": 3,
  "health": 2000,
  "drawer": {
    "type": "HealthDrawTurret",
    "parts": [
      {
        "type": "HealthRegionPart",
        "suffix": "-barrel",
        "useHealthProgress": false,
        "progress": "recoil",
        "moveY": -4,
        "growX": -0.2,
        "growY": -0.2,
        "color": "9ef0c0",
        "colorTo": "ff4040",
        "minHealth": 0.3,
        "maxHealth": 1
      }
    ]
  }
}
```

普通方块：`"drawer": {"type": "HealthDrawBlockParts", "parts": [...]}`。`Progress` 支持字符串常量（`reload`、`smoothReload`、`warmup`、`charge`、`recoil`、`heat`、`life`、`time`）以及链式对象写法；启动时 `HealthPartAudit` 会扫描并点名缺少注入器的配置。

注意：`ShapePart`/`HaloPart` 的 `*To` 默认是 `-1`（不插值）；`HealthRegionPart` 的 `growX/growY` 是**增量**（想缩到 70% 写 `-0.3`）；没有成对值的属性（`xScl`、`rotation`、`rotateSpeed` 等）不跟血量。

### ArcPart / HealthArcPart

以部件中心为圆心、按进度扫出扇形的程序化部件（`extends DrawPart`）：进度 0 不画，进度 1 扫满 `startAngle → endAngle`（默认 0→360）。默认进度源 `progress = warmup`（单位本体 = 武器攻击预热、单位武器/炮塔 = 开火预热、子弹 = 存活比例）。

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `angle` | `0` | 朝向角基准 |
| `startAngle` / `endAngle` | `0` / `360` | 进度 0/1 时的角度；`endAngle < startAngle` 反向扫 |
| `radius` / `radiusTo` | `8` / `-1` | 半径，`radiusTo >= 0` 时随进度插值 |
| `hollow` / `stroke` / `strokeTo` | `false` / `1` / `-1` | 只画圆弧以及线宽 |
| `color` / `colorTo` | `white` / `null` | 颜色随进度插值 |
| `moveX` / `moveY` / `moveRot` | `0` | 进度驱动的位移与旋转 |
| `rotateSpeed` | `0` | 持续自转速度（度/秒） |
| `followRotation` | `true` | 是否跟随主体朝向 |
| `segmentAngle` | `10` | 圆弧每段目标角度（<=0 用 10） |
| `holdAtTarget` / `releaseTime` | `false` / `0.5` | 打满后保持，回退时逐渐落回（秒） |
| `progress` | `warmup` | 进度源：`warmup` / `reload` / `smoothReload` / `charge` / `recoil` / `heat` / `life` / `time` |

`HealthArcPart` 继承 `ArcPart`：默认进度 = 生命值（子弹用 `life`，不需要注入器）；`invertHealth`（`true` 满血扫满、空血为空，默认相反）；颜色始终跟血量。`useHealthProgress = false` 可退回普通 `ArcPart`。

```json
{ "type": "HealthArcPart", "invertHealth": true, "minHealth": 0.2 }
```

### StatefulRegionPart / TubePart / WorldRegionPart

- **StatefulRegionPart**（`extends RegionPart`）：支持动态图层与动态颜色。字段：`layerProgress`（`PartProgress`，叠加到 `layerOffset`）、`colorProgress`（在 `color` 与 `colorTo` 间插值；`colorTo` 为原版 `RegionPart` 字段）；状态按单位存储，由 `StatefulWeapon` 每 tick 推进。
- **TubePart**（`extends StatefulRegionPart`，来自 momiji）：可展开为多根旋转炮管的部件。字段：`tubeCount`（`<=0` 退化为普通 StatefulRegionPart）、`spinTime`（`-1` 自动按 `tubeCount × 每发间隔` 推导）、`spinUpSpeed`（0.15）、`spinDownSpeed`（0.05）、`depthFactor`（0.0005）、`shadeAmount`（0.5）；以及 `StatefulRegionPart` 的 `suffix` 等 `RegionPart` 字段。
- **WorldRegionPart**（`extends RegionPart`）：朝向不随母体旋转（世界坐标朝向）；其余字段同 `RegionPart`。

### 武器与子弹类型

| JSON `type` | 类 | 说明 |
| --- | --- | --- |
| `StatefulWeapon` | `extends Weapon` | 每 tick 推进 `StatefulRegionPart` 状态、绘制前传入当前单位；用于挂 Health/Stateful 部件 |
| `SignedTractorBeamWeapon` | `extends Weapon` | 单位用差扰武器，带符号拉力；字段 `beamRange`(200)、`force`(16)、`scaledForce`(9)、`damage`(0)、`status`、`statusDuration`(300)、`statusChance`(1)、`targetAir/targetGround`、`laserWidth`(0.6)、`laserSprite`("laser-white")、`laserEndSprite` |
| `LustreWeapon` | `extends Weapon` | 单位用光辉武器；字段 `beamRange`(250)、`damage`(210)、`buildingDamageMultiplier`(0.3)、`damageInterval`(5)、`beamWidth`(1)、`aimDst`(-1)、`targetAir/targetGround/targetBuildings`、`applyBulletStats`(true)、`relativeAim`(true) |
| `LustreBeamBulletType` | `extends PointLaserBulletType` | 可调宽度的点激光（`beamWidth` 1）；原版 `PointLaserBulletType.draw()` 把 `fslope()` 直接当 scale，这里改为可调宽度 |
| `ArcBulletType` | `extends BulletType` | 瞬发电弧子弹（`mjbullet` 批量生成用）；字段 `segmentLength`(16)、`arcJitter`(6)、`chains`(1)、`distributeTargets`(true)、`targetSearchRadius`(64)、`avoidPrimaryTarget`(true)、`targetBuildings`(true)、`arcDamage`(8)、`arcDamageRadius`(8)、`damageBuildings`(true)、`blockable`(true)、`damageBlockers`(false)、`visualLifetime`(12)、`width`(2.5)、`boltNum`(2)、`boltRangeRand`(5)、`boltLengthScaleMin/Max`(1/7)、`boltSparkChance`(0.0855)、`arcHitEffect`(hitLancer)、`arcEffectChance`(0.35)、`arcEffectOnHitOnly`(true) |

---

## 能力

| JSON `type` | 基类 | 说明 / 特有字段 |
| --- | --- | --- |
| `HangarAbility` | `Ability` | 舰载机库（见下一节） |
| `EnemyStatusFieldAbility` | `StatusFieldAbility` | 状态施加给范围内**敌方**单位；无敌人时不播放波特效。`targetAir`/`targetGround`(true)、`targetDerelict`(false)、`requireTargetable`(true)、`retryInterval`(10)；`effect/duration/reload/range/onShoot/...` 沿用原版 |
| `SegmentedShieldArcAbility` | `ShieldArcAbility` | 分段旋转弧形护盾；`segments`(3)、`arc`(120)、`gap`(10)、`spinSpeed`(30)、`attackSpinMultiplier`(2)、`spinSmooth`(0.15) |
| `SpinningShieldArcAbility` | `ShieldArcAbility` | 单个旋转护盾段；`spinSpeed`(0)、`attackSpinMultiplier`(1)、`spinSmooth`(0.15) |
| `OffsetForceFieldAbility` | `Ability`(力场) | 可配置多边形力场；`x/y`、`offsetFollowsRotation`(true)、`followRotation`(false)、`spinSpeed`、`attackSpinMultiplier`(1)、`spinSmooth`(0.15)、`pushUnits`(false)、`pushDiffLayer`(true)、`pushEffectChance`(0.3)、`pushEffect`、`chanceDeflect`(-1)、`reflectVel`(1)、`reflectTime`(0.5)、`reflectBuildingDamage`(1)、`deflectSound`、`color`、`hitFlashStrength`(1)、`hitFlashDuration`(10/60) |
| `IndependentForceFieldAbility` | `OffsetForceFieldAbility` | 与上一个相同，但护盾容量放在能力自己的 `data` 里，不走单位共享 `shield` 池 |
| `ShockwaveAbility` | `Ability` | 震爆塔能力的单位版；`x/y`、`offsetFollowsRotation`(true)、`range`(170)、`reload`(80)、`bulletDamage`(160)、`falloffCount`(20)、`shake`(2)、`checkInterval`(8)、`cooldownMultiplier`(1)、`shootSound`(shockwaveTower)、`hitEffect`、`waveEffect`、`drawHeat`、`heatRegionName`、`shapeRotateSpeed`(1)、`shapeRadius`(6)、`shapeSides`(4) |
| `StatusInfluenceAbility` | `Ability` | 状态影响：单位拥有指定状态效果时修改基础属性，状态消失后恢复（详见下文） |

**AI 控制器（JSON `controller` / `defaultController` 可用）：** `HangarAI`、`RepairSupportAI`（非飞行单位维修 AI）、`CrawlOrbitAI`（毛毛虫绕圈碾压 AI，原版 `latum` / `renale` 已默认换上）。`RepairCommandSupport` 会给"非飞行 + 有治疗武器"的单位补上维修指令（`SupportRepairCommand`）。

> 注意 160.7 的 `ContentParser`：单位 JSON 用 `"controller"`（或 `"defaultController"`）设置 AI；`"aiController"` 键有解析问题，不要用。

## 状态影响（StatusInfluenceAbility）

挂载后，当单位拥有 `status` 指定的状态效果时修改其基础属性；状态消失后自动恢复。

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `status` | `null` | 触发状态（JSON 写内容名，如 `"overclock"`） |
| `statusName` | `null` | 可选，`init()` 时延迟解析的状态名 |
| `healthMultiplier` | `1` | 生命上限倍率；变化时当前血量同比例缩放，恢复时按比例缩回 |
| `regen` | `0` | 自修复速度（生命值/秒，可为负） |
| `speedMultiplier` | `1` | 移动与转向速度倍率 |
| `damageMultiplier` | `1` | 造成伤害倍率 |
| `armorMultiplier` | `1` | 当前有效护甲（优先 `armorOverride`，否则 `armor`）的倍率 |
| `reloadMultiplier` | `1` | 开火速率倍率（与原版 `reloadMultiplier` 一致，越大越快） |
| `buildSpeedMultiplier` | `1` | 建造速度倍率 |
| `damageTakenMultiplier` | `1` | 受到伤害倍率（`0.5` = 只受一半，`2` = 受双倍） |

叠加规则：除 `regen` 外均按**乘法**叠加；`regen` 按**加法**叠加，同一单位上多个本能力由第一个实例统一汇总后结算一次（正数 `unit.heal`，负数直接扣血并在归零时 `kill`）。

实现要点：

- 160.7 的 `StatusComp.update()` 先重置并重算 `speedMultiplier / damageMultiplier / reloadMultiplier / buildSpeedMultiplier / healthMultiplier / armorOverride`（状态效果自身的倍率已乘在里面），之后才执行 `Ability.update()`，所以直接在其基础上乘算，状态何时添加、能力在列表中的顺序都不影响状态的自身修改。
- `damageTakenMultiplier` 通过 `unit.healthMultiplier *= 1 / damageTakenMultiplier` 实现（160.7 的 `healthMultiplier` 实际是伤害除数）；设为 `0` 相当于免伤。
- 生命倍率通过缩放 `unit.maxHealth` 和 `unit.health` 实现，上次应用的倍率存放在能力自己的 `data`（会随存档/同步保存），读档后 `setType` 重置 `maxHealth` 时也能正确恢复。
- 护甲倍率写回 `unit.armorOverride`，原版每 tick 会重置它，状态结束后自动恢复。
- 单位信息 UI：触发状态像原版一样带状态图标（`emoji()`）并附带悬停提示；数值按好坏着色——增益用 `[stat]`，负面/减益用 `[negstat]`（红色），例如 `healthMultiplier < 1`、`damageTakenMultiplier > 1`、负的 `regen`。各项只在非默认值时显示。

```json
"abilities": [
  {
    "type": "StatusInfluenceAbility",
    "status": "overclock",
    "healthMultiplier": 1.5,
    "speedMultiplier": 1.2,
    "reloadMultiplier": 1.1,
    "damageTakenMultiplier": 0.9
  },
  {
    "type": "StatusInfluenceAbility",
    "status": "freezing",
    "regen": -5,
    "armorMultiplier": 0.5
  }
]
```

## 舰载机库（Hangar）

`HangarAbility` 挂在父单位上，负责：生产舰载机 → 存进槽位 → 按模式释放/回库；回库时缓存舰载机数据并用 `Call.unitDespawn` 移除实体（不触发死亡事件）。一个父单位可挂多个本能力，HUD 按能力分行显示。

**HangarAbility 字段**

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `aircraftTypeName` | — | JSON 用：舰载机类型名（短名或完整内容名），`init` 时解析 |
| `capacity` | `4` | 机库容量（不建议 >63） |
| `buildTime` | `60*12` | 单架建造时间（tick，乘 `rules.unitBuildSpeed`） |
| `releaseInterval` | `60*1.5` | 释放间隔（tick，一次一架） |
| `initialMode` | `auto` | 初始模式：`auto` / `idle` / `attack` / `follow` / `assist` / `boostAssist` |
| `engageRange` | `60*8` | 自动/攻击模式探测敌人半径 |
| `dockRange` | `16` | 判定到达机库的距离 |
| `followDistance` | `60*3` | 跟随模式保持距离 |
| `attackDodgeDistance` | `0` | 攻击时保持的距离（<=0 直接贴脸） |
| `maxAttackRadius` | `0` | 舰载机距母舰最大攻击半径（<=0 不限） |
| `autoRepair` | `true` | 是否维修库存受损舰载机 |
| `repairPerSecond` | `40` | 库存维修速度（HP/秒） |
| `repairReturnHealth` | `0.35` | 低于该比例返航维修 |
| `repairLaunchHealth` | `0.85` | 高于该比例才会再次出库 |
| `repairReturn` | `true` | 指挥模式"返航维修"开关 |
| `collisionIgnoreTime` | `60*1.5` | 进出库忽略碰撞的辅助计时 |
| `spawnX` / `spawnY` | `0` / `-8` | 机库坐标（相对父单位，随朝向旋转） |
| `clearStatusOnDock` | `true` | 回库是否清空状态效果 |
| `drawAircraft` | `true` | 是否绘制库存图标 |
| `aircraftRegion` / `aircraftCellRegion` | `null` | 自定义贴图 |
| `commandIcon` | `null` | 指挥模式切换机库按钮的图标 |
| `drawLayer` | `groundUnit + 1` | 绘制层级 |
| `drawRotation` | `0` | 额外朝向偏移（度） |
| `drawX` / `drawY` | `0` | 图标额外偏移（像素，随朝向旋转） |

**模式**：`auto` 自动判断（有敌人→攻击；父单位建造且舰载机能建造→辅助；否则闲置）、`idle` 全部返航补建、`attack` 释放索敌（无目标时待命）、`follow` 跟随父单位、`assist` 复制父单位建造计划帮忙建造/拆除、`boostAssist` 同辅助但保持助推。`HangarMode.initial` 为内部值不显示为按钮。

配套：`HangarAI`（舰载机控制器）、`HangarCommandSection`（指挥模式控制栏，反射注入 `PlacementFragment.commandTable`）、`HangarCommandIcons`（按钮贴图）、`HangarSaveManager`（单机存档 sidecar，保存多槽位状态/计时器）、`HangarNet` / `HangarConfigPacket`（联机修改机库模式与维修开关的包）。示例单位见 `assets/content/units/hangar-*.json`。

---

## 逻辑处理器自定义指令

`MomijiLogic.install()` 在 `init()` 把以下语句注册进 `LAssembler.customParsers` 并补进"添加指令"面板。所有语句都需要**世界处理器**（或按注释限制的处理器）。

| 语句 | 语法 | 说明 |
| --- | --- | --- |
| `mjget` | `mjget result target "prop"` | 读取实现了 `MomijiProp` 的方块/单位的自定义属性（类似 `sensor`） |
| `mjset` | `mjset target "prop" value` | 写入自定义属性（仅世界处理器或处理器链接到该方块） |
| `mjbullet` | `mjbullet from index count x:y shape size height arc:offset aimX:aimY direction team lifeScl velocityScl result` | 原版 `spawnBullet` 的批量版本：一帧生成任意数量子弹；`shape` 支持 `circle` / `square` / `randring` / `ring` / `line` / `randline`；`direction` 支持 `in` / `out` / `random` / `auto` / `none` / 角度 |
| `mjbulletfind` | `mjbulletfind mode result x:y range team dist` | 按范围检索子弹：`all`（打包成 Seq，可 `read`）、`nearest`、`farthest`；子弹对象池复用，结果仅当帧可靠 |
| `mjbulletchild` | `mjbulletchild source from index direction aimX:aimY team lifeScl velocityScl result` | 在来源子弹寿命最后几帧于其位置派生子弹 |
| `mjeffect` | `mjeffect effect count x:y shape size height arc:offset aimX:aimY direction color effectSize data result` | `mjbullet` 的特效版，一帧生成任意数量特效（`LogicFx` 列表）；面板按特效支持显示颜色/尺寸/朝向/数据选项 |
| `mjeffectchild` | `mjeffectchild source effect direction aimX:aimY color effectSize data result` | 在来源（特效记录组/子弹组/单个子弹）寿命最后几帧生成特效 |
| `mjdialog` | `mjdialog time result speed left right` | 把 `print` 缓冲区内容显示成底部对话框并阻塞；`time <= 0` 一直显示到点击；点击关闭 `result = 1`，超时 `0`；`left`/`right` 是 `portraits/<名字>.png`，可 `null` |
| `mjcamera` | `mjcamera mode x y interact move speed` | 相机控制：`mode` 为 `pan` 开始/更新、`stop` 结束；`interact` 是否允许交互、`move` 是否允许 WASD 移动、`speed` 插值速度（0~1） |

**自定义属性（`MomijiProp`）**：让方块/单位实现 `momijiLib.logic.MomijiProp` 接口，在 `MomijiProps` 注册表中注册即可被 `mjget` / `mjset` 读写；本库已注册 `MultiCrafter`、`MultiAssembler`、`TerrainReclaimer` 等属性。

配套类：`MomijiCamera`（相机跟随 + 交互/移动开关）、`MomijiDialog`（底部对话框覆盖层）、`MomijiPattern`（批量分布）、`MomijiDirection`（朝向计算）、`MomijiCategories`、`EffectSpawn`（特效生成记录，可被 `mjget` 读取）。

---

## 根目录配置文件

以下 JSON 放在**任意已启用模组的根目录**（Java 模组放 `assets/`，打包后位于 jar 根目录；与 `mod.json` / `mod.hjson` 同级）。本库会在 `init()` / `loadContent()` 统一读取所有模组的配置。没有配置文件时不生效。

### planetContentSetup.json（自适应核心数据库 / ADC）

按 V7 的思路调整 V8 星球的内容：把物品 / 液体 / 单位加到指定星球，再按"配方物品是否都在该星球"重算方块可用星球，并同步核心数据库页签。

```json
{
  "root": [
    {
      "planet": "erekir",
      "items": ["copper", "lead"],
      "liquids": ["oil"],
      "units": ["dagger"]
    }
  ]
}
```

| 字段 | 类型 | 默认 | 说明 |
| --- | --- | --- | --- |
| `root` | 数组 | 必填 | 每个元素对应一个星球 |
| `root[].planet` | 字符串 | 必填 | 目标星球；模组星球写实际内容名 |
| `root[].items` | 字符串数组 | `[]` | 加到该星球的物品 |
| `root[].liquids` | 字符串数组 | `[]` | 加到该星球的液体 |
| `root[].units` | 字符串数组 | `[]` | 加到该星球的单位 |
| `lockToPlanet` | 布尔 | `false` | 顶层字段。对 `shownPlanets` 为空（= 所有星球）的内容，是否按旧版行为收窄到该星球 |

**名字规则**：原版内容直接写名字（`copper`、`lead`、`oil`、`dagger`）；模组内容如果和其它内容重名，写 `模组内部名-内容名`（内部名为小写、空格转横线，如 `yourmod-copper`）。查找顺序：先按原版/完整名字查，查不到再用 `当前模组内部名-名字`。**只有 `items` 真的让物品增加了星球才会重算方块**，且只重算配方里用到这些物品的方块；数据库页签同步后保留自定义页签；`shownPlanets` 为空默认不收窄（`lockToPlanet: true` 恢复旧行为）。旧文件名 `adc.json` 仍可读但日志会提示改名。**不要同时安装独立版 AdaptiveCoreDatabase。**

### planetLaunchSetup.json

把行星际加速器（`Accelerator`）的候选星球改成按星球逐个配置（原版 `launchCandidates` 基本为空）。不写 `planets` 时默认所有星球都能去所有可着陆星球（含自己）。

```json
{
  "planets": [
    { "planet": "erekir", "targets": ["serpulo", "tantros"] },
    { "planet": "serpulo", "targets": ["erekir", "serpulo"] }
  ]
}
```

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `planets` | 数组 | 每项对应一颗来源星球 |
| `planets[].planet` | 字符串 | 来源星球名 |
| `planets[].targets` | 字符串数组 | 可前往目标列表；`"*"` = 所有可着陆星球（含自己）、`"self"` = 自己、其余为星球名 |
| `allPlanets` / `includeSelf` / `candidates` / `exclude` | 可选全局 | 定义"没被 `planets` 提到的星球"的默认规则，一般不用写 |

只有 `sectors` 非空的星球能作为目的地；重复/无效/无扇区的会被过滤。写了自己的名字或 `"self"` 就能换本星球的其它扇区。开关 `LibLoad.allPlanetLaunches`（默认开，且在 `vanillaContentTweaks` 总开关下）。本库自带 `planetLaunchSetup.json` 示例覆盖六颗原版星球。

### dysonClouds.json 与星球 JSON 的 `dyson` 段

在星球外增加一层固定排列的独立板片（替代或叠加原版噪声云）。`dysonClouds.json` 放模组根目录，没有该文件则不启用。

```json
{
  "layers": [
    {
      "planet": "serpulo",
      "divisions": 5,
      "spacing": 3,
      "seed": 0,
      "inset": 0.22,
      "height": 0.06,
      "color": "8fe8ff",
      "colorJitter": 0.12,
      "speed": 0.05,
      "emissive": 0,
      "showBack": true,
      "backColor": "3f6f86",
      "backAlpha": 0.45,
      "replaceVanilla": false,
      "hideInMap": false
    }
  ]
}
```

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `planet` | — | 目标星球名；同模组的 JSON 星球可写短名（自动补 `模组名-` 前缀），跨模组写完整名 |
| `divisions` | `5` | 网格细分（3=272 格、4=812、5=2432、6=7292） |
| `spacing` | `3` | 板片最小间距（图距离格数；越小越密、越慢） |
| `seed` | `0` | 起始相位；同 divisions + seed + spacing 得到同一套位置 |
| `invert` | `false` | 反转初始格点语义（取补集），先于噪声计算 |
| `inset` | `0.22` | 板片向内收缩比例 |
| `height` | `0.06` | 浮在球面外的高度：`radius * (1 + height)` |
| `color` | `8fe8ff` | 板片基色 |
| `colorJitter` | `0.12` | 每片亮度抖动（0~1） |
| `speed` | `0.05` | 整层自转速度 |
| `emissive` | `0` | 自发光（0~1） |
| `showBack` | `true` | 是否绘制背面 |
| `backColor` | `3f6f86` | 背面颜色 |
| `seeThrough` | `false` | `false` 物理遮挡；`true` 透视（关深度 + 半透明） |
| `backAlpha` | `0.45` | 仅 `seeThrough = true` 时生效 |
| `noise` | `false` | 是否启用噪声 |
| `noiseFill` | `false` | `false` 挖空、`true` 填满 |
| `noiseThreshold` | `0.55` | 噪声阈值（`噪声 > 阈值` 的区域） |
| `noiseOctaves` / `noisePersistence` / `noiseScale` | `3` / `0.5` / `2.4` | 噪声参数 |
| `noiseSeed` | `0` | 噪声相位偏移 |
| `replaceVanilla` | `false` | 去掉原版云层 |
| `hideInMap` | `false` | 扇区地图（UI 拉满）时隐藏 |

也支持直接写进 JSON 星球（`content/planets/xxx.json`）的 `dyson` 段（字段同上，省略 `planet`）；两个来源叠加，同一颗星球可以挂多层。字段 `color` / `backColor` 为十六进制色码。挂载时机是 `ContentInitEvent`。开关 `LibLoad.dysonClouds`。

### skybox.json

自定义天空盒：`skybox.json` 放在模组根目录，`enable` 置 `true` 才接管（关闭原版天空盒，改由本模组绘制）。

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `enable` | `true` | 是否启用（仓库自带示例为 `false`） |
| `scale` | `50` | 立方体半径，会被钳到 `far × 0.6` |
| `rotationSpeed` | `0` | 星空自转（度/秒） |
| `tint` | `ffffff` | 贴图色调 |
| `faces` | 省略 | 6 张面贴图，顺序 `+X -X +Y -Y +Z -Z`，路径相对模组根目录；省略复用原版 `cubemaps/stars/` |

```json
{
  "enable": true,
  "scale": 50,
  "rotationSpeed": 0.5,
  "tint": "ffffff",
  "faces": ["sky/px.png", "sky/nx.png", "sky/py.png", "sky/ny.png", "sky/pz.png", "sky/nz.png"]
}
```

开关 `LibLoad.skybox`。`PlanetViewRange` 会在 `ClientLoadEvent` 自动按整个星系尺度放宽相机远平面（默认 150 往往不够；`LibLoad.farPlaneTweak` 默认开），也可在 Java 中设置 `PlanetViewRange.overrideFar`。天空盒 scale 的上限受远平面限制（`far × 0.6`）。

### 星球 JSON 的 `asteroid` 段

在星球 JSON（`content/planets/xxx.json`）里加 `asteroid` 段，让 JSON 星球拥有原版 gier/notva 样式的小行星外观和天体属性。**不能写 `sectorSize`**（或写 0），否则会被当成普通行星并忽略该段；`radius` 建议 0.1~0.15。

```json
{
  "parent": "sun",
  "radius": 0.12,
  "generator": "AsteroidGenerator",
  "asteroid": {
    "base": "stone-wall",
    "tint": "ice-wall",
    "seed": 1337,
    "tintThreshold": 0.5,
    "pieces": 12,
    "scale": 2
  }
}
```

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `base` | `stone-wall` | 主体色：方块名（用 `mapColor`）或色码（`#` 可省，8 位时末两位是 alpha） |
| `tint` | `ice-wall` | 染色色：方块名或色码；找不到退回 base |
| `seed` | `planet.id + 1` | 噪声种子（形状） |
| `tintThreshold` | `0.5` | 染色阈值，越低染色越多 |
| `pieces` | `12` | 悬浮碎块数量 |
| `scale` | `2` | 整体尺度（同时决定 `camRadius` 与碎块分布范围） |
| `icon` | `commandRally` | 星球图标 |
| `minZoom` | `0.6` | 最小缩放 |
| `clipRadius` | `2` | 视锥裁剪半径 |

**环带模式** `"belt": true`：不再是碎块团，而是绕恒星一整圈的小行星带（整条带一个网格对象、与本体同公转周期）：

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `belt` | `false` | 开启环带模式 |
| `beltCount` | `32` | 石头数量（含本体，第 0 块即星球本身） |
| `beltRockSizeMin` / `beltRockSizeMax` | `2` / `8` | 石头半径下限/上限 = `planet.radius × 值`；每块独立随机 |
| `beltRockSize` | — | 旧字段：固定尺寸（min/max 都取它） |
| `beltThickness` | `0.06` | 垂直轨道面的抖动（相对 `orbitRadius`） |
| `beltJitter` | `0.03` | 半径方向抖动（相对 `orbitRadius`） |
| `beltViewScale` | `0.35` | 相机距离 = `orbitRadius × 该值` |
| `farPlane` | 自动 | 手动相机远平面（取较大值） |

小行星会设置 `hasAtmosphere = false`、`updateLighting = false`、`drawOrbit = false`、`accessible = false`、`defaultEnv = space` 等；没写 `generator` 自动补 `AsteroidGenerator`。开关 `LibLoad.jsonAsteroids`。

### portraits/<单位名>.json（单位立绘配置）

立绘贴图从 `portraits/<名字>.png` 读取，状态配置可选（`PortraitConfig`，所有字段都可省略）。示例见 `assets/content/portraits/gamma.json`；字段包括：`lowHealthPercent`(35)、`idleSeconds`(5)、`attackHoldSeconds`(0.25)、`idleMoveThreshold`(0.25)、各状态贴图后缀 `lowHealthSuffix`("hurt")、`idleSuffix`("idle")、`attackSuffix`("attack")、`miningSuffix`("mining")、`buildingSuffix`("building")、`clickSuffix`("click")、`clickIdleSuffix`("click-idle")、`clickDuration`(1)、`variants`、`damagedHoldSeconds`(3)、状态文本数组 `switchTexts`/`attackTexts`/`lowHealthTexts`/`damagedTexts`/`miningTexts`/`buildingTexts`/`idleTexts`/`clickTexts`/`clickIdleTexts`/`pickupTexts`、各状态震动幅度 `*Shake`。

---

## 原版内容调整

`LibLoad.vanillaContentTweaks`（默认开）是"修改原版内容"的总开关；关闭后下面的子开关全部不生效。所有开关都是 `LibLoad` 的 `public boolean` 字段（Java 或内容补丁可改）。

| 子开关 | 默认 | 改了什么 |
| --- | --- | --- |
| `revealHiddenPlanets` | 开 | 原版隐藏星球坦特罗斯（`tantros`）设为可见但不可直接着陆 |
| `unlockErekirNumberedSectors` | 开 | 解除 Erekir 的数字扇区锁定（`allowLaunchToNumbered`），没有预设的扇区也能发射核心过去 |
| `erekirLaunchLoadout` | 开 | Erekir 也支持核心蓝图与发射资源配置（`allowLaunchSchematics` / `allowLaunchLoadout`） |
| `verilusAroundSerpulo` | 开 | 把 `verilus` 改成 Serpulo 的卫星（`setParent` 重算轨道，轨道半径 / 周期照抄 `gier`） |
| `erekirTurretCoolant` | 开 | Erekir 科技树物品炮台的固定水冷 → 任意冷却液（`ConsumeCoolant`，同流量）。受影响：`breach`/`diffuse`/`titan`/`disperse`/`scathe`/`smite` |
| `siliconSmelterTweak` | 开 | 硅冶炼厂：去掉耗电、沙子 2→1 |
| `impactDrillOzoneTweak` | 开 | 冲击钻：臭氧 3/s→2/s |
| `disassemblerTweak` | 开 | 解离机：矿渣 7.2/s→9/s，移除废料消耗 |
| `slagHeaterTweak` | 开 | 矿渣制热机：矿渣 40/s→20/s（产热仍 8） |
| `regenProjectorStacking` | 开 | 原版再生投影仪修复量改为**叠加**（原版取最大）；强化范围 +7 格、详情面板显示强化范围、放置预览黄色范围（`StackingRegenProjector`） |
| `crawlerLegs` | 开 | 原版 `crawler` 改成 legs 单位类 |
| `crawlerOrbitAI` | 开 | 原版隐藏单位 `latum`/`renale` 换成绕圈碾压 AI（`CrawlOrbitAI`） |
| `pulverizerAsMultiCrafter` | 开 | 原版粉碎机实例换成 `MultiCrafter`（保留 id/名字/存档兼容） |
| `radarAsLogicRadar` | 开 | 原版雷达换成 `LogicRadar` |
| `turretAsCapacitor` | 开 | 原版 `lancer`/`arc` → `CapacitorPowerTurret`，`meltdown` → `CapacitorLaserTurret` |
| `packedConveyorPatch` | 开 | 原版塑钢/surge 打包带的建筑类换成 `HandshakeConveyorBuild`（新握手协议） |
| `packedJunctionCompat` | 开 | 原版打包带交叉器兼容层（由 `StackConveyorJunction` 的 `replaces` 声明） |
| （无子开关） | — | `RepairCommandSupport.install()` 给带治疗武器的非飞行单位补维修指令 |

**不在总开关里的独立开关**（都在 `LibLoad`）：

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `dysonClouds` | 开 | 戴森云层（`dysonClouds.json`） |
| `jsonAsteroids` | 开 | JSON 小行星外观（`asteroid` 段） |
| `skybox` | 开 | 自定义天空盒（`skybox.json`） |
| `farPlaneTweak` | 开 | 放宽相机远平面（`PlanetViewRange`） |
| `allPlanetLaunches` | 开 | 行星际加速器候选（`planetLaunchSetup.json`） |
| `derelictRepairCompat` | 开 | 未解锁科技的废墟也能被修复（临时置 `alwaysUnlocked`，其余走原版流程；含多人同步与移动端框选支持） |
| `linePlacementFix` | 开 | 修正长按拖拽放线时末端计划继承手指下方传送带/管道朝向的问题（只挂 `Trigger.draw` 钩子） |
| `lockLandscapeByDefault` | 开 | 移动端"锁定横屏"默认开启（尊重玩家手动设置） |
| `packedJunctionCompat` | 开 | 原版打包带交叉器兼容层（见上） |
| `test` | 关 | 测试内容开关（当前为空） |
| `devMode` | 关 | 历史字段：原星球实验室的强制开发者界面开关（相关界面已移出本库，当前没有代码使用它） |
| `polyBlockAvailable` | 静态，运行时判断 | 缺 `polyblock` 包时自动置 `false` |

**方块消耗数值**：硅冶炼厂 煤1+沙1（不耗电）；冲击钻 臭氧 2/s；解离机 矿渣 9/s（去掉废料）；矿渣制热机 矿渣 20/s、产热 8。单位换算：方块液体消耗内部按帧，`BlockTweaks.setLiquidPerSecond` 接受每秒值内部除 60。

**再生投影仪强化范围**：`RegenProjectorStacking.rangeBoost`（默认 7 格，`0` 关闭）、`boostedColor = Pal.accent`；强化时范围/虚线圈/中心方块由蓝渐变成黄，放置预览额外画强化范围。

**粉碎机转 MultiCrafter / 雷达转 LogicRadar / 电容炮塔**：都在 `loadContent()`（JSON 解析前）原地替换或改字段，保留原方块 id/名字/科技树引用与旧存档兼容。相关数据与实现细节见各源文件注释（`MultiCrafter.java`、`LogicRadar.java`、`CapacitorPowerTurret.java` 等）。

---

## UI 与其他功能

- **单位立绘（`UnitPortrait`）**：屏幕左下角显示当前操控单位的立绘（`portraits/<名字>.png`），支持状态贴图（血量低/闲置/攻击/挖掘/建造/点击等）和状态文字（`PortraitText`）。图形设置里可开启/关闭、调透明度、大小、交叉淡入、文字开关与切换时间。`DialogPortrait` 给 `mjdialog` 对话框提供立绘；`PortraitConfig` 是每个单位的状态配置。
- **暂停菜单音效（`PauseSound`）**：设置 → 声音里「暂停菜单音效」；按键 ESC 打开菜单、HUD 菜单按钮或进入暂停时播放一次（关闭/继续不播）。音效来源：原版与所有模组的 `sounds/`，可选 `none`，设置键 `mj-pause-sound`。模组可在根目录放约定文件 `<mod root>/sounds/pause.ogg`（也支持 `.mp3` 与别名 `pauseMenu`/`uiPause`），无需代码；优先级：手动选择 > 自动检测模组音效 > 不播放。选择器支持「自动检测模组音效」（`SoundBank`、`SoundSelectDialog`）。
- **建筑朝向按钮（`DirectionPad`）**：移动端右下/侧边 2×2 朝向按钮 + 左侧画笔按钮；点击只改 `control.input.rotation`；图形设置可编辑位置（拖动并保存）、显示/隐藏、整体缩放 50%~200%；游戏设置可「长按朝向按钮统一蓝图朝向」（长按 1 秒把蓝图/复制/多计划里可旋转方块统一朝向，默认关）；画笔按钮开启自由绘制：长按拖动沿路径连续放置规划方块（四邻接阶梯路径、自动朝向、多格建筑重叠/间距检查）。
- **`buildVisibility` 自定义取值**：
  - `"unstable"` — 开发者选项里的"不稳定的开发内容"开关（`UnstableContent`；关闭时在建造菜单/蓝图/载荷选择中隐藏）；
  - `"menuSandboxOnly"` — 只在建筑选择器受 `placeablePlayer` 控制（`MenuVisibility`）。
- **健康部件审计（`HealthPartAudit`）**：客户端加载完成后扫描单位/武器/方块抽屉，打印缺少 Health 注入器的配置（`[health-audit]` 日志）。
- **线路放置修正（`LinePlacementFix`）**：修正长按拖拽放线时末端计划继承手指下方传送带/管道朝向；只挂 `Trigger.draw` 钩子，不接管输入类。

---

## 署名与来源

- 本库基于 **MomijiLib**（momiji）与 **自适应核心数据库**（guiY）开发与整合。
- 来自 momiji 的原始实现：`OmniCrafter`、`LinkedDrill`、`LinkedBeamDrill`、`BatchDumpBridge`、`ItemLiquidJunction`、`TubePart`；
  `LinkedBlock` 与 `MultiCrafter` 在 momiji 的基础上由 teku191、deepseek-flash 改进（连接纹理与连接上限；按配方显示 draw、移动端滑动选择配方）。
- 其余功能与代码由 **teku191、deepseek-flash** 开发；源码注释中的 `@author` / 文件头注释标明归属。
- 特别感谢 EVE / 群友与所有提供思路和反馈的人。

## 许可

GPL-3.0 License（见 `LICENSE`）。
