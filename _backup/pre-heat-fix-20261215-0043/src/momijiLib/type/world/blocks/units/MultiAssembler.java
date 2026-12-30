package momijiLib.type.world.blocks.units;

import arc.Core;
import arc.graphics.Color;
import arc.scene.ui.Image;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Scaling;
import arc.util.Strings;
import arc.util.io.Reads;
import arc.util.io.Writes;
import mindustry.content.UnitTypes;
import mindustry.gen.Building;
import mindustry.gen.Icon;
import mindustry.gen.Unit;
import mindustry.graphics.Pal;
import mindustry.type.PayloadStack;
import mindustry.type.UnitType;
import mindustry.ui.Fonts;
import mindustry.ui.Styles;
import mindustry.world.blocks.payloads.Payload;
import mindustry.world.blocks.units.UnitAssembler;
import mindustry.world.meta.Stat;
import mindustry.world.meta.StatValues;

import static mindustry.Vars.*;

/**
 * 多配方组装厂. 在 {@link UnitAssembler} 的基础上, 增加了"可自选配方"的能力:
 * <ul>
 *     <li>JSON 中通过 {@code assemblerRecipes} 配置任意条配方, 每条配方带独立的装配模块等级要求;</li>
 *     <li>点击方块会弹出配方选择面板, 面板按当前装配模块等级过滤配方;</li>
 *     <li>{@code strictModuleLevel} 控制过滤方式: true = 只显示等级恰好等于当前等级的配方,
 *     false = 显示等级小于等于当前等级的配方;</li>
 *     <li>玩家没有手动选择时, 自动选取当前等级下可用的最高等级配方, 行为与原版组装厂接近.</li>
 * </ul>
 *
 * JSON 示例:
 * <pre>
 * {
 *   "type": "MultiAssembler",
 *   "strictModuleLevel": true,
 *   "assemblerRecipes": [
 *     {"unit": "dagger", "time": 1200, "moduleLevel": 0, "requirements": ["router/10", "conveyor/10"]},
 *     {"unit": "mace",   "time": 1800, "moduleLevel": 1, "requirements": ["junction/10", "battery/5"]}
 *   ]
 * }
 * </pre>
 *
 * @since 2026-10-31
 * @see UnitAssembler
 * @author Momiji142857 (with DeepSeek)
 */
public class MultiAssembler extends UnitAssembler{

    //region JSON 配置

    /** 全部可选配方. 下标与父类的 {@code plans} 一一对应. */
    public AssemblerRecipe[] assemblerRecipes = {};

    /**
     * 配方过滤模式.
     * true  = 选择面板只显示模块等级恰好等于当前装配等级的配方 (默认);
     * false = 选择面板显示模块等级小于等于当前装配等级的所有配方.
     */
    public boolean strictModuleLevel = true;

    /** 配方选择面板的最大高度, 配方太多时超出部分可以滚动. */
    public float recipeListHeight = 150f;

    /** 配方按钮样式, 懒加载; 方块重载后贴图资源会重建, 因此不能做成 static. */
    private @Nullable TextButton.TextButtonStyle recipeStyle;

    //endregion

    public MultiAssembler(String name){
        super(name);

        //允许点击方块打开配方选择面板
        configurable = true;
        //蓝图/蓝图粘贴/放置时保留上次的选择
        saveConfig = true;
        //配方是数组下标, 交给逻辑改容易把状态改乱, 因此不开放逻辑配置
        logicConfigurable = false;
    }

    //region 初始化

    @Override
    public void init(){
        syncPlans();

        //玩家在面板里点选配方 -> configure(index) -> 服务端回调到这里
        config(Integer.class, (MultiAssemblerBuild build, Integer index) -> build.setSelected(index));

        super.init();
    }

    /**
     * 把 JSON 配方转换成父类使用的 {@link AssemblerUnitPlan}, 并保证下标一一对应.
     * 这样父类的容量计算、液体条、载荷校验等逻辑都能直接复用.
     */
    protected void syncPlans(){
        plans.clear();

        for(int i = 0; i < assemblerRecipes.length; i++){
            AssemblerRecipe recipe = assemblerRecipes[i];

            if(recipe == null || recipe.unit == null){
                Log.warn("[MultiAssembler] '@': assemblerRecipes[@] 缺少 unit 字段, 该配方已被跳过.", name, i);
                continue;
            }

            Seq<PayloadStack> requirements = new Seq<>();
            if(recipe.requirements != null){
                for(PayloadStack stack : recipe.requirements){
                    if(stack != null && stack.item != null){
                        requirements.add(stack);
                    }
                }
            }

            plans.add(new LeveledPlan(recipe.unit, Math.max(recipe.time, 1f), requirements, Math.max(recipe.moduleLevel, 0)));
        }

        if(plans.isEmpty()){
            Log.warn("[MultiAssembler] '@': assemblerRecipes 为空, 该方块不会生产任何单位.", name);
        }
    }

