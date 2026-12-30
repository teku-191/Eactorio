package momijiLib.planet;

import arc.Core;
import arc.graphics.Color;
import arc.scene.ui.layout.Table;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Scaling;
import mindustry.Vars;
import mindustry.ctype.Content;
import mindustry.ctype.UnlockableContent;
import mindustry.game.SectorInfo;
import mindustry.gen.Icon;
import mindustry.gen.Iconc;
import mindustry.gen.Tex;
import mindustry.type.Item;
import mindustry.type.ItemSeq;
import mindustry.type.ItemStack;
import mindustry.ui.dialogs.PlanetDialog;
import mindustry.type.Sector;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/**
 * 区块信息界面(左: 区块信息; 右: 资源统计).
 *
 * <p>布局参考发射界面: 左右两栏各自带滚动条. 未占领的区块只显示左栏并占满宽度.</p>
 *
 * <p>右栏的四类统计照搬原版统计界面({@code PlanetDialog.showStats}):
 * 储量、输入(import)、输出(export)、增长(production), 单位都是"每分钟".
 * 另外加一列"净增长" = 增长 - 输入, 正数标绿、负数标红、零不变.</p>
 *
 * @since 2026-12-02
 * @author Momiji142857 (with DeepSeek)
 */
public final class SectorInfoDialog{
    /** 增长数字用的绿色. */
    private static final Color growColor = Color.valueOf("6de26d");

    private SectorInfoDialog(){
    }

    public static void show(Sector sector){
        if(sector == null) return;

        BaseDialog dialog = new BaseDialog("@mj.sector.title");
        //用 ownsSector: 存档被删/清进度后不会再当成己方(否则右侧统计和遗弃按钮不该出现)
        boolean owned = PlanetUnwrap.ownsSector(sector);

        //一律用左右两栏. 移动端的尺寸/位置由"显示设置 → 区块信息界面"里的滑条决定,
        //桌面端保持原来的自适应算法.
        float sceneWidth = Core.scene == null ? 1280f : Core.scene.getWidth();
        float sceneHeight = Core.scene == null ? 800f : Core.scene.getHeight();
        boolean mobile = Core.app.isMobile();

        //移动端默认值按 95% 界面缩放实测调过(范围也放宽, 允许更小的宽度/高度)
        int widthPct = mobile ? LabSettings.intValue(LabSettings.sectorWidth, 50) : 100;
        int heightPct = mobile ? LabSettings.intValue(LabSettings.sectorHeight, 40) : 76;
        int insetPct = mobile ? LabSettings.intValue(LabSettings.sectorInset, 10) : 1;
        int leftPct = mobile ? LabSettings.intValue(LabSettings.sectorLeft, 50) : 50;

        float contentWidth = sceneWidth * widthPct / 100f;
        float leftWidth = contentWidth * leftPct / 100f;
        float wrapWidth = Math.max(140f, leftWidth - 56f);

        dialog.cont.table(main -> {
            main.defaults().growY().top();

            // ---- 左栏: 区块信息 ----
            main.table(left -> {
                left.top().margin(8f);

                left.pane(p -> {
                    p.top().left();
                    buildLeft(p, dialog, sector, wrapWidth);
                }).grow().scrollX(false);

            }).growX().uniformX().get().background(Tex.pane);

            // ---- 右栏: 资源统计(只有已占领的区块才有) ----
            if(owned){
                main.table(right -> {
                    right.top().margin(8f);

                    right.pane(p -> {
                        p.top().left();
                        buildRight(p, sector);
                    }).grow().scrollX(false);

                }).growX().uniformX().get().background(Tex.pane);
            }
        }).grow().pad(6f).row();

        //尺寸: 宽度/高度按配置走, 同时给上下各留一截, 避免盖住顶部资源栏和底部快捷栏
        float safeInset = sceneHeight * insetPct / 100f;
        float contentHeight = Math.min(sceneHeight * heightPct / 100f, sceneHeight - safeInset * 2f);

        dialog.getCell(dialog.cont)
            .width(Math.min(contentWidth, sceneWidth))
            .height(Math.max(160f, Math.min(contentHeight, 640f)));

        // ---- 底部按钮 ----
        //窄屏时按钮自动换行(原版在移动端也是这么处理的)
        dialog.buttons.defaults().size(150f, 46f).pad(2f);

        dialog.buttons.button("@mj.sector.enter", Icon.play, () -> {
            dialog.hide();
            //进入前把实验室/展开图全关掉, 否则会盖在新地图上面
            PlanetUnwrap.hideAll();
            PlanetUnwrap.enterSector(sector);
        });

        if(owned){
            dialog.buttons.button("@mj.sector.abandon", Icon.cancel, () -> abandon(dialog, sector));
        }

        dialog.buttons.button("@back", Icon.left, dialog::hide);
        dialog.addCloseListener();
        dialog.show();

        //UI 尺寸变化时重建一次, 让文本换行宽度跟着变(否则旋转屏幕后还是旧宽度)
        arc.Events.on(mindustry.game.EventType.ResizeEvent.class, event -> {
            if(dialog.isShown()){
                Core.app.post(() -> {
                    if(dialog.isShown()){
                        dialog.hide();
                        show(sector);
                    }
                });
            }
        });
    }

