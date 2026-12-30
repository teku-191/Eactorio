/* 作者: teku191, deepseek-flash */
package momijiLib.logic;

import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Nullable;
import mindustry.gen.Building;
import mindustry.type.Item;
import mindustry.type.ItemStack;
import mindustry.type.Liquid;
import mindustry.type.LiquidStack;
import mindustry.type.PayloadStack;
import mindustry.world.Block;
import momijiLib.type.world.blocks.logic.LeverBlock;
import momijiLib.type.world.blocks.logic.LogicRadar;
import momijiLib.type.world.blocks.production.MultiCrafter;
import momijiLib.type.world.blocks.storage.LinkedBlock;
import momijiLib.type.world.blocks.terrain.TerrainReclaimer;
import momijiLib.type.world.blocks.units.MultiAssembler;

import java.util.Locale;

/**
 * 模组属性注册表.
 *
 * <p>{@code mjget} / {@code mjset} 读取方块属性时, 先看方块是否实现了 {@link MomijiProp},
 * 没有再查这里的注册表. 注册表按<b>方块类</b>登记, 所以 JSON 里用同一个类型创建的多个方块实例都能用.</p>
 *
 * <p>写操作请一律走 {@code build.configure(...)}, 让方块自己的 config 回调处理边界检查与联机同步.</p>
 */
public final class MomijiProps{
    /** 数值属性读取. */
    public interface Getter{
        double get(Building build);
    }

    /** 数值属性写入. */
    public interface Setter{
        void set(Building build, double value);
    }

    /** 对象属性读取 (Item / UnitType / Building 等). */
    public interface ObjectGetter{
        @Nullable Object get(Building build);
    }

    public static final class Prop{
        public final String name;
        final @Nullable Getter getter;
        final @Nullable ObjectGetter objectGetter;
        final @Nullable Setter setter;

        Prop(String name, @Nullable Getter getter, @Nullable ObjectGetter objectGetter, @Nullable Setter setter){
            this.name = name;
            this.getter = getter;
            this.objectGetter = objectGetter;
            this.setter = setter;
        }

        public boolean writable(){
            return setter != null;
        }

        /** @return 数值; 没有数值读取器时返回 NaN. */
        public double number(Building build){
            return getter == null ? Double.NaN : getter.get(build);
        }

        public @Nullable Object object(Building build){
            return objectGetter == null ? null : objectGetter.get(build);
        }

        public void set(Building build, double value){
            if(setter != null) setter.set(build, value);
        }
    }

    /** 方块类 -> 属性名(小写) -> 属性. */
    private static final ObjectMap<Class<?>, ObjectMap<String, Prop>> registry = new ObjectMap<>();
    /** 方块内部名 -> 属性名(小写) -> 属性; 给 JSON 方块或不想引用方块类的地方用. */
    private static final ObjectMap<String, ObjectMap<String, Prop>> byBlockName = new ObjectMap<>();
    /** 方块类 -> 别名(小写) -> 属性名(小写). */
    private static final ObjectMap<Class<?>, ObjectMap<String, String>> aliases = new ObjectMap<>();
    private static boolean installed;

    private MomijiProps(){
    }

    /** 在 {@code Mod.init()} 里调用一次; 重复调用会被忽略. */
    public static void install(){
        if(installed) return;
        installed = true;
        registerModBlocks();
        arc.util.Log.info("[momiji-lib] 模组属性已注册: @ 个方块类型", registry.size);
    }

    // ==================== 注册 API ====================
    // 下面的方法都是公开的, 别的模组也可以在 init() 里调用它们登记自己的属性.

    /** 只读数值属性. */
    public static void number(Class<? extends Block> type, String name, Getter getter){
        put(type, new Prop(name, getter, null, null));
    }

    /** 可读可写数值属性. */
    public static void number(Class<? extends Block> type, String name, Getter getter, Setter setter){
        put(type, new Prop(name, getter, null, setter));
    }

    /** 只读对象属性. */
    public static void object(Class<? extends Block> type, String name, ObjectGetter getter){
        put(type, new Prop(name, null, getter, null));
    }

    /** 按方块内部名登记只读数值属性 (适用于 JSON 方块, 或不想引用方块类时). */
    public static void number(String blockName, String name, Getter getter){
        put(blockName, new Prop(name, getter, null, null));
    }

    /** 按方块内部名登记可写数值属性. */
    public static void number(String blockName, String name, Getter getter, Setter setter){
        put(blockName, new Prop(name, getter, null, setter));
    }

    /** 按方块内部名登记只读对象属性. */
    public static void object(String blockName, String name, ObjectGetter getter){
        put(blockName, new Prop(name, null, getter, null));
    }

