# PolyBlock（异形方块库）

Mindustry 160.7 的异形方块库。用**一串数字**描述非方形方块形状，运行期由「1 个主方块 + N 个附属方块」拼出来。

代码位于 `src/polyblock/`，由 `LibLoad` 在 `loadContent()`（注册类型与共用方块）和 `init()`（右键转发）中接入，不是独立模组。

当前进度：**M2 完成**（可放置、可旋转、可拆除、拖动不重叠、编辑器可生成）。载荷交互整体关闭。

## 字符串约定

```
010
121
010
```

写成一行：`"010121010"`

| 字符 | 含义 |
|---|---|
| `0` | 空 |
| `1` | 附属格（占位 + 代理，不含逻辑） |
| `2` | 主方块，恰好 1 个 |

- 行优先，**第 0 行是最上面一行**；格子坐标 `(x,y)` 中 `y` 向上，所以第 `r` 行对应 `y = n-1-r`。
- 边长 `n` 由字符串长度开平方得到，`n ∈ [1, 6]`。
- 清洗时会忽略空白、换行、引号、逗号、分号、`_`、`|`；另接受 `.` 当 `0`、`#` 当 `1`。

## 长方形与补零

网格必须是 `n × n`，所以 3 宽 2 高的形状要用一行 `0` 补齐：

```
111
121        ->  "111121000"
000
```

补齐只是占位，**不影响任何逻辑**：附属格位置只由非 `0` 格决定，视觉中心、选中框、`drawPlan` 偏移按**有效包围盒**（`minX..maxX` / `minY..maxY`）计算。

## 校验规则

| 规则 | 级别 |
|---|---|
| 长度是完全平方数 | 错误 |
| 边长 ≤ 6 | 错误 |
| 字符只有 `0/1/2` | 错误 |
| `2` 恰好 1 个 | 错误 |
| 所有非空格与主方块 4-连通 | 错误 |
| 只有主方块、无附属格 | 警告 |
| 内部存在空腔 | 警告 |
| 附属格 > 12 | 警告 |

出错时**不抛到游戏启动流程**：`tryParse` 返回 `Result`，调用方记录日志并把该方块隐藏。

## 旋转与镜像

- 旋转以**主方块**为原点，`rotation + 1` = 世界坐标 `+90° 逆时针`：`(x, y) -> (-y, x)`
- 镜像沿 y 轴翻转：`(x, y) -> (-x, y)`
- 依据：`Building.nearby(int)` 中 `0 = 东、1 = 北`，且 `rotdeg() = rotation * 90`。
- `chiral == true`（如 L / Z）时镜像无法由旋转得到，需要额外的 `-mirror` 方块（M4）。

## 运行时结构

| 角色 | 类 | 要点 |
|---|---|---|
| 主方块 | `PolyBlock` | `size = 1`，唯一逻辑体；`canPlaceOn` 校验整个形状；`placeBegan` 铺占位 |
| 附属方块 | `PolyLink` | `update = false`（不进更新组，零 tick 开销），物品/液体/伤害/载荷全部转发 |
| 占位方块 | `PolyPlaceholder` | 施工**和拆除**期间顶住附属格，`ConstructBuild` 消失后自毁 |

生命周期：主方块 `updateTile()` 每 tick 调一次 `ensureLinks()` 增量绑定；`placed()` 在建成瞬间立刻铺好附属块；`onRemoved()` 把附属块换成占位块（编辑器里直接删除）；`created()` 在编辑器里补一次 `ensureLinks()`。

## 贴图

- 文件放在 `assets/sprites/blocks/`，名字与 JSON 文件名一致，例如 `poly-l.png`。
- 打包时原版会自动加模组前缀（`Mods.packSprites`），所以运行时 region 名是 `momiji-lib-poly-l`，与内容名一致。
- **尺寸**：Mindustry 的方块贴图是每格 32 像素（`Draw.scl = 1/4`，32px ↔ 8 世界单位），所以贴图宽高 = **包围盒格数 × 32**。L 型包围盒 2×2 → 64×64。
- 绘制路径有三条，都以**包围盒中心**为锚点：放置预览（`drawPlanRegion`）、已建成（`PolyBuild.draw`）、建造/拆除覆盖层（`drawConstructOverlay`）。
- 没有贴图时自动回退到程序化色块；加载时会打印 `[poly] 方块 '<name>' 贴图: found/missing` 方便确认。

