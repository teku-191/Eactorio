/* 作者: teku191, deepseek-flash */
package momijiLib.type.world.blocks.logic;

import arc.Core;
import arc.audio.Sound;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.TextureRegion;
import arc.math.Mathf;
import arc.scene.ui.Slider;
import arc.scene.ui.layout.Table;
import arc.struct.EnumSet;
import arc.util.Nullable;
import arc.util.Strings;
import arc.util.Time;
import arc.util.io.Reads;
import arc.util.io.Writes;
import mindustry.gen.Sounds;
import mindustry.gen.Building;
import mindustry.gen.Bullet;
import mindustry.gen.Icon;
import mindustry.gen.Player;
import mindustry.mod.Mods.LoadedMod;
import mindustry.ui.Styles;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.meta.BlockFlag;
import mindustry.world.meta.BlockGroup;

import java.nio.ByteBuffer;
import java.util.Locale;

import static mindustry.Vars.*;

/**
 * 拉杆方块.
 *
 * <p>点击时打开配置面板: 上限 / 下限 / 精度 / 滑条, 并显示滑条当前对应的数值.
 * 数值可以通过模组逻辑 ({@code mjget "value"} / {@code mjset "value" v}) 读写.</p>
 *
 * <p>当 {@code privileged = true} 时是"世界拉杆": 面板里只保留滑条和重置按钮 (上限/下限/精度
 * 由世界处理器用 {@code mjset} 设置). 滑条始终可用, 只是数值范围由世界处理器决定.</p>
 */
public class LeverBlock extends Block{

    /** 新建时的默认值, 可在 JSON 里覆盖. */
    public float defaultMin = 0f, defaultMax = 100f, defaultStep = 1f, defaultValue = 0f;

    /** 手柄贴图名 (留空表示不绘制). 会自动尝试模组前缀版本. */
    public String handleSprite = "";
    /** true = 垂直移动 (最大在上), false = 水平移动 (最大在右). */
    public boolean handleVertical = false;
    /** 手柄距离建筑中心的距离, 单位是格; 两端共用. */
    public float handleDistance = 0.5f;
    /** true = 手柄平滑跟随 (慢起快追); false = 瞬间跟随. */
    public boolean handleSmooth = true;

    /** true = 滑条按精度一档一档地跳; false = 滑条连续滑动 (数值仍按精度对齐). */
    public boolean discreteSlider = false;

    /** 每移动一个精度播放的音效. */
    public @Nullable Sound stepSound = null;
    /** 经过中点时播放的音效; 留空则复用 stepSound. */
    public @Nullable Sound centerSound = null;
    /** 音效音量. */
    public float soundVolume = 0.5f;

    /** 解析好的手柄贴图, 没有则为 null. */
    public @Nullable TextureRegion handleRegion;

    public LeverBlock(String name){
        super(name);

        //update 必须为 true (或者 destructible 为 true), 否则 hasBuilding() 为 false,
        //放置后不会创建 Building 实例, 点击自然没有配置界面
        update = true;
        solid = true;
        configurable = true;
        group = BlockGroup.logic;
        sync = true;
        flags = EnumSet.of(BlockFlag.synced);

        //设置项 (上下限/精度/数值) 一起走 byte[], 滑条单独走 Float
        config(byte[].class, (LeverBuild build, byte[] data) -> build.apply(data));
        config(Float.class, (LeverBuild build, Float value) -> build.setValue(value));
    }

    /** 世界方块是否处于"可编辑"状态; 普通方块永远为 true. */
    public boolean accessible(){
        return !privileged || state.rules.editor || state.playtestingMap != null || state.rules.allowEditWorldProcessors;
    }

    @Override
    public boolean canBreak(Tile tile){
        return accessible();
    }

    @Override
    public boolean checkForceDark(Tile tile){
        return !accessible();
    }

    @Override
    public void load(){
        super.load();

        //没有专属贴图时借用原版方块, 避免显示成错误贴图
        if(!region.found()){
            region = Core.atlas.find(privileged ? "world-processor" : "router");
        }
        uiIcon = fullIcon = region;

        handleRegion = findSprite(handleSprite);
    }

