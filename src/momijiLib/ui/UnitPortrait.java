/* 作者: teku191, deepseek-flash */
package momijiLib.ui;

import arc.Core;
import arc.Events;
import arc.files.Fi;
import arc.graphics.Pixmap;
import arc.graphics.Texture;
import arc.graphics.Texture.TextureFilter;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.TextureRegion;
import arc.input.GestureDetector;
import arc.input.InputProcessor;
import arc.input.KeyCode;
import arc.math.Interp;
import arc.math.geom.Vec2;
import arc.math.Mathf;
import arc.scene.Element;
import arc.scene.event.Touchable;
import arc.scene.ui.layout.Scl;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Time;
import arc.util.Tmp;
import mindustry.Vars;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.gen.Payloadc;
import mindustry.gen.Unit;
import mindustry.io.JsonIO;
import momijiLib.logic.MomijiDialog;

/**
 * 屏幕左下角的"当前操控单位"立绘。<p>
 * 挂在 {@code Vars.ui.hudGroup} 的第 0 层 (最底层) 上, 并设为 {@code Touchable.disabled},
 * 所以它画在所有 UI 元素之下、也不会拦截任何点击。<p>
 * 贴图从 {@code portraits/<单位名>[-<变体>][-<状态>].png} 读取, 状态与阈值由
 * {@code content/portraits/<单位名>.json} 配置 (见 {@link PortraitConfig}); 没有配置文件就不显示。<p>
 * 双击立绘可以切换变体 (多套立绘), 选择记在本地设置里。
 */
public class UnitPortrait{
    public static final String settingEnabled = "portrait-enabled";
    public static final String settingOpacity = "portrait-opacity";
    public static final String settingSize = "portrait-size";
    /** 状态切换时叠一层旧图淡出; 默认开启 */
    public static final String settingCrossfade = "portrait-crossfade";

    /** 立绘长边的默认像素值 (设置里可以临时调, 调好后把这个改掉即可) */
    public static float portraitSize = 280f;
    /** 滑条的取值范围 */
    public static int minSize = 170, maxSize = 400;
    /** 默认是否显示 */
    public static boolean defaultEnabled = false;
    /** 默认不透明度 (%) */
    public static int defaultOpacity = 50;
    /** 距屏幕左下角的边距, 0 = 紧贴角落 */
    public static float margin = 0f;
    /** 判定"非透明"的 alpha 阈值 */
    public static int alphaThreshold = 8;
    /** 浮动幅度 (像素) */
    public static float floatMagnitude = 6f;
    /** 变体切换冷却 (秒), 防止一直右键 */
    public static float variantCooldown = 0.5f;
    /** 上次切换变体的时间 (秒) */
    protected static float lastVariantSwitch = -100f;
    protected static final ObjectMap<String, TextureRegion> cache = new ObjectMap<>();
    protected static final ObjectSet<String> missing = new ObjectSet<>();
    protected static final ObjectMap<String, PortraitConfig> configs = new ObjectMap<>();
    protected static final ObjectSet<String> missingConfigs = new ObjectSet<>();

    /** 挂在 hudGroup 上的绘制元素 */
    protected static Element element;
    /** 当前绘制出来的屏幕矩形, 用于双击判定 */
    protected static float boundsX, boundsY, boundsWidth, boundsHeight;
    /** 输入监听是否已注册 */
    protected static boolean inputInstalled;

    /** 当前操控单位的运行状态 (只显示一个立绘, 所以只需要一份) */
    protected static int stateUnitId = -1;
    protected static float lastX, lastY, idleTime, attackTimer;
    protected static boolean hasLastPos;
    protected static float[] lastReloads = {};
    /** 当前正在显示的单位类型名; 换单位时先出场再切换它 */
    protected static String displayedType;
    /** 当前正在显示的变体名 */
    protected static String displayedVariant = "";
    /** 当前正在显示的贴图 */
    protected static TextureRegion displayedRegion;

