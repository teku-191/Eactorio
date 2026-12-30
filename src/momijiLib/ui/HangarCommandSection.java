/* 作者: teku191, deepseek-flash */
package momijiLib.ui;

import arc.Core;
import arc.Events;
import arc.graphics.Color;
import arc.graphics.g2d.TextureRegion;
import arc.math.Mathf;
import arc.scene.style.Drawable;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.ui.layout.Table;
import arc.util.Log;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.entities.abilities.Ability;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.game.EventType.Trigger;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.gen.Unit;
import mindustry.graphics.Pal;
import mindustry.type.UnitType;
import mindustry.ui.Styles;
import mindustry.ui.fragments.PlacementFragment;
import momijiLib.entities.abilities.HangarAbility;
import momijiLib.entities.abilities.HangarMode;
import momijiLib.net.HangarNet;

import java.lang.reflect.Field;

import static mindustry.Vars.*;

/**
 * 指挥模式里的舰载机库控制栏.
 *
 * <p>通过反射拿到 {@link PlacementFragment#commandTable} (字段是包可见的),
 * 在命令/姿态按钮下方追加一个独立分栏. 选中多个单位时, 按舰载机类型合并机库:
 * 同类型舰载机的机库一起控制, 不同类型各自一项.</p>
 */
public final class HangarCommandSection{

    private enum Scope{
        none, one, all
    }

    private static final class Group{
        final UnitType type;
        final arc.struct.Seq<HangarAbility> abilities = new arc.struct.Seq<>();

        Group(UnitType type){
            this.type = type;
        }
    }

    private static final arc.struct.Seq<Group> groups = new arc.struct.Seq<>();
    private static @Nullable Table section;
    private static Scope scope = Scope.all;
    private static int index;
    private static @Nullable String selectedType;
    private static @Nullable String lastSignature;
    private static boolean refreshQueued, loggedReflectionError, loggedAttach, loggedNoCommandTable, lastCommandMode;
    private static int retries;
    private static final arc.struct.ObjectSet<String> warnedIcons = new arc.struct.ObjectSet<>();

    private HangarCommandSection(){
    }

    /** 修改 HangarCommandIcons 后调用, 让指挥栏重新取贴图. */
    public static void reloadIcons(){
        queueRefresh();
    }

    public static void init(){
        Events.on(ClientLoadEvent.class, e -> queueRefresh());
        Events.on(WorldLoadEvent.class, e -> {
            scope = Scope.all;
            index = 0;
            selectedType = null;
            lastSignature = null;
            queueRefresh();
        });
        Events.run(Trigger.unitCommandChange, HangarCommandSection::queueRefresh);
        // PlacementFragment.rebuild() 会重建 commandTable, 分栏会被一起移除; 发现父节点失联就重挂.
        // 非指挥模式下 commandTable 本来就会离开 mainStack, 不能因此反复刷新.
        Events.run(Trigger.update, () -> {
            if(section != null && control.input.commandMode != lastCommandMode){
                lastCommandMode = control.input.commandMode;
                // 不在每次进入指挥模式时重置 scope/index, 否则玩家调好的机库配置会丢失.
                queueRefresh();
            }

            if(section != null && control.input.commandMode
                && (section.parent == null || section.parent.parent == null)){
                queueRefresh();
            }
        });
    }

    // ==================== 注入/刷新 ====================

    private static void queueRefresh(){
        if(refreshQueued) return;
        refreshQueued = true;
        Core.app.post(HangarCommandSection::refresh);
    }

    private static void refresh(){
        refreshQueued = false;

        if(Vars.ui == null || Vars.ui.hudfrag == null) return;

        Table command = commandTable();
        if(command == null){
            if(retries++ < 120){
                queueRefresh();
            }else if(!loggedNoCommandTable){
                loggedNoCommandTable = true;
                Log.err("[hangar] 没有找到 PlacementFragment.commandTable, 指挥栏分栏无法注入");
            }
            return;
        }
        retries = 0;

        if(section == null){
            section = new Table();
            section.update(() -> {
                if(!signature().equals(lastSignature)) queueRefresh();
            });
        }

        if(section.parent != command){
            if(section.parent != null) section.remove();
            // 命令/姿态表最后没有 row(), 直接 add 会跟它挤在同一行; 先换行.
            command.row();
            command.add(section).fillX().left().row();

            if(!loggedAttach){
                loggedAttach = true;
                Log.info("[hangar] 指挥栏分栏已挂载");
            }
        }

        rebuildGroups();

        // 两个范围按钮都没亮时, 机库状态必须回落到能力里配置的 initialMode.
        if(scope == Scope.none && !groups.isEmpty()){
            clearModes();
        }

        if(groups.isEmpty()){
            // 没有选中单位时只隐藏分栏, 保留 scope/index/selectedType,
            // 这样重新选回机库或重新进入指挥模式时能恢复上次的配置.
            index = Math.max(index, 0);
        }else if(scope == Scope.one){
            int found = -1;
            if(selectedType != null){
                for(int i = 0; i < groups.size; i++){
                    if(groups.get(i).type.name.equals(selectedType)){
                        found = i;
                        break;
                    }
                }
            }
            index = found >= 0 ? found : Mathf.clamp(index, 0, groups.size - 1);
        }

        if(scope == Scope.one){
            Group current = currentGroup();
            selectedType = current == null ? null : current.type.name;
        }

        rebuild();
        lastSignature = signature();
    }