    /** 解析手柄贴图: 先按原名找, 再尝试加模组前缀 (模组贴图打包时会带上前缀). */
    private @Nullable TextureRegion findSprite(@Nullable String name){
        if(name == null || name.isEmpty() || Core.atlas == null) return null;

        TextureRegion found = Core.atlas.find(name);
        if(found.found()) return found;

        LoadedMod mod = mods.getMod(momijiLib.LibLoad.class);
        if(mod != null){
            found = Core.atlas.find(mod.name + "-" + name);
            if(found.found()) return found;
        }

        return null;
    }

    public class LeverBuild extends Building{
        public float min = defaultMin, max = defaultMax, step = defaultStep, value = defaultValue;

        /** 可编辑状态下最后一次设定的值; 世界拉杆在不可编辑时重置会回到这里. */
        public float savedMin = defaultMin, savedMax = defaultMax, savedStep = defaultStep, savedValue = defaultValue;

        /** 重置按钮的双击确认状态 (纯 UI 状态, 不保存). */
        public boolean resetArmed;
        public long resetArmTime;

        /** 手柄显示位置 0~1 与速度, 用于平滑跟随 (纯客户端表现). */
        private float visualT;
        private float visualVel;

        {
            normalize();
            visualT = ratio(value);
        }

        /**
         * 修正非法状态: 上下限可以取负值; 但 {@code max <= min} 视为非法, 直接回退到默认上下限.
         *
         * @return 是否因为非法输入而回退到了默认值
         */
        private boolean normalize(){
            if(max <= min){
                min = defaultMin;
                max = defaultMax;

                //默认值本身也可能非法, 兜底成一个合法区间
                if(max <= min){
                    min = 0f;
                    max = 100f;
                }

                if(step <= 0f) step = defaultStep > 0f ? defaultStep : 1f;
                value = Mathf.clamp(defaultValue, min, max);
                return true;
            }

            boolean reset = false;
            if(step <= 0f){
                step = defaultStep > 0f ? defaultStep : 0.01f;
                reset = true;
            }

            value = Mathf.clamp(value, min, max);
            return reset;
        }

        /** 可编辑时记录"最后设定的值", 供世界拉杆在不可编辑时重置使用. */
        private void remember(){
            //构造期间 Building.block 还没有赋值, 直接跳过 (字段初始值已经是默认值)
            if(block == null) return;

            if(((LeverBlock)block).accessible()){
                savedMin = min;
                savedMax = max;
                savedStep = step;
                savedValue = value;
            }
        }

        public void setValue(float v){
            value = Mathf.clamp(v, min, max);
            remember();
        }

        /** 应用完整的设置 (来自 byte[] 配置). */
        public void apply(byte[] data){
            ByteBuffer buf = ByteBuffer.wrap(data);
            min = buf.getFloat();
            max = buf.getFloat();
            step = buf.getFloat();
            value = buf.getFloat();
            normalize();
            remember();
        }

        public byte[] encode(){
            ByteBuffer buf = ByteBuffer.allocate(16);
            buf.putFloat(min);
            buf.putFloat(max);
            buf.putFloat(step);
            buf.putFloat(value);
            return buf.array();
        }

        @Override
        public Object config(){
            return encode();
        }

        // ==================== 保存 / 读取 ====================

        @Override
        public byte version(){
            return 2;
        }

        @Override
        public void write(Writes write){
            super.write(write);
            write.f(min);
            write.f(max);
            write.f(step);
            write.f(value);

            write.f(savedMin);
            write.f(savedMax);
            write.f(savedStep);
            write.f(savedValue);
        }

        @Override
        public void read(Reads read, byte revision){
            super.read(read, revision);

            if(revision >= 1){
                min = read.f();
                max = read.f();
                step = read.f();
                value = read.f();
                normalize();
            }

            if(revision >= 2){
                savedMin = read.f();
                savedMax = read.f();
                savedStep = read.f();
                savedValue = read.f();
            }else{
                savedMin = min;
                savedMax = max;
                savedStep = step;
                savedValue = value;
            }
        }

