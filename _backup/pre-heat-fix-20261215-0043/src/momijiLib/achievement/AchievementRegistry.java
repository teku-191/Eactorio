package momijiLib.achievement;

import arc.Core;
import arc.Events;
import arc.files.Fi;
import arc.graphics.Pixmap;
import arc.graphics.Texture.TextureFilter;
import arc.graphics.g2d.PixmapPacker;
import arc.graphics.g2d.TextureAtlas;
import arc.graphics.g2d.TextureRegion;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Time;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.game.EventType.*;
import mindustry.game.Team;
import mindustry.mod.Mods.LoadedMod;
import mindustry.world.Block;
import momijiLib.LibLoad;
import momijiLib.ui.AchievementToast;

import static mindustry.Vars.*;

/**
 * 成就注册表: 读 {@code achievements.json}, 把计数器挂到事件/轮询上, 判定并解锁.
 *
 * <p>加载时机: {@code ClientLoadEvent} (内容与数据补丁都已就绪, UI 也已存在).
 * 计数器与成就是数据驱动的; 这里只负责解析、调度、持久化和解锁通知.</p>
 */
public final class AchievementRegistry{

    /** 模组根目录下的配置文件. */
    public static final String FILE = "achievements.json";
    private static final String UNLOCKED_KEY = "mj-ach-unlocked";
    private static final String PINNED_KEY = "mj-ach-pinned";

    private static final Seq<AchievementDef> achievements = new Seq<>();
    private static final ObjectMap<String, AchievementCounter> counters = new ObjectMap<>();
    private static final ObjectMap<String, Seq<AchievementCounter>> byEvent = new ObjectMap<>();
    private static final Seq<AchievementCounter> pollCounters = new Seq<>();
    private static final Seq<AchievementCounter> triggerCounters = new Seq<>();
    private static final Seq<AchievementCounter> startupCounters = new Seq<>();
    private static final ObjectMap<String, Seq<SequenceStep>> sequenceByEvent = new ObjectMap<>();
    private static final Seq<SequenceStep> sequenceTriggers = new Seq<>();
    /**
     * 是否允许计算成就: 只有单机; 任何多人会话（主机或客户端）和 headless 服务器都不触发.
     */
    public static boolean canUse(){
        return !Vars.headless && (Vars.net == null || !Vars.net.active()) && !AntiCheat.locked();
    }

    private static final ObjectSet<String> unlocked = new ObjectSet<>();
    private static final ObjectSet<String> pinned = new ObjectSet<>();
    private static final ObjectSet<String> warnedComposite = new ObjectSet<>();
    private static final AchievementContext empty = new AchievementContext();

    private static class SequenceStep{
        final AchievementDef def;
        final int index;
        final String on;
        final AchievementCondition where;
        final @Nullable String triggerName;

        SequenceStep(AchievementDef def, int index, String on, AchievementCondition where, @Nullable String triggerName){
            this.def = def;
            this.index = index;
            this.on = on;
            this.where = where;
            this.triggerName = triggerName;
        }
    }

    /** 成就图标专用图集; 不进入原版 Core.atlas. */
    private static @Nullable arc.graphics.g2d.TextureAtlas iconAtlas;
    /** 独立图标目录(相对模组根目录; 源码里在 assets/achievement-icons). */
    public static final String ICON_DIR = "achievement-icons";

    /** 内建的作弊者成就; 不来自 achievements.json. */
    private static @Nullable AchievementDef cheater;

    private static boolean loaded;
    private static float flushTimer;
    private static boolean consoleWasOpen;
    /** Trigger 类计数器可能同一帧命中多次; 只标脏, 由 updatePoll 每帧统一 checkAll 一次. */
    private static boolean checkPending;

    /** 当前正在解析的 JSON 来源. */
    private static String loadingPrefix = "";
    private static @Nullable String loadingSourceName;
    private static @Nullable String loadingSourceModName;

    private static final ObjectSet<String> KNOWN_EVENTS = ObjectSet.with(
        "unit_destroy", "bullet_destroy_unit", "bullet_destroy_building",
        "block_build", "block_destroy", "unit_create", "unit_control",
        "pickup", "payload_drop", "unit_drown",
        "sector_launch", "sector_launch_loadout", "schematic_create",
        "generator_pressure_explode", "turn", "win", "research",
        "sector_capture", "launch_item", "wave", "unlock",
        "player_join", "chat", "pre_connect", "map_make", "map_publish",
        "poll", "startup", "trigger"
    );

    private static final ObjectSet<String> KNOWN_MODES = ObjectSet.with(
        "count", "boolean", "distinct", "max", "sum"
    );

    private static final ObjectSet<String> KNOWN_SCOPES = ObjectSet.with(
        "lifetime", "campaign", "session", "map", "currentMap"
    );

    private static final ObjectSet<String> DISTINCT_FIELDS = ObjectSet.with(
        "block.name", "block.category", "unit.type.name",
        "content.name", "item.name", "sector.id"
    );

    private static final ObjectSet<String> NUMERIC_FIELDS = ObjectSet.with(
        "amount", "wave", "playerCount", "buildingsBuilt", "buildingsDestroyed",
        "productionTotal", "itemsTotal", "unitCount", "sectorCount", "coreItemsTotal"
    );
    /** achievements.json 里的全局默认音效; 可为 null. */
    private static @Nullable String defaultSound;
    private static @Nullable String defaultHiddenSound;

