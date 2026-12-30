/* 作者: teku191, deepseek-flash */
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
import momijiLib.audio.SoundBank;

import java.util.Locale;

/** 通用音效选择器: 列出原版/模组 sounds 目录里的 ogg/mp3. */
public class SoundSelectDialog extends BaseDialog{
    private final Table list = new Table();
    private final Label current;
    private final TextField searchField;
    private final String settingKey;
    private String filter = "";

    public SoundSelectDialog(String settingKey, String titleKey){
        super(titleKey, Styles.fullDialog);
        this.settingKey = settingKey;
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
        searchField.setMessageText("@mj.sound.search");
        current = header.label(() -> Core.bundle.format("mj.sound.current", currentLabel()))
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
        SoundBank.Entry entry = SoundBank.find(SoundBank.selected(settingKey));
        return entry == null ? Core.bundle.get("mj.sound.none") : entry.label;
    }

    private void select(SoundBank.Entry entry){
        SoundBank.set(settingKey, entry == null ? SoundBank.NONE : entry.id);
        SoundBank.playSetting(settingKey);
        rebuild();
    }

    private void rebuild(){
        list.clear();
        list.left().top();

        String query = filter.trim().toLowerCase(Locale.ROOT);

        list.button(Core.bundle.get("mj.sound.none"), () -> select(null))
            .growX().left().pad(6f).row();

        list.button(Core.bundle.get("mj.sound.auto"), () -> {
            SoundBank.clearSetting(settingKey);
            rebuild();
        }).growX().left().pad(6f).row();

        int shown = 0;
        Seq<SoundBank.Entry> entries = SoundBank.scan();

        for(SoundBank.Entry entry : entries){
            if(!query.isEmpty() && !entry.label.toLowerCase(Locale.ROOT).contains(query)) continue;

            boolean selected = entry.id.equals(SoundBank.selected(settingKey));
            var cell = list.button(entry.label, () -> select(entry)).growX().left().pad(4f);
            cell.row();
            if(selected){
                cell.get().getLabel().setColor(Pal.accent);
            }
            shown++;
        }

        if(shown == 0){
            list.add("@mj.sound.empty").color(Color.gray).pad(20f).row();
        }
    }
}