    /** 过渡阶段: 入场 / 稳定 / 出场 */
    protected static final int PHASE_IN = 0, PHASE_IDLE = 1, PHASE_OUT = 2;
    protected static int phase = PHASE_IN;
    /** 当前阶段的线性进度 (0~1), 缓动在绘制时施加 */
    protected static float transition;
    /** 入场动画时长 (秒), 从快到慢 */
    public static float enterDuration = 0.35f;
    /** 出场动画时长 (秒), 从慢到快 */
    public static float exitDuration = 0.25f;
    /** 状态切换的交叉淡出时长 (秒) */
    public static float crossfadeDuration = 0.25f;
    /** 正在淡出的旧贴图 */
    protected static TextureRegion fadingRegion;
    protected static float fadeTime;
    /** 对话框存在时的隐身进度: 0 = 正常显示, 1 = 完全隐藏 */
    protected static float dialogFade;
    /** 对话框显隐的过渡时长 (秒) */
    public static float dialogFadeDuration = 0.25f;
    /** 当前单位的变体下标 (0 = 默认) */
    protected static int variantIndex;
    /** 被点击后的剩余保持时间 (秒) */
    protected static float clickTimer;
    /** 这次点击是从"待机"触发的吗 (决定用哪张贴图) */
    protected static boolean clickedFromIdle;
    /** 上一帧算出的状态后缀, 供点击判定使用 */
    protected static String lastSuffix;

    //----- 文字状态用 -----
    /** 上一帧的生命值, 用来判断是否正在掉血 */
    protected static float lastHealth = -1f;
    /** 最后一次掉血的时间 (秒) */
    protected static float lastDamageTime = -1f;
    /** 拾取载荷触发过一次 */
    protected static boolean pickupPending;
    /** 上一帧是否带着载荷 */
    protected static boolean lastHadPayload;
    /** 刚切换过控制单位 */
    protected static boolean switchPending;
    /** 当前文字状态 key */
    protected static String textKey;
    /** 这一帧要强制重播文字 (切换单位/拾取这类一次性文字) */
    protected static boolean textForceRestart;

    /** 调试用: 是否已打印过首次执行信息 */
    protected static boolean loggedFirst;
    /** 调试用: 已打印过哪些状态的切换 */
    protected static final ObjectSet<String> loggedStates = new ObjectSet<>();

    static{
        Log.info("[portrait] UnitPortrait 类已加载");
    }

    /** 注册绘制元素与输入; 在模组 init() 里调用 */
    public static void init(){
        Events.on(ClientLoadEvent.class, e -> {
            if(Vars.ui == null || Vars.ui.hudGroup == null) return;

            if(element == null){
                element = new Element(){
                    @Override
                    public void draw(){
                        UnitPortrait.draw();
                    }
                };
                element.touchable = Touchable.disabled;
                Vars.ui.hudGroup.addChildAt(0, element);
                Log.info("[portrait] 立绘元素已挂到 hudGroup 第 0 层");
            }

            installInput();
        });

        //立绘上方的文字
        PortraitText.init();
    }

    /** 立绘是否被点击: 用场景自己的坐标转换, 和 UI 判定同一条路径 */
    protected static boolean hitTest(float screenX, float screenY){
        if(Core.scene == null) return false;

        Vec2 stage = Core.scene.screenToStageCoordinates(Tmp.v1.set(screenX, screenY));
        return stage.x >= boundsX && stage.x <= boundsX + boundsWidth
            && stage.y >= boundsY && stage.y <= boundsY + boundsHeight;
    }

    protected static boolean canSwitch(){
        return Vars.player != null && !Vars.player.dead() && Vars.player.unit() != null;
    }

    /** 桌面右键 / 移动端双击 切换变体; 元素本身不需要可点击 */
    protected static void installInput(){
        if(inputInstalled) return;
        inputInstalled = true;

        //右键 (桌面)
        Core.input.getInputMultiplexer().addProcessor(0, new InputProcessor(){
            @Override
            public boolean touchDown(int screenX, int screenY, int pointer, KeyCode button){
                if(button == KeyCode.mouseRight){
                    boolean hit = hitTest(screenX, screenY);
                    Log.info("[portrait] 右键: 屏幕=(@,@) 矩形=(@,@,@,@) 命中=@", screenX, screenY,
                    Math.round(boundsX), Math.round(boundsY), Math.round(boundsWidth), Math.round(boundsHeight), hit);

                    if(hit && canSwitch()) cycleVariant(Vars.player.unit());
                }

                return false;
            }
        });

        //左键单击 (两端) 触发点击状态; 双击 (移动端) 切换变体
        Core.input.getInputMultiplexer().addProcessor(0, new GestureDetector(new GestureDetector.GestureListener(){
            @Override
            public boolean tap(float x, float y, int count, KeyCode button){
                if(count == 1){
                    boolean hit = hitTest(x, y);
                    if(hit && canSwitch()) onPortraitClicked(Vars.player.unit());
                }else if(Vars.mobile && count == 2){
                    boolean hit = hitTest(x, y);
                    Log.info("[portrait] 双击: 屏幕=(@,@) 命中=@", Math.round(x), Math.round(y), hit);

                    if(hit && canSwitch()) cycleVariant(Vars.player.unit());
                }

                return false;
            }
        }));

        Log.info("[portrait] 输入已注册 (右键 + 移动端双击)");
    }

