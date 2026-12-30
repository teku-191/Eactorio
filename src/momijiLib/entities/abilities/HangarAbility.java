/* 作者: teku191, deepseek-flash */
package momijiLib.entities.abilities;

import arc.Core;
import arc.Events;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.TextureRegion;
import arc.math.Angles;
import arc.math.Mathf;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Strings;
import arc.util.Time;
import mindustry.Vars;
import mindustry.entities.Units;
import mindustry.entities.abilities.Ability;
import mindustry.game.EventType.UnitCreateEvent;
import mindustry.game.Team;
import mindustry.gen.Call;
import mindustry.gen.Groups;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.graphics.Drawf;
import mindustry.graphics.Layer;
import mindustry.type.Item;
import mindustry.type.UnitType;
import mindustry.world.Tile;
import momijiLib.ai.HangarAI;
import momijiLib.io.HangarSaveManager;

import java.io.*;

/**
 * 舰载机库.
 *
 * <p>挂在父单位身上, 负责: 生产舰载机 -> 存进槽位 -> 按模式释放/回库;
 * 回库时缓存舰载机数据并用 {@link Call#unitDespawn(Unit)} 移除实体.
 * 这条移除路径不会触发死亡事件, 视觉与货运/装配无人机失去父建筑时一致.</p>
 *
 * <p>一个父单位可以挂多个本能力. HUD 会按能力分行显示, 各自独立控制.</p>
 */
public class HangarAbility extends Ability{

    // ==================== 可配置 ====================

    /** 舰载机类型. Java 里直接赋值; JSON 里用 aircraftTypeName 延迟解析, 避免文件解析顺序问题. */
    public @Nullable UnitType aircraftType;

    /** JSON 用: 舰载机类型名, 可以写本地名 (hangar-fighter) 或完整内容名. 在 init() 里解析. */
    public @Nullable String aircraftTypeName;

    /** 机库容量. 超过 63 时客户端显示会截断, 不建议. */
    public int capacity = 4;

    /** 单架建造时间 (tick), 会乘以 state.rules.unitBuildSpeed. */
    public float buildTime = 60f * 12f;

    /** 释放间隔 (tick). 一次只放一架. */
    public float releaseInterval = 60f * 1.5f;

    /** 自动判断/攻击模式探测敌人的半径. */
    public float engageRange = 60f * 8f;

    /** 判定"已经到达机库"的距离. */
    public float dockRange = 16f;

    /** 跟随模式保持的距离. */
    public float followDistance = 60f * 3f;

    /**
     * 攻击时希望保持的距离 (tick 无关, 世界单位). <=0 表示不后撤, 直接贴脸/进入射程.
     * 会被 clamp 到 unit.type.range 以内, 保证后撤时仍在武器射程内.
     */
    public float attackDodgeDistance = 0f;

    /**
     * 舰载机距母舰的最大攻击半径. <=0 表示不限制.
     * 超过后返回母舰, 直到进入 maxAttackRadius * 0.75 的范围内.
     */
    public float maxAttackRadius = 0f;

    /** 是否维修库存里的受损舰载机. */
    public boolean autoRepair = true;

    /** 库存维修速度: 每秒恢复的生命值. */
    public float repairPerSecond = 40f;

    /** 舰载机生命值低于该比例时返航维修. */
    public float repairReturnHealth = 0.35f;

    /** 库存舰载机生命值高于该比例时才会再次出库 (闲置模式除外). */
    public float repairLaunchHealth = 0.85f;

    /** 指挥模式按钮控制的"是否执行返航维修"; 默认开启. */
    public boolean repairReturn = true;

    /** 进/出库时忽略碰撞辅助计时 (tick). 真正保证不卡住的是直接归位. */
    public float collisionIgnoreTime = 60f * 1.5f;

    /** 机库坐标 (相对父单位, 随父单位朝向旋转), 与 UnitSpawnAbility 同一套语义. */
    public float spawnX = 0f, spawnY = -8f;

