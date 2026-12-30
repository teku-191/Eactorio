package momijiLib.planet;

import arc.Core;
import arc.Events;
import arc.scene.Element;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Table;
import arc.util.Log;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.content.Planets;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.game.EventType.ResizeEvent;
import mindustry.gen.Icon;
import mindustry.type.Planet;
import mindustry.ui.dialogs.PlanetDialog;

/**
 * 星球实验室: 注册纯外观示例星球, 并把预览入口挂到原版星球界面上.
 *
 * <p>四颗示例星球都是 {@code visible = false} 的: 常规战役星图里完全看不到它们,
 * 只有打开 {@link PlanetPreviewDialog} 时才会被临时点亮. 这样加星球不会影响
 * 任何原版界面和存档.</p>
 *
 * <p>入口是原版 {@code PlanetDialog} 底部按钮栏里的"星球实验室". 每次对话框显示时
 * 都要重新插一次, 因为 {@code PlanetDialog.rebuildButtons()} 会把整排按钮清空重建
 * (窗口尺寸变化时也会调用).</p>
 *
 * @since 2026-11-20
 * @author Momiji142857 (with DeepSeek)
 */
public final class PlanetLab{
    /** 预览按钮的标记名, 用来避免重复插入. */
    public static final String BUTTON_NAME = "mj-planet-preview-button";
    /** 补充的科技树按钮标记名(原版那个只在 look 模式显示). */
    public static final String TREE_BUTTON_NAME = "mj-planet-techtree-button";

    public static @Nullable Planet verdant, ember, glacius, aether;
    public static @Nullable PlanetPreviewDialog preview;

    private PlanetLab(){
    }

    /** 在 {@code loadContent()} 里调用: 此时 {@code content.currentMod} 已就位, 星球名会自动带上模组前缀. */
    public static void load(){
        if(verdant != null) return;

        verdant = PlanetVisual.create("verdant", Planets.sun, 1f, PlanetVisual.Style.terran, 1337, 5);
        ember = PlanetVisual.create("ember", Planets.sun, 0.85f, PlanetVisual.Style.volcanic, 4242, 5);
        glacius = PlanetVisual.create("glacius", Planets.sun, 0.9f, PlanetVisual.Style.glacial, 9091, 5);
        aether = PlanetVisual.create("aether", Planets.sun, 1.15f, PlanetVisual.Style.gas, 2024, 4);

        Log.info("[MomijiLib] 星球实验室: 已创建 4 颗纯外观星球 (@, @, @, @), 默认不参与渲染.",
            verdant.name, ember.name, glacius.name, aether.name);
    }

    /** 在 {@code init()} 里调用: 客户端内容加载完成后创建对话框并挂按钮. */
    public static void initUI(){
        Events.on(ClientLoadEvent.class, e -> {
            preview = new PlanetPreviewDialog();

            //关闭实验室时保险起见也收一下原版界面: 替换模式下"返回"应该直接回菜单/游戏
            preview.hidden(() -> {
                if(replacing() && Vars.ui != null && Vars.ui.planet != null && Vars.ui.planet.isShown()){
                    Vars.ui.planet.hide();
                }
            });

            if(Vars.ui != null && Vars.ui.planet != null){
                Vars.ui.planet.shown(PlanetLab::onPlanetDialogShown);
                //窗口尺寸变化时 PlanetDialog 会重建整排按钮, 需要再插一次.
                //我们的监听器注册得比 PlanetDialog 自己的晚, 所以会在它重建之后执行.
                Events.on(ResizeEvent.class, event -> {
                    if(Vars.ui.planet != null && Vars.ui.planet.isShown()){
                        addPreviewButton();
                    }
                });
            }
        });
    }