    /** 切换到下一个变体 (默认图算第 0 个); 有冷却, 且跳过没有贴图的变体 */
    public static void cycleVariant(Unit unit){
        PortraitConfig config = configFor(unit.type.name);
        if(config == null) return;

        int total = 1 + (config.variants == null ? 0 : config.variants.length);

        if(total <= 1){
            Log.info("[portrait] 命中立绘, 但 @ 的配置里没有 variants, 无法切换", unit.type.name);
            return;
        }

        //冷却, 防止一直点。用 Time.time (每帧累加的时钟), Time.millis() 在某些环境里不前进
        float now = Time.time / 60f;
        if(now - lastVariantSwitch < variantCooldown){
            Log.info("[portrait] 变体切换冷却中 (剩 @s, now=@, last=@)",
            Math.round((variantCooldown - (now - lastVariantSwitch)) * 10f) / 10f,
            Math.round(now * 10f) / 10f, Math.round(lastVariantSwitch * 10f) / 10f);
            return;
        }

        //以内存里的 variantIndex 为准, 不依赖设置读写
        int current = Math.floorMod(variantIndex, total);
        int next = current;
        boolean found = false;

        //最多绕一圈, 全是缺图就保持原样
        for(int i = 0; i < total; i++){
            next = (next + 1) % total;
            String variant = next == 0 ? "" : config.variants[next - 1];

            if(regionFor(unit.type.name, variant, null) != null){
                found = true;
                break;
            }

            Log.info("[portrait] 变体 @ 没有贴图, 跳过", next == 0 ? "默认" : variant);
        }

        if(!found){
            Log.info("[portrait] 所有变体都缺贴图, 保持当前 (@/@)", current, total);
            return;
        }

        lastVariantSwitch = now;
        variantIndex = next;
        Core.settings.put(variantKey(unit.type.name), next);

        Log.info("[portrait] 变体切换: @ (@/@) -> @, 设置读回=@", unit.type.name, next, total,
        next == 0 ? "默认" : config.variants[next - 1],
        Core.settings.getInt(variantKey(unit.type.name), -1));
    }

    protected static String variantKey(String unitName){
        return unitName + "-portrait-variant";
    }

    /** 读取单位的状态配置; 没有对应 json 时返回 null (该单位完全不显示) */
    public static @Nullable PortraitConfig configFor(String unitName){
        PortraitConfig cached = configs.get(unitName);
        if(cached != null) return cached;
        if(missingConfigs.contains(unitName)) return null;

        //Vars.tree 注册了所有模组的文件, 天然支持多级路径
        Fi file = Vars.tree.get("content/portraits/" + unitName + ".json");
        if(file == null || !file.exists()){
            missingConfigs.add(unitName);
            Log.info("[portrait] 单位 @ 没有配置文件, 不显示立绘", unitName);
            return null;
        }

        try{
            PortraitConfig config = JsonIO.json.fromJson(PortraitConfig.class, file.readString("UTF-8"));
            configs.put(unitName, config);
            Log.info("[portrait] 已读取状态配置: @", file.path());
            return config;
        }catch(Throwable t){
            Log.err("读取立绘状态配置失败: @", unitName, t);
            missingConfigs.add(unitName);
            return null;
        }
    }