        // ==================== 绘制 ====================

        @Override
        public void draw(){
            super.draw();

            LeverBlock lever = (LeverBlock)block;
            if(lever.handleRegion == null) return;

            float target = ratio(value);

            if(lever.handleSmooth){
                //弹簧跟随: 初始速度为 0, 所以先慢后快, 接近目标时再减速
                float delta = Time.delta;
                visualVel += (target - visualT) * 120f * delta;
                visualVel -= visualVel * 18f * delta;
                visualT = Mathf.clamp(visualT + visualVel * delta);
            }else{
                visualT = target;
                visualVel = 0f;
            }

            //按百分比而不是数值移动: 最小 -d, 中间 0, 最大 +d
            float off = (visualT - 0.5f) * 2f * lever.handleDistance * tilesize;

            float dx = lever.handleVertical ? 0f : off;
            float dy = lever.handleVertical ? off : 0f;

            Draw.rect(lever.handleRegion, x + dx, y + dy);
        }

        // ==================== 配置面板 ====================

        @Override
        public void buildConfiguration(Table table){
            LeverBlock block = (LeverBlock)LeverBuild.this.block;

            table.clearChildren();
            table.background(Styles.black6);
            table.margin(4f);
            table.top().left();

            boolean editable = !block.privileged || block.accessible();

            //只有可编辑时才显示上下限/精度
            if(editable){
                table.table(t -> {
                    t.defaults().pad(2f);

                    t.add(Core.bundle.get("lever.max", "max")).left();
                    t.field(Strings.autoFixed(max, 2), s -> {
                        max = Strings.parseFloat(s, max);
                        applySettings(table);
                    }).width(80f);

                    t.add(Core.bundle.get("lever.min", "min")).left();
                    t.field(Strings.autoFixed(min, 2), s -> {
                        min = Strings.parseFloat(s, min);
                        applySettings(table);
                    }).width(80f);

                    t.add(Core.bundle.get("lever.step", "step")).left();
                    t.field(Strings.autoFixed(step, 2), s -> {
                        step = Strings.parseFloat(s, step);
                        applySettings(table);
                    }).width(80f);
                }).left().row();
            }

            //滑条用 0~1 归一化, 这样改变上下限时不需要重建面板
            table.table(t -> {
                //discreteSlider 打开时用归一化的精度作为步长, 滑条就会一档一档地跳
                float sliderStep = ((LeverBlock)block).discreteSlider
                    ? Mathf.clamp(step / Math.max(0.0001f, max - min), 0.0001f, 1f)
                    : 0.001f;

                Slider slider = new Slider(0f, 1f, sliderStep, false);
                slider.setValue(ratio(value), false);
                slider.moved(r -> {
                    float v = snap(min + r * (max - min));
                    float mid = (min + max) / 2f;

                    boolean crossed = (value < mid && v >= mid) || (value > mid && v <= mid);
                    boolean stepped = step > 0f && Math.abs(v - value) >= step * 0.5f;

                    setValue(v);
                    configure(v);

                    if(crossed){
                        playSound(true, v);
                    }else if(stepped){
                        playSound(false, v);
                    }
                });

                t.add(slider).growX().padRight(8f);
                t.label(() -> panelTick(slider, table)).width(120f).left();
            }).growX().row();

            //重置按钮 (点两次确认)
            table.table(t -> {
                t.button(Icon.refresh, Styles.emptyi, () -> clickReset(table)).size(36f);
            }).left();

            if(resetArmed){
                table.row();
                table.add(Core.bundle.get("lever.reset.hint", "click again to reset"))
                .color(Color.orange).left().padTop(4f);
            }
        }

        /** 滑条反馈音: 中点为 1.0, 两端 0.75 / 1.25, 中间平滑过渡. */
        private void playSound(boolean center, float v){
            LeverBlock lever = (LeverBlock)block;

            Sound sound = center
                ? (lever.centerSound != null ? lever.centerSound : lever.stepSound)
                : lever.stepSound;

            if(sound == null || sound == Sounds.none) return;

            float pitch = center ? 1f : 0.75f + 0.5f * ratio(v);
            sound.at(x, y, pitch, lever.soundVolume);
        }

