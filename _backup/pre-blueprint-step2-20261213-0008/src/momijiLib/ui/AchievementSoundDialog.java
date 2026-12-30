package momijiLib.ui;

import arc.Core;
import arc.graphics.Color;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import momijiLib.achievement.AchievementSound;

import java.util.Locale;

/** 成就解锁音效选择器: 列出原版/模组 sounds 目录里的 ogg/mp3. */
public class AchievementSoundDialog extends BaseDialog{
    private final Table list = new Table();
    private final Label current;
    private final TextField searchField;
    private final String settingKey;
    private final boolean allowDefault;
    private String filter = "";

    public AchievementSoundDialog(String settingKey, String titleKey){
        this(settingKey, titleKey, true);
    }

    public AchievementSoundDialog(String settingKey, String titleKey, boolean allowDefault){
        super(titleKey, Styles.fullDialog);
        this.settingKey = settingKey;
        this.allowDefault = allowDefault;
        shouldPause = true;
        margin(0f);

        add(titleTable).growX().padTop(10f).row();

        Table header = new Table();
        header.left();
        header.margin(4f, 20f, 4f, 20f);
        header.image(Icon.music).padRight(8f);
        searchField = header.field(filter, text -> {
            filter = text;
            rebuild();
        }).growX().get();
        searchField.setMessageText("@mj.achievement.search");
        current = header.label(() -> Core.bundle.format("mj.achievement.sound.current", currentLabel()))
            .color(Pal.accent).padLeft(14f).get();

        add(header).growX().row();

        ScrollPane pane = new ScrollPane(list, Styles.smallPane);
        pane.setScrollingDisabled(true, false);
        add(pane).grow().row();

        add(buttons).growX().padBottom(10f);
        addCloseButton();

        shown(this::rebuild);
    }

    private String currentLabel(){
        AchievementSound.Entry entry = AchievementSound.find(
            AchievementSound.effective(settingKey, AchievementSound.HIDDEN_KEY.equals(settingKey)));
        return entry == null ? Core.bundle.get("mj.achievement.sound.none") : entry.label;
    }

    private void select(AchievementSound.Entry entry){
        AchievementSound.set(settingKey, entry == null ? AchievementSound.NONE : entry.id);
        AchievementSound.playSetting(settingKey);
        rebuild();
    }

    private void rebuild(){
        list.clear();
        list.left().top();

        String query = filter.trim().toLowerCase(Locale.ROOT);

        list.button(Core.bundle.get("mj.achievement.sound.none"), () -> select(null))
            .growX().left().pad(6f).row();

        if(allowDefault){
            list.button(Core.bundle.get("mj.achievement.sound.follow"), () -> {
                AchievementSound.clearSetting(settingKey);
                AchievementSound.playSetting(settingKey);
                rebuild();
            }).growX().left().pad(6f).row();
        }else{
            list.button(Core.bundle.get("mj.pause.sound.auto"), () -> {
                AchievementSound.clearSetting(settingKey);
                rebuild();
            }).growX().left().pad(6f).row();
        }

        int shown = 0;
        Seq<AchievementSound.Entry> entries = AchievementSound.scan();

        for(AchievementSound.Entry entry : entries){
            if(!query.isEmpty() && !entry.label.toLowerCase(Locale.ROOT).contains(query)) continue;

            boolean selected = entry.id.equals(AchievementSound.effective(settingKey, AchievementSound.HIDDEN_KEY.equals(settingKey)));
            var cell = list.button(entry.label, () -> select(entry)).growX().left().pad(4f);
            cell.row();
            if(selected){
                cell.get().getLabel().setColor(Pal.accent);
            }
            shown++;
        }

        if(shown == 0){
            list.add("@mj.achievement.sound.empty").color(Color.gray).pad(20f).row();
        }
    }
}