    /**
     * 星球界面显示时: 挂按钮 + 处理两个"界面替换"开关.
     *
     * <ul>
     *     <li>{@code replaceCampaign}: 进入战役的星球界面就直接跳进星球实验室(等价于点我们的按钮);</li>
     *     <li>{@code replaceMap}: 游戏内打开行星地图时, 先开实验室再开当前星球的展开图.</li>
     * </ul>
     */
    public static void onPlanetDialogShown(){
        addPreviewButton();

        PlanetDialog dialog = Vars.ui == null ? null : Vars.ui.planet;
        if(dialog == null || dialog.mode != PlanetDialog.Mode.look) return;

        boolean inGame = Vars.state != null && Vars.state.isGame();

        if(inGame){
            if(LabSettings.enabled(LabSettings.replaceMap)
                && Vars.state.getSector() != null && Vars.state.getSector().planet != null){

                Planet planet = Vars.state.getSector().planet;

                //推到下一帧再处理: 先收起原版界面, 再开我们的界面.
                //否则原版界面会被后加入的我们盖住/盖住我们, 出现层级错乱(关闭一层又回到另一层).
                Core.app.post(() -> {
                    Vars.ui.planet.hide();
                    openLabThenUnwrap(planet);
                });
            }
        }else if(LabSettings.enabled(LabSettings.replaceCampaign)){
            //本帧星球界面还在显示自己, 下一帧收起它再拉起实验室
            Core.app.post(() -> {
                Vars.ui.planet.hide();
                showOrUnwrap();
            });
        }
    }

    /** 先显示实验室, 下一帧再叠上展开图(同帧连开会互相顶掉). */
    public static void openLabThenUnwrap(Planet planet){
        if(preview == null || planet == null) return;

        preview.select(planet);
        preview.show();

        Core.app.post(() -> PlanetUnwrap.show(planet));
    }

    /** 两个替换开关都开着时, 关掉实验室就等于退出到菜单/游戏, 不再回到原版界面. */
    public static boolean replacing(){
        return LabSettings.enabled(LabSettings.replaceCampaign) || LabSettings.enabled(LabSettings.replaceMap);
    }

    /** 把入口按钮插到原版星球界面的按钮栏里(界面替换后需要在新实例上重新插一次). */
    public static void addPreviewButton(){
        if(Vars.ui == null || Vars.ui.planet == null || preview == null) return;

        Table buttons = Vars.ui.planet.buttons;

        if(!hasButton(buttons, BUTTON_NAME)){
            TextButton button = buttons.button("@mj.planet.preview", Icon.zoom, PlanetLab::showOrUnwrap)
                .size(200f, 54f).pad(2f).bottom().get();
            button.name = BUTTON_NAME;
        }

        //和原版的科技树按钮交换位置: 我们的按钮排在"返回"后面, 科技树挪到最后.
        swapWithTechtree(buttons);
    }

    /** 把我们的按钮和原版科技树按钮换位(两者都存在时才生效). */
    private static void swapWithTechtree(Table buttons){
        arc.struct.Seq<arc.scene.ui.layout.Cell> cells = buttons.getCells();

        int ours = -1, tree = -1;
        String treeLabel = Core.bundle == null ? "techtree" : Core.bundle.get("techtree");

        for(int i = 0; i < cells.size; i++){
            Element child = cells.get(i).get();

            if(child == null) continue;

            if(BUTTON_NAME.equals(child.name)){
                ours = i;
            }else if(child instanceof TextButton tb && treeLabel.contentEquals(tb.getText())){
                tree = i;
            }
        }

        if(ours >= 0 && tree >= 0 && ours != tree){
            cells.swap(ours, tree);
            buttons.invalidateHierarchy();
        }
    }

    private static boolean hasButton(Table buttons, String name){
        for(Element child : buttons.getChildren()){
            if(name.equals(child.name)) return true;
        }
        return false;
    }

    /**
     * 按钮行为: 发射台目标选择模式下直接打开"当前星球"的展开图, 其它情况进星球实验室.
     *
     * <p>发射台只能在本星球范围内选目标, 所以这种时候 3D 实验室没有意义, 直接跳到平面图更顺手.</p>
     */
    public static void showOrUnwrap(){
        PlanetDialog dialog = Vars.ui == null ? null : Vars.ui.planet;

        if(dialog != null && dialog.mode == PlanetDialog.Mode.select){
            Planet planet = launchPlanet(dialog);

            if(planet != null){
                PlanetUnwrap.show(planet);
                return;
            }
        }

        if(preview != null) preview.show();
    }

    /** 发射台目标选择时涉及的星球(发射源所在星球). */
    private static @Nullable Planet launchPlanet(PlanetDialog dialog){
        if(dialog.launchSector != null) return dialog.launchSector.planet;

        if(Vars.state != null && Vars.state.rules != null && Vars.state.rules.sector != null){
            return Vars.state.rules.sector.planet;
        }

        return null;
    }
}