    /** JSON 里的普通成就默认音效. */
    public static @Nullable String defaultSound(){
        return defaultSound;
    }

    /** JSON 里的隐藏成就默认音效. */
    public static @Nullable String defaultHiddenSound(){
        return defaultHiddenSound;
    }

    private AchievementRegistry(){
    }

    // ------------------------------------------------------------------
    // 加载
    // ------------------------------------------------------------------

    public static void load(){
        if(loaded) return;
        loaded = true;

        // 专用服务器/无界面服务端没有成就, 也不应该加载
        if(headless){
            Log.info("[achievements] 无界面服务器, 跳过成就加载.");
            return;
        }

        LoadedMod self = mods.getMod(LibLoad.class);
        if(self == null){
            Log.warn("[achievements] 找不到模组自身, 跳过加载.");
            return;
        }

        loadIconAtlas(self);

        Events.on(DisposeEvent.class, e -> {
            if(iconAtlas != null){
                iconAtlas.dispose();
                iconAtlas = null;
            }
        });

        ObjectSet<String> saved = Core.settings.getJson(UNLOCKED_KEY, ObjectSet.class, String.class, ObjectSet::new);
        if(saved != null) unlocked.addAll(saved);

        ObjectSet<String> savedPins = Core.settings.getJson(PINNED_KEY, ObjectSet.class, String.class, ObjectSet::new);
        if(savedPins != null) pinned.addAll(savedPins);

        // 配置语义变更迁移: installMod 从"任意模组"改成了"指定模组"
        if(Core.settings.getInt("mj-ach-config-version", 0) < 1){
            if(unlocked.remove("installMod")){
                Core.settings.putJson(UNLOCKED_KEY, String.class, unlocked);
            }
            Core.settings.put("mj-ach-config-version", 1);
        }

        Fi ownFile = self.root.child(FILE);
        if(ownFile.exists()){
            loadFile(ownFile, "", null, null, true);
        }else{
            Log.warn("[achievements] 本模组缺少 @, 仅加载其它模组.", FILE);
        }

        // 其它已启用模组: 根目录 achievements.json, 其次 assets/achievements.json
        for(LoadedMod other : mods.list()){
            if(other == self || !other.enabled()) continue;

            Fi file = other.root.child(FILE);
            if(!file.exists()) file = other.root.child("assets/" + FILE);
            if(!file.exists()) continue;

            String prefix = other.name + ":";
            String display = other.meta != null && other.meta.displayName != null
                ? other.meta.displayName : other.name;

            loadFile(file, prefix, display, other.name, false);
        }

        addCheaterDef();
        AntiCheat.detect();
        AntiCheat.installConsole();

        installEvents();
        evaluateStartup();
        checkAll();

        Log.info("[achievements] 已加载 @ 条成就 / @ 个计数器.", achievements.size, counters.size);
    }

    private static void loadFile(Fi file, String prefix, @Nullable String sourceName,
                                 @Nullable String sourceModName, boolean own){
        Jval root;
        try{
            String text = file.readString("UTF-8");
            if(text.startsWith("\uFEFF")) text = text.substring(1);
            root = Jval.read(text);
        }catch(Exception e){
            Log.err("[achievements] 解析 " + file.path() + " 失败.", e);
            return;
        }

        loadingPrefix = prefix;
        loadingSourceName = sourceName;
        loadingSourceModName = sourceModName;

        try{
            if(own){
                // 顶层全局默认音效; 开发者选项里的显式选择优先于这里.
                Jval sounds = root.get("sounds");
                if(sounds != null && sounds.isObject()){
                    if(sounds.has("normal")) defaultSound = sounds.getString("normal");
                    if(sounds.has("hidden")) defaultHiddenSound = sounds.getString("hidden");
                }
                if(root.has("defaultSound")) defaultSound = root.getString("defaultSound");
                if(root.has("hiddenSound")) defaultHiddenSound = root.getString("hiddenSound");
            }

            Jval counterJson = root.get("counters");
            if(counterJson != null && counterJson.isObject()){
                for(var entry : counterJson.asObject()){
                    try{
                        parseCounter(entry.key, entry.value, null, prefix);
                    }catch(Exception e){
                        Log.err("[achievements] 计数器 '" + entry.key + "' 解析失败.", e);
                    }
                }
            }

            Jval achJson = root.get("achievements");
            if(achJson != null && achJson.isArray()){
                for(Jval a : achJson.asArray()){
                    try{
                        parseAchievement(a);
                    }catch(Exception e){
                        Log.err("[achievements] 成就解析失败: " + a, e);
                    }
                }
            }
        }finally{
            loadingPrefix = "";
            loadingSourceName = null;
            loadingSourceModName = null;
        }
    }

    private static void parseCounter(String key, Jval node){
        parseCounter(key, node, null, loadingPrefix);
    }

