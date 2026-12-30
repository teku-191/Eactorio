package momijiLib.planet;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.Texture;
import arc.graphics.g2d.TextureRegion;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.ui.Image;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Scaling;
import arc.util.Tmp;
import mindustry.Vars;
import mindustry.ctype.UnlockableContent;
import mindustry.gen.Icon;
import mindustry.type.ItemStack;
import mindustry.type.ItemSeq;
import mindustry.type.Sector;
import mindustry.gen.Tex;
import mindustry.world.blocks.storage.CoreBlock;
import mindustry.ui.dialogs.LoadoutDialog;
import mindustry.type.Item;
import mindustry.type.Planet;
import arc.math.Mathf;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/**
 * 自定义发射界面(第一阶段: 三栏骨架 + 左栏信息 + 底部按钮 + 资源校验).
 *
 * <p>布局: 屏幕横向均分三份</p>
 * <pre>
 *  | 区块信息 |     目标地图     |  核心蓝图  |
 *  |  名称    |   (第二阶段)    | (第四阶段) |
 *  |  描述    |                 |            |
 *  |  资源    |                 |            |
 *  |  难度    |                 |            |
 * </pre>
 *
 * <p>右侧在 {@code planet.allowLaunchSchematics} 为假时不显示, 另外两栏自动变宽.</p>
 *
 * @since 2026-11-29
 * @author Momiji142857 (with DeepSeek)
 */
public final class LaunchDialog{
    /** 是否显示中栏地图: .msav 读取还没实现, 先关掉. */
    public static boolean enableMapPreview = true;

    /** 没有发射源时是否允许"免费发射"(原版语义: 首次登陆不扣资源). */
    public static boolean allowFreeLaunch = true;

    private LaunchDialog(){
    }