    private static @Nullable Table commandTable(){
        try{
            Field field = PlacementFragment.class.getDeclaredField("commandTable");
            field.setAccessible(true);
            Object value = field.get(Vars.ui.hudfrag.blockfrag);
            return value instanceof Table table ? table : null;
        }catch(Throwable t){
            if(!loggedReflectionError){
                loggedReflectionError = true;
                Log.err("[hangar] 无法访问指挥界面 commandTable", t);
            }
            return null;
        }
    }

    private static String signature(){
        StringBuilder build = new StringBuilder(32);
        build.append(control.input.commandMode ? '1' : '0');
        for(Unit unit : control.input.selectedUnits){
            build.append('|').append(unit.id);
            for(Ability ability : unit.abilities){
                if(ability instanceof HangarAbility hangar && hangar.aircraftType != null){
                    build.append(':').append(hangar.aircraftType.name)
                        .append(',').append(HangarAbility.modeOf(hangar.data).ordinal())
                        .append(',').append(HangarAbility.storedOf(hangar.data))
                        .append(',').append(HangarAbility.activeOf(hangar.data))
                        .append(',').append(HangarAbility.repairOf(hangar.data) ? 1 : 0);
                }
            }
        }
        return build.toString();
    }

    // ==================== 机库分组/选择 ====================

    private static void rebuildGroups(){
        groups.clear();

        for(Unit unit : control.input.selectedUnits){
            if(unit == null || !unit.isValid()) continue;

            for(Ability ability : unit.abilities){
                if(!(ability instanceof HangarAbility hangar) || hangar.aircraftType == null) continue;

                Group group = null;
                for(Group candidate : groups){
                    if(candidate.type == hangar.aircraftType || candidate.type.name.equals(hangar.aircraftType.name)){
                        group = candidate;
                        break;
                    }
                }

                if(group == null){
                    group = new Group(hangar.aircraftType);
                    groups.add(group);
                }
                group.abilities.add(hangar);
            }
        }
    }

    private static @Nullable Group currentGroup(){
        if(groups.isEmpty()) return null;
        index = Mathf.clamp(index, 0, groups.size - 1);
        return groups.get(index);
    }

    private static String currentName(){
        if(scope == Scope.all) return Core.bundle.get("hangar.command.all");
        if(scope == Scope.none) return Core.bundle.get("hangar.command.default");
        Group group = currentGroup();
        return group == null ? "" : group.type.localizedName;
    }

    private static void cycleHangar(){
        if(groups.isEmpty()) return;

        if(scope == Scope.one){
            index = (index + 1) % groups.size;
        }else{
            scope = Scope.one;
            index = 0;
        }

        Group group = currentGroup();
        selectedType = group == null ? null : group.type.name;
        queueRefresh();
    }

    private static void toggleAll(){
        if(scope == Scope.all){
            setScope(Scope.none);
        }else{
            setScope(Scope.all);
        }
    }

    private static void setScope(Scope next){
        if(next == Scope.none){
            clearModes();
        }

        boolean wasOne = scope == Scope.one;
        scope = next;

        if(next == Scope.one){
            if(!wasOne) index = 0;
        }else if(next == Scope.all){
            selectedType = null;
        }else{
            selectedType = null;
        }

        queueRefresh();
    }

    // ==================== 模式 ====================

    private static boolean groupMode(Group group, HangarMode mode){
        if(group.abilities.isEmpty()) return false;
        for(HangarAbility ability : group.abilities){
            if(HangarAbility.modeOf(ability.data) != mode) return false;
        }
        return true;
    }