    private static void parseCounter(String key, Jval node, @Nullable String forcedScope, String prefix){
        String internal = prefix + key;
        String on = node.getString("on", "");
        AchievementCondition where = AchievementCondition.parse(node.get("where"));

        String mode = "count";
        String field = null;
        long window = 0;

        Jval progress = node.get("progress");
        if(progress != null){
            if(progress.isString()){
                mode = progress.asString();
            }else if(progress.isObject()){
                mode = progress.getString("mode", "count");
                if(progress.has("field")) field = progress.getString("field");
                window = progress.getLong("window", 0);
            }
        }

        String scope = forcedScope != null ? forcedScope : node.getString("scope", "lifetime");
        int interval = node.getInt("every", 120);

        if(on.isEmpty()){
            Log.warn("[achievements] 计数器 '@' 缺少 on, 不会触发.", internal);
        }else if(!KNOWN_EVENTS.contains(on)){
            Log.warn("[achievements] 计数器 '@' 使用了未知事件 on:@, 不会触发.", internal, on);
        }

        if(!KNOWN_MODES.contains(mode)){
            Log.warn("[achievements] 计数器 '@' 使用了未知 progress.mode:@, 不会累计.", internal, mode);
        }

        if(!KNOWN_SCOPES.contains(scope)){
            Log.warn("[achievements] 计数器 '@' 使用了未知 scope:@, 按临时计数器处理.", internal, scope);
        }

        if(counters.containsKey(internal)){
            Log.warn("[achievements] 计数器 key 重复: '@', 后一个会覆盖前一个.", internal);
        }

        if("distinct".equals(mode)){
            if(field == null){
                Log.warn("[achievements] 计数器 '@' 是 distinct, 但没有 field.", internal);
            }else if(!DISTINCT_FIELDS.contains(field)){
                Log.warn("[achievements] 计数器 '@' 的 distinct field '@' 未知, 永远取不到值.", internal, field);
            }
        }else if("max".equals(mode) || "sum".equals(mode)){
            if(field == null){
                Log.warn("[achievements] 计数器 '@' 是 @, 但没有 field.", internal, mode);
            }else if(!NUMERIC_FIELDS.contains(field)){
                Log.warn("[achievements] 计数器 '@' 的数值 field '@' 未知, 永远按 0 处理.", internal, field);
            }
        }else if(field != null){
            Log.warn("[achievements] 计数器 '@' 的 mode:@ 不使用 field, 已忽略 '@'.", internal, mode, field);
        }

        if(window > 0 && !"count".equals(mode)){
            Log.warn("[achievements] 计数器 '@' 的 window 只对 count 模式生效, 已忽略.", internal);
            window = 0;
        }

        AchievementCounter counter = new AchievementCounter(internal, on, where, mode, field, scope, window);
        counter.interval = interval;
        counter.blockSelector = node.has("where") ? node.get("where").get("block") : null;
        if(node.has("trigger")) counter.triggerName = node.getString("trigger");
        counter.load();

        counters.put(internal, counter);

        switch(on){
            case "poll" -> pollCounters.add(counter);
            case "trigger" -> triggerCounters.add(counter);
            case "startup" -> startupCounters.add(counter);
            default -> {
                if(!on.isEmpty()){
                    byEvent.get(on, Seq::new).add(counter);
                }
            }
        }
    }

    private static void parseAchievement(Jval node){
        String rawId = node.getString("id");
        if(rawId == null || rawId.isEmpty()){
            Log.warn("[achievements] 有成就缺少 id, 已跳过.");
            return;
        }

        String id = loadingPrefix + rawId;
        for(AchievementDef existing : achievements){
            if(existing.id.equals(id)){
                Log.warn("[achievements] 成就 id 重复: '@', 已跳过.", id);
                return;
            }
        }

        String name = node.getString("name", rawId);
        String nameKey = node.has("nameKey") ? node.getString("nameKey") : null;
        String description = node.has("description") ? node.getString("description") : null;
        String descriptionKey = node.has("descriptionKey") ? node.getString("descriptionKey") : null;
        String details = node.has("details") ? node.getString("details") : null;
        String detailsKey = node.has("detailsKey") ? node.getString("detailsKey") : null;
        String icon = node.has("icon") ? node.getString("icon") : null;
        String sound = node.has("sound") ? node.getString("sound") : null;
        boolean hidden = node.getBool("hidden", false);
        boolean sameMap = node.getBool("sameMap", false);

        int goal = 1;
        boolean allGoal = false;
        if(node.has("goal")){
            Jval g = node.get("goal");
            if(g.isString() && "all".equals(g.asString())){
                allGoal = true;
            }else{
                goal = g.asInt();
            }
        }

        Seq<String> require = null;
        if(node.has("require")){
            require = new Seq<>();
            for(Jval r : node.get("require").asArray()) require.add(r.asString());
        }

        AchievementCounter counter = null;
        Jval composite = null;
        Jval sequence = null;
        int sequenceSteps = 0;
        int sequenceWindow = 0;

        if(node.has("all") || node.has("any") || node.has("not")){
            composite = node;
        }else if(node.has("sequence")){
            sequence = node.get("sequence");
            if(!sequence.isArray() || sequence.asArray().size == 0){
                Log.warn("[achievements] 成就 '@' 的 sequence 必须是数组, 已跳过.", id);
                return;
            }
            sequenceSteps = sequence.asArray().size;
            sequenceWindow = node.getInt("sequenceWindow", 0);
        }else if(node.has("counter")){
            String ref = node.getString("counter");
            counter = counters.get(loadingPrefix + ref);
            if(counter == null) counter = counters.get(ref);
            if(counter == null){
                Log.warn("[achievements] 成就 '@' 引用了不存在的计数器 '@'.", id, node.getString("counter"));
                return;
            }
        }else if(node.has("trigger")){
            String key = loadingPrefix + "ach:" + rawId;
            counter = counters.get(key);
            if(counter == null){
                parseCounter(key, node.get("trigger"), sameMap ? "map" : null, "");
                counter = counters.get(key);
            }
            if(counter == null) return;
        }else{
            Log.warn("[achievements] 成就 '@' 既没有 counter/trigger 也没有复合条件, 已跳过.", id);
            return;
        }

        if(sameMap){
            if(counter != null && !counter.isMapScoped()){
                Log.warn("[achievements] 成就 '@' 标记 sameMap, 但计数器 '@' 不是 map/currentMap 作用域.", id, counter.key);
            }
            if(composite != null){
                validateCompositeMap(composite, id, loadingPrefix);
            }
        }

        if(counter != null && allGoal && !"distinct".equals(counter.mode)){
            Log.warn("[achievements] 成就 '@' 使用了 goal:\"all\", 但计数器不是 distinct 模式.", id);
        }
        if(counter != null && allGoal && counter.blockSelector == null){
            Log.warn("[achievements] 成就 '@' 使用了 goal:\"all\", 但 where 里没有直接的 block 选择器, 候选集为空.", id);
        }
        if(counter != null && require != null && !"distinct".equals(counter.mode)){
            Log.warn("[achievements] 成就 '@' 使用了 require, 但计数器不是 distinct 模式, 永不满足.", id);
        }

        AchievementDef def = new AchievementDef(id, rawId, loadingSourceName, loadingSourceModName, loadingPrefix,
            name, nameKey, description, descriptionKey, details, detailsKey, icon, sound, hidden,
            goal, allGoal, require, counter, composite, sequence, sequenceSteps, sequenceWindow);
        def.unlocked = unlocked.contains(id);
        achievements.add(def);

        if(sequence != null){
            parseSequence(def, sequence);
        }
    }