    /** 初始模式. 玩家没有选择模式时生效. 默认 auto. */
    public HangarMode initialMode = HangarMode.auto;

    /** 回库时是否清空状态效果. */
    public boolean clearStatusOnDock = true;

    // ==================== 绘制 ====================

    /** 是否绘制库存舰载机图标. */
    public boolean drawAircraft = true;

    /** 自定义舰载机本体贴图, null = aircraftType.region. */
    public @Nullable String aircraftRegion;

    /** 自定义舰载机 cell 贴图, null = aircraftType.cellRegion. */
    public @Nullable String aircraftCellRegion;

    /** 指挥模式里"切换机库"按钮的自定义图标; 优先级: 本字段 > HangarCommandIcons.cycle > aircraftType.uiIcon. */
    public @Nullable String commandIcon;

    /** 绘制层级, 默认比陆军层高一点. */
    public float drawLayer = Layer.groundUnit + 1f;

    /** 额外朝向偏移 (度). */
    public float drawRotation = 0f;

    /** 图标相对机库坐标的额外偏移 (像素, 随父单位朝向旋转). */
    public float drawX = 0f, drawY = 0f;

    // ==================== 运行时 ====================

    protected transient @Nullable Seq<Slot> slots;

    /** 玩家显式选择的模式; null = 回落到 initialMode. */
    protected transient @Nullable HangarMode playerMode;

    /** 这个机库所属的父单位; 用于玩家退出操控后恢复 HangarAI 绑定. */
    public transient @Nullable Unit owner;

    /** 本 tick 实际执行的模式 (auto 会被解析成 attack/idle/...). 仅服务端有意义. */
    protected transient HangarMode mode = HangarMode.auto;

    protected transient float buildTimer, releaseTimer, scanTimer;
    protected transient boolean enemyNear;
    protected transient @Nullable TextureRegion customRegion, customCellRegion;

    /** 一个绑定名额. stored = 在机库里; active = 世界里有实体. */
    public static class Slot{
        public float health, shield, rotation;
        public @Nullable Item item;
        public int amount;
        public double flag;
        public boolean stored = true;
        public @Nullable Unit unit;
    }

    public HangarAbility(){
    }

    public HangarAbility(UnitType aircraftType, int capacity){
        this.aircraftType = aircraftType;
        this.capacity = capacity;
    }

    // ==================== 生命周期 ====================

    @Override
    public void init(UnitType type){
        if(aircraftType != null || aircraftTypeName == null) return;

        aircraftType = Vars.content.unit(aircraftTypeName);
        if(aircraftType == null){
            for(UnitType candidate : Vars.content.units()){
                if(candidate.name.equals(aircraftTypeName) || candidate.name.endsWith("-" + aircraftTypeName)){
                    aircraftType = candidate;
                    break;
                }
            }
        }

        if(aircraftType == null){
            Log.warn("[hangar] 无法解析舰载机类型 '@'", aircraftTypeName);
        }
    }

    @Override
    public void created(Unit unit){
        owner = unit;
        slots = new Seq<>();
        playerMode = null;
        buildTimer = releaseTimer = 0f;
        scanTimer = 10f;
        mode = HangarMode.auto;
        data = encode(selectedMode(), 0, 0, 0f, repairReturn);
    }

    @Override
    public void update(Unit unit){
        owner = unit;

        // 读档恢复槽位期间先跳过, 避免空槽位被 build/validate 逻辑改写.
        if(HangarSaveManager.pendingLoad()) return;

        // 客户端只读 data 做绘制/UI; 建造、释放、移动全部由服务端计算.
        if(Vars.net.client()) return;
        if(aircraftType == null) return;

        if(slots == null) slots = new Seq<>();

        trimCapacity();
        updateMode(unit);
        updateBuild(unit);
        if(autoRepair){
            repairStored(repairPerSecond * Time.delta / 60f);
        }
        updateRelease(unit);
        validateSlots(unit);
        writeData();
    }