### 朝向（画贴图前务必看）

- 游戏里可旋转方块在 `rotation = 0` 时朝向**右（东）**：`Building.nearby(0)` 返回 +x 方向。
- **shape 字符串描述的就是这个"朝右"姿态的逐格布局**（第 0 行在最上面、第 0 列在最左边）。
  所以贴图应当照着"朝右的结构"画，而这个结构**就是**数字配置本身——不要再为了"朝右"把整张画布额外转 90°，
  否则会和实际格子错开一个旋转（正是上一次 L 型错位的原因）。
- 引擎按 `rotation × 90°` **逆时针**旋转贴图；按 R 转一圈时，贴图应始终与形状重合。
- 如果结构本身有方向（例如产物出口朝前），把"朝前"的那一面画在贴图的**右侧**。
- 对照例子：`"1120"`
  ```
  1 1      ← 第 0 行（最上面）
  2 0      ← 第 1 行
  ```
  贴图应为：左上 / 右上 / 左下不透明，**右下透明**（透明格必须落在 `0` 的位置）。

### 阴影

阴影用的是原版的逐格阴影贴图（`BlockRenderer` 按 tile 填 1×1），所以 `PolyLink` 也必须 `hasShadow = true`，
否则附属格不会投影、形状的影子会缺角。主方块与所有附属格一起构成完整的形状阴影。



> `placed()` 里的"立刻铺好"很关键：主方块放下和附属块生成之间如果隔了一帧，
> 同一帧内提交的另一个计划会看到"这块地还空着"，从而绕过重叠判定（移动端"一次确认多个计划"最容易踩中）。
> 另外 `ensureLinks()` 只接管"自己的"或"未绑定的孤儿"附属块，绝不接管别的方块的，避免两个形状互相偷格子。

## 交互行为

- **拆除**：
  0. **计划重定向（主路径）**：`PolyBlockLib.init()` 在 `Trigger.update` 里把单位计划队列（`player.unit().plans`）和移动端预览队列（`InputHandler.selectPlans`）中"锁定附属格"的拆除计划**原地改写成主方块**，并按主方块去重。`Trigger.update` 在 `Groups.unit.update()` 之前触发，所以建造单位从第一帧起就只会朝主方块走，不会"先去拆附属块"。
  1. `PolyLink.canBreak()` 返回 true（仅当绑定了有效主方块）—— 这是为了让引擎愿意为附属格生成拆除计划（桌面 `breakBlock` 与移动端 `removeSelection` 都依赖 `validBreak`）。没有计划，也就没有可改写的东西。
  2. `PolyLink.instantDeconstruct = true`：万一真有附属格被拆（重定向漏掉的极端情况），它会瞬间消失，而不是留下一个 1×1 的施工体。
  3. 兜底：`LinkBuild.onRemoved()` 置位 `core.deconstructQueued`，主方块下一帧给建造单位排一个指向自己的拆除计划（`player.unit().addBuild(new BuildPlan(x, y))`），
     而不是 `Call.beginBreak`。
     > 不能直接 `Call.beginBreak`：它只是把方块换成 `ConstructBuild`，真正推进进度的是"带着拆除计划的建造单位"，
     > 绕过去就会卡在"建造中、进度 100%"。
  4. `awaitingDeconstruct` 期间（最多 5 秒）不补建附属块；`PolyBuild.removing` 防止清理自己附属块时反向触发。


- **拖动间距**：引擎按 `block.size`（恒为 1）判断重叠，库在 `changePlacementPath` 里按包围盒抽稀点序列：水平拖动用包围盒宽，垂直用旋转 90° 后的高。

- **移动端预览**：移动端是"先预览、再一次性确认"，预览队列 `InputHandler.selectPlans`（public 字段）里的计划还没进入世界，引擎的逐格校验看不到它们。`canPlaceOn` 会额外扫一遍这个队列，按形状逐格判断重叠，避免两个异形方块先叠着排进队列。