    private static void parseSequence(AchievementDef def, Jval array){
        int index = 0;

        for(Jval step : array.asArray()){
            String on = step.getString("on", "");
            if(on.isEmpty()){
                Log.warn("[achievements] 成就 '@' 的第 @ 步缺少 on, 已忽略.", def.id, index + 1);
                index++;
                continue;
            }

            AchievementCondition where = AchievementCondition.parse(step.get("where"));
            String triggerName = step.has("trigger") ? step.getString("trigger") : null;

            SequenceStep sequenceStep = new SequenceStep(def, index, on, where, triggerName);

            if("trigger".equals(on)){
                if(triggerName == null){
                    Log.warn("[achievements] 成就 '@' 的第 @ 步 on:trigger 缺少 trigger 名称, 已忽略.", def.id, index + 1);
                }else{
                    sequenceTriggers.add(sequenceStep);
                }
            }else if("poll".equals(on) || "startup".equals(on)){
                Log.warn("[achievements] 成就 '@' 的 sequence 暂不支持 on:@, 已忽略该步.", def.id, on);
            }else{
                sequenceByEvent.get(on, Seq::new).add(sequenceStep);
            }

            index++;
        }
    }

    // ------------------------------------------------------------------
    // 事件桥
    // ------------------------------------------------------------------

    private static void installEvents(){
        Events.on(UnitDestroyEvent.class, e -> {
            // 导弹/弹药类单位不是真正的敌人单位, 不计入击杀
            if(e.unit == null || e.unit.isMissile()) return;

            AchievementContext ctx = new AchievementContext();
            ctx.unit = e.unit;
            ctx.team = e.unit.team;
            dispatch("unit_destroy", ctx);
        });

        Events.on(UnitBulletDestroyEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.unit = e.unit;
            ctx.bullet = e.bullet;
            ctx.team = e.bullet == null ? null : e.bullet.team;
            dispatch("bullet_destroy_unit", ctx);
        });

