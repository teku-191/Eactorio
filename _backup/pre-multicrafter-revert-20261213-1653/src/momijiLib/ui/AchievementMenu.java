package momijiLib.ui;

import arc.Core;
import arc.Events;
import arc.scene.Element;
import arc.scene.Group;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Stack;
import arc.scene.ui.layout.Table;
import arc.util.Log;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.gen.Icon;
import mindustry.ui.fragments.MenuFragment.MenuButton;
import momijiLib.achievement.AntiCheat;

/**
 * 主菜单里的"成就"入口.
 *
 * <p>桌面端和移动端的主菜单是两套布局, 这里分别处理:</p>
 * <ul>
 *   <li><b>桌面端</b> —— 左侧是一条 230x70 的竖排按钮列, 由 {@code MenuFragment.desktopButtons}
 *       生成. 直接把入口插进这个列表(数据库之后、编辑器之前), 让它和其它主菜单项排在一起;
 *       这份列表只在第一次 {@code buildDesktop()} 时创建, 之后 resize 重建也不会被清空, 所以插入是持久的.
 *       拿不到列表时退回 {@code addButton}, 至少保证入口存在.</li>
 *   <li><b>移动端</b> —— 主菜单是 120x120 的图标格子, 由 {@code customButtons} 在每次 resize 时重新铺进网格.
 *       走 {@code addButton(...)} 注册即可; 格子窄, 所以用短标签键.</li>
 * </ul>
 *
 * <p>两边点击后都打开 {@link AchievementDialog}.</p>
 */
public final class AchievementMenu{

    /** 桌面端主列里的插入位置: 0 开始游戏, 1 数据库, 2 编辑器 → 插在 2. */
    private static final int DESKTOP_INSERT_INDEX = 2;

    private static AchievementDialog dialog;
    private static boolean installed, retryScheduled;

    private AchievementMenu(){
    }

    /** 注册主菜单入口. 在 {@code Mod.init()} 里调用即可(那时 {@code Vars.ui} 已建好). */
    public static void install(){
        if(installed || Vars.headless) return;

        if(Vars.ui == null || Vars.ui.menufrag == null){
            // 理论上 Mod.init() 时 UI 已经建好; 万一以后调用时机提前了, 退到 ClientLoadEvent 再试一次
            if(!retryScheduled){
                retryScheduled = true;
                Events.on(ClientLoadEvent.class, e -> install());
            }
            return;
        }

        installed = true;

        AntiCheat.detect();

        if(Vars.mobile){
            // 移动端: 交给 MenuFragment 铺进 120x120 图标格子; 文字在图标下方自动换行, 用短标签
            Vars.ui.menufrag.addButton(buttonKey(), Icon.star, AchievementMenu::show);
        }else{
            // 桌面端: 插进左侧主列的固定位置
            boolean inserted = false;
            var buttons = Vars.ui.menufrag.desktopButtons;

            if(buttons != null){
                try{
                    int index = Math.min(DESKTOP_INSERT_INDEX, buttons.size);
                    buttons.insert(index, new MenuButton(buttonKey(), Icon.star, AchievementMenu::show));
                    inserted = true;
                }catch(Throwable t){
                    Log.warn("[MomijiLib] 无法把成就入口插入桌面端主菜单列, 回退到 addButton.", t);
                }
            }

            if(!inserted){
                Vars.ui.menufrag.addButton(buttonKey(), Icon.star, AchievementMenu::show);
            }
        }

        installPausedEntry();
        AchievementDevDialog.install();

        Log.info("[MomijiLib] 成就入口已注册到主菜单 (@).", Vars.mobile ? "mobile" : "desktop");
    }

    /** 打开成就界面; 单实例复用, 未创建时懒加载. */
    public static void show(){
        if(Vars.ui == null || Vars.headless) return;

        if(dialog == null){
            dialog = new AchievementDialog();
        }

        if(!dialog.isShown()){
            dialog.show();
        }
    }

    /** 在 ESC 暂停菜单里加入口. */
    private static void installPausedEntry(){
        var paused = Vars.ui.paused;
        if(paused == null) return;

        if(Vars.mobile){
            // 移动端: 等 rebuild() 跑完再补一行, post 一帧最稳
            paused.shown(() -> Core.app.post(AchievementMenu::addMobilePausedRow));
        }else{
            // 桌面端: 加到左下角那个放 rules 按钮的覆盖层, 不会随 rebuild 被清掉
            Table overlay = pausedOverlay();
            if(overlay != null){
                var cell = overlay.button(buttonKey(), Icon.star, AchievementMenu::show);
                cell.get().update(() -> cell.get().setText(localizedLabel()));
                cell.size(210f, 70f).padLeft(8f);
            }else{
                paused.shown(AchievementMenu::addDesktopPausedRow);
            }
        }
    }

    private static void addMobilePausedRow(){
        Table cont = Vars.ui.paused.cont;
        if(cont == null) return;

        var cell = cont.buttonRow(buttonKey(), Icon.star, AchievementMenu::show);
        cell.get().update(() -> cell.get().setText(localizedLabel()));
    }

    private static void addDesktopPausedRow(){
        Table cont = Vars.ui.paused.cont;
        if(cont == null) return;

        cont.row();
        var cell = cont.button(buttonKey(), Icon.star, AchievementMenu::show)
            .colspan(2).width(450f).height(55f).padTop(6f);
        cell.get().update(() -> cell.get().setText(localizedLabel()));
    }

    private static String buttonKey(){
        if(AntiCheat.active()) return "@mj.achievement.cheater.button";
        return Vars.mobile ? "@mj.achievement.button.mobile" : "@mj.achievement.button";
    }

    private static String localizedLabel(){
        return Core.bundle.get(AntiCheat.active() ? "mj.achievement.cheater.button"
            : (Vars.mobile ? "mj.achievement.button.mobile" : "mj.achievement.button"));
    }

    /** 作弊状态变化后, 把已经创建出来的按钮文字同步一遍. */
    public static void refreshLabels(){
        if(Core.scene == null) return;

        String target = localizedLabel();
        String cheater = Core.bundle.get("mj.achievement.cheater.button");
        String desktop = Core.bundle.get("mj.achievement.button");
        String mobile = Core.bundle.get("mj.achievement.button.mobile");

        refresh(Core.scene.root, target, cheater, desktop, mobile);
    }

    private static void refresh(Group group, String target, String cheater, String desktop, String mobile){
        for(Element element : group.getChildren()){
            if(element instanceof TextButton button){
                CharSequence text = button.getLabel().getText();
                if(text != null){
                    String value = text.toString();
                    if(value.equals(cheater) || value.equals(desktop) || value.equals(mobile)){
                        button.setText(target);
                    }
                }
            }
            if(element instanceof Group child){
                refresh(child, target, cheater, desktop, mobile);
            }
        }
    }

    /** 找到 PausedDialog 里 stack(cont, 覆盖层) 的覆盖层. */
    private static @Nullable Table pausedOverlay(){
        for(Element element : Vars.ui.paused.getChildren()){
            if(element instanceof Stack stack && stack.getChildren().size >= 2){
                Element second = stack.getChildren().get(1);
                if(second instanceof Table table && table != Vars.ui.paused.cont){
                    return table;
                }
            }
        }
        return null;
    }
}