- **单位占位**：引擎的 `Build.checkNoUnitOverlap` 按 `block.size`（恒为 1）只查核心格，管不到附属格，所以单位站在附属格上时仍能放置、放下后会被挤死。`canPlaceOn` 里用 `Units.anyEntities(左下角, 宽, 高)` 按**整个包围盒**补了一遍，放置会被直接拒绝。

- **建造/拆除覆盖层**：原版 `ConstructBuild.draw()` 把 `current.getGeneratedIcons()` 画在**核心格**上——我们没有贴图时那里会显示一块 32×32 的 error 占位图，看起来像"贴图中心在主方块上"。现在 `PolyBlock.getGeneratedIcons()` 返回空把它关掉，改由 `Trigger.postDraw`（在 `blocks.drawBlocks()` 之后）按形状画覆盖层，填充/描边随 `progress` 变化。UI 图标走的是 `icons()`，不受影响。



## 载荷

**整体禁用**。`Block.allowedInPayloads = false`，另外 `PolyBuild.canPickup()` 与 `acceptPayload()` 都返回 false：

| 入口 | 结果 |
|---|---|
| 单位拾取（`PayloadComp.canPickup` → `build.canPickup()`） | 拒绝 |
| 沙盒载荷源（`PayloadSource`） | 不在候选列表 |
| 载荷建筑接收（`acceptPayload`） | 拒绝 |

原因：`Payload.size()`、`PayloadComp.canPickup`、`Constructor.canProduce` 都直接读 `Block.size`，而 `size` 改成包围盒会让 `Build.validPlace` 把周围一圈都判成被占用（`Block.bounds` 按 size 计算）。等 M5 再单独处理载荷。

> 已知缺口：`Constructor`（构筑器）的候选列表只看 `isVisible()` 和 `size`，仍可能把异形方块列为可生产项；它产出的载荷也能进入载荷建筑。真要堵死需要替换构筑器逻辑。

## 构建

项目就是 momiji-tekuLib 本体，`assets/` 会在打包时进 jar：

```
gradlew jar
```

产物在 `build/libs/momiji-tekuLibDesktop.jar`。示例方块是 `poly-plus` 与 `poly-l`，位于建造菜单「分发」分类下。

> **打包注意**：`polyblock` 是 `src/` 下的**顶层包**，必须和 `momijiLib` 一起进 jar。
> 用 IDEA 的 Artifact 打包时，输出布局要包含整个模块的编译输出，不能只选 `momijiLib` 包；
> 用 `gradlew jar` / `gradlew deploy` 不会漏。
> 万一漏了，`LibLoad` 会打印 `[poly] 无法加载 PolyBlock 支持...` 并跳过 PolyBlock，
> 不会再让整个启动崩掉（此时 `poly-*.json` 会退化成普通方块）。

## 自检

算法层零依赖，可单独跑（91 项）：

```
javac -encoding UTF-8 -d build/polytest src/polyblock/shape/ShapeConfig.java test/polyblock/shape/ShapeConfigTest.java
java -cp build/polytest polyblock.shape.ShapeConfigTest
```

期望输出：`通过 91 项，失败 0 项`。

## 已知限制

- 还没有生产/消耗逻辑，方块放下后不会做事（M3）。
- 渲染是程序化占位（每格一个队伍色方块），没有贴图（M6）。
- 拆主方块时其余格子由占位块顶住，但占位块本身没有进度条。
- 地图编辑器里只在放置的那一帧生成附属格；之后单独删掉某一格不会被主方块感知。
- 载荷整体禁用（见上）。
- 联机未验证。
- 附属格被子弹击中时，伤害按附属块（护甲 0）结算后转给主方块，主方块的护甲不生效。

## 里程碑

| 阶段 | 内容 |
|---|---|
| M2 ✅ | 主方块 + 附属方块 + 占位，可放置 / 旋转 / 拆除 / 拖动 |
| M3 | 物品 / 液体 / 伤害 / 邻近 / 投放的完整代理 |
| M4 | `-mirror` 方块自动生成（手性形状翻转） |
| M5 | 存档、读档重绑、孤儿清扫、蓝图；载荷方案重做 |
| M6 | 整图绘制、阴影、图标、选中框 |
| M7 | EventHorizon 形状导入 + 文档 + 示例包 |
