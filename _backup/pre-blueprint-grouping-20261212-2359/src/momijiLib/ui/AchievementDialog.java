package momijiLib.ui;

import arc.Core;
import arc.Events;
import arc.graphics.Color;
import arc.graphics.g2d.TextureRegion;
import arc.scene.style.Drawable;
import arc.scene.ui.ImageButton;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextField;
import arc.scene.ui.Tooltip;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.ui.BorderImage;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import momijiLib.achievement.AchievementDef;
import momijiLib.achievement.AchievementRegistry;
import momijiLib.achievement.AntiCheat;

import java.util.Locale;

import static mindustry.Vars.*;

/**
 * 成就列表界面.
 *
 * <p>布局参考模组浏览器: 顶部搜索框 + 卡片网格. 每张卡片前面按
 * {@code achievements-<成就名>} 查贴图; 找不到就不显示贴图.
 * 模组贴图会带内部名前缀, 所以还会再试 {@code <modname>-achievements-<成就名>}.</p>
 */
public class AchievementDialog extends BaseDialog{

    /** 后续如果需要向外部暴露列表容器. */
    public final Table list = new Table();

    private final Label countLabel;
    private final TextField searchField;
    private String search = "";
    private int sortMode = Core.settings.getInt("mj-ach-sort", 0);

    public AchievementDialog(){
        super("@mj.achievement.title", Styles.fullDialog);

        shouldPause = true;

        clearChildren();
        margin(0f);

        add(titleTable).growX().padTop(10f).row();

        Table cheatBanner = new Table();
        cheatBanner.visible(AntiCheat::locked);
        cheatBanner.add("@mj.achievement.cheater.banner").color(Pal.accent).pad(4f);
        add(cheatBanner).growX().row();

        Table header = new Table();
        header.left();
        header.margin(4f, 20f, 4f, 20f);
        header.image(Icon.zoom).padRight(8f);
        searchField = header.field(search, text -> {
            search = text;
            rebuild();
        }).growX().get();
        searchField.setMessageText("@mj.achievement.search");
        countLabel = header.label(() -> "").color(Pal.accent).padLeft(14f).get();

        ImageButton sortButton = header.button(Icon.list, Styles.clearNonei, this::cycleSort).size(40f).padLeft(8f).get();
        sortButton.update(() -> sortButton.getStyle().imageUp = sortIcon());
        sortButton.addListener(new Tooltip(t -> t.label(() -> Core.bundle.get(sortKey()))));

        add(header).growX().row();

        if(Vars.net != null && Vars.net.active()){
            add("@mj.achievement.multiplayerOff").color(Color.gray).pad(4f).row();
        }

        ScrollPane pane = new ScrollPane(list, Styles.smallPane);
        pane.setScrollingDisabled(true, false);
        add(pane).grow().row();

        add(buttons).growX().padBottom(10f);
        addCloseButton(Vars.mobile ? 240f : 210f);

        buttons.button("@mj.achievement.reset", Icon.trash, () -> {
            ui.showConfirm("@mj.achievement.reset.title", "@mj.achievement.reset.confirm", () -> {
                AchievementRegistry.resetAll();
                rebuild();
            });
        }).size(Vars.mobile ? 240f : 210f, 64f).padLeft(8f);

        shown(this::rebuild);

        Events.on(AchievementRegistry.UnlockedEvent.class, e -> {
            if(isShown()) rebuild();
        });
    }

    private void cycleSort(){
        sortMode = (sortMode + 1) % 3;
        Core.settings.put("mj-ach-sort", sortMode);
        rebuild();
    }

    private Drawable sortIcon(){
        if(sortMode == 1) return Icon.upOpen;
        if(sortMode == 2) return Icon.downOpen;
        return Icon.list;
    }

    private String sortKey(){
        if(sortMode == 1) return "mj.achievement.sort.unlocked";
        if(sortMode == 2) return "mj.achievement.sort.locked";
        return "mj.achievement.sort.default";
    }