    /** 左栏: 名称、描述、灰字详情、资源、难度、尝试次数、游玩时间. */
    private static void buildLeft(Table p, BaseDialog dialog, Sector sector, float wrapWidth){
        p.table(title -> {
            title.add(sector.name()).style(Styles.defaultLabel).color(Color.white).left();
            title.add("[gray]（" + sector.id + "）").style(Styles.outlineLabel).padLeft(2f);

            //重命名: 规则和原版一致, 战役专属区块不允许改名
            if(sector.preset == null || !sector.preset.requireUnlock){
                title.button(Icon.pencilSmall, Styles.clearNonei, () -> {
                    Vars.ui.showTextInput("@sectors.rename", "@name", 32, sector.name(), value -> {
                        sector.setName(value);
                        sector.saveInfo();
                        dialog.hide();
                        show(sector);
                    });
                }).size(38f).padLeft(6f).tooltip("@sectors.rename");
            }

            //自定义图标: 和原版一样改 info.icon / info.contentIcon
            title.button(iconDrawable(sector), Styles.clearNonei, () -> showIconPicker(sector, dialog))
                .size(38f).padLeft(2f).tooltip("@sector.changeicon");
        }).left().growX().row();

        p.image().color(Color.darkGray).height(2f).growX().pad(6f, 0f, 6f, 0f).row();

        //描述
        String desc = sector.preset != null && sector.preset.description != null
            ? sector.preset.displayDescription()
            : Core.bundle.get("mj.sector.nodesc", "没有更多情报。");

        p.add(desc).style(Styles.outlineLabel).color(Color.lightGray).left().wrap().width(wrapWidth).padBottom(6f).row();

        //灰字详情(details)
        if(sector.preset != null && sector.preset.details != null && !sector.preset.hideDetails){
            p.add(sector.preset.details).style(Styles.outlineLabel).color(Color.darkGray)
                .left().wrap().width(wrapWidth).padBottom(8f).row();
        }

        //资源图标
        p.add("@mj.sector.resources").style(Styles.outlineLabel).color(Color.lightGray).left().padBottom(4f).row();

        p.table(res -> {
            res.left();

            Seq<UnlockableContent> list = sector.info == null ? new Seq<>() : sector.info.resources;

            if(list.isEmpty()){
                res.add("[gray]-").left();
                return;
            }

            int i = 0;

            for(UnlockableContent content : list){
                if(content == null) continue;

                res.image(content.uiIcon).size(30f).scaling(Scaling.fit).pad(2f);

                if(++i % 5 == 0) res.row();
            }
        }).left().growX().padBottom(8f).row();

        //难度: 有地图文件的读文件里的难度设置, 没有的话默认"中度"
        //直接跟原版走: Sector.displayThreat() 已经处理了预设难度/数字区块威胁/颜色文案
        p.add("难度: " + sector.displayThreat()).style(Styles.outlineLabel)
            .color(Color.lightGray).left().padBottom(4f).row();

        //尝试次数
        if(sector.info != null && sector.info.attempts > 0){
            p.add("尝试次数: [accent]" + sector.info.attempts)
                .style(Styles.outlineLabel).color(Color.lightGray).left().padBottom(4f).row();
        }

        //游玩时间
        try{
            if(sector.save != null){
                p.add("游玩时间: [accent]" + sector.save.getPlayTime())
                    .style(Styles.outlineLabel).color(Color.lightGray).left().padBottom(4f).row();
            }
        }catch(Throwable ignored){
        }
    }