    @Override
    public void death(Unit unit){
        if(Vars.net.client()) return;
        if(slots == null) return;

        for(Slot slot : slots){
            if(slot.unit != null && slot.unit.isValid()){
                Call.unitDespawn(slot.unit);
            }
        }
        slots.clear();
    }

    @Override
    public void draw(Unit unit){
        if(aircraftType == null) return;

        int stored = storedOf(data);
        float progress = progressOf(data);
        if(stored <= 0 && progress <= 0f) return;

        float x = unit.x + Angles.trnsx(unit.rotation, spawnY + drawY, -(spawnX + drawX));
        float y = unit.y + Angles.trnsy(unit.rotation, spawnY + drawY, -(spawnX + drawX));

        Draw.z(drawLayer);

        if(stored > 0 && drawAircraft){
            TextureRegion region = region();
            if(region != null){
                float rotation = unit.rotation - 90f + drawRotation;
                Draw.rect(region, x, y, rotation);

                TextureRegion cell = cellRegion();
                if(cell != null){
                    Draw.color(unit.team.color);
                    Draw.rect(cell, x, y, rotation);
                }
                Draw.reset();
            }
        }

        if(progress > 0f){
            float p = Mathf.clamp(progress);
            Draw.draw(Draw.z(), () -> Drawf.construct(x, y, aircraftType.fullIcon, unit.rotation - 90f,
                p, 1f, Math.max(1f, p * buildTime)));
        }

        Draw.reset();
    }

    @Override
    public void addStats(Table t){
        super.addStats(t);
        t.add(Core.bundle.format("hangar.stat.capacity", capacity)).row();
        t.add(Core.bundle.format("hangar.stat.buildtime", Strings.autoFixed(buildTime / 60f, 2))).row();
        t.add(Core.bundle.format("hangar.stat.release", Strings.autoFixed(releaseInterval / 60f, 2))).row();
        t.add(Core.bundle.format("hangar.stat.range", Strings.autoFixed(engageRange / Vars.tilesize, 2))).row();
        t.add(Core.bundle.format("hangar.stat.follow", Strings.autoFixed(followDistance / Vars.tilesize, 2))).row();
        t.add(Core.bundle.format("hangar.stat.repairspeed", Strings.autoFixed(autoRepair ? repairPerSecond : 0f, 2))).row();
        t.add(Core.bundle.format("hangar.stat.aircraft", aircraftType == null ? "?" : aircraftType.localizedName));
    }

    @Override
    public String localized(){
        return Core.bundle.get("ability.hangar");
    }

    // ==================== 模式 ====================

    /** 玩家/初始配置选中的模式, 用于 UI 显示. */
    public HangarMode selectedMode(){
        if(playerMode != null) return playerMode;
        HangarMode init = initialMode == null ? HangarMode.auto : initialMode;
        return init == HangarMode.initial ? HangarMode.auto : init;
    }

    /** 当前实际执行的模式. auto 会被解析成具体行为. */
    public HangarMode currentMode(){
        return mode;
    }

    public boolean canAssist(){
        return aircraftType != null && aircraftType.buildSpeed > 0f;
    }

    public boolean canAttack(){
        return aircraftType != null && aircraftType.hasWeapons();
    }

    /** UI/未来联机包调用. 再次点击同一模式 = 取消选择, 回落到 initialMode. */
    public void requestMode(HangarMode next){
        if(next == null || !next.selectable()) return;

        if(Vars.net.client()){
            // 单机阶段先不做联机包; 保留接口, 后续接 HangarModePacket.
            return;
        }

        playerMode = playerMode == next ? null : next;
    }

    /** 未来联机包服务端入口. */
    public void setPlayerMode(@Nullable HangarMode next){
        playerMode = next == null || !next.selectable() ? null : next;
    }

