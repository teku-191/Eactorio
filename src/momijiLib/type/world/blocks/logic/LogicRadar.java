/* 作者: teku191, deepseek-flash */
package momijiLib.type.world.blocks.logic;

import arc.Core;
import arc.graphics.Color;
import arc.math.geom.Point2;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.ui.ImageButton;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.layout.Table;
import arc.struct.IntSet;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Tmp;
import arc.util.io.Reads;
import arc.util.io.Writes;
import mindustry.entities.Units;
import mindustry.entities.bullet.BulletType;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.gen.Tex;
import mindustry.gen.TimedKillc;
import mindustry.gen.Unit;
import mindustry.graphics.Drawf;
import mindustry.graphics.Pal;
import mindustry.type.UnitType;
import mindustry.ui.Styles;
import mindustry.world.blocks.defense.Radar;
import mindustry.world.blocks.defense.turrets.TractorBeamTurret;
import mindustry.world.blocks.defense.turrets.Turret;
import momijiLib.logic.RadarControl;

import static mindustry.Vars.*;

/**
 * 原版雷达 ({@link Radar}) 的模组版本, 额外提供逻辑可读的扫描结果,
 * 以及"连接炮台 -> 优先攻击选定单位类型"的功能.
 *
 * <p>雷达每转一圈 (按 {@code rotateSpeed * totalProgress} 累计角度) 扫描一次,
 * 把当前半径内的建筑和单位打包成对象组 (Seq). 逻辑里:</p>
 *
 * <pre>
 * mjget group radar "targets"
 * sensor count group @size
 * read obj group 0
 * </pre>
 *
 * <p>点击雷达可以打开配置界面:</p>
 * <ul>
 *   <li>上方是单位类型网格, 点击切换选择 (可多选), 附带反选/清空;</li>
 *   <li>下方是 {@code linkRadius} 范围内同队炮台列表, 点击切换连接.</li>
 * </ul>
 *
 * <p>连接信息与选中单位都编码进 {@code config()}, 所以能随蓝图 (Schematic) 保存;
 * 同时 {@code write/read} 了同样的数据, 存档也会保留.</p>
 */
public class LogicRadar extends Radar{

    /** 连接炮台的半径 (格). */
    public float linkRadius = 8f;

    /** config 数组格式标记: 连接炮台保存的是相对雷达自身的偏移 (旧格式第一项是单位数量 >= 0). */
    public static final int CONFIG_RELATIVE = -1;

    public LogicRadar(String name){
        super(name);

        // 没有它, 点击方块不会打开 buildConfiguration 面板
        configurable = true;

        // 配置: int[] —— 选中单位类型 id + 连接的炮台相对坐标
        config(int[].class, (LogicRadarBuild build, int[] data) -> build.applyConfig(data));
    }

    /**
     * 蓝图旋转/翻转时 (BuildPlan.pointConfig) 对相对坐标做同样的变换,
     * 让连接关系跟着蓝图一起转.
     */
    @Override
    public Object pointConfig(Object config, arc.func.Cons<Point2> transformer){
        if(config instanceof int[] arr && arr.length >= 2 && arr[0] == CONFIG_RELATIVE){
            int[] out = arr.clone();
            int i = 2 + Math.max(0, out[1]);

            if(i < out.length){
                int nTurrets = Math.max(0, out[i++]);
                for(int k = 0; k < nTurrets && i < out.length; k++){
                    int p = out[i];
                    Tmp.p1.set(Point2.x(p), Point2.y(p));
                    transformer.get(Tmp.p1);
                    out[i++] = Point2.pack(Tmp.p1.x, Tmp.p1.y);
                }
            }

            return out;
        }

        return config;
    }

    @Override
    public void load(){
        super.load();

        //没有专属贴图时借用原版雷达的贴图
        if(!region.found()) region = Core.atlas.find("radar");
        if(baseRegion == null || !baseRegion.found()) baseRegion = Core.atlas.find("radar-base");
        if(glowRegion == null || !glowRegion.found()) glowRegion = Core.atlas.find("radar-glow");
    }

