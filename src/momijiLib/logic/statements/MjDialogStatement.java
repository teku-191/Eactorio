/* 作者: teku191, deepseek-flash */
package momijiLib.logic.statements;

import arc.Core;
import arc.scene.ui.Button;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.util.Time;
import mindustry.logic.LAssembler;
import mindustry.logic.LCategory;
import mindustry.logic.LExecutor;
import mindustry.logic.LExecutor.LInstruction;
import mindustry.logic.LStatement;
import mindustry.logic.LVar;
import mindustry.ui.Styles;
import momijiLib.logic.MomijiCategories;
import momijiLib.logic.MomijiDialog;
import momijiLib.logic.MomijiStatement;
import momijiLib.ui.DialogPortrait;

import static mindustry.Vars.headless;

/**
 * {@code mjdialog time result speed left right}
 *
 * <p>把处理器文本缓冲区里的内容显示成对话框, 并像 {@code wait} 一样阻塞后面的逻辑:</p>
 *
 * <ul>
 *   <li>{@code time}: 最长显示时间 (秒); {@code <= 0} 表示一直显示, 直到玩家点击;</li>
 *   <li>{@code result}: 输出, 玩家点击关闭为 {@code 1}, 超时自动关闭为 {@code 0};</li>
 *   <li>{@code speed}: 逐字出现速度 (字/秒), {@code 0} 表示直接全部显示;</li>
 *   <li>{@code left} / {@code right}: 左右立绘的名字 (即 {@code portraits/<名字>.png}), {@code null} 表示不显示;</li>
 *   <li>文本内容取自此前的 {@code print} 缓冲区, 显示后缓冲区会被清空 (和 {@code printflush} 一致).</li>
 * </ul>
 */
public class MjDialogStatement extends MomijiStatement{

    //参数顺序即写入顺序: time result speed left right
    public String time = "3", result = "null", speed = "0", left = "null", right = "null", title = "null";

    public MjDialogStatement(){}

    public MjDialogStatement(String[] tokens){
        if(tokens.length > 1 && tokens[1] != null) time = tokens[1];
        if(tokens.length > 2 && tokens[2] != null) result = tokens[2];
        if(tokens.length > 3 && tokens[3] != null) speed = tokens[3];
        if(tokens.length > 4 && tokens[4] != null) left = tokens[4];
        if(tokens.length > 5 && tokens[5] != null) right = tokens[5];
        if(tokens.length > 6 && tokens[6] != null) title = tokens[6];
    }

    @Override
    public String key(){
        return "mjdialog";
    }

    @Override
    public boolean privileged(){
        return true;
    }

    @Override
    public LCategory category(){
        return MomijiCategories.world;
    }

    @Override
    public void build(Table table){
        table.clearChildren();

        table.add(label()).padLeft(3f);
        fields(table, "time", time, s -> time = s);
        fields(table, "output", result, s -> result = s);
        fields(table, "typespeed", speed, s -> speed = s);
        table.row();

        portraitField(table, "leftPortrait", left, s -> left = s);
        portraitField(table, "rightPortrait", right, s -> right = s);

        table.row();
        //标题: 空格会被转成下划线, 和原版 print 的规则一致
        fields(table, "title", title, s -> title = LStatement.sanitize(s)).width(160f);
    }

    /** 一个立绘输入框 + 选择按钮. */
    private void portraitField(Table table, String token, String value, arc.func.Cons<String> setter){
        TextField field = fields(table, token, value, setter).width(110f).get();

        Button btn = new Button(Styles.logict);
        btn.add(Core.bundle.get("mjdialog.portrait.pick", "pick"));
        btn.clicked(() -> portraitPicker(btn, field, setter));

        table.add(btn).size(52f, 36f).pad(2f);
    }

    /** 立绘选择面板: portraits/ 下的所有 png + 手动输入. */
    private void portraitPicker(Button button, TextField field, arc.func.Cons<String> setter){
        showSelectTable(button, (t, hide) -> {
            t.defaults().size(220f, 36f).left().pad(2f);

            Button none = new Button(Styles.flatt);
            none.add(Core.bundle.get("mjdialog.portrait.none", "none")).left();
            none.clicked(() -> {
                setter.get("null");
                field.setText("null");
                hide.run();
            });
            t.add(none).row();

            //刷新一次列表, 方便新加的立绘直接出现
            DialogPortrait.invalidate();

            for(String name : DialogPortrait.list()){
                Button b = new Button(Styles.flatt);
                b.add(name).left();
                b.clicked(() -> {
                    setter.get(name);
                    field.setText(name);
                    hide.run();
                });
                t.add(b).row();
            }

            t.row();
            t.add(Core.bundle.get("mjdialog.portrait.manual", "manual")).left().padTop(4f);
            t.field(field.getText(), s -> setter.get(s.isEmpty() ? "null" : s)).size(140f, 36f);
        });
    }

    @Override
    public void write(StringBuilder builder){
        builder.append(key());
        token(builder, time);
        token(builder, result);
        token(builder, speed);
        token(builder, left);
        token(builder, right);
        token(builder, title);
    }

    @Override
    public LInstruction build(LAssembler builder){
        return new MjDialogI(builder.var(time), builder.var(result), builder.var(speed), left, right, title);
    }

    public static class MjDialogI implements LInstruction{
        public LVar time, result, speed;
        public String leftPortrait, rightPortrait, title;

        public float curTime;
        public boolean started, closed;
        public String text = "";

        public MjDialogI(){}

        public MjDialogI(LVar time, LVar result, LVar speed, String left, String right, String title){
            this.time = time;
            this.result = result;
            this.speed = speed;
            this.leftPortrait = left;
            this.rightPortrait = right;
            this.title = title;
        }

        @Override
        public void run(LExecutor exec){
            if(!started){
                started = true;
                curTime = 0f;
                closed = false;

                //读取文本缓冲区, 然后清空 (和 printflush 的行为一致)
                text = exec.textBuffer.toString();
                exec.textBuffer.setLength(0);

                //服务器上没有界面, 直接当作超时处理, 避免卡住
                if(headless){
                    finish(false);
                    return;
                }

                MomijiDialog.show(this, text, speed.numf(), leftPortrait, rightPortrait, title, () -> closed = true);
            }

            //玩家点击关闭
            if(closed){
                finish(true);
                return;
            }

            float duration = time.numf();

            //时间到
            if(duration > 0f && curTime >= duration){
                finish(false);
                return;
            }

            //阻塞: 停在当前指令上, 并让执行器本 tick 让出
            curTime += Time.delta / 60f;
            exec.counter.numval--;
            exec.yield = true;
        }

        private void finish(boolean clicked){
            started = false;
            closed = false;
            MomijiDialog.hide(this);
            if(result != null) result.setnum(clicked ? 1 : 0);
        }
    }
}