    /** 给某个方块类加一个属性别名, 例如把 {@code mode} 指向 {@code recipe}. */
    public static void alias(Class<? extends Block> type, String alias, String target){
        ObjectMap<String, String> map = aliases.get(type, ObjectMap::new);
        map.put(alias.toLowerCase(Locale.ROOT), target.toLowerCase(Locale.ROOT));
        //别名也要出现在选择面板里
        Prop prop = findIn(type, target.toLowerCase(Locale.ROOT));
        if(prop != null){
            ObjectMap<String, Prop> props = registry.get(type, ObjectMap::new);
            String key = alias.toLowerCase(Locale.ROOT);
            if(!props.containsKey(key)) props.put(key, new Prop(alias, prop.getter, prop.objectGetter, prop.setter));
        }
    }

    private static void put(Class<? extends Block> type, Prop prop){
        registry.get(type, ObjectMap::new).put(prop.name.toLowerCase(Locale.ROOT), prop);
    }

    private static void put(String blockName, Prop prop){
        byBlockName.get(blockName, ObjectMap::new).put(prop.name.toLowerCase(Locale.ROOT), prop);
    }

    // ==================== 查询 ====================

    /** 按方块类找属性; 找不到会沿父类往上找, 这样注册在父类型上的属性也能被子类型使用. */
    public static @Nullable Prop get(Building build, String name){
        if(build == null || build.block == null || name == null) return null;

        String key = name.toLowerCase(Locale.ROOT);

        for(Class<?> type = build.block.getClass(); type != null && Block.class.isAssignableFrom(type); type = type.getSuperclass()){
            Prop prop = findIn(type, key);
            if(prop != null) return prop;
        }

        //其次按方块内部名找 (JSON 方块/外部模组登记)
        ObjectMap<String, Prop> byName = byBlockName.get(build.block.name);
        return byName == null ? null : byName.get(key);
    }

    private static @Nullable Prop findIn(Class<?> type, String key){
        ObjectMap<String, Prop> map = registry.get(type);
        if(map == null) return null;

        Prop prop = map.get(key);
        if(prop != null) return prop;

        //别名
        ObjectMap<String, String> aliasMap = aliases.get(type);
        if(aliasMap != null && aliasMap.containsKey(key)){
            return map.get(aliasMap.get(key));
        }

        return null;
    }

    /** 有属性登记的方块类型, 按类名排序. */
    public static Seq<Class<?>> types(){
        Seq<Class<?>> types = new Seq<>();

        for(Class<?> type : registry.keys()){
            types.add(type);
        }

        return types.sort((a, b) -> a.getName().compareTo(b.getName()));
    }

    /** 某个方块类型登记的属性名 (原始大小写). */
    public static Seq<String> namesFor(Class<?> type){
        ObjectMap<String, Prop> map = registry.get(type);
        if(map == null) return new Seq<>();

        Seq<String> names = new Seq<>();
        for(Prop prop : map.values()){
            names.add(prop.name);
        }
        return names.sort();
    }


    /** 所有已注册的属性名 (去重后排序), 供 UI 的属性选择面板使用. 返回注册时的原始大小写. */
    public static Seq<String> allNames(){
        ObjectSet<String> seen = new ObjectSet<>();
        Seq<String> names = new Seq<>();

        for(ObjectMap<String, Prop> map : registry.values()){
            for(Prop prop : map.values()){
                if(seen.add(prop.name.toLowerCase(Locale.ROOT))){
                    names.add(prop.name);
                }
            }
        }

        return names.sort();
    }

    // ==================== 本方块的属性 ====================

