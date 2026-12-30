# MomijiLib-Teku JSON 示例

这里按内容种类收录了 Momiji-TekuLib 注册的**全部 JSON 可调用类**的最小可用示例，每个文件里用 `//` 注释说明了模组特有字段的用途和默认值，可以直接复制改成自己的内容。

> 这些文件**不在** `assets/` 里，不会被本库打包进 jar、也不会被游戏自动加载；它们是给模组作者参考/复用的。
> Mindustry 的 content JSON 解析器支持 HJSON 风格的注释（`//`），所以这里的注释可以直接保留。

## 怎么用

1. 挑一个示例，复制到你自己的模组里：
   - 方块：`assets/content/blocks/<你的方块名>.json`
   - 单位：`assets/content/units/<你的单位名>.json`
2. 把文件名改成你想要的内容名（`"type"` 字段是类名，不要改）。
3. 按注释修改参数。`parts/`、`weapons/`、`abilities/`、`drawers/` 里的是**片段**，需要放进对应内容的数组/字段里：
   - `parts/*.json` → 单位/武器/炮塔/方块的 `parts: [ ... ]`
   - `weapons/*.json` → 单位 JSON 的 `weapons: [ ... ]`
   - `abilities/*.json` → 单位 JSON 的 `abilities: [ ... ]`
   - `drawers/*.json` → 方块/炮塔的 `"drawer": { ... }`
4. `configs/` 里的是根目录配置文件示例（不是 content 类型），需要放在模组根目录（Java 模组放 `assets/`，打包后在 jar 根目录）。

## 目录

### 方块（`blocks/`，16 个）

| 文件 | `type` | 说明 |
| --- | --- | --- |
| `multicrafter.json` | `MultiCrafter` | 多配方工厂；演示方块级 + 配方级 `drawer`、研究判断等 |
| `omnicrafter.json` | `OmniCrafter` | 单配方全能工厂（半成品）；随机产出、热量、效率字段 |
| `multiassembler.json` | `MultiAssembler` | 多配方组装厂；`assemblerRecipes` |
| `terrain-reclaimer.json` | `TerrainReclaimer` | 地形回收器；`floor` 省略即清墙模式 |
| `polyblock.json` | `PolyBlock` | 异形方块；`shape` 字符串（0/1/2） |
| `linked-block.json` | `LinkedBlock` | 共享库存链接方块；`linkLimit`/`autotile*` 等 |
| `linked-drill.json` | `LinkedDrill` | 链接钻头 |
| `batch-dump-bridge.json` | `BatchDumpBridge` | 批量倾倒物品桥 |
| `item-liquid-junction.json` | `ItemLiquidJunction` | 物品+液体交叉器 |
| `packed-conveyor.json` | `PackedConveyor` | 可 JSON 定义的打包传送带 |
| `stack-conveyor-junction.json` | `StackConveyorJunction` | 打包带专用交叉器 |
| `lever-block.json` | `LeverBlock` | 逻辑拉杆（`mjget`/`mjset "value"` 读写） |
| `logic-radar.json` | `LogicRadar` | 逻辑雷达 |
| `signed-tractor-beam-turret.json` | `SignedTractorBeamTurret` | 带符号拉力的差扰炮塔 |
| `capacitor-power-turret.json` | `CapacitorPowerTurret` | 带电容量的电力炮塔 |
| `capacitor-laser-turret.json` | `CapacitorLaserTurret` | 带电容量的激光炮塔 |

### 单位（`units/`，4 个）

| 文件 | 演示内容 |
| --- | --- |
| `health-unit.json` | `template: "HealthUnitType"` + `HealthShapePart`/`HealthHaloPart`/`HealthArcPart`（**必须用新单位名**） |
| `hangar-fighter.json` | `defaultController: "HangarAI"` 的舰载机示例 |
| `repair-support-unit.json` | 非飞行单位 + `controller: "RepairSupportAI"` + 治疗武器 |
| `crawl-orbit-unit.json` | 爬行单位 + `controller: "CrawlOrbitAI"` |