    private Seq<AchievementDef> sorted(){
        Seq<AchievementDef> all = AchievementRegistry.all().copy();

        all.sort((a, b) -> {
            boolean cheaterA = AntiCheat.isCheater(a.id) && AntiCheat.active();
            boolean cheaterB = AntiCheat.isCheater(b.id) && AntiCheat.active();

            // 作弊者成就永远在最前, 不受其它置顶影响
            if(cheaterA != cheaterB) return cheaterA ? -1 : 1;

            boolean pinnedA = AchievementRegistry.isPinned(a.id);
            boolean pinnedB = AchievementRegistry.isPinned(b.id);

            if(pinnedA != pinnedB) return pinnedA ? -1 : 1;

            // 默认排序下, 隐藏成就统一垫底; 显式置顶仍然优先
            if(sortMode == 0 && a.hidden != b.hidden){
                return a.hidden ? 1 : -1;
            }

            if(sortMode == 1 && a.unlocked != b.unlocked){
                return a.unlocked ? -1 : 1;
            }
            if(sortMode == 2 && a.unlocked != b.unlocked){
                return a.unlocked ? 1 : -1;
            }
            return 0;
        });

        return all;
    }

    private void rebuild(){
        list.clear();
        list.top().left();
        list.margin(14f);

        Seq<AchievementDef> all = sorted();
        int unlocked = 0;
        for(AchievementDef def : all){
            if(def.unlocked) unlocked++;
        }

        countLabel.setText(Core.bundle.format("mj.achievement.unlocked", unlocked, all.size));

        String query = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);

        int cols = Math.max((int)(Core.graphics.getWidth() / Scl.scl(520f)), 1);
        float cardWidth = Math.max(300f, (Core.graphics.getWidth() / Scl.scl(1f) - 80f) / cols);

        boolean hasDetails = false;
        boolean hasSource = false;
        for(AchievementDef def : all){
            if(def.details != null && !def.details.isEmpty()){
                hasDetails = true;
            }
            if(def.sourceName != null && !def.sourceName.isEmpty()){
                hasSource = true;
            }
        }

        float cardHeight = (Vars.mobile ? 156f : 140f)
            + (hasDetails ? 40f : 0f)
            + (hasSource ? 20f : 0f);

        Table grid = new Table();
        grid.top().left();

        int shown = 0;
        for(AchievementDef def : all){
            if(!query.isEmpty() && !matches(def, query)) continue;

            grid.add(card(def, cardWidth)).width(cardWidth).height(cardHeight).pad(5f);
            shown++;

            if(shown % cols == 0){
                grid.row();
            }
        }