    /**
     * 打开发射界面.
     *
     * @param from 发射源扇区(可以为 null = 没有发射源)
     * @param to   目标扇区
     */
    public static void show(Sector from, Sector to){
        if(to == null) return;

        //"装满资源"是个开关(和原版一致): 开着就每次打开界面都按最大可装载量填满
        boolean maxResources = Core.settings.getBool("mj-launch-maxresources", true);

        if(maxResources && from != null && to.allowLaunchLoadout()){
            fillMax(to.planet, from);
        }

        BaseDialog dialog = new BaseDialog("@mj.launch.title");

        boolean schematics = to.planet != null && to.planet.allowLaunchSchematics;

        //先读一次地图文件: 中栏的图和左栏的资源都来自这一份数据
        MapFilePreview.Result mapFile = enableMapPreview ? MapFilePreview.read(to) : null;

        //三栏: 右侧不可用时只放两栏, 自动各自变宽
        dialog.cont.table(main -> {
            main.defaults().growY().top();

            // ---- 左栏: 区块信息 ----
            main.table(info -> {
                info.top().left().margin(8f);

                info.add(to.name()).style(Styles.defaultLabel).color(Color.white).left().wrap().row();
                info.image().color(Color.darkGray).height(2f).growX().pad(6f, 0f, 6f, 0f).row();

                //描述: 战役区块自带, 数字区块用通用文案
                String desc = to.preset != null && to.preset.description != null
                    ? to.preset.description
                    : Core.bundle.get("mj.launch.nodesc", "没有更多情报。");

                info.add(desc).style(Styles.outlineLabel).color(Color.lightGray)
                    .left().wrap().width(200f).padBottom(8f).row();

                //资源图标
                info.add("@mj.launch.resources").style(Styles.outlineLabel).color(Color.lightGray)
                    .left().padBottom(4f).row();

                info.table(res -> {
                    res.left();

                    //优先用地图文件里解析出来的矿物(和中间那张图的来源是同一份数据);
                    //没有地图文件才退回原版的扇区资源信息
                    Seq<UnlockableContent> list = mapFile != null && !mapFile.items.isEmpty()
                        ? mapFile.items
                        : (to.info == null ? new Seq<>() : to.info.resources);

                    if(list.isEmpty()){
                        res.add("[gray]-").left();
                        return;
                    }

                    int i = 0;

                    for(UnlockableContent content : list){
                        res.image(content.uiIcon).size(32f).scaling(Scaling.fit).pad(2f);
                        if(++i % 5 == 0) res.row();
                    }
                }).left().growX().row();

                //难度
                info.table(diff -> {
                    diff.left();

                    String difficulty = to.preset != null
                        ? Core.bundle.format("mj.launch.difficulty", (int)to.preset.difficulty)
                        : Core.bundle.get("mj.launch.difficulty.none", "难度: 未知");

                    diff.add(difficulty).style(Styles.outlineLabel).color(Color.lightGray).left();
                }).left().growX().row();
            }).growX().uniformX().get().background(Tex.pane);

            // ---- 中栏: 目标地图 ----
            //只有"有明确地图文件引用"的战役区块才可能有中栏; .msav 读取还没实现(阶段三),
            //所以现在一律不显示中栏, 左右两栏自动拼成整体.
            boolean showMap = mapFile != null && mapFile.pixmap != null;

            if(showMap){
                main.table(map -> {
                    map.top().margin(8f);

                    map.add("@mj.launch.map").style(Styles.outlineLabel).color(Color.lightGray)
                        .left().padBottom(4f).row();

                    Texture tex = new Texture(mapFile.pixmap);
                    tex.setFilter(Texture.TextureFilter.linear);
                    map.image(new TextureRegionDrawable(new TextureRegion(tex)))
                        .scaling(Scaling.fit)
                        .grow().minSize(0f).maxSize(420f).pad(4f).row();

                    map.add("[gray]" + (to.hasBase()
                        ? Core.bundle.get("mj.launch.own", "这里已经是你的区块")
                        : Core.bundle.get("mj.launch.new", "尚未占领"))).style(Styles.outlineLabel).row();
                }).growX().uniformX().get().background(Tex.pane);
            }

            // ---- 右栏: 核心蓝图(第四阶段接入) ----
            if(schematics){
                main.table(bp -> {
                    bp.top().margin(8f);

                    bp.add("@mj.launch.loadout").style(Styles.outlineLabel).color(Color.lightGray)
                        .left().padBottom(4f).row();

                    bp.image(Icon.lock).scaling(Scaling.fit).color(Color.darkGray)
                        .size(120f).pad(4f).row();

                    bp.add("[gray]" + Core.bundle.get("mj.launch.soon", "（开发中）")).style(Styles.outlineLabel).row();
                }).growX().uniformX().get().background(Tex.pane);
            }
        }).grow().pad(6f).minHeight(Core.scene == null ? 420f : Math.min(Core.scene.getHeight() * 0.62f, 560f)).row();

        // ---- 资源校验 ----
        ItemSeq need = requirements();
        boolean enough = canLaunch(from, need, schematics);

        //资源缺口: 固定留两行高度(物品多的时候也有位置), 数字格式与原版一致, 整体水平居中
        dialog.cont.table(miss -> {
            miss.center();

            if(from == null || need.toArray().length == 0){
                miss.add("[gray]" + Core.bundle.get("mj.launch.noreq", "本次发射不需要资源"))
                    .style(Styles.outlineLabel).center();
                return;
            }

            ItemSeq schems = schematicRequirement();
            ItemSeq launches = Vars.universe.getLaunchResources();
            int i = 0;

            for(ItemStack stack : need.toArray()){
                int as = schems.get(stack.item);
                int al = launches.get(stack.item);
                int have = from.info == null ? 0 : from.info.items.get(stack.item);

                //原版格式: 总数, 允许蓝图时后面跟 "[灰](发射资源 + 蓝图)"
                String amountStr = (al + as)
                    + (to.allowLaunchLoadout() ? "[gray] (" + al + " + " + as + ")" : "");

                miss.image(stack.item.uiIcon).size(30f).scaling(Scaling.fit).left();

                miss.add(have >= stack.amount
                    ? amountStr
                    : "[scarlet]" + Math.min(have, stack.amount) + "[lightgray]/" + amountStr)
                    .style(Styles.outlineLabel).padLeft(2f).left().padRight(4f);

                if(++i % 4 == 0) miss.row();
            }
        }).height(72f).growX().pad(2f, 8f, 2f, 8f).row();

        // ---- 底部按钮 ----
        dialog.buttons.defaults().size(150f, 46f).pad(2f);

        //资源配置: 打开原版的资源分配面板(LoadoutDialog)
        dialog.buttons.button("@resources", Icon.edit, () -> {
            if(from == null || from.info == null) return;

            ItemSeq schem = schematicRequirement();
            ItemSeq real = from.info.items.copy();
            schem.each(real::remove);

            Seq<ItemStack> out = Vars.universe.getLaunchResources().toSeq();

            LoadoutDialog edit = new LoadoutDialog();
            edit.show(capacity(to.planet), real, out, i -> i.unlocked(),
                out::clear, () -> {},
                () -> {
                    Vars.universe.updateLaunchResources(new ItemSeq(out));
                    dialog.hide();
                    show(from, to);      // 重新打开, 刷新资源清单
                });
            }).disabled(b -> Core.settings.getBool("mj-launch-maxresources", true) || from == null || to.planet == null || !to.allowLaunchLoadout());

        //装满资源
        //装满资源: 开关(和原版一致, 勾选时打开界面就自动填满, 此时禁止手动配置)
        dialog.buttons.button("@resources.max", Icon.add, Styles.togglet, () -> {
            boolean now = !Core.settings.getBool("mj-launch-maxresources", true);
            Core.settings.put("mj-launch-maxresources", now);

            if(now) fillMax(to.planet, from);

            dialog.hide();
            show(from, to);
        }).checked(b -> Core.settings.getBool("mj-launch-maxresources", true))
            .disabled(b -> from == null || to.planet == null || !to.allowLaunchLoadout());

        dialog.buttons.button("@back", Icon.left, dialog::hide);

        dialog.buttons.button("@mj.launch.confirm", Icon.upload, () -> {
            if(!canLaunch(from, need, schematics)){
                Log.info("[launch] 资源不足, 无法发射.");
                return;
            }

            dialog.hide();
            doLaunch(from, to);
        }).disabled(b -> !canLaunch(from, need, schematics));

        dialog.addCloseListener();
        dialog.show();
    }