    /** 按"变体 + 状态"拼出文件名并加载; 状态图缺失时退回该变体的默认图 */
    protected static @Nullable TextureRegion regionFor(String unitName, String variant, @Nullable String suffix){
        String base = variant == null || variant.isEmpty() ? unitName : unitName + "-" + variant;
        String fileName = base + (suffix == null ? "" : "-" + suffix) + ".png";

        TextureRegion cached = cache.get(fileName);
        if(cached != null) return cached;

        //已经确认缺失: 状态图就退回默认图, 默认图也缺就直接返回
        if(missing.contains(fileName)){
            return suffix == null ? null : regionFor(unitName, variant, null);
        }

        //注意: sprites/ 是原版的特殊目录 (bundles/sprites/sprites-override), 不会注册进 Vars.tree,
        //所以立绘放在模组根的 portraits/ 下, 这样既能在 tree 里找到, 也不会被打进图集。
        Fi found = Vars.tree.get("portraits/" + fileName);

        if(found == null || !found.exists()){
            missing.add(fileName);
            Log.info("[portrait] 没找到 portraits/@", fileName);
            return suffix == null ? null : regionFor(unitName, variant, null);
        }

        try{
            var texture = new Texture(found);
            texture.setFilter(TextureFilter.linear);

            //裁掉四周的透明留白, 否则大画布会让主体看起来很小
            var region = trimmedRegion(texture, found);
            cache.put(fileName, region);
            Log.info("已加载单位立绘: @ (@)", fileName, found.path());
            return region;
        }catch(Throwable t){
            Log.err("加载单位立绘失败: @", fileName, t);
            missing.add(fileName);
            return null;
        }
    }

    /** 用 TextureRegion 圈出非透明内容的范围, 不复制像素 */
    protected static TextureRegion trimmedRegion(Texture texture, Fi file){
        try{
            var pixmap = new Pixmap(file);

            int minX = pixmap.width, minY = pixmap.height, maxX = -1, maxY = -1;
            for(int y = 0; y < pixmap.height; y++){
                for(int x = 0; x < pixmap.width; x++){
                    //RGBA8888: 最低字节是 alpha
                    if((pixmap.get(x, y) & 0xff) > alphaThreshold){
                        if(x < minX) minX = x;
                        if(y < minY) minY = y;
                        if(x > maxX) maxX = x;
                        if(y > maxY) maxY = y;
                    }
                }
            }

            pixmap.dispose();

            if(maxX < minX || maxY < minY){
                return new TextureRegion(texture);
            }

            return new TextureRegion(texture, minX, minY, maxX - minX + 1, maxY - minY + 1);
        }catch(Throwable t){
            Log.err("裁剪立绘透明边失败, 改用整张图", t);
            return new TextureRegion(texture);
        }
    }

