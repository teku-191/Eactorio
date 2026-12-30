package momijiLib.audio;

import arc.Core;
import arc.Events;
import arc.scene.ui.layout.Table;
import mindustry.Vars;
import mindustry.game.EventType.Trigger;
import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable;
import momijiLib.achievement.AchievementSound;
import momijiLib.ui.AchievementSoundDialog;

/**
 * 游戏内打开 ESC 菜单/进入暂停时播放的自定义音效.
 *
 * <p>只在 {@code ui.paused} 从隐藏变为显示时播放; 关闭菜单、继续游戏不会播放.</p>
 */
public final class PauseSound{
    public static final String KEY = "mj-pause-sound";

    private static boolean installed;
    private static boolean lastOpen;
    private static boolean autoResolved;
    private static String autoId = AchievementSound.NONE;

    private PauseSound(){
    }

    public static void install(){
        if(installed || Vars.ui == null || Vars.ui.paused == null) return;
        installed = true;
        lastOpen = isOpen();

        // 不用 Dialog.shown 回调: 暂停界面里会 rebuild, 某些路径下可见性回调顺序不稳定.
        // Trigger.draw 在暂停时仍然每帧触发, 用它做上升沿检测.
        Events.run(Trigger.draw, PauseSound::poll);
    }

    /** 暂停状态或暂停菜单打开; 两者共用同一个音效, 只取一次上升沿. */
    private static boolean isOpen(){
        return (Vars.state != null && Vars.state.isPaused())
            || (Vars.ui != null && Vars.ui.paused != null && Vars.ui.paused.isShown());
    }

    private static void poll(){
        if(Vars.ui == null || Vars.ui.paused == null) return;

        boolean open = isOpen();
        if(open && !lastOpen){
            play();
        }else if(!open && lastOpen){
            // 退出暂停/关闭菜单时立即停掉可能还在播的暂停音效
            AchievementSound.stop();
        }
        lastOpen = open;
    }

    public static void play(){
        String id = resolveId();
        if(AchievementSound.NONE.equals(id)) return;

        // 游戏暂停时 SoundControl 会暂停 soundBus, 导致普通音效被截断;
        // 改播到 musicBus, 它不会被暂停.
        AchievementSound.playId(id, Core.audio == null ? null : Core.audio.musicBus);
    }

    /**
     * 显式选择优先; 没有设置时自动使用模组 sounds/pause.ogg (或 pauseMenu/uiPause).
     * 选择器里显式选 "无" 会写入 none, 从而禁用自动检测.
     */
    public static String resolveId(){
        if(Core.settings.has(KEY)) return AchievementSound.selected(KEY);

        if(!autoResolved){
            AchievementSound.Entry auto = AchievementSound.findPauseSound();
            autoId = auto == null ? AchievementSound.NONE : auto.id;
            autoResolved = true;
        }
        return autoId;
    }

    public static SettingsTable.Setting setting(){
        return new SettingsTable.Setting("mj-pause-sound"){
            {
                title = Core.bundle.get("mj.pause.sound.name");
                description = Core.bundle.get("mj.pause.sound.description");
            }

            @Override
            public void add(SettingsTable table){
                Table row = new Table();
                row.left();
                row.add(title).growX().left();
                row.button(Core.bundle.get("mj.pause.sound.select"), () ->
                    new AchievementSoundDialog(KEY, "mj.pause.sound.dialog", false).show()
                ).right().padLeft(8f);

                addDesc(row);
                table.add(row).growX().row();
            }
        };
    }
}