    public class LogicRadarBuild extends RadarBuild{
        /** 上一次扫描时的累计旋转角度 (度). */
        public float lastScanAngle;

        /** 最近一次扫描的结果: 建筑 + 单位 / 仅建筑 / 仅单位. */
        public final Seq<Object> targets = new Seq<>();
        public final Seq<Object> buildings = new Seq<>();
        public final Seq<Object> units = new Seq<>();

        /** 选中的单位类型 id. */
        public final IntSet selectedUnits = new IntSet();
        /** 连接的炮台坐标 (Point2.pack). */
        public final IntSet linkedTurrets = new IntSet();

        @Override
        public void updateTile(){
            super.updateTile();

            if(rotateSpeed <= 0f) return;

            float angle = rotateSpeed * totalProgress;

            //每转满 360 度扫描一次 (与实际转速同步)
            if(angle - lastScanAngle >= 360f){
                while(angle - lastScanAngle >= 360f){
                    lastScanAngle += 360f;
                }
                scan();
            }
        }

        /** 扫描当前半径内的建筑与单位. */
        public void scan(){
            float r = fogRadius() * tilesize;

            buildings.clear();
            units.clear();
            targets.clear();

            if(r <= 0f) return;

            for(Building b : Groups.build){
                if(b.isAdded() && b.within(x, y, r)) buildings.add(b);
            }

            for(Unit u : Groups.unit){
                if(u.isAdded() && u.within(x, y, r)) units.add(u);
            }

            targets.addAll(buildings);
            targets.addAll(units);
        }

        // ==================== 配置 <-> 状态 ====================

        public int[] encodeConfig(){
            // 连接炮台用**相对雷达自身的偏移**保存: 复制蓝图会保持相对位置,
            // 不会像绝对坐标那样指回原位置 (复制源的炮塔).
            // 布局: [-1, nUnits, id..., nTurrets, pack...]  长度 = 3 + nUnits + nTurrets
            int[] arr = new int[3 + selectedUnits.size + linkedTurrets.size];
            arr[0] = CONFIG_RELATIVE;
            arr[1] = selectedUnits.size;
            int i = 2;
            for(IntSet.IntSetIterator it = selectedUnits.iterator(); it.hasNext;){
                arr[i++] = it.next();
            }
            arr[i++] = linkedTurrets.size;
            for(IntSet.IntSetIterator it = linkedTurrets.iterator(); it.hasNext;){
                int pos = it.next();
                arr[i++] = Point2.pack(Point2.x(pos) - tileX(), Point2.y(pos) - tileY());
            }
            return arr;
        }

        public void applyConfig(@Nullable int[] arr){
            selectedUnits.clear();
            linkedTurrets.clear();

            if(arr == null || arr.length < 2) return;

            boolean relative = arr[0] == CONFIG_RELATIVE;
            int i = relative ? 2 : 1;
            int nUnits = relative ? Math.max(0, arr[1]) : Math.max(0, arr[0]);

            for(int k = 0; k < nUnits && i < arr.length; k++){
                selectedUnits.add(arr[i++]);
            }

            if(i < arr.length){
                int nTurrets = Math.max(0, arr[i++]);
                for(int k = 0; k < nTurrets && i < arr.length; k++){
                    int pos = arr[i++];
                    if(relative){
                        // 相对偏移 -> 本雷达的绝对坐标
                        pos = Point2.pack(tileX() + Point2.x(pos), tileY() + Point2.y(pos));
                    }
                    linkedTurrets.add(pos);
                }
            }
        }

        @Override
        public Object config(){
            return encodeConfig();
        }

        @Override
        public byte version(){
            return 1;
        }

        @Override
        public void write(Writes write){
            super.write(write);

            write.s(selectedUnits.size);
            for(IntSet.IntSetIterator it = selectedUnits.iterator(); it.hasNext;){
                write.s(it.next());
            }

            write.s(linkedTurrets.size);
            for(IntSet.IntSetIterator it = linkedTurrets.iterator(); it.hasNext;){
                write.i(it.next());
            }
        }