### 部件（`parts/`，8 个片段）

| 文件 | `type` |
| --- | --- |
| `stateful-region-part.json` | `StatefulRegionPart` |
| `tube-part.json` | `TubePart` |
| `arc-part.json` | `ArcPart` |
| `health-arc-part.json` | `HealthArcPart` |
| `health-shape-part.json` | `HealthShapePart` |
| `health-halo-part.json` | `HealthHaloPart` |
| `health-region-part.json` | `HealthRegionPart` |
| `world-region-part.json` | `WorldRegionPart` |

### 武器（`weapons/`，3 个片段）

| 文件 | 说明 |
| --- | --- |
| `stateful-weapon.json` | `type: "StatefulWeapon"`，演示在武器上挂 `StatefulRegionPart` / Health 部件 |
| `signed-tractor-beam-weapon.json` | `SignedTractorBeamWeapon` |
| `lustre-weapon.json` | `LustreWeapon` |

> 武器 JSON 支持 `"type"` 字段（`ContentParser` 会按 `ClassMap` 解析成 `Weapon` 子类）；不写 `"type"` 就是原版 `Weapon`。

### 子弹（`bullets/`，28 个）

| 文件 | 说明 |
| --- | --- |
| `lustre-beam-bullet-type.json` | `LustreBeamBulletType`（新增 `beamWidth`） |
| `arc-bullet-type.json` | `ArcBulletType`（瞬发电弧，`mjbullet` 用） |
| `ShieldMult*.json`（26 个） | `ShieldMultBullets.register()` 注册的全部护盾倍率子类，每个文件对应一个 `type`；`shieldDamageMultiplier` 只对命中走 `hitEntity` 的类型生效（文件内注释标明） |

### 能力（`abilities/`，7 个片段）

| 文件 | `type` |
| --- | --- |
| `hangar-ability.json` | `HangarAbility` |
| `enemy-status-field-ability.json` | `EnemyStatusFieldAbility` |
| `segmented-shield-arc-ability.json` | `SegmentedShieldArcAbility` |
| `spinning-shield-arc-ability.json` | `SpinningShieldArcAbility` |
| `offset-force-field-ability.json` | `OffsetForceFieldAbility` |
| `independent-force-field-ability.json` | `IndependentForceFieldAbility` |
| `shockwave-ability.json` | `ShockwaveAbility` |

### Drawer（`drawers/`，2 个片段）

| 文件 | `type` |
| --- | --- |
| `health-draw-turret.json` | `HealthDrawTurret`（炮塔 `drawer`） |
| `health-draw-block-parts.json` | `HealthDrawBlockParts`（普通方块 `drawer`） |

### 根目录配置（`configs/`，7 个）

| 文件 | 用途 |
| --- | --- |
| `planetContentSetup.json` | 自适应核心数据库（ADC）：物品/液体/单位加入星球 + 重算方块放置 |
| `planetLaunchSetup.json` | 行星际加速器候选 |
| `dysonClouds.json` | 戴森云层（根目录） |
| `skybox.json` | 自定义天空盒 |
| `planet-asteroid.json` | 星球 JSON 的 `asteroid` 段（小行星 / 环带） |
| `planet-dyson.json` | 星球 JSON 的 `dyson` 段（戴森云层直接写进星球） |
| `portrait-config.json` | `portraits/<单位名>.json` 的立绘状态配置 |

## 说明

- 所有示例都用 Mindustry 的 HJSON 解析器（`Jval.read`）验证过可以解析（75 个 JSON 全部通过）；`//` 注释是允许的。
- `LinkedBeamDrill`、`ArcItemTurret`、`ArcWeapon`、`ArmorStatusEffect` 当前没有注册到 `ClassMap`，**不是** JSON 可直接调用的 `type`，所以这里没有给它们示例。
- `LinkedBlock`、`MultiCrafter` 的示例包含 momiji 原始版本 + teku191/deepseek-flash 的改进（连接纹理/上限；按配方 draw/移动端滑动选择）。
- 详细字段说明见仓库根目录的 [README.md](../README.md)。