    @Override
    public void load(){
        super.load();

        //父类的 @Load 字段是按本方块的名字去找贴图的, 模组方块通常没有 side 贴图, 这里做一次兜底,
        //避免缺少贴图时整块显示成 error 贴图.
        if(!Core.atlas.has(name)){
            Log.warn("[MultiAssembler] '@' 缺少本体贴图, 临时使用原版组装厂的贴图.", name);
            region = Core.atlas.find("unit-assembler", region);
        }
        if(!Core.atlas.has(name + "-side1")){
            sideRegion1 = Core.atlas.find("unit-assembler-side1", region);
        }
        if(!Core.atlas.has(name + "-side2")){
            sideRegion2 = Core.atlas.find("unit-assembler-side2", region);
        }
        if(!Core.atlas.has(name + "-top")){
            topRegion = Core.atlas.find("unit-assembler-top", region);
        }
    }

    //endregion

    //region 统计信息

    @Override
    public void setStats(){
        super.setStats();

        //去掉父类按顺序罗列的配方表, 换成带"模块等级"的表
        stats.replace(Stat.output, table -> {
            table.row();

            for(int i = 0; i < plans.size; i++){
                LeveledPlan plan = (LeveledPlan)plans.get(i);
                table.table(Styles.grayPanel, t -> {
                    if(plan.unit.isBanned()){
                        t.image(Icon.cancel).color(Pal.remove).size(40).pad(10);
                        return;
                    }

                    if(!plan.unit.unlockedNow()){
                        t.image(Icon.lock).color(Pal.darkerGray).size(40).pad(10);
                        return;
                    }

                    t.image(plan.unit.uiIcon).scaling(Scaling.fit).size(40).pad(10f).left()
                        .with(img -> StatValues.withTooltip(img, plan.unit));

                    t.table(info -> {
                        info.left().defaults().left();
                        info.add(plan.unit.localizedName);
                        info.row();
                        info.add(Strings.autoFixed(plan.time / 60f, 1) + " " + Core.bundle.get("unit.seconds")).color(Color.lightGray);
                        info.row();
                        info.add(Core.bundle.format("multiassembler.level", plan.moduleLevel)).color(Color.lightGray);
                    }).left();

                    t.table(req -> {
                        req.right();
                        int count = 0;
                        for(PayloadStack stack : plan.requirements){
                            if(count > 0 && count % 4 == 0) req.row();
                            req.add(StatValues.stack(stack)).pad(4);
                            count++;
                        }
                    }).right().growX().pad(10f);
                }).growX().pad(5f);
                table.row();
            }
        });
    }

    //endregion

    //region 内部数据结构

    /** 带装配等级要求的配方计划. 继承父类计划, 因此可以直接塞进原版的 {@code plans} 里. */
    public static class LeveledPlan extends AssemblerUnitPlan{
        /** 需要的装配模块等级. */
        public int moduleLevel;

        public LeveledPlan(UnitType unit, float time, Seq<PayloadStack> requirements, int moduleLevel){
            super(unit, time, requirements);
            this.moduleLevel = moduleLevel;
        }
    }

    /**
     * JSON 配方定义.
     * 字段名刻意与父类 {@code plans} 里的字段错开, 避免以后覆盖原版字段时出现难以预测的问题.
     */
    public static class AssemblerRecipe{
        /** 产出的单位. */
        public UnitType unit;
        /** 生产时间, 单位是帧 (60 帧 = 1 秒). */
        public float time = 60f * 30f;
        /** 需要的装配模块等级; 0 表示不需要任何模块. */
        public int moduleLevel = 0;
        /** 载荷需求, 写法为 "方块名/数量" 或 "单位名/数量". */
        public @Nullable PayloadStack[] requirements;
    }

    //endregion