    protected void updateMode(Unit unit){
        HangarMode selected = selectedMode();
        if(selected != HangarMode.auto){
            mode = selected;
            return;
        }

        scanTimer += Time.delta;
        if(scanTimer >= 10f){
            scanTimer = 0f;
            enemyNear = anyEnemyNear(unit);
        }

        if(enemyNear && canAttack()){
            mode = HangarMode.attack;
        }else if(canAssist() && unit.buildPlan() != null){
            mode = aircraftType.canBoost ? HangarMode.boostAssist : HangarMode.assist;
        }else{
            mode = HangarMode.idle;
        }
    }

    /** 不经过 Units.closestTarget, 避免战争迷雾对服务端 AI 的可见性过滤. */
    protected boolean anyEnemyNear(Unit unit){
        boolean[] found = {false};

        Units.nearbyEnemies(unit.team, unit.x, unit.y, engageRange, u -> {
            if(!found[0] && !u.dead() && u.team != Team.derelict && u.targetable(unit.team)
                && u.within(unit.x, unit.y, engageRange + u.hitSize()/2f)){
                found[0] = true;
            }
        });

        if(found[0]) return true;

        Units.nearbyBuildings(unit.x, unit.y, engageRange, b -> {
            if(!found[0] && b.team != unit.team && b.team != Team.derelict && b.block.targetable
                && Mathf.dst(b.x, b.y, unit.x, unit.y) <= engageRange + b.block.size * Vars.tilesize/2f){
                found[0] = true;
            }
        });

        return found[0];
    }

    // ==================== 建造 / 释放 / 回库 ====================

    protected void updateBuild(Unit unit){
        if(capacity <= 0 || buildTime <= 0f || slots.size >= capacity || aircraftType.isBanned()){
            buildTimer = 0f;
            return;
        }

        buildTimer += Time.delta * Vars.state.rules.unitBuildSpeed(unit.team);
        if(buildTimer >= buildTime){
            buildTimer = 0f;

            Slot slot = new Slot();
            slot.health = aircraftType.health;
            slot.rotation = unit.rotation;
            slots.add(slot);
        }
    }

    protected void updateRelease(Unit unit){
        if(mode == HangarMode.idle){
            releaseTimer = 0f;
            return;
        }

        Slot slot = firstStoredReady();
        if(slot == null){
            releaseTimer = 0f;
            return;
        }

        // 自动模式不要在实心块上方放出会被挤死的非飞行单位; 玩家手动选模式时不限制.
        if(selectedMode() == HangarMode.auto && !canReleaseSafely(unit)){
            releaseTimer = 0f;
            return;
        }

        releaseTimer += Time.delta;
        if(releaseTimer >= releaseInterval){
            releaseTimer = 0f;
            release(unit, slot);
        }
    }

    /**
     * 自动模式释放前检查: 飞行/可助推单位不会被实心块挤死;
     * 其它类型用 UnitType.sample.canPass 判断落点是否可以存在.
     */
    protected boolean canReleaseSafely(Unit parent){
        if(aircraftType == null) return false;
        if(aircraftType.flying || aircraftType.canBoost) return true;

        Tile tile = Vars.world.tileWorld(hangarX(parent), hangarY(parent));
        if(tile == null) return false;

        if(aircraftType.sample != null){
            return aircraftType.sample.canPass(tile.x, tile.y);
        }

        return !tile.solid();
    }

    protected void release(Unit parent, Slot slot){
        if(aircraftType == null) return;

        Unit unit = aircraftType.create(parent.team);
        unit.set(hangarX(parent), hangarY(parent));
        unit.rotation = slot.rotation;
        unit.health = Mathf.clamp(slot.health, 1f, unit.maxHealth);
        unit.shield = Math.max(slot.shield, 0f);
        unit.flag = slot.flag;

        if(slot.item != null && slot.amount > 0){
            unit.stack.item = slot.item;
            unit.stack.amount = slot.amount;
        }else{
            unit.clearItem();
        }

        HangarAI ai;
        if(unit.controller() instanceof HangarAI existing){
            ai = existing;
        }else{
            ai = new HangarAI();
            unit.controller(ai);
        }
        ai.parent = parent;
        ai.parentId = parent.id;
        ai.hangar = this;
        ai.collisionIgnoreTimer = collisionIgnoreTime;

        slot.stored = false;
        slot.unit = unit;
        slot.item = null;
        slot.amount = 0;

        Events.fire(new UnitCreateEvent(unit, null, parent));

        if(!Vars.net.client()){
            unit.add();
            Units.notifyUnitSpawn(unit);
        }
    }