    /** 右栏: 储量 / 输入 / 输出 / 增长 / 净增长. */
    private static void buildRight(Table p, Sector sector){
        SectorInfo info = sector.info;

        if(info == null){
            p.add("[gray]-").left();
            return;
        }

        //储量
        ItemSeq stored = sector.items();

        if(stored != null && stored.total > 0){
            p.add("@mj.sector.stored").style(Styles.outlineLabel).color(Color.lightGray).left().row();

            p.table(t -> {
                t.left();
                int i = 0;

                for(ItemStack stack : stored){
                    if(stack.amount <= 0) continue;

                    t.image(stack.item.uiIcon).size(28f).scaling(Scaling.fit).padRight(3f);
                    t.add("[lightgray]" + amount(stack.amount)).style(Styles.outlineLabel).padRight(8f);

                    if(++i % 3 == 0) t.row();
                }
            }).left().growX().padLeft(10f).padBottom(8f).row();
        }

        //输入 / 输出 / 增长
        stats(p, info.imports, "@mj.sector.import", "[scarlet]");
        stats(p, info.export, "@mj.sector.export", "[lightgray]");
        stats(p, info.production, "@mj.sector.production", "[#6de26d]");

        //净增长 = 增长 - 输入
        p.add("@mj.sector.net").style(Styles.outlineLabel).color(Color.lightGray).left().padTop(6f).row();

        p.table(t -> {
            t.left();
            int i = 0;

            for(Item item : Vars.content.items()){
                int net = perMinute(info.production, item) - perMinute(info.imports, item);

                if(net == 0) continue;

                t.image(item.uiIcon).size(28f).scaling(Scaling.fit).padRight(3f);
                t.add((net > 0 ? "[#6de26d]+" : "[scarlet]") + net + " [gray]" + Core.bundle.get("unit.perminute"))
                    .style(Styles.outlineLabel).padRight(8f);

                if(++i % 2 == 0) t.row();
            }

            if(i == 0){
                t.add("[gray]0").style(Styles.outlineLabel).left();
            }
        }).left().growX().padLeft(10f).row();
    }

    /** 一类统计(输入/输出/增长): 图标 + 每分钟数值. {@code colorTag} 是数值的颜色标记. */
    private static void stats(Table p, ObjectMap<Item, SectorInfo.ExportStat> map, String title, String colorTag){
        if(map == null || map.isEmpty()) return;

        p.add(title).style(Styles.outlineLabel).color(Color.lightGray).left().padTop(6f).row();

        p.table(t -> {
            t.left();
            int i = 0;

            for(Item item : Vars.content.items()){
                int value = perMinute(map, item);

                if(value <= 1) continue;

                t.image(item.uiIcon).size(28f).scaling(Scaling.fit).padRight(3f);
                t.add(colorTag + amount(value) + " [gray]" + Core.bundle.get("unit.perminute"))
                    .style(Styles.outlineLabel).padRight(8f);

                if(++i % 2 == 0) t.row();
            }

            if(i == 0){
                t.add("[gray]-").style(Styles.outlineLabel).left();
            }
        }).left().growX().padLeft(10f).row();
    }

    private static int perMinute(ObjectMap<Item, SectorInfo.ExportStat> map, Item item){
        if(map == null) return 0;

        SectorInfo.ExportStat stat = map.get(item);

        return stat == null ? 0 : (int)(stat.mean * 60f);
    }

    private static String amount(int value){
        return value >= 1000 ? String.format("%.1fk", value / 1000f) : String.valueOf(value);
    }