    public class MultiAssemblerBuild extends UnitAssemblerBuild{

        /** 玩家手动选中的配方下标; -1 表示自动选择. */
        public int selectedRecipe = -1;
        /** 缓存当前生效的配方下标; -2 表示需要重新计算. */
        protected int cachedRecipe = -2;
        /** 没有任何可用配方时的占位计划, 只用于绘制, 不会真正生产. */
        protected @Nullable AssemblerUnitPlan placeholderPlan;

        //region 配方解析

        public LeveledPlan planAt(int index){
            return (LeveledPlan)plans.get(index);
        }

        /** @return 该配方在当前模块等级下是否可用. */
        public boolean levelOk(LeveledPlan plan){
            return strictModuleLevel ? plan.moduleLevel == currentTier : plan.moduleLevel <= currentTier;
        }

        /**
         * 计算当前应当生产的配方下标.
         * 优先使用玩家选择 (前提是当前等级下可用), 否则自动取可用配方里等级最高的那条.
         *
         * @return 配方下标, -1 表示当前没有任何可用配方.
         */
        public int resolveRecipe(){
            if(cachedRecipe != -2) return cachedRecipe;

            int best = -1;

            if(selectedRecipe >= 0 && selectedRecipe < plans.size && levelOk(planAt(selectedRecipe))){
                best = selectedRecipe;
            }else{
                for(int i = 0; i < plans.size; i++){
                    LeveledPlan plan = planAt(i);
                    if(!levelOk(plan)) continue;
                    if(best == -1 || plan.moduleLevel > planAt(best).moduleLevel) best = i;
                }
            }

            cachedRecipe = best;
            return best;
        }

        @Override
        public AssemblerUnitPlan plan(){
            int index = resolveRecipe();
            //返回占位计划而不是 null: 父类的绘制、状态栏、逻辑传感器都会无条件读取 plan().unit
            return index >= 0 ? plans.get(index) : placeholder();
        }

        protected AssemblerUnitPlan placeholder(){
            if(placeholderPlan == null){
                UnitType type = plans.size > 0 ? plans.first().unit : UnitTypes.assemblyDrone;
                placeholderPlan = new AssemblerUnitPlan(type, 60f, new Seq<>());
            }
            return placeholderPlan;
        }

        public void setSelected(int index){
            int clamped = (index >= 0 && index < plans.size) ? index : -1;
            if(clamped == selectedRecipe) return;

            selectedRecipe = clamped;
            //换配方时清空进度, 避免"换配方偷进度"
            progress = 0f;
            cachedRecipe = -2;
        }

        /** 模块增删会改变装配等级, 等级变了要重新算一次配方. */
        @Override
        public void checkTier(){
            super.checkTier();
            cachedRecipe = -2;
        }

        /** 放置/蓝图粘贴时, 把放置计划里携带的配方选择恢复出来. */
        @Override
        public void playerPlaced(Object config){
            super.playerPlaced(config);

            if(config instanceof Number number){
                setSelected(number.intValue());
            }
        }

        //endregion

        //region 生产条件

        @Override
        public boolean shouldConsume(){
            //没有可用配方时完全停工, 同时让 efficiency 归零, 父类的进度条就不会走
            return resolveRecipe() >= 0 && super.shouldConsume();
        }

        @Override
        public boolean acceptPayload(Building source, Payload payload){
            return resolveRecipe() >= 0 && super.acceptPayload(source, payload);
        }

        @Override
        public boolean acceptUnitPayload(Unit unit){
            return resolveRecipe() >= 0 && super.acceptUnitPayload(unit);
        }

        @Override
        public void updateTile(){
            super.updateTile();

            if(resolveRecipe() < 0){
                progress = 0f;
            }
        }

        //endregion

        //region 界面

        @Override
        public void display(Table table){
            super.display(table);

            if(team != player.team()) return;

            table.row();
            table.table(info -> {
                info.left().defaults().left();
                info.add(Core.bundle.format("multiassembler.tier", currentTier)).color(Color.lightGray);
                info.row();

                int index = resolveRecipe();
                if(index >= 0){
                    info.add(Core.bundle.format("multiassembler.selected", planAt(index).unit.localizedName)).color(Color.lightGray);
                }else{
                    info.add(Core.bundle.get("multiassembler.none")).color(Pal.remove);
                }
            }).pad(4f).padLeft(0f).fillX().left();
        }