        Events.on(BuildingBulletDestroyEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.building = e.build;
            ctx.block = e.build == null ? null : e.build.block;
            ctx.team = e.build == null ? null : e.build.team;
            ctx.bullet = e.bullet;
            dispatch("bullet_destroy_building", ctx);
        });

        Events.on(BlockBuildEndEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.tile = e.tile;
            ctx.block = e.tile.block();
            ctx.building = e.tile.build;
            ctx.team = e.team;
            ctx.unit = e.unit;
            ctx.breaking = e.breaking;
            dispatch("block_build", ctx);
        });

        Events.on(BlockDestroyEvent.class, e -> {
            // 废墟阵营不是“敌方建筑”; 否则核心毁灭后的连锁爆炸会误算成敌方方块
            if(e.tile == null || e.tile.team() == Team.derelict) return;

            AchievementContext ctx = new AchievementContext();
            ctx.tile = e.tile;
            ctx.block = e.tile.block();
            ctx.team = e.tile.team();
            dispatch("block_destroy", ctx);
        });

        Events.on(UnitCreateEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.unit = e.unit;
            ctx.team = e.unit.team;
            dispatch("unit_create", ctx);
        });

        Events.on(UnitControlEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.unit = e.unit;
            ctx.player = e.player;
            if(e.unit instanceof mindustry.gen.BlockUnitc blockUnit){
                ctx.controlledBlock = blockUnit.tile();
            }
            dispatch("unit_control", ctx);
        });

        Events.on(PickupEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.carrier = e.carrier;
            ctx.unit = e.unit;
            dispatch("pickup", ctx);
        });

        Events.on(PayloadDropEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.carrier = e.carrier;
            ctx.unit = e.unit;
            dispatch("payload_drop", ctx);
        });

        Events.on(UnitDrownEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.unit = e.unit;
            ctx.team = e.unit.team;
            dispatch("unit_drown", ctx);
        });

        Events.on(SectorLaunchEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.sector = e.sector;
            ctx.planet = e.sector.planet;
            dispatch("sector_launch", ctx);
        });

        Events.on(SectorLaunchLoadoutEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.sector = e.sector;
            ctx.planet = e.sector.planet;
            ctx.loadout = e.loadout;
            dispatch("sector_launch_loadout", ctx);
        });

        Events.on(SchematicCreateEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            dispatch("schematic_create", ctx);
        });

        Events.on(GeneratorPressureExplodeEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.building = e.build;
            ctx.block = e.build == null ? null : e.build.block;
            ctx.team = e.build == null ? null : e.build.team;
            dispatch("generator_pressure_explode", ctx);
        });

        Events.on(TurnEvent.class, e -> dispatch("turn", new AchievementContext()));
        Events.on(WinEvent.class, e -> dispatch("win", new AchievementContext()));

        Events.on(ResearchEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.content = e.content;
            dispatch("research", ctx);
        });

        Events.on(SectorCaptureEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.sector = e.sector;
            ctx.planet = e.sector.planet;
            dispatch("sector_capture", ctx);
        });

        Events.on(LaunchItemEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.stack = e.stack;
            dispatch("launch_item", ctx);
        });

        Events.on(WaveEvent.class, e -> dispatch("wave", new AchievementContext()));

        Events.on(UnlockEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.content = e.content;
            dispatch("unlock", ctx);
        });

        Events.on(PlayerJoin.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.player = e.player;
            ctx.server = net.server();
            dispatch("player_join", ctx);
        });

        Events.on(ClientChatEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.message = e.message;
            dispatch("chat", ctx);
        });

        Events.on(ClientPreConnectEvent.class, e -> {
            AchievementContext ctx = new AchievementContext();
            ctx.host = e.host == null ? null : e.host.address;
            dispatch("pre_connect", ctx);
        });

        Events.on(MapMakeEvent.class, e -> dispatch("map_make", new AchievementContext()));
        Events.on(MapPublishEvent.class, e -> dispatch("map_publish", new AchievementContext()));

        Events.on(WorldLoadEvent.class, e -> {
            flushCounters();
            resetMapCounters();
            resetSequences();
            AntiCheat.detect();
            evaluateStartup();
        });
        Events.on(ResetEvent.class, e -> {
            flushCounters();
            resetMapCounters();
            resetSequences();
            AntiCheat.detect();
        });

        Events.on(DisposeEvent.class, e -> {
            flushCounters();
            AchievementSound.dispose();
            AchievementToast.clear();
        });

        Events.run(Trigger.update, AchievementRegistry::updatePoll);
        // 移动端控制台由 toggleMobile() 打开, 不 fire Trigger.openConsole;
        // 用 draw 事件检测可见性上升沿, 桌面/移动端都能触发.
        Events.run(Trigger.draw, AchievementRegistry::trackConsole);

        for(AchievementCounter counter : triggerCounters){
            if(counter.on.equals("trigger")){
                installTrigger(counter);
            }
        }

        for(SequenceStep step : sequenceTriggers){
            installSequenceTrigger(step);
        }
    }

    private static void installSequenceTrigger(SequenceStep step){
        String name = step.triggerName;
        if(name == null) return;

        Trigger trigger;
        try{
            trigger = Trigger.valueOf(name);
        }catch(Exception e){
            Log.warn("[achievements] 序列成就 '@' 使用了未知的 Trigger '@'.", step.def.id, name);
            return;
        }

        Events.run(trigger, () -> {
            if(!canUse()) return;

            AchievementContext ctx = new AchievementContext();
            ctx.triggerName = name;
            if(step.where.test(ctx)){
                advanceSequence(step);
            }
        });
    }

    private static void installTrigger(AchievementCounter counter){
        String name = counter.triggerName;
        if(name == null){
            Log.warn("[achievements] 计数器 '@' 缺少 trigger 名称, 已跳过.", counter.key);
            return;
        }

        Trigger trigger;
        try{
            trigger = Trigger.valueOf(name);
        }catch(Exception e){
            Log.warn("[achievements] 未知的原版 Trigger '@'.", name);
            return;
        }

        // ItemTurret 在把弹药加进去之前就 fire 了 flameAmmo; 延后一帧才能读到炮塔当前弹药.
        if("flameAmmo".equals(name)){
            Events.run(trigger, () -> {
                if(!canUse()) return;

                Core.app.post(() -> {
                    if(!canUse()) return;

                    AchievementContext ctx = new AchievementContext();
                    ctx.triggerName = name;
                    if(counter.where.test(ctx)){
                        counter.add(ctx);
                        checkPending = true;
                    }
                });
            });
            return;
        }

        Events.run(trigger, () -> {
            if(!canUse()) return;

            AchievementContext ctx = new AchievementContext();
            ctx.triggerName = name;
            if(counter.where.test(ctx)){
                counter.add(ctx);
                checkPending = true;
            }
        });
    }

    // ------------------------------------------------------------------
    // 调度
    // ------------------------------------------------------------------

    private static void dispatch(String event, AchievementContext ctx){
        if(!canUse()) return;

        Seq<AchievementCounter> list = byEvent.get(event);
        boolean changed = false;

        if(list != null){
            for(AchievementCounter counter : list){
                if(counter.where.test(ctx)){
                    counter.add(ctx);
                    changed = true;
                }
            }
        }

        if(changed) checkAll();

        Seq<SequenceStep> steps = sequenceByEvent.get(event);
        if(steps != null){
            for(SequenceStep step : steps){
                if(step.where.test(ctx)){
                    advanceSequence(step);
                }
            }
        }

        // 这些事件可能让 startup 条件（科技解锁/扇区占领）从 false 变 true
        if("unlock".equals(event) || "research".equals(event) || "sector_capture".equals(event)){
            evaluateStartup();
        }
    }

    private static void advanceSequence(SequenceStep step){
        if(!canUse()) return;

        AchievementDef def = step.def;
        if(def.unlocked || def.sequence == null) return;
        if(step.index != def.sequenceStage) return;

        // 相邻两步超时, 回到第一步
        if(def.sequenceStage > 0 && def.sequenceWindow > 0 && Time.time - def.sequenceStageTime > def.sequenceWindow){
            def.sequenceStage = 0;
            def.sequenceStageTime = 0f;
            return;
        }

        if(step.index >= def.sequenceSteps - 1){
            unlock(def);
            checkAll();
        }else{
            def.sequenceStage = step.index + 1;
            def.sequenceStageTime = Time.time;
        }
    }

    private static void updatePoll(){
        if(!loaded || !canUse()) return;

        // 计数器按秒批量落盘
        flushTimer += Time.delta;
        if(flushTimer >= 60f){
            flushTimer = 0f;
            flushCounters();
        }

        boolean changed = false;
        for(AchievementCounter counter : pollCounters){
            counter.timer += Time.delta;
            if(counter.timer >= counter.interval){
                counter.timer = 0f;
                if(counter.where.test(empty)){
                    counter.add(empty);
                    changed = true;
                }
            }
        }
        //Trigger 计数器只标脏, 这里统一评估一次(解锁最多延后一帧)
        if(changed || checkPending){
            checkPending = false;
            checkAll();
        }
    }

    private static void flushCounters(){
        for(AchievementCounter counter : counters.values()){
            counter.flush();
        }
    }

    /** 控制台可见性上升沿; 不依赖游戏逻辑是否暂停. */
    private static void trackConsole(){
        if(!loaded) return;

        boolean open = Vars.ui != null && Vars.ui.consolefrag != null
            && (Vars.ui.consolefrag.shown() || Vars.ui.consolefrag.open());

        if(open && !consoleWasOpen && canUse()){
            AchievementDef def = findDef("openConsole");
            if(def != null && !def.unlocked){
                unlock(def);
            }
        }
        consoleWasOpen = open;
    }

    private static void evaluateStartup(){
        if(!loaded || !canUse()) return;

        for(AchievementCounter counter : startupCounters){
            if(counter.where.test(empty)){
                counter.add(empty);
            }
        }
        checkAll();
    }

    // ------------------------------------------------------------------
    // 解锁
    // ------------------------------------------------------------------

    private static void checkAll(){
        if(!canUse()) return;

        // 复合成就可能依赖"刚解锁的成就", 所以循环到没有新解锁为止
        boolean changed;
        do{
            changed = false;

            for(AchievementDef def : achievements){
                if(def.unlocked) continue;
                if(def.sequence != null) continue;

                if(def.composite != null){
                    if(evalComposite(def, def.composite)){
                        unlock(def);
                        changed = true;
                    }
                    continue;
                }

                if(def.counter == null) continue;

                boolean done;
                if(def.allGoal){
                    done = allCandidatesDone(def);
                }else if(def.require != null && def.require.size > 0){
                    done = containsAll(def.counter.distinct, def.require);
                }else{
                    done = def.counter.reached(def.goal);
                }

                if(done){
                    unlock(def);
                    changed = true;
                }
            }
        }while(changed);
    }

    /** 成就级复合条件: all / any / not, 叶子是 counter 或 achievement. */
    private static boolean evalComposite(AchievementDef def, Jval node){
        if(node.has("all")){
            for(Jval child : node.get("all").asArray()){
                if(!evalComposite(def, child)) return false;
            }
            return true;
        }

        if(node.has("any")){
            for(Jval child : node.get("any").asArray()){
                if(evalComposite(def, child)) return true;
            }
            return false;
        }

        if(node.has("not")){
            return !evalComposite(def, node.get("not"));
        }

        if(node.has("counter")){
            String name = node.getString("counter");
            AchievementCounter counter = counters.get(def.counterPrefix + name);
            if(counter == null) counter = counters.get(name);
            if(counter == null){
                warnComposite(node);
                return false;
            }

            if(node.has("require")){
                for(Jval req : node.get("require").asArray()){
                    if(!counter.distinct.contains(req.asString())) return false;
                }
                return true;
            }

            return counter.reached(node.getInt("goal", 1));
        }

        if(node.has("achievement")){
            AchievementDef target = findDef(def.counterPrefix + node.getString("achievement"));
            if(target == null) target = findDef(node.getString("achievement"));
            if(target != null) return target.unlocked;
            warnComposite(node);
            return false;
        }

        warnComposite(node);
        return false;
    }

    private static @Nullable AchievementDef findDef(String id){
        for(AchievementDef def : achievements){
            if(def.id.equals(id)) return def;
        }
        return null;
    }

    private static void validateCompositeMap(Jval node, String achievementId, String prefix){
        if(node.has("all")){
            for(Jval child : node.get("all").asArray()) validateCompositeMap(child, achievementId, prefix);
        }else if(node.has("any")){
            for(Jval child : node.get("any").asArray()) validateCompositeMap(child, achievementId, prefix);
        }else if(node.has("not")){
            validateCompositeMap(node.get("not"), achievementId, prefix);
        }else if(node.has("counter")){
            String name = node.getString("counter");
            AchievementCounter counter = counters.get(prefix + name);
            if(counter == null) counter = counters.get(name);
            if(counter != null && !counter.isMapScoped()){
                Log.warn("[achievements] 复合成就 '@' 标记 sameMap, 但计数器 '@' 不是 map/currentMap 作用域.", achievementId, counter.key);
            }
        }
    }

    private static void warnComposite(Jval node){
        if(warnedComposite.add(node.toString())){
            Log.warn("[achievements] 复合条件里有未知/无效的叶子: @", node.toString());
        }
    }

    /** UI 用: all/any 的满足个数; not 或其它返回 null. */
    public static @Nullable int[] compositeProgress(AchievementDef def){
        Jval node = def.composite;
        if(node == null) return null;

        if(node.has("all") || node.has("any")){
            Jval array = node.get(node.has("all") ? "all" : "any");
            int done = 0;
            for(Jval child : array.asArray()){
                if(evalComposite(def, child)) done++;
            }
            return new int[]{done, array.asArray().size};
        }

        return null;
    }

    private static boolean allCandidatesDone(AchievementDef def){
        if(def.counter == null) return false;

        ensureCandidates(def);

        if(def.candidates == null || def.candidates.isEmpty()) return false;

        for(String name : def.candidates){
            if(!def.counter.distinct.contains(name)) return false;
        }
        return true;
    }

    private static void ensureCandidates(AchievementDef def){
        if(def.candidates != null) return;

        def.candidates = new Seq<>();

        if(def.counter == null) return;

        Jval selector = def.counter.blockSelector;
        if(selector != null){
            for(Block block : content.blocks()){
                if(AchievementCondition.matchesBlock(block, selector)){
                    def.candidates.add(block.name);
                }
            }
        }

        Log.info("[achievements] '@' 的候选集已快照: @ 个方块.", def.id, def.candidates.size);
    }

    /** 列表 UI 用: 某个 goal:"all" 成就的候选总数. */
    public static int candidateCount(AchievementDef def){
        ensureCandidates(def);
        return def.candidates == null ? 0 : def.candidates.size;
    }

    /** 列表 UI 用: 成就前面的贴图; 没有就返回 null (不展示). */
    public static @Nullable TextureRegion icon(AchievementDef def){
        // 显式 icon 字段优先: 允许玩家直接指定图集区域名
        if(def.icon != null && !def.icon.isEmpty()){
            if(iconAtlas != null && iconAtlas.has(def.icon)) return iconAtlas.find(def.icon);
            if(Core.atlas.has(def.icon)) return Core.atlas.find(def.icon);

            String own = def.sourceModName;
            if(own != null && Core.atlas.has(own + "-" + def.icon)){
                return Core.atlas.find(own + "-" + def.icon);
            }
        }

        LoadedMod mod = mods.getMod(LibLoad.class);
        String prefix = def.sourceModName != null ? def.sourceModName
            : (mod == null ? null : mod.name);

        String[] names = {
            "achievements-" + def.name,
            prefix == null ? null : prefix + "-achievements-" + def.name,
            "achievements-" + def.jsonId,
            prefix == null ? null : prefix + "-achievements-" + def.jsonId
        };

        // 优先查独立图集, 这样不会占用原版 UI 图集
        if(iconAtlas != null){
            for(String name : names){
                if(name != null && iconAtlas.has(name)){
                    return iconAtlas.find(name);
                }
            }
        }

        // 兼容旧位置(sprites / sprites-override)
        for(String name : names){
            if(name != null && Core.atlas.has(name)){
                return Core.atlas.find(name);
            }
        }

        return null;
    }

    /** 把模组根目录 assets/achievement-icons/*.png 打进一张独立图集. */
    private static void loadIconAtlas(LoadedMod mod){
        if(iconAtlas != null) return;

        Fi dir = mod.root.child(ICON_DIR);
        // 打包后 assets/ 的内容会被摊到模组根目录; 兼容直接以源码目录运行的开发环境
        if(!dir.exists()) dir = mod.root.child("assets/" + ICON_DIR);
        if(!dir.exists()) return;

        Seq<Fi> files = dir.findAll(f -> f.extension().equalsIgnoreCase("png"));
        if(files.isEmpty()) return;

        try{
            PixmapPacker packer = new PixmapPacker(2048, 2048, 2, true);

            for(Fi file : files){
                Pixmap pixmap = new Pixmap(file.readBytes());
                packer.pack(file.nameWithoutExtension(), pixmap);
                pixmap.dispose();
            }

            iconAtlas = packer.generateTextureAtlas(TextureFilter.linear, TextureFilter.linear, false);
            packer.forceDispose();

            Log.info("[achievements] 独立图标图集已加载: @ 张图.", files.size);
        }catch(Throwable t){
            Log.err("[achievements] 独立图标图集加载失败, 回退到原版图集.", t);
        }
    }

    private static boolean containsAll(ObjectSet<String> set, Seq<String> values){
        for(String value : values){
            if(!set.contains(value)) return false;
        }
        return true;
    }

    private static void unlock(AchievementDef def){
        if(!canUse()) return;

        def.unlocked = true;
        unlocked.add(def.id);
        Core.settings.putJson(UNLOCKED_KEY, String.class, unlocked);

        String name = def.displayName();
        Log.info("[achievements] 解锁: @ (@)", name, def.id);

        Events.fire(new UnlockedEvent(def));

        if(ui != null){
            AchievementToast.show(def);
        }
    }

    // ------------------------------------------------------------------
    // 对外接口
    // ------------------------------------------------------------------

    public static Seq<AchievementDef> all(){
        // 作弊者成就在“文件已全部删除”后不再展示
        if(cheater == null || AntiCheat.active()) return achievements;

        Seq<AchievementDef> out = achievements.copy();
        out.remove(cheater, true);
        return out;
    }

    public static boolean isUnlocked(String id){
        return unlocked.contains(id);
    }

    public static boolean isPinned(String id){
        if(AntiCheat.isCheater(id) && AntiCheat.active()) return true;
        return pinned.contains(id);
    }

    public static void togglePinned(AchievementDef def){
        // 作弊者成就强制置顶, 不允许取消
        if(AntiCheat.isCheater(def.id) && AntiCheat.active()) return;

        if(!pinned.remove(def.id)){
            pinned.add(def.id);
        }
        Core.settings.putJson(PINNED_KEY, String.class, pinned);
    }

    /** 换图/重开时把序列成就退回第一步. */
    public static void resetSequences(){
        for(AchievementDef def : achievements){
            if(def.sequence != null){
                def.sequenceStage = 0;
                def.sequenceStageTime = 0f;
            }
        }
    }

    /** 换图/重开时清空 map/currentMap 作用域的计数器. */
    public static void resetMapCounters(){
        for(AchievementCounter counter : counters.values()){
            if(counter.isMapScoped()){
                counter.resetMemory();
            }
        }
    }

    /** 清空所有 campaign 作用域的进度（不解锁状态）. */
    public static void resetCampaign(){
        for(AchievementCounter counter : counters.values()){
            if("campaign".equals(counter.scope)){
                counter.clearStorage();
            }
        }
        Log.info("[achievements] 已重置战役进度.");
    }

    /** 彻底重置：解锁状态、所有计数器、所有持久化键. */
    public static void resetAll(){
        boolean keepCheater = AntiCheat.active() && cheater != null;

        unlocked.clear();
        Core.settings.remove(UNLOCKED_KEY);

        for(AchievementDef def : achievements){
            def.unlocked = false;
            def.candidates = null;
            def.sequenceStage = 0;
            def.sequenceStageTime = 0f;
        }

        for(AchievementCounter counter : counters.values()){
            counter.reset();
        }

        if(keepCheater){
            cheater.unlocked = true;
            unlocked.add(cheater.id);
            Core.settings.putJson(UNLOCKED_KEY, String.class, unlocked);
        }

        AchievementToast.clear();
        Log.info("[achievements] 已重置全部成就进度.");
    }

    private static void addCheaterDef(){
        cheater = new AchievementDef(
            AntiCheat.CHEATER_ID,
            AntiCheat.CHEATER_ID,
            null,
            null,
            "",
            "可悲的作弊者",
            "mj.achievement.cheater",
            "你被检测到使用了作弊模组。",
            "mj.achievement.cheater.description",
            "这枚成就不会被清除。",
            "mj.achievement.cheater.details",
            "achievements-pitiful-cheater",
            null,
            false,
            1,
            false,
            null,
            null,
            null,
            null,
            0,
            0
        );
        cheater.unlocked = unlocked.contains(cheater.id);
        achievements.add(cheater);
    }

    static void forceCheaterIfPresent(){
        if(cheater == null || cheater.unlocked) return;

        cheater.unlocked = true;
        unlocked.add(cheater.id);
        Core.settings.putJson(UNLOCKED_KEY, String.class, unlocked);

        Events.fire(new UnlockedEvent(cheater));
        if(ui != null){
            AchievementToast.show(cheater);
        }
    }

    static void removeCheaterIfPresent(){
        if(cheater == null) return;

        cheater.unlocked = false;
        if(unlocked.remove(cheater.id)){
            Core.settings.putJson(UNLOCKED_KEY, String.class, unlocked);
        }
        pinned.remove(cheater.id);
    }

    static boolean isCheaterUnlocked(){
        return cheater != null && cheater.unlocked;
    }

    /** 成就解锁事件, 供其它模组/UI 监听. */
    public static class UnlockedEvent{
        public final AchievementDef def;

        public UnlockedEvent(AchievementDef def){
            this.def = def;
        }
    }
}