    /** 由 HangarAI 在抵达机库时调用. */
    public void dock(HangarAI ai){
        if(Vars.net.client() || slots == null) return;

        Unit unit = ai.unit();
        if(unit == null) return;

        for(Slot slot : slots){
            if(slot.unit == unit){
                slot.health = unit.health;
                slot.shield = unit.shield;
                slot.rotation = unit.rotation;
                slot.item = unit.stack.item;
                slot.amount = unit.stack.amount;
                slot.flag = unit.flag;

                if(clearStatusOnDock){
                    unit.clearStatuses();
                }

                slot.unit = null;
                slot.stored = true;

                // 与货运/装配无人机失去父建筑时完全同一条移除路径, 不触发死亡.
                Call.unitDespawn(unit);
                return;
            }
        }

        // 已经不属于任何槽位: 按"失去绑定"处理.
        Call.unitDespawn(unit);
    }

    /** 每个 tick 清理已经失效的 active 槽位. */
    protected void validateSlots(Unit parent){
        if(slots == null) return;

        for(int i = slots.size - 1; i >= 0; i--){
            Slot slot = slots.get(i);
            if(slot.unit == null) continue;

            if(!slot.unit.isValid() || slot.unit.team != parent.team){
                slots.remove(i);
                continue;
            }

            // 玩家通过 Ctrl+右键操控时不解除绑定; 退出操控后 resetController 会恢复 HangarAI.
            if(!(slot.unit.controller() instanceof HangarAI) && !(slot.unit.controller() instanceof Player)){
                Call.unitDespawn(slot.unit);
                slots.remove(i);
            }
        }
    }

    /** 容量变小时移除最后绑定的槽位; 不把多余舰载机保存进库存. */
    public void trimCapacity(){
        if(slots == null) return;

        while(slots.size > Math.max(0, capacity)){
            Slot slot = slots.remove(slots.size - 1);
            if(slot.unit != null && slot.unit.isValid()){
                Call.unitDespawn(slot.unit);
            }
        }
    }

    protected @Nullable Slot firstStoredReady(){
        if(slots == null || aircraftType == null) return null;

        float max = aircraftType.health;
        float launch = Mathf.clamp(repairLaunchHealth, 0f, 1f);

        for(Slot slot : slots){
            if(!slot.stored || slot.unit != null) continue;

            // 返航维修关闭时, 不做"血量高于某值才出库"的限制.
            if(!repairReturn || !autoRepair || slot.health >= max * launch){
                return slot;
            }
        }
        return null;
    }

    /**
     * 维修接口: 直接给库存里的舰载机回血.
     * 正常 update 会按 repairPerSecond 自动调用; 其它逻辑也可以手动调用.
     */
    public void repairStored(float amount){
        if(slots == null || aircraftType == null || amount <= 0f) return;

        float max = aircraftType.health;
        for(Slot slot : slots){
            if(slot.stored && slot.health < max){
                slot.health = Math.min(max, slot.health + amount);
            }
        }
    }

    /** @return 库存里是否有受损舰载机. */
    public boolean hasDamagedStored(){
        if(slots == null || aircraftType == null) return false;
        for(Slot slot : slots){
            if(slot.stored && slot.health < aircraftType.health) return true;
        }
        return false;
    }

    // ==================== 查询 ====================

