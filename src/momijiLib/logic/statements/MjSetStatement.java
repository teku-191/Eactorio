/* 作者: teku191, deepseek-flash */
package momijiLib.logic.statements;

import arc.Core;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import mindustry.gen.Building;
import mindustry.logic.LAssembler;
import mindustry.logic.LExecutor;
import mindustry.logic.LExecutor.LInstruction;
import mindustry.logic.LVar;
import momijiLib.logic.MomijiProp;
import momijiLib.logic.MomijiProps;
import momijiLib.logic.MomijiStatement;

/**
 * {@code mjset target "prop" value} —— 写入实现了 {@link MomijiProp} 的方块的自定义属性.
 *
 * <p>只有世界处理器, 或者处理器链接到了这个方块时才允许写入 (与原版 {@code control} 指令一致).</p>
 */
public class MjSetStatement extends MomijiStatement{
    public String target = "null", prop = "\"prop\"", value = "0";

    public MjSetStatement(){}

    public MjSetStatement(String[] tokens){
        if(tokens.length > 1 && tokens[1] != null) target = tokens[1];
        if(tokens.length > 2 && tokens[2] != null) prop = tokens[2];
        if(tokens.length > 3 && tokens[3] != null) value = tokens[3];
    }

    @Override
    public String key(){
        return "mjset";
    }

    @Override
    public void build(Table table){
        table.add(label()).padLeft(3f);
        field(table, target, s -> target = s);
        table.add(".").padLeft(2f).padRight(2f);
        TextField propField = field(table, prop, s -> prop = s).get();
        propPicker(table, propField, s -> prop = s);
        table.add(" = ");
        field(table, value, s -> value = s);
    }

    @Override
    public void write(StringBuilder builder){
        builder.append(key());
        token(builder, target);
        token(builder, prop);
        token(builder, value);
    }

    @Override
    public LInstruction build(LAssembler builder){
        return new MjSetI(builder.var(target), builder.var(prop), builder.var(value));
    }

    public static class MjSetI implements LInstruction{
        public LVar target, prop, value;

        public MjSetI(){}

        public MjSetI(LVar target, LVar prop, LVar value){
            this.target = target;
            this.prop = prop;
            this.value = value;
        }

        @Override
        public void run(LExecutor exec){
            Object obj = target.obj();
            String name = MjGetStatement.propName(prop);

            if(name == null || obj == null) return;

            //特权方块 (世界拉杆等) 的属性只允许世界处理器写入
            if(obj instanceof Building privilegedBuild && privilegedBuild.block.privileged && !exec.privileged) return;

            //世界处理器可以写任意方块; 普通处理器只能写自己链接到的方块
            boolean allowed = exec.privileged || (obj instanceof Building build && exec.build != null && exec.build.validLink(build));
            if(!allowed) return;

            if(obj instanceof MomijiProp momiji){
                momiji.mjSet(name, value.num());
            }else if(obj instanceof Building build){
                MomijiProps.Prop entry = MomijiProps.get(build, name);
                if(entry != null && entry.writable()){
                    entry.set(build, value.num());
                }
            }
        }
    }
}