        /** 每帧的界面维护: 重置超时、外部数值同步. */
        private String panelTick(Slider slider, Table table){
            if(resetArmed && Time.timeSinceMillis(resetArmTime) > 1000L){
                resetArmed = false;
                refreshPanel(table);
            }

            //值被逻辑/别人改动时同步滑条位置 (拖动中不要抢)
            if(!slider.isDragging()){
                float r = ratio(value);
                if(Math.abs(slider.getValue() - r) > 0.0005f){
                    slider.setValue(r, false);
                }
            }

            return Core.bundle.format("lever.value", formatValue());
        }

        private void clickReset(Table table){
            if(resetArmed && Time.timeSinceMillis(resetArmTime) <= 1000L){
                resetArmed = false;
                doReset();
            }else{
                resetArmed = true;
                resetArmTime = Time.millis();
            }

            refreshPanel(table);
        }

        private void doReset(){
            LeverBlock lever = (LeverBlock)block;

            if(lever.privileged && !lever.accessible()){
                //世界拉杆在不可编辑时: 回到编辑器里最后设定的值
                min = savedMin;
                max = savedMax;
                step = savedStep;
                value = savedValue;
            }else{
                min = lever.defaultMin;
                max = lever.defaultMax;
                step = lever.defaultStep;
                value = lever.defaultValue;
                normalize();
                remember();
            }

            normalize();
            configure(encode());
        }

        private void applySettings(Table table){
            boolean reset = normalize();
            if(!reset) remember();

            configure(encode());

            //非法输入回退后重建面板, 让输入框显示真实生效的数值
            if(reset) refreshPanel(table);
        }

        /** 延迟一帧重建面板 (避免在回调里直接销毁正在处理的控件). */
        private void refreshPanel(Table table){
            Core.app.post(() -> {
                if(table.parent != null){
                    buildConfiguration(table);
                    table.pack();
                }
            });
        }

        private float ratio(float v){
            return max > min ? Mathf.clamp((v - min) / (max - min)) : 0f;
        }

        /** 把滑条给出的数值按精度对齐. */
        private float snap(float v){
            v = Mathf.clamp(v, min, max);
            if(step > 0f){
                v = Mathf.clamp(Mathf.round(v / step) * step, min, max);
            }
            return v;
        }

        private String formatValue(){
            int decimals = step >= 1f ? 0 : step >= 0.1f ? 1 : 2;
            return Strings.autoFixed(value, decimals);
        }

        // ==================== 世界方块特性 ====================

        @Override
        public boolean displayable(){
            return true;
        }

        @Override
        public boolean shouldShowConfigure(Player player){
            return true;
        }

        @Override
        public void onConfigureClosed(){
            resetArmed = false;
        }

        @Override
        public boolean collide(Bullet other){
            return !block.privileged || block.destructible;
        }

        @Override
        public void damage(float damage){
            if(!block.privileged || block.destructible){
                super.damage(damage);
            }
        }

        @Override
        public boolean canPickup(){
            return false;
        }

        // ==================== 模组逻辑属性 ====================

        public double mjGet(String name){
            return switch(name.toLowerCase(Locale.ROOT)){
                case "value" -> value;
                case "min" -> min;
                case "max" -> max;
                case "step", "precision" -> step;
                case "percent" -> max > min ? (value - min) / (max - min) : 0;
                default -> Double.NaN;
            };
        }

        public boolean mjSet(String name, double v){
            switch(name.toLowerCase(Locale.ROOT)){
                case "value" -> setValue((float)v);
                case "min" -> min = (float)v;
                case "max" -> max = (float)v;
                case "step", "precision" -> step = (float)v;
                default -> {
                    return false;
                }
            }

            normalize();
            remember();

            //值走 Float 通道, 其它走完整设置, 都能保证联机同步
            if("value".equalsIgnoreCase(name)){
                configure(value);
            }else{
                configure(encode());
            }
            return true;
        }
    }
}