    /** 图标按钮的贴图: 和原版一样优先用 contentIcon, 其次 icon(小图标). */
    private static arc.scene.style.Drawable iconDrawable(Sector sector){
        if(sector.info == null) return Icon.noneSmall;

        if(sector.info.contentIcon != null){
            return new arc.scene.style.TextureRegionDrawable(sector.info.contentIcon.uiIcon);
        }

        if(sector.info.icon != null){
            arc.scene.style.Drawable drawable = Icon.icons.get(sector.info.icon + "Small");
            if(drawable != null) return drawable;
        }

        return Icon.noneSmall;
    }

    /** 自定义图标面板: 内容和原版选图标的对话框一致(内容图标 + 无). */
    private static void showIconPicker(Sector sector, BaseDialog parent){
        BaseDialog picker = new BaseDialog("@sector.changeicon");

        picker.cont.pane(t -> {
            t.top();
            //注意: 不能给整张表设 defaults().size(32f), 否则分割线那一格也会被钉成 32px 宽,
            //看起来就是"分割线只有一格那么短". 所以尺寸只设在按钮上.

            t.button(Icon.none, Styles.squareTogglei, () -> {
                sector.info.icon = null;
                sector.info.contentIcon = null;
                applyIcon(sector, picker, parent);
            }).size(32f).pad(2f).checked(b -> sector.info.icon == null && sector.info.contentIcon == null);

            float sceneWidth = Core.scene == null ? 600f : Core.scene.getWidth() * 0.85f;
            int cols = Math.max(6, (int)(sceneWidth / 36f));
            int i = 1;

            //内置图标: Icon.icons 里所有 "*Small" 的键, 去掉后缀就是 info.icon 的合法值
            Seq<String> bases = new Seq<>();

            for(String key : Icon.icons.keys()){
                if(key.endsWith("Small")) bases.add(key.substring(0, key.length() - "Small".length()));
            }

            bases.sort();

            for(String base : bases){
                arc.scene.style.Drawable drawable = Icon.icons.get(base + "Small");

                if(drawable == null) continue;

                t.button(drawable, Styles.squareTogglei, 28f, () -> {
                    sector.info.icon = base;
                    sector.info.contentIcon = null;
                    applyIcon(sector, picker, parent);
                }).size(32f).pad(2f).checked(b -> base.equals(sector.info.icon));

                if(++i % cols == 0) t.row();
            }

            //内容图标(物品/方块/液体/单位...)
            for(mindustry.ctype.ContentType type : Vars.defaultContentIcons){
                t.row();
                //分割线横穿整个界面: colspan 覆盖所有列, 并铺满宽度
                t.image().colspan(Math.max(cols, 1)).growX().height(3f).color(Color.darkGray).pad(6f, 0f, 6f, 0f).row();
                i = 0;

                for(UnlockableContent content : Vars.content.getBy(type).<UnlockableContent>as()){
                    if(content.isHidden() || !content.unlocked()) continue;

                    t.button(new arc.scene.style.TextureRegionDrawable(content.uiIcon), Styles.squareTogglei, 28f, () -> {
                        sector.info.icon = null;
                        sector.info.contentIcon = content;
                        applyIcon(sector, picker, parent);
                    }).size(32f).pad(2f).checked(b -> sector.info.contentIcon == content);

                    if(++i % cols == 0) t.row();
                }
            }
        }).grow();

        picker.buttons.button("@back", Icon.left, picker::hide).size(180f, 46f);
        picker.addCloseListener();
        picker.show();
    }
    /** 把图标包成等比缩放的小图片(否则会按贴图原尺寸显示). */
    private static arc.scene.ui.Image iconImage(arc.scene.style.Drawable drawable){
        arc.scene.ui.Image image = new arc.scene.ui.Image(drawable);
        image.setScaling(arc.util.Scaling.fit);
        return image;
    }

    private static void applyIcon(Sector sector, BaseDialog picker, BaseDialog parent){
        sector.saveInfo();
        picker.hide();
        parent.hide();
        show(sector);
    }

    /** 遗弃区块: 直接用原版的确认流程. */
    private static void abandon(BaseDialog dialog, Sector sector){
        PlanetDialog vanilla = Vars.ui == null ? null : Vars.ui.planet;

        if(vanilla == null) return;

        dialog.hide();
        vanilla.abandonSectorConfirm(sector, () -> {
            if(Vars.ui != null && Vars.ui.planet != null) Vars.ui.planet.hide();
        });
    }
}
