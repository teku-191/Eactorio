/* 作者: teku191, deepseek-flash */
package momijiLib.ui;

import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable;
import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable.Setting;

/**
 * 设置里的分栏标题。<p>
 * 只是往 {@link SettingsTable} 里加一行标题文字; 因为它本身是一个 {@link Setting},
 * 所以能正常参与 SettingsTable 的 rebuild 与排列。
 */
public class SettingHeader extends Setting{

    public SettingHeader(String name){
        super(name);
    }

    @Override
    public void add(SettingsTable table){
        table.add(title).left().padTop(14f).row();
    }
}