    /** 每帧推进一次单位状态, 返回该用的贴图后缀; null 表示用默认图 */
    protected static @Nullable String updateState(Unit unit, PortraitConfig config){
        float delta = Time.delta / 60f;

        if(unit.id != stateUnitId){
            stateUnitId = unit.id;
            idleTime = 0f;
            attackTimer = 0f;
            clickTimer = 0f;
            clickedFromIdle = false;
            hasLastPos = false;
            lastReloads = new float[0];
            variantIndex = Core.settings.getInt(variantKey(unit.type.name), 0);

            //换单位: 重置受伤判定, 并触发一次"切换"文字
            lastHealth = unit.health;
            lastDamageTime = -1f;
            switchPending = true;
        }

        //掉血判定 (受伤状态只影响文字)
        float now = Time.time / 60f;
        if(unit.health < lastHealth - 0.01f){
            lastDamageTime = now;
        }
        lastHealth = unit.health;
        boolean damagedNow = lastDamageTime > 0f && now - lastDamageTime < config.damagedHoldSeconds;

        //拾取载荷: 从"没有载荷"变成"有载荷"就算一次
        boolean hasPayload = unit instanceof Payloadc pay && pay.hasPayload();
        if(hasPayload && !lastHadPayload){
            pickupPending = true;
        }
        lastHadPayload = hasPayload;

        //点击后的保持时间
        if(clickTimer > 0f){
            clickTimer = Math.max(0f, clickTimer - delta);
        }

        //攻击判定: isShooting() + 武器 reload 跳变 (刚开火时会重置为满)
        boolean fired = false;
        var mounts = unit.mounts;

        if(lastReloads.length != mounts.length){
            lastReloads = new float[mounts.length];
            for(int i = 0; i < mounts.length; i++){
                lastReloads[i] = mounts[i].reload;
            }
        }else{
            for(int i = 0; i < mounts.length; i++){
                if(mounts[i].reload > lastReloads[i] + 0.0001f){
                    fired = true;
                }
                lastReloads[i] = mounts[i].reload;
            }
        }

        if(unit.isShooting() || fired){
            attackTimer = config.attackHoldSeconds;
        }else{
            attackTimer = Math.max(0f, attackTimer - delta);
        }

        //静止计时: 位移超过阈值就清零; 攻击/点击期间也一直清零,
        //这样"待机时被点击"效果结束后会先回到默认状态, 要重新站满 idleSeconds 秒才会再次待机
        if(attackTimer > 0f || clickTimer > 0f){
            idleTime = 0f;
        }else if(hasLastPos){
            if(Mathf.dst(unit.x, unit.y, lastX, lastY) > config.idleMoveThreshold){
                idleTime = 0f;
            }else{
                idleTime += delta;
            }
        }

        lastX = unit.x;
        lastY = unit.y;
        hasLastPos = true;

        float healthRatio = unit.maxHealth <= 0f ? 1f : unit.health / unit.maxHealth;

        //优先级: 攻击 > 挖矿 > 建造 > 残血 > 点击 > 待机 > 默认
        String suffix = null;
        if(attackTimer > 0f){
            suffix = config.attackSuffix;
        }else if(unit.mining() && config.miningSuffix != null && !config.miningSuffix.isEmpty()){
            suffix = config.miningSuffix;
        }else if(unit.activelyBuilding() && config.buildingSuffix != null && !config.buildingSuffix.isEmpty()){
            suffix = config.buildingSuffix;
        }else if(config.lowHealthPercent > 0f && healthRatio * 100f <= config.lowHealthPercent){
            suffix = config.lowHealthSuffix;
        }else if(clickTimer > 0f && config.clickDuration > 0f){
            //点击贴图分两种: 从待机触发的 / 从默认触发
            suffix = clickedFromIdle ? config.clickIdleSuffix : config.clickSuffix;
        }else if(config.idleSeconds > 0f && idleTime >= config.idleSeconds){
            suffix = config.idleSuffix;
        }

        lastSuffix = suffix;

        //----- 文字状态 (优先级和张贴图不完全一样, 且新状态只影响文字) -----
        boolean idleNow = suffix != null && config.idleSuffix != null && suffix.equals(config.idleSuffix);
        boolean lowHealthNow = suffix != null && config.lowHealthSuffix != null && suffix.equals(config.lowHealthSuffix);
        boolean clickNow = clickTimer > 0f && config.clickDuration > 0f;
        boolean miningNow = unit.mining() && config.miningSuffix != null && !config.miningSuffix.isEmpty();
        boolean buildingNow = unit.activelyBuilding() && config.buildingSuffix != null && !config.buildingSuffix.isEmpty();

        if(switchPending){
            //换单位: 最高优先级, 立刻生成一次文字
            textKey = "switch";
        }else if(attackTimer > 0f){
            textKey = "attack";
        }else if(lowHealthNow){
            textKey = "lowHealth";
        }else if(damagedNow){
            textKey = "damaged";
        }else if(miningNow){
            textKey = "mining";
        }else if(buildingNow){
            textKey = "building";
        }else if(clickNow){
            textKey = clickedFromIdle ? "clickIdle" : "click";
        }else if(pickupPending && (idleNow || suffix == null)){
            textKey = "pickup";
        }else if(idleNow){
            textKey = "idle";
        }else{
            textKey = null;
        }

        //一次性文字只触发一次; 并强制顶掉上一句 (即使上一句也是 switch/pickup)
        textForceRestart = false;

        if("switch".equals(textKey)){
            switchPending = false;
            textForceRestart = true;
        }

        if("pickup".equals(textKey)){
            pickupPending = false;
            textForceRestart = true;
        }

        if(!loggedStates.contains(unit.type.name + "/" + suffix)){
            loggedStates.add(unit.type.name + "/" + suffix);
            Log.info("[portrait] 状态切换: @ -> @ (生命 @%, 静止 @s)", unit.type.name, suffix == null ? "默认" : suffix,
            Math.round(healthRatio * 100f), Math.round(idleTime * 10f) / 10f);
        }

        return suffix;
    }

    /** 文字状态 key 对应的候选句子 */
    protected static String[] textsFor(PortraitConfig c, String key){
        if(key == null) return null;

        return switch(key){
            case "switch" -> c.switchTexts;
            case "attack" -> c.attackTexts;
            case "lowHealth" -> c.lowHealthTexts;
            case "damaged" -> c.damagedTexts;
            case "mining" -> c.miningTexts;
            case "building" -> c.buildingTexts;
            case "idle" -> c.idleTexts;
            case "click" -> c.clickTexts;
            case "clickIdle" -> c.clickIdleTexts;
            case "pickup" -> c.pickupTexts;
            default -> null;
        };
    }