        if(shown == 0){
            list.add("@mj.achievement.empty").color(Color.gray).pad(20f);
        }else{
            list.add(grid).growX().top();
        }
    }

    private boolean matches(AchievementDef def, String query){
        if(def.hidden && !def.unlocked){
            // 隐藏成就未解锁时不能通过真实名称/描述搜出来, 只认占位文本
            return Core.bundle.get("mj.achievement.hidden.name").toLowerCase(Locale.ROOT).contains(query)
                || Core.bundle.get("mj.achievement.hidden.desc").toLowerCase(Locale.ROOT).contains(query);
        }

        if(def.id.toLowerCase(Locale.ROOT).contains(query)) return true;
        if(def.jsonId.toLowerCase(Locale.ROOT).contains(query)) return true;
        if(def.sourceName != null && def.sourceName.toLowerCase(Locale.ROOT).contains(query)) return true;
        if(def.displayName().toLowerCase(Locale.ROOT).contains(query)) return true;
        if(!def.displayDescription().isEmpty() && def.displayDescription().toLowerCase(Locale.ROOT).contains(query)) return true;
        return !def.displayDetails().isEmpty() && def.displayDetails().toLowerCase(Locale.ROOT).contains(query);
    }

    private Table card(AchievementDef def, float cardWidth){
        Table card = new Table(Styles.grayPanel);
        card.left();
        card.margin(8f);

        boolean secret = def.hidden && !def.unlocked;
        boolean pinned = AchievementRegistry.isPinned(def.id);

        TextureRegion icon = secret ? null : AchievementRegistry.icon(def);
        if(icon != null){
            card.add(new BorderImage(){{
                setDrawable(icon);
                border(def.unlocked ? Pal.accent : Color.lightGray);
                pad = Scl.scl(3f);
            }}).size(80f).padRight(10f).top();
        }

        Table text = new Table();
        text.left().top();

        float textWidth = cardWidth - (icon == null ? 30f : 110f) - 38f - (pinned ? 48f : 0f);

        String name = secret ? Core.bundle.get("mj.achievement.hidden.name") : def.displayName();
        Color nameColor = def.unlocked ? Pal.accent : (secret ? Color.gray : Color.white);

        text.add(name).color(nameColor).style(Styles.outlineLabel).left()
            .wrap().width(textWidth);
        text.row();

        if(secret){
            text.add(Core.bundle.get("mj.achievement.hidden.desc")).color(Color.gray)
                .wrap().width(textWidth).left().padTop(3f).row();
        }else{
            if(def.description != null && !def.description.isEmpty()){
                text.add(def.displayDescription()).color(Color.lightGray)
                    .wrap().width(textWidth).left().padTop(3f).row();
            }

            if(def.details != null && !def.details.isEmpty()){
                text.add(def.displayDetails()).color(Color.gray)
                    .wrap().width(textWidth).left().padTop(3f).row();
            }
        }

        String progress = progress(def);
        if(progress != null){
            text.add(progress).color(Color.gray).left().padTop(3f).row();
        }

        if(!secret && def.sourceName != null && !def.sourceName.isEmpty()){
            text.add(Core.bundle.format("mj.achievement.from", def.sourceName))
                .color(Color.gray).wrap().width(textWidth).left().padTop(3f).row();
        }

        card.add(text).growX().left().top();

        // 紧贴星标按钮左侧
        if(pinned){
            card.add(Core.bundle.get("mj.achievement.pinnedTag"))
                .color(Pal.accent).style(Styles.outlineLabel)
                .top().right().padLeft(4f).padRight(2f);
        }

        ImageButton pin = new ImageButton(Icon.star, Styles.clearNonei);
        pin.getImage().setColor(pinned ? Pal.accent : Color.gray);
        pin.clicked(() -> {
            AchievementRegistry.togglePinned(def);
            rebuild();
        });
        pin.addListener(new Tooltip(t -> t.label(() ->
            Core.bundle.get(AchievementRegistry.isPinned(def.id) ? "mj.achievement.unpin" : "mj.achievement.pin"))));
        card.add(pin).size(32f).top().right().padLeft(2f);

        return card;
    }

    private String progress(AchievementDef def){
        if(def.unlocked) return Core.bundle.get("mj.achievement.done");

        // 未解锁的隐藏成就不显示进度, 避免泄露
        if(def.hidden) return null;

        if(def.sequence != null){
            return Core.bundle.format("mj.achievement.progress", def.sequenceStage, def.sequenceSteps);
        }

        if(def.composite != null){
            int[] p = AchievementRegistry.compositeProgress(def);
            return p == null ? null : Core.bundle.format("mj.achievement.progress", p[0], p[1]);
        }

        if(def.counter == null) return null;

        if(def.allGoal){
            int total = AchievementRegistry.candidateCount(def);
            return Core.bundle.format("mj.achievement.progress", def.counter.distinct.size, total);
        }

        if(def.require != null && def.require.size > 0){
            int got = 0;
            for(String req : def.require){
                if(def.counter.distinct.contains(req)) got++;
            }
            return Core.bundle.format("mj.achievement.progress", got, def.require.size);
        }

        if(def.goal <= 1) return null;

        long current = Math.min(def.counter.progress(), def.goal);
        return Core.bundle.format("mj.achievement.progress", current, def.goal);
    }
}
