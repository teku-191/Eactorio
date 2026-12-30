package momijiLib.ui;

import arc.Core;
import arc.math.Interp;
import arc.scene.actions.Actions;
import arc.scene.event.Touchable;
import arc.scene.ui.layout.Table;
import arc.util.Align;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import momijiLib.achievement.AchievementDef;
import momijiLib.achievement.AchievementSound;

import java.util.ArrayDeque;

/** 自定义成就 toast: 不调用原版 hud toast, 所以不会播放 uiNotify. */
public class AchievementToast{
    private static final ArrayDeque<AchievementDef> queue = new ArrayDeque<>();
    private static boolean showing;
    private static Table current;

    /** 清空队列并移除当前提示 (重置/退出时用). */
    public static void clear(){
        queue.clear();
        if(current != null){
            current.remove();
            current = null;
        }
        showing = false;
    }

    /** 进入临时队列, 当前没有提示时立即开始. */
    public static void show(AchievementDef def){
        if(def == null) return;

        queue.addLast(def);
        next();
    }

    private static void next(){
        if(showing || queue.isEmpty()) return;

        if(Core.scene == null){
            queue.clear();
            return;
        }

        AchievementDef def = queue.pollFirst();
        if(def == null) return;

        showing = true;
        AchievementSound.playFor(def);

        String text = Core.bundle.format("mj.achievement.toast", def.displayName());

        Table table = new Table(Tex.button);
        table.touchable = Touchable.disabled;
        table.margin(12f);
        table.image(Icon.star).size(32f).padRight(10f);
        table.add(text).wrap().width(280f).get().setAlignment(Align.center, Align.center);
        table.pack();

        Table container = Core.scene.table();
        container.touchable = Touchable.disabled;
        container.top().add(table).padTop(24f);
        current = container;

        // 从顶部屏幕外划入到目标位置
        float slide = 0.35f;
        float travel = table.getPrefHeight() + 24f;
        container.setTranslation(0f, travel);

        container.actions(
            Actions.translateBy(0f, -travel, slide, Interp.fade),
            Actions.delay(3f),
            Actions.fadeOut(0.4f, Interp.fade),
            Actions.run(() -> {
                container.remove();
                if(current == container) current = null;
                showing = false;
                next();
            })
        );
    }
}