    /** 文字状态 key 对应的抖动幅度 */
    protected static float shakeFor(PortraitConfig c, String key){
        if(key == null) return 0f;

        return switch(key){
            case "switch" -> c.switchShake;
            case "attack" -> c.attackShake;
            case "lowHealth" -> c.lowHealthShake;
            case "damaged" -> c.damagedShake;
            case "mining" -> c.miningShake;
            case "building" -> c.buildingShake;
            case "idle" -> c.idleShake;
            case "click" -> c.clickShake;
            case "clickIdle" -> c.clickIdleShake;
            case "pickup" -> c.pickupShake;
            default -> 0f;
        };
    }

    /** 点击立绘: 只有"默认"和"待机"状态才会切换贴图, 其他状态点击无效 */
    public static void onPortraitClicked(Unit unit){
        PortraitConfig config = configFor(unit.type.name);
        if(config == null || config.clickDuration <= 0f) return;

        boolean idleNow = lastSuffix != null && config.idleSuffix != null && lastSuffix.equals(config.idleSuffix);

        if(lastSuffix != null && !idleNow){
            Log.info("[portrait] 当前状态 @ 不响应点击", lastSuffix);
            return;
        }

        clickedFromIdle = idleNow;
        clickTimer = config.clickDuration;

        Log.info("[portrait] 点击立绘: @ (@), 保持 @s", unit.type.name, idleNow ? "待机" : "默认", config.clickDuration);
    }