    private static boolean modeActive(HangarMode mode){
        if(groups.isEmpty()) return false;

        if(scope == Scope.all){
            for(Group group : groups){
                if(!groupMode(group, mode)) return false;
            }
            return true;
        }

        Group group = currentGroup();
        return group != null && groupMode(group, mode);
    }

    private static void applyMode(HangarMode mode){
        if(scope == Scope.none) return;

        if(Vars.net.client()){
            if(scope == Scope.all){
                for(Group group : groups){
                    for(HangarAbility ability : group.abilities){
                        HangarNet.sendMode(ability, mode);
                    }
                }
            }else{
                Group group = currentGroup();
                if(group != null){
                    for(HangarAbility ability : group.abilities){
                        HangarNet.sendMode(ability, mode);
                    }
                }
            }
            return;
        }

        if(scope == Scope.all){
            for(Group group : groups){
                for(HangarAbility ability : group.abilities){
                    ability.setPlayerMode(mode);
                }
            }
        }else{
            Group group = currentGroup();
            if(group != null){
                for(HangarAbility ability : group.abilities){
                    ability.setPlayerMode(mode);
                }
            }
        }
    }

    private static void clearModes(){
        if(Vars.net.client()){
            for(Group group : groups){
                for(HangarAbility ability : group.abilities){
                    HangarNet.sendMode(ability, null);
                }
            }
            return;
        }

        for(Group group : groups){
            for(HangarAbility ability : group.abilities){
                ability.setPlayerMode(null);
            }
        }
    }

    // ==================== 界面 ====================

    private static void rebuild(){
        if(section == null) return;

        section.clearChildren();
        section.visible = control.input.commandMode && !groups.isEmpty();
        if(!section.visible || groups.isEmpty()) return;

        section.image().height(3f).color(Pal.gray).pad(7f).growX().row();

        section.table(Tex.pane2, s -> {
            s.left();

            s.table(head -> {
                head.left();
                head.add(Core.bundle.get("hangar.command.title")).color(Pal.accent).padRight(8f);
                head.label(HangarCommandSection::currentName).color(Color.lightGray);
            }).left().row();

            Table scopeRow = new Table();
            scopeRow.left();

            scopeRow.button(cycleIcon(), Styles.clearNoneTogglei, HangarCommandSection::cycleHangar)
                .checked(i -> scope == Scope.one)
                .size(44f)
                .tooltip(Core.bundle.get("hangar.command.cycle"), true);

            Drawable allIcon = configuredDrawable(HangarCommandIcons.all);
            if(allIcon == null){
                for(String name : HangarCommandIcons.defaultAllNames()){
                    allIcon = customDrawable(name);
                    if(allIcon != null) break;
                }
            }
            if(allIcon == null) allIcon = Icon.units;

            scopeRow.button(allIcon, Styles.clearNoneTogglei, HangarCommandSection::toggleAll)
                .checked(i -> scope == Scope.all)
                .size(44f)
                .tooltip(Core.bundle.get("hangar.command.all"), true);

            s.add(scopeRow).left().padTop(2f).row();

            Table modeRow = new Table();
            modeRow.left();

            for(HangarMode mode : HangarMode.values()){
                if(!mode.selectable()) continue;

                Drawable modeIcon = modeIcon(mode);

                modeRow.button(modeIcon, Styles.clearNoneTogglei, () -> applyMode(mode))
                    .checked(i -> modeActive(mode))
                    .size(40f)
                    .tooltip(mode.localized(), true)
                    .disabled(i -> scope == Scope.none);
            }

            // 竖向分割线, 形态与上方的横向分割线一致.
            modeRow.image(Tex.whiteui).width(3f).height(40f).color(Pal.gray).padLeft(8f).padRight(8f);

            // 返航维修开关: 独立 toggle, 不与模式按钮互斥, 作用于全部选中机库.
            modeRow.button(repairIcon(), Styles.clearNoneTogglei, HangarCommandSection::toggleRepairReturn)
                .checked(i -> repairEnabled())
                .size(40f)
                .tooltip(Core.bundle.get("hangar.command.repair"), true);

            s.add(modeRow).left().padTop(2f).row();

            s.label(() -> Core.bundle.format("hangar.command.count", stored(), capacity(), active()))
                .left().color(Color.lightGray).padTop(2f);
            s.row();
            s.label(() -> scope == Scope.none ? Core.bundle.get("hangar.command.hint") : "")
                .left().color(Color.lightGray).padTop(2f);
        }).fillX().padTop(4f).row();
    }

    private static boolean repairEnabled(){
        if(groups.isEmpty()) return false;

        for(Group group : groups){
            for(HangarAbility ability : group.abilities){
                if(!ability.repairEnabled()) return false;
            }
        }
        return true;
    }