        @Override
        public void read(Reads read, byte revision){
            super.read(read, revision);

            if(revision >= 1){
                selectedUnits.clear();
                linkedTurrets.clear();

                int nUnits = read.s();
                for(int i = 0; i < nUnits; i++){
                    selectedUnits.add(read.s());
                }

                int nTurrets = read.s();
                for(int i = 0; i < nTurrets; i++){
                    linkedTurrets.add(read.i());
                }
            }
        }

        // ==================== 炮台控制 ====================

        /**
         * 雷达现在是否在工作.
         *
         * <p>工作 = 还存在, 没被逻辑禁用 (enabled), 并且有电 (efficiency > 0).
         * 不工作的雷达对炮塔没有控制权; 其选中的目标也不会进入合并集合.</p>
         */
        public boolean working(){
            return isValid() && enabled && efficiency > 0f;
        }

        // ==================== 配置界面 ====================

        @Override
        public void buildConfiguration(Table table){
            table.clearChildren();
            table.background(Styles.black6);
            table.margin(6f);
            table.top().left();

            Seq<UnitType> unitTypes = content.units().select(u -> !u.isHidden() && !u.isBanned());

            Table grid = new Table();
            grid.top().left();

            int cols = 6;
            int index = 0;
            for(UnitType unit : unitTypes){
                ImageButton button = grid.button(Tex.whiteui, Styles.clearNoneTogglei, 40f, () -> {
                    if(selectedUnits.contains(unit.id)){
                        selectedUnits.remove(unit.id);
                    }else{
                        selectedUnits.add(unit.id);
                    }
                    configure(encodeConfig());
                }).size(40f).tooltip(unit.localizedName).get();

                button.getStyle().imageUp = new TextureRegionDrawable(unit.uiIcon);
                button.update(() -> button.setChecked(selectedUnits.contains(unit.id)));

                if(++index % cols == 0) grid.row();
            }

            ScrollPane pane = new ScrollPane(grid, Styles.smallPane);
            pane.setScrollingDisabled(true, false);
            pane.setOverscroll(false, false);
            table.add(pane).maxHeight(40f * 5f).width(40f * cols + 10f).row();

            table.table(bt -> {
                bt.button("@mjradar.invert", Styles.logict, () -> {
                    for(UnitType unit : unitTypes){
                        if(selectedUnits.contains(unit.id)){
                            selectedUnits.remove(unit.id);
                        }else{
                            selectedUnits.add(unit.id);
                        }
                    }
                    configure(encodeConfig());
                }).size(110f, 36f);

                bt.button("@mjradar.clear", Styles.logict, () -> {
                    selectedUnits.clear();
                    configure(encodeConfig());
                }).size(110f, 36f);
            }).growX().row();

            table.add("@mjradar.turrets.hint").left().padTop(4f).color(Color.lightGray).row();
        }

        // ==================== 连接炮台 (点击炮塔切换, 和逻辑处理器一致) ====================

        @Override
        public boolean onConfigureBuildTapped(Building other){
            //普通炮塔 (Turret) 和差扰这类 TractorBeamTurret 都可以连接
            if(other != null && other != this && (other.block instanceof Turret || other.block instanceof TractorBeamTurret)
            && other.team == team && other.within(x, y, linkRadius * tilesize)){
                int pos = Point2.pack(other.tileX(), other.tileY());

                if(linkedTurrets.contains(pos)){
                    linkedTurrets.remove(pos);
                }else{
                    linkedTurrets.add(pos);
                }

                configure(encodeConfig());
                return false;   // 保持当前配置界面打开
            }

            return super.onConfigureBuildTapped(other);
        }

        @Override
        public void drawConfigure(){
            super.drawConfigure();

            // 最大连接半径 (只在配置界面打开时被调用)
            Drawf.circles(x, y, linkRadius * tilesize);

            // 已连接的炮塔画框
            for(IntSet.IntSetIterator it = linkedTurrets.iterator(); it.hasNext;){
                int pos = it.next();
                Building b = world.build(Point2.x(pos), Point2.y(pos));
                if(b != null && b.team == team){
                    Drawf.square(b.x, b.y, b.block.size * tilesize / 2f + 1f, Pal.place);
                }
            }
        }
    }
}
