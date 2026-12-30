/* 作者: teku191, deepseek-flash */
package momijiLib.logic.statements;

import arc.Core;
import arc.scene.ui.Button;
import arc.scene.ui.layout.Table;
import mindustry.core.World;
import mindustry.logic.LAssembler;
import mindustry.logic.LCategory;
import mindustry.logic.LExecutor;
import mindustry.logic.LExecutor.LInstruction;
import mindustry.logic.LVar;
import mindustry.ui.Styles;
import momijiLib.logic.MomijiCamera;
import momijiLib.logic.MomijiCategories;
import momijiLib.logic.MomijiStatement;

import static mindustry.Vars.headless;

/**
 * {@code mjcamera mode x y interact move speed}
 *
 * <p>比原版 {@code cutscene} 多两个独立开关:</p>
 *
 * <ul>
 *   <li>{@code mode}: {@code pan} 开始/更新视角控制, {@code stop} 结束;</li>
 *   <li>{@code x} / {@code y}: 相机目标 (格坐标);</li>
 *   <li>{@code interact}: 是否允许与世界交互 (点击/建造/射击);</li>
 *   <li>{@code move}: 是否允许玩家用 WASD 移动被操控的单位;</li>
 *   <li>{@code speed}: 相机插值速度 (0~1).</li>
 * </ul>
 *
 * <p>两个开关都为 0 时和原版 cutscene 的行为一致。</p>
 */
public class MjCameraStatement extends MomijiStatement{

    //参数顺序即写入顺序: mode x y interact move speed
    public String mode = "pan", x = "0", y = "0", interact = "1", move = "1", speed = "0.1";

    public MjCameraStatement(){}

    public MjCameraStatement(String[] tokens){
        if(tokens.length > 1 && tokens[1] != null) mode = tokens[1];
        if(tokens.length > 2 && tokens[2] != null) x = tokens[2];
        if(tokens.length > 3 && tokens[3] != null) y = tokens[3];
        if(tokens.length > 4 && tokens[4] != null) interact = tokens[4];
        if(tokens.length > 5 && tokens[5] != null) move = tokens[5];
        if(tokens.length > 6 && tokens[6] != null) speed = tokens[6];
    }

    @Override
    public String key(){
        return "mjcamera";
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

        //模式: 只能从列表里选, 不允许手写
        Button modeBtn = new Button(Styles.logict);
        modeBtn.label(() -> Core.bundle.get("mjcamera.mode." + mode, mode)).growX();
        modeBtn.clicked(() -> showSelectTable(modeBtn, (t, hide) -> {
            t.defaults().size(150f, 40f).left().pad(2f);

            for(String option : new String[]{"pan", "stop"}){
                Button b = new Button(Styles.flatt);
                b.add(Core.bundle.get("mjcamera.mode." + option, option)).left();
                b.clicked(() -> {
                    mode = option;
                    hide.run();
                    rebuild(table);
                });
                t.add(b).row();
            }
        }));

        table.add(modeBtn).size(120f, 40f).pad(2f);

        //stop 模式下其余参数都无效, 不显示
        if(!"stop".equals(mode)){
            fields(table, "x", x, s -> x = s).width(80f);
            fields(table, "y", y, s -> y = s).width(80f);
            table.row();

            fields(table, "interact", interact, s -> interact = s).width(50f);
            fields(table, "move", move, s -> move = s).width(50f);
            fields(table, "camspeed", speed, s -> speed = s).width(70f);
        }
    }

    @Override
    public void write(StringBuilder builder){
        builder.append(key());
        token(builder, mode);
        token(builder, x);
        token(builder, y);
        token(builder, interact);
        token(builder, move);
        token(builder, speed);
    }

    @Override
    public LInstruction build(LAssembler builder){
        return new MjCameraI(mode, builder.var(x), builder.var(y),
        builder.var(interact), builder.var(move), builder.var(speed));
    }

    public static class MjCameraI implements LInstruction{
        public String mode;
        public LVar x, y, interact, move, speed;

        public MjCameraI(){}

        public MjCameraI(String mode, LVar x, LVar y, LVar interact, LVar move, LVar speed){
            this.mode = mode;
            this.x = x;
            this.y = y;
            this.interact = interact;
            this.move = move;
            this.speed = speed;
        }

        @Override
        public void run(LExecutor exec){
            if(headless) return;

            if("stop".equalsIgnoreCase(mode)){
                MomijiCamera.stop();
                return;
            }

            MomijiCamera.start(World.unconv(x.numf()), World.unconv(y.numf()),
            interact.bool(), move.bool(), speed.numf());
        }
    }
}