    private static void toggleRepairReturn(){
        if(groups.isEmpty()) return;

        boolean next = !repairEnabled();
        for(Group group : groups){
            for(HangarAbility ability : group.abilities){
                if(Vars.net.client()){
                    HangarNet.sendRepair(ability, next);
                }else{
                    ability.repairReturn = next;
                }
            }
        }

        Core.app.post(HangarCommandSection::rebuild);
    }

    private static Drawable repairIcon(){
        Drawable custom = configuredDrawable(HangarCommandIcons.repair);
        if(custom != null) return custom;

        for(String name : HangarCommandIcons.defaultRepairNames()){
            custom = customDrawable(name);
            if(custom != null) return custom;
        }

        return Icon.icons.get("refresh", Icon.cancel);
    }

    /** 先读显式配置, 再按约定名逐个找; 找不到才用原版图标. */
    private static Drawable modeIcon(HangarMode mode){
        Drawable custom = configuredDrawable(HangarCommandIcons.get(mode));
        if(custom != null) return custom;

        for(String name : HangarCommandIcons.defaultNames(mode)){
            custom = customDrawable(name);
            if(custom != null) return custom;
        }

        return Icon.icons.get(mode.icon(), Icon.cancel);
    }

    private static Drawable cycleIcon(){
        Group group = currentGroup();
        if(group == null || group.abilities.isEmpty()) return Icon.cancel;

        HangarAbility ability = group.abilities.first();

        Drawable custom = configuredDrawable(ability.commandIcon);
        if(custom == null) custom = configuredDrawable(HangarCommandIcons.cycle);
        if(custom == null){
            for(String name : HangarCommandIcons.defaultCycleNames()){
                custom = customDrawable(name);
                if(custom != null) break;
            }
        }
        if(custom != null) return custom;

        if(ability.aircraftType != null && ability.aircraftType.uiIcon != null){
            return new TextureRegionDrawable(ability.aircraftType.uiIcon);
        }

        return Icon.cancel;
    }

    /** 显式配置的贴图; 找不到时打一次日志, 方便定位名字/前缀问题. */
    private static @Nullable Drawable configuredDrawable(@Nullable String name){
        if(name == null || name.isEmpty()) return null;

        TextureRegion region = findRegion(name);
        if(region == null && warnedIcons.add(name)){
            Log.warn("[hangar] 找不到按钮贴图 '@' (atlas 里没有这个 region; 已回退默认图标)", name);
        }

        return region == null ? null : new TextureRegionDrawable(region);
    }

    /** 约定名/自动探测用的贴图查找; 找不到时静默回退. */
    private static @Nullable Drawable customDrawable(@Nullable String name){
        TextureRegion region = findRegion(name);
        return region == null ? null : new TextureRegionDrawable(region);
    }

    private static @Nullable TextureRegion findRegion(@Nullable String name){
        if(name == null || name.isEmpty()) return null;

        if(Core.atlas.has(name)){
            return Core.atlas.find(name);
        }

        if(Vars.mods != null){
            // 不假设贴图一定在 momiji-lib 里; 依次尝试所有已加载模组的前缀.
            for(var mod : Vars.mods.orderedMods()){
                String prefixed = mod.name + "-" + name;
                if(Core.atlas.has(prefixed)){
                    return Core.atlas.find(prefixed);
                }
            }
        }

        return null;
    }

    private static int stored(){
        int total = 0;
        if(scope == Scope.all){
            for(Group group : groups){
                for(HangarAbility ability : group.abilities) total += HangarAbility.storedOf(ability.data);
            }
        }else{
            Group group = currentGroup();
            if(group != null){
                for(HangarAbility ability : group.abilities) total += HangarAbility.storedOf(ability.data);
            }
        }
        return total;
    }

    private static int active(){
        int total = 0;
        if(scope == Scope.all){
            for(Group group : groups){
                for(HangarAbility ability : group.abilities) total += HangarAbility.activeOf(ability.data);
            }
        }else{
            Group group = currentGroup();
            if(group != null){
                for(HangarAbility ability : group.abilities) total += HangarAbility.activeOf(ability.data);
            }
        }
        return total;
    }

    private static int capacity(){
        int total = 0;
        if(scope == Scope.all){
            for(Group group : groups){
                for(HangarAbility ability : group.abilities) total += ability.capacity;
            }
        }else{
            Group group = currentGroup();
            if(group != null){
                for(HangarAbility ability : group.abilities) total += ability.capacity;
            }
        }
        return total;
    }
}