        @Override
        public void buildConfiguration(Table table){
            table.clearChildren();
            table.background(Styles.black6);
            table.top().left();
            table.margin(4f);

            //顶部: 当前等级 + 过滤模式
            table.table(head -> {
                head.left().defaults().left();
                head.add(Core.bundle.format("multiassembler.tier", currentTier)).row();
                head.add(Core.bundle.format(strictModuleLevel ? "multiassembler.mode.strict" : "multiassembler.mode.loose", currentTier))
                    .color(Color.lightGray);
            }).fillX().padBottom(4f);
            table.row();

            Table list = new Table();
            list.top().left();

            int shown = 0;
            for(int i = 0; i < plans.size; i++){
                LeveledPlan plan = planAt(i);
                if(!levelOk(plan) || !selectable(plan)) continue;

                final int index = i;
                TextButton button = new TextButton("");
                button.setStyle(style());
                buildRecipeRow(button, index);
                button.clicked(() -> configure(selectedRecipe == index ? -1 : index));
                button.update(() -> button.setChecked(resolveRecipe() == index));

                list.add(button).growX().pad(1f);
                list.row();
                shown++;
            }

            if(shown == 0){
                list.add(Core.bundle.get("multiassembler.empty")).color(Pal.remove).pad(10f);
            }

            ScrollPane pane = new ScrollPane(list, Styles.smallPane);
            pane.setScrollingDisabled(true, false);
            //移动端拖动滚动就靠这个; 关掉的话只剩右侧滑条可用 (桌面端滚轮走的是另一条 scrolled 监听, 不受影响)
            pane.setFlickScroll(true);
            pane.setOverscroll(false, false);
            pane.exited(() -> {
                if(pane.hasScroll()) Core.scene.setScrollFocus(null);
            });

            table.add(pane).maxHeight(recipeListHeight).growX();
        }

        /** 未解锁或被禁用的单位不显示在选择面板里. */
        protected boolean selectable(LeveledPlan plan){
            return plan.unit != null && !plan.unit.isBanned() && plan.unit.unlockedNow();
        }

        protected void buildRecipeRow(TextButton button, int index){
            LeveledPlan plan = planAt(index);

            button.clearChildren();
            button.left();
            button.marginLeft(6f).marginRight(6f).marginTop(2f).marginBottom(2f);

            button.add(new Image(plan.unit.uiIcon).setScaling(Scaling.fit)).size(32f).padRight(6f);

            Table info = new Table();
            info.left().defaults().left();
            info.add(plan.unit.localizedName);
            info.row();
            info.add(Strings.autoFixed(plan.time / 60f, 1) + " " + Core.bundle.get("unit.seconds")
                + "  " + Core.bundle.format("multiassembler.level", plan.moduleLevel)).color(Color.lightGray);
            info.row();

            if(plan.requirements != null && plan.requirements.size > 0){
                Table req = new Table();
                req.left();
                int count = 0;
                for(PayloadStack stack : plan.requirements){
                    if(count > 0 && count % 4 == 0) req.row();
                    req.add(StatValues.stack(stack)).padRight(2f);
                    count++;
                }
                info.add(req).padTop(2f);
            }

            button.add(info).growX().left();
        }

        protected TextButton.TextButtonStyle style(){
            if(recipeStyle == null){
                recipeStyle = new TextButton.TextButtonStyle(){{
                    up = Styles.none;
                    over = Styles.flatOver;
                    down = Styles.flatDown;
                    checked = Styles.flatDown;
                    font = Fonts.def;
                    fontColor = Color.white;
                    disabledFontColor = Color.gray;
                }};
            }
            return recipeStyle;
        }

        //endregion

        //region 序列化

        @Override
        public Object config(){
            return selectedRecipe;
        }

        @Override
        public byte version(){
            //父类版本是 1 (多了 commandPos); 这里升到 2, 额外写入选中的配方
            return 2;
        }

        @Override
        public void write(Writes write){
            super.write(write);
            write.i(selectedRecipe);
        }

        @Override
        public void read(Reads read, byte revision){
            super.read(read, revision);

            if(revision >= 2){
                selectedRecipe = read.i();
                if(selectedRecipe < -1 || selectedRecipe >= plans.size){
                    selectedRecipe = -1;
                }
            }

            cachedRecipe = -2;
        }

        //endregion
    }
}
