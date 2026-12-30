package momijiLib.ui;

import arc.Core;
import arc.graphics.Color;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Table;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable;
import momijiLib.achievement.AchievementSound;

/** 开发者选项里的“成就”页: 普通/隐藏成就的默认解锁音效. */
public class AchievementDevDialog extends BaseDialog{
    private static AchievementDevDialog instance;
    private static boolean installed;

    public static void install(){
        if(installed || Vars.ui == null || Vars.ui.settings == null) return;

        SettingsTable dev = Vars.ui.settings.dev;
        if(dev == null) return;

        installed = true;

        SettingsTable.Setting setting = new SettingsTable.Setting("mj-ach-dev"){
            {
                title = Core.bundle.get("mj.achievement.dev");
            }

            @Override
            public void add(SettingsTable table){
                table.button("@mj.achievement.dev", Icon.star, AchievementDevDialog::open)
                    .growX().height(60f).pad(6f).row();
            }
        };

        dev.pref(setting);
    }

    public static void open(){
        if(instance == null){
            instance = new AchievementDevDialog();
        }
        instance.show();
    }

    private AchievementDevDialog(){
        super("@mj.achievement.dev.title");
        shouldPause = true;

        cont.defaults().left().pad(6f);

        soundRow("@mj.achievement.dev.normal", AchievementSound.KEY);
        soundRow("@mj.achievement.dev.hidden", AchievementSound.HIDDEN_KEY);

        cont.add("@mj.achievement.dev.hint").color(Color.gray)
            .wrap().width(520f).padTop(12f).row();

        addCloseButton();
    }

    private void soundRow(String labelKey, String settingKey){
        Table row = new Table();
        row.left();

        row.add(Core.bundle.get(labelKey)).growX().left();

        TextButton button = row.button("", Icon.music, () -> {
            new AchievementSoundDialog(settingKey, "@mj.achievement.sound.title").show();
        }).width(360f).height(54f).get();

        button.update(() -> button.setText(currentLabel(settingKey)));

        cont.add(row).growX().row();
    }

    private String currentLabel(String settingKey){
        AchievementSound.Entry entry = AchievementSound.find(
            AchievementSound.effective(settingKey, AchievementSound.HIDDEN_KEY.equals(settingKey)));
        return entry == null ? Core.bundle.get("mj.achievement.sound.none") : entry.label;
    }
}