    public boolean hasAircraft(Unit aircraft){
        if(slots == null) return false;
        for(Slot slot : slots){
            if(slot.unit == aircraft) return true;
        }
        return false;
    }

    public float hangarX(Unit unit){
        return unit.x + Angles.trnsx(unit.rotation, spawnY, -spawnX);
    }

    public float hangarY(Unit unit){
        return unit.y + Angles.trnsy(unit.rotation, spawnY, -spawnX);
    }

    public static @Nullable HangarAbility get(Unit unit){
        if(unit == null) return null;
        for(Ability ability : unit.abilities){
            if(ability instanceof HangarAbility hangar) return hangar;
        }
        return null;
    }

    public static Seq<HangarAbility> all(Unit unit){
        Seq<HangarAbility> result = new Seq<>();
        if(unit == null) return result;
        for(Ability ability : unit.abilities){
            if(ability instanceof HangarAbility hangar) result.add(hangar);
        }
        return result;
    }

    public static @Nullable HangarAbility forAircraft(Unit parent, Unit aircraft){
        if(parent == null) return null;
        for(Ability ability : parent.abilities){
            if(ability instanceof HangarAbility hangar && hangar.hasAircraft(aircraft)) return hangar;
        }
        return null;
    }

    /** 玩家退出操控后, 用舰载机反查它绑定的机库. */
    public static @Nullable HangarAbility findForAircraft(Unit aircraft){
        if(aircraft == null) return null;

        for(Unit unit : Groups.unit){
            for(Ability ability : unit.abilities){
                if(ability instanceof HangarAbility hangar && hangar.owner != null && hangar.hasAircraft(aircraft)){
                    return hangar;
                }
            }
        }
        return null;
    }

    // ==================== 存档 ====================

    /** 单机存档: 写入这个机库的运行时状态 (槽位/模式/维修开关/计时器). */
    public void writeState(DataOutput out) throws IOException{
        out.writeInt(playerMode == null ? -1 : playerMode.ordinal());
        out.writeBoolean(repairReturn);
        out.writeFloat(buildTimer);
        out.writeFloat(releaseTimer);

        int count = slots == null ? 0 : slots.size;
        out.writeInt(count);

        for(int i = 0; i < count; i++){
            Slot slot = slots.get(i);
            out.writeBoolean(slot.stored);
            out.writeFloat(slot.health);
            out.writeFloat(slot.shield);
            out.writeFloat(slot.rotation);
            out.writeInt(slot.item == null ? -1 : slot.item.id);
            out.writeInt(slot.amount);
            out.writeDouble(slot.flag);
            out.writeInt(!slot.stored && slot.unit != null ? slot.unit.id : -1);
        }
    }

    /** 单机读档: 恢复槽位和运行时状态; 活动舰载机实体按 id 重新绑定. */
    public void readState(DataInput in) throws IOException{
        int modeOrdinal = in.readInt();
        HangarMode[] values = HangarMode.values();
        playerMode = modeOrdinal >= 0 && modeOrdinal < values.length ? values[modeOrdinal] : null;

        repairReturn = in.readBoolean();
        buildTimer = in.readFloat();
        releaseTimer = in.readFloat();

        int count = in.readInt();
        if(slots == null) slots = new Seq<>(); else slots.clear();

        for(int i = 0; i < count; i++){
            Slot slot = new Slot();
            slot.stored = in.readBoolean();
            slot.health = in.readFloat();
            slot.shield = in.readFloat();
            slot.rotation = in.readFloat();

            int itemId = in.readInt();
            slot.item = itemId >= 0 ? Vars.content.item(itemId) : null;
            slot.amount = in.readInt();
            slot.flag = in.readDouble();

            int unitId = in.readInt();

            if(!slot.stored){
                Unit unit = unitId >= 0 ? Groups.unit.getByID(unitId) : null;
                if(unit == null || !unit.isValid() || (aircraftType != null && unit.type != aircraftType)){
                    // 活动实体已经不存在/类型不匹配: 这个槽位作废, 后续会补建.
                    continue;
                }

                slot.unit = unit;
                // 以实体自身数据为准, 保证和存档里的单位状态一致.
                slot.health = unit.health;
                slot.shield = unit.shield;
                slot.rotation = unit.rotation;
                slot.item = unit.stack.item;
                slot.amount = unit.stack.amount;
                slot.flag = unit.flag;
            }else{
                slot.unit = null;
            }

            slots.add(slot);
        }

        mode = selectedMode();
    }