    public static void draw(){
        if(!loggedFirst){
            loggedFirst = true;
            Log.info("[portrait] 元素首次绘制: 开关=@, UI缩放=@, 屏幕=@x@",
            Core.settings.getBool(settingEnabled, defaultEnabled), Scl.scl(1f),
            Core.graphics.getWidth(), Core.graphics.getHeight());
        }

        if(!Core.settings.getBool(settingEnabled, defaultEnabled)){
            PortraitText.clearAll();
            return;
        }
        if(Vars.state == null || !Vars.state.isGame()){
            PortraitText.clearAll();
            return;
        }
        if(Vars.player == null || Vars.player.dead()){
            PortraitText.clearAll();
            return;
        }

        //只有正在操控单位时才显示
        Unit unit = Vars.player.unit();
        if(unit == null){
            PortraitText.clearAll();
            return;
        }

        String typeName = unit.type.name;

        PortraitConfig config = configFor(typeName);

        //没有配置的单位: 没有状态/文字, 但仍然要把过渡走完 (让旧立绘正常滑出)
        String suffix = null;
        String variant = "";

        if(config != null){
            suffix = updateState(unit, config);
            variant = variantIndex <= 0 || config.variants == null || variantIndex > config.variants.length
                ? "" : config.variants[variantIndex - 1];
        }else{
            if(unit.id != stateUnitId){
                stateUnitId = unit.id;
                switchPending = false;
                pickupPending = false;
                clickTimer = 0f;
            }
            textKey = null;
            textForceRestart = false;
        }

        //换单位或换变体都走同一套"出场 -> 换图 -> 入场"; 状态变化不参与过渡
        boolean changed = displayedType != null && (!displayedType.equals(typeName) || !displayedVariant.equals(variant));

        if(changed && phase != PHASE_OUT){
            phase = PHASE_OUT;
            transition = 0f;
            fadingRegion = null;
        }

        if(phase == PHASE_OUT){
            transition = Math.min(1f, transition + Time.delta / 60f / Math.max(0.01f, exitDuration));

            if(transition >= 1f){
                displayedType = typeName;
                displayedVariant = variant;
                displayedRegion = config == null ? null : regionFor(typeName, variant, suffix);
                phase = PHASE_IN;
                transition = 0f;
            }
        }else{
            if(phase == PHASE_IN){
                transition = Math.min(1f, transition + Time.delta / 60f / Math.max(0.01f, enterDuration));
                if(transition >= 1f) phase = PHASE_IDLE;
            }

            displayedType = typeName;
            displayedVariant = variant;

            //状态切换 (贴图变了): 记下旧图, 用来叠加淡出; 换单位的过渡阶段不叠
            TextureRegion fresh = config == null ? null : regionFor(typeName, variant, suffix);
            if(fresh != displayedRegion){
                if(displayedRegion != null && phase != PHASE_OUT && Core.settings.getBool(settingCrossfade, true)){
                    fadingRegion = displayedRegion;
                    fadeTime = 0f;
                }
                displayedRegion = fresh;
            }
        }

        TextureRegion region = displayedRegion;
        int opacity = Core.settings.getInt(settingOpacity, defaultOpacity);

        //没有贴图 / 透明度为 0: 不画立绘, 同时把文字收起来 (否则会停在原地不动)
        if(region == null || opacity <= 0){
            fadingRegion = null;
            PortraitText.clearAll();
            return;
        }

        float size = Scl.scl(Core.settings.getInt(settingSize, (int)portraitSize));
        float pad = Scl.scl(margin);

        //按原图比例缩放到 size x size 的框内, 左下角对齐
        float scale = size / Math.max(region.width, region.height);
        float width = region.width * scale, height = region.height * scale;

        //有对话框时隐身, 对话框全部结束后再淡入
        float dialogTarget = MomijiDialog.visible() ? 1f : 0f;
        float fadeStep = Time.delta / 60f / Math.max(0.01f, dialogFadeDuration);
        dialogFade = dialogTarget > dialogFade
            ? Math.min(dialogTarget, dialogFade + fadeStep)
            : Math.max(dialogTarget, dialogFade - fadeStep);

        if(dialogFade >= 0.999f){
            dialogFade = 1f;
            fadingRegion = null;
            PortraitText.clearAll();

            //隐藏时不要响应双击判定
            boundsWidth = 0f;
            boundsHeight = 0f;
            return;
        }

        //剩下的可见度 (0 = 完全显示, 1 = 完全隐藏)
        float hidden = dialogFade;
        float visAlpha = opacity / 100f * (1f - hidden);
        float shiftY = -height * hidden;

        //常驻浮动
        float ox = Mathf.sin(Time.globalTime, 100f, floatMagnitude * 0.25f);
        float oy = Mathf.cos(Time.globalTime + 5f, 50f, floatMagnitude);

        //入场: 右上角从屏幕左下角冒出来, 滑到左下角对齐; 由快到慢, 无回弹
        float enter = phase == PHASE_IN ? Interp.pow3Out.apply(transition) : 1f;
        //出场: 竖直向下加速滑出; 由慢到快, 无回弹
        float exit = phase == PHASE_OUT ? Interp.pow3In.apply(transition) : 0f;

        float drawX = pad + width / 2f + ox - width * (1f - enter);
        float drawY = pad + height / 2f + oy - height * (1f - enter) - height * exit;

        Draw.color(1f, 1f, 1f, visAlpha);
        Draw.rect(region, drawX, drawY + shiftY, width, height);

        //旧贴图叠在上层, 从不透明淡到透明 (由快到慢), 露出下面的新贴图
        if(fadingRegion != null){
            fadeTime += Time.delta / 60f;

            float k = Math.min(1f, fadeTime / Math.max(0.01f, crossfadeDuration));
            float fadeAlpha = 1f - Interp.pow3Out.apply(k);

            if(fadeAlpha <= 0.002f || k >= 1f){
                fadingRegion = null;
            }else{
                float oldScale = size / Math.max(fadingRegion.width, fadingRegion.height);
                float oldWidth = fadingRegion.width * oldScale, oldHeight = fadingRegion.height * oldScale;

                Draw.color(1f, 1f, 1f, visAlpha * fadeAlpha);
                Draw.rect(fadingRegion,
                pad + oldWidth / 2f + ox - oldWidth * (1f - enter),
                pad + oldHeight / 2f + oy - oldHeight * (1f - enter) - oldHeight * exit + shiftY,
                oldWidth, oldHeight);
            }
        }

        Draw.reset();

        //记录屏幕矩形, 供双击判定
        boundsX = drawX - width / 2f;
        boundsY = drawY + shiftY - height / 2f;
        boundsWidth = width;
        boundsHeight = height;

        //立绘上方的状态文字
        PortraitText.update(textKey, textsFor(config, textKey), shakeFor(config, textKey),
        Time.delta / 60f, drawX, drawY + shiftY + height / 2f, width, textForceRestart);

        textForceRestart = false;
    }
}