    private static void registerModBlocks(){
        // ---- MultiCrafter: 多配方工厂 ----
        number(MultiCrafter.class, "recipe",
        b -> ((MultiCrafter.MultiCrafterBuild)b).currentRecipe,
        (b, v) -> b.configure(clamp((int)v, 0, ((MultiCrafter)b.block).recipes.length - 1)));

        number(MultiCrafter.class, "recipes", b -> ((MultiCrafter)b.block).recipes.length);
        number(MultiCrafter.class, "progress", b -> ((MultiCrafter.MultiCrafterBuild)b).progress);
        number(MultiCrafter.class, "warmup", b -> ((MultiCrafter.MultiCrafterBuild)b).warmup);
        number(MultiCrafter.class, "heat", b -> ((MultiCrafter.MultiCrafterBuild)b).heat);
        number(MultiCrafter.class, "craftTime", b -> ((MultiCrafter.MultiCrafterBuild)b).craftTime);

        //输出组: 返回 Seq, 逻辑里用 read 按位读取元素, sensor @size 取数量
        object(MultiCrafter.class, "outputItems", b -> {
            MultiCrafter.Recipe recipe = ((MultiCrafter.MultiCrafterBuild)b).getCurrentRecipe();
            if(recipe == null || recipe.outputItems == null) return null;

            Seq<Item> out = new Seq<>(recipe.outputItems.length);
            for(ItemStack stack : recipe.outputItems){
                if(stack != null) out.add(stack.item);
            }
            return out;
        });

        object(MultiCrafter.class, "outputLiquids", b -> {
            MultiCrafter.Recipe recipe = ((MultiCrafter.MultiCrafterBuild)b).getCurrentRecipe();
            if(recipe == null || recipe.outputLiquids == null) return null;

            Seq<Liquid> out = new Seq<>(recipe.outputLiquids.length);
            for(LiquidStack stack : recipe.outputLiquids){
                if(stack != null) out.add(stack.liquid);
            }
            return out;
        });

        object(MultiCrafter.class, "outputPayloads", b -> {
            MultiCrafter.Recipe recipe = ((MultiCrafter.MultiCrafterBuild)b).getCurrentRecipe();
            if(recipe == null || recipe.outputPayloads == null) return null;

            Seq<Object> out = new Seq<>(recipe.outputPayloads.length);
            for(PayloadStack stack : recipe.outputPayloads){
                if(stack != null) out.add(stack.item);
            }
            return out;
        });

        // ---- MultiAssembler: 多配方组装厂 ----
        number(MultiAssembler.class, "recipe",
        b -> ((MultiAssembler.MultiAssemblerBuild)b).selectedRecipe,
        (b, v) -> b.configure(clamp((int)v, -1, ((MultiAssembler)b.block).plans.size - 1)));

        number(MultiAssembler.class, "recipes", b -> ((MultiAssembler)b.block).plans.size);
        number(MultiAssembler.class, "tier", b -> ((MultiAssembler.MultiAssemblerBuild)b).currentTier);
        number(MultiAssembler.class, "progress", b -> ((MultiAssembler.MultiAssemblerBuild)b).progress);

        object(MultiAssembler.class, "plan", b -> {
            MultiAssembler.MultiAssemblerBuild build = (MultiAssembler.MultiAssemblerBuild)b;
            int index = build.resolveRecipe();
            return index >= 0 ? build.planAt(index).unit : null;
        });

        // ---- TerrainReclaimer: 地形回收器 ----
        number(TerrainReclaimer.class, "area",
        b -> ((TerrainReclaimer.TerrainReclaimerBuild)b).areaSize,
        (b, v) -> b.configure((int)v));

        number(TerrainReclaimer.class, "progress", b -> ((TerrainReclaimer.TerrainReclaimerBuild)b).progressFraction());
        object(TerrainReclaimer.class, "floor", b -> ((TerrainReclaimer)b.block).floor);

        // ---- LinkedBlock: 连链方块组 ----
        number(LinkedBlock.class, "links", b -> {
            LinkedBlock.LinkedBuild build = (LinkedBlock.LinkedBuild)b;
            return build.groupLeader == null ? build.groupSize : build.groupLeader.groupSize;
        });

        number(LinkedBlock.class, "leader", b -> ((LinkedBlock.LinkedBuild)b).groupLeader == null ? 1 : 0);
        object(LinkedBlock.class, "core", b -> ((LinkedBlock.LinkedBuild)b).linkedCore);

        // ---- LeverBlock: 拉杆 / 世界拉杆 ----
        number(LeverBlock.class, "value",
        b -> ((LeverBlock.LeverBuild)b).value,
        (b, v) -> ((LeverBlock.LeverBuild)b).mjSet("value", v));

        number(LeverBlock.class, "min",
        b -> ((LeverBlock.LeverBuild)b).min,
        (b, v) -> ((LeverBlock.LeverBuild)b).mjSet("min", v));

        number(LeverBlock.class, "max",
        b -> ((LeverBlock.LeverBuild)b).max,
        (b, v) -> ((LeverBlock.LeverBuild)b).mjSet("max", v));

        number(LeverBlock.class, "step",
        b -> ((LeverBlock.LeverBuild)b).step,
        (b, v) -> ((LeverBlock.LeverBuild)b).mjSet("step", v));

        number(LeverBlock.class, "percent", b -> {
            LeverBlock.LeverBuild build = (LeverBlock.LeverBuild)b;
            return build.max > build.min ? (build.value - build.min) / (build.max - build.min) : 0;
        });

        // ---- LogicRadar: 逻辑雷达 (每次转满一圈刷新一次扫描组) ----
        number(LogicRadar.class, "radius", b -> ((LogicRadar.LogicRadarBuild)b).fogRadius());
        object(LogicRadar.class, "targets", b -> ((LogicRadar.LogicRadarBuild)b).targets);
        object(LogicRadar.class, "buildings", b -> ((LogicRadar.LogicRadarBuild)b).buildings);
        object(LogicRadar.class, "units", b -> ((LogicRadar.LogicRadarBuild)b).units);
    }

    private static int clamp(int value, int min, int max){
        return max < min ? min : Math.max(min, Math.min(value, max));
    }
}