    /** 读档后把活动舰载机的控制器重新指回这个机库. */
    public void restoreBindings(Unit parent){
        owner = parent;
        if(slots == null) return;

        for(Slot slot : slots){
            Unit unit = slot.unit;
            if(unit == null || !unit.isValid()) continue;

            // 玩家 Ctrl+右键操控期间保持 Player 控制器; 退出时会通过 findForAircraft 恢复.
            if(unit.controller() instanceof Player) continue;

            HangarAI ai;
            if(unit.controller() instanceof HangarAI existing){
                ai = existing;
            }else{
                ai = new HangarAI();
                unit.controller(ai);
            }

            ai.parent = parent;
            ai.parentId = parent.id;
            ai.hangar = this;
            slot.stored = false;
        }
    }

    // ==================== data 同步 ====================

    // 3 bits mode | 6 bits stored | 5 bits active | 10 bits progress = 24 bits.
    protected void writeData(){
        int stored = 0, active = 0;
        if(slots != null){
            for(Slot slot : slots){
                if(slot.stored){
                    stored++;
                }else if(slot.unit != null){
                    active++;
                }
            }
        }

        boolean building = slots != null && slots.size < capacity && buildTime > 0f;
        float progress = building ? Mathf.clamp(buildTimer / buildTime) : 0f;
        data = encode(selectedMode(), stored, active, progress, repairReturn);
    }

    public static float encode(HangarMode mode, int stored, int active, float progress){
        return encode(mode, stored, active, progress, true);
    }

    public static float encode(HangarMode mode, int stored, int active, float progress, boolean repairReturn){
        int bits = (mode.ordinal() & 7)
            | ((stored & 63) << 3)
            | ((active & 31) << 9)
            | (((int)(Mathf.clamp(progress) * 511f) & 511) << 14)
            | ((repairReturn ? 1 : 0) << 23);
        return bits;
    }

    public static HangarMode modeOf(float data){
        int ordinal = (int)data & 7;
        HangarMode[] values = HangarMode.values();
        return ordinal >= 0 && ordinal < values.length ? values[ordinal] : HangarMode.auto;
    }

    public static int storedOf(float data){
        return ((int)data >> 3) & 63;
    }

    public static int activeOf(float data){
        return ((int)data >> 9) & 31;
    }

    public static float progressOf(float data){
        return (((int)data >> 14) & 511) / 511f;
    }

    /** 联机 UI 用: repairReturn 的最高位由服务端写入 data 同步到客户端. */
    public static boolean repairOf(float data){
        return (((int)data >>> 23) & 1) == 1;
    }

    /** UI/客户端使用 data 中的权威值; 单机服务端直接读字段. */
    public boolean repairEnabled(){
        return Vars.net.client() ? repairOf(data) : repairReturn;
    }

    // ==================== 绘制辅助 ====================

    protected @Nullable TextureRegion region(){
        if(aircraftType == null) return null;
        if(aircraftRegion == null) return aircraftType.region;
        if(customRegion == null) customRegion = Core.atlas.find(aircraftRegion);
        return customRegion;
    }

    protected @Nullable TextureRegion cellRegion(){
        if(aircraftType == null) return null;
        if(aircraftCellRegion == null) return aircraftType.cellRegion;
        if(customCellRegion == null) customCellRegion = Core.atlas.find(aircraftCellRegion);
        return customCellRegion;
    }
}