    /** 蓝图部分的需求(不含发射资源). */
    private static ItemSeq schematicRequirement(){
        ItemSeq seq = new ItemSeq();

        try{
            var loadout = Vars.universe.getLastLoadout();
            if(loadout != null) seq.add(loadout.requirements());
        }catch(Throwable ignored){
        }

        return seq;
    }

    /** 发射容量 = 星球倍率 × 核心容量. */
    private static int capacity(Planet planet){
        if(planet == null) return 0;

        try{
            var loadout = Vars.universe.getLastLoadout();
            CoreBlock core = loadout != null && loadout.findCore() != null
                ? loadout.findCore()
                : (planet.defaultCore instanceof CoreBlock c ? c : null);

            if(core == null) return 0;

            return (int)(planet.launchCapacityMultiplier * core.itemCapacity);
        }catch(Throwable t){
            return 0;
        }
    }

    /** 把发射资源装满: 用发射源现有的物品, 扣掉蓝图需求, 再按容量截断. */
    private static void fillMax(Planet planet, Sector from){
        if(from == null || from.info == null) return;

        int cap = capacity(planet);
        if(cap <= 0) return;

        ItemSeq schem = schematicRequirement();
        ItemSeq result = new ItemSeq();

        for(Item item : Vars.content.items()){
            if(item == null || !item.unlocked()) continue;

            int have = from.info.items.get(item) - schem.get(item);
            if(have <= 0) continue;

            result.set(item, Mathf.clamp(have, 0, cap));
        }

        Vars.universe.updateLaunchResources(result);
    }

    /** 本次发射需要的资源: 蓝图需求 + 发射资源. */
    private static ItemSeq requirements(){
        ItemSeq need = new ItemSeq();

        try{
            var loadout = Vars.universe.getLastLoadout();

            if(loadout != null){
                need.add(loadout.requirements());
            }

            need.add(Vars.universe.getLaunchResources());
        }catch(Throwable t){
            Log.warn("[launch] 计算发射需求失败: @", t.getMessage());
        }

        return need;
    }

    /** 资源是否足够. */
    private static boolean canLaunch(Sector from, ItemSeq need, boolean schematics){
        if(from == null) return allowFreeLaunch;

        //发射源没有基地 → 原版也认为不能发射
        if(!from.hasBase()) return false;

        return from.info != null && from.info.items.has(need);
    }

    /** 把缺少的资源拼成一行文字. */
    private static String missingText(Sector from, ItemSeq need){
        StringBuilder sb = new StringBuilder();

        for(ItemStack stack : need.toArray()){
            int have = from.info == null ? 0 : from.info.items.get(stack.item);
            int miss = stack.amount - have;

            if(miss > 0){
                if(sb.length() > 0) sb.append("  ");
                sb.append(stack.item.localizedName).append(" ").append(have).append("/").append(stack.amount);
            }
        }

        return sb.length() == 0 ? "" : Core.bundle.get("mj.launch.missing", "缺少:") + " " + sb;
    }

    /** 真正执行发射: 扣资源 + 切换扇区. */
    private static void doLaunch(Sector from, Sector to){
        //发射前先把星球实验室/展开图/发射界面全部关掉, 否则会一直盖在新地图上面
        PlanetUnwrap.hideAll();

        try{
            if(from != null){
                var loadout = Vars.universe.getLastLoadout();

                if(loadout != null){
                    from.removeItems(loadout.requirements());
                }

                from.removeItems(Vars.universe.getLaunchResources());

                Vars.control.playSector(from, to);
            }else{
                //没有发射源: 原版的免费登陆
                Vars.universe.clearLoadoutInfo();
                Vars.control.playSector(to);
            }
        }catch(Throwable t){
            Log.err("[launch] 发射失败: @", t.getMessage());
        }
    }
}
