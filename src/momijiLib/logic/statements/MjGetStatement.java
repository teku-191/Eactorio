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
 * {@code mjget result target "prop"} —— 读取实现了 {@link MomijiProp} 的方块/单位的自定义属性.
 *
 * <p>等价于原版 {@code sensor}, 但属性名由模组自己定义, 不局限于 {@code LAccess}.</p>
 */
public class MjGetStatement extends MomijiStatement{
    public String result = "result", target = "null", prop = "\"prop\"";

    /** 供 add 指令面板通过 {@code Prov} 反射创建. */
    public MjGetStatement(){}

    public MjGetStatement(String[] tokens){
        //注意: LParser 传入的是定长 16 的数组, 没有 token 数量, 所以按固定参数个数读取.
        if(tokens.length > 1 && tokens[1] != null) result = tokens[1];
        if(tokens.length > 2 && tokens[2] != null) target = tokens[2];
        if(tokens.length > 3 && tokens[3] != null) prop = tokens[3];
    }

    @Override
    public String key(){
        return "mjget";
    }

    @Override
    public void build(Table table){
        table.add(label()).padLeft(3f);
        field(table, result, s -> result = s);
        table.add(" = ");
        field(table, target, s -> target = s);
        table.add(".").padLeft(2f).padRight(2f);
        TextField propField = field(table, prop, s -> prop = s).get();
        propPicker(table, propField, s -> prop = s);
    }

    @Override
    public void write(StringBuilder builder){
        builder.append(key());
        token(builder, result);
        token(builder, target);
        token(builder, prop);
    }

    @Override
    public LInstruction build(LAssembler builder){
        return new MjGetI(builder.var(result), builder.var(target), builder.var(prop));
    }

    public static class MjGetI implements LInstruction{
        public LVar result, target, prop;

        public MjGetI(){}

        public MjGetI(LVar result, LVar target, LVar prop){
            this.result = result;
            this.target = target;
            this.prop = prop;
        }

        @Override
        public void run(LExecutor exec){
            Object obj = target.obj();
            String name = propName(prop);

            if(name == null || obj == null){
                result.setobj(null);
                return;
            }

            //特权方块 (世界拉杆等) 的属性只允许世界处理器读取
            if(obj instanceof Building privilegedBuild && privilegedBuild.block.privileged && !exec.privileged){
                result.setobj(null);
                return;
            }

            //方块自己实现的属性优先
            if(obj instanceof MomijiProp prop){
                Object out = prop.mjGetObject(name);
                if(out != null){
                    result.setobj(out);
                }else{
                    double value = prop.mjGet(name);
                    if(Double.isNaN(value)){
                        result.setobj(null);
                    }else{
                        result.setnum(value);
                    }
                }
                return;
            }

            //其次查属性注册表
            if(obj instanceof Building build){
                MomijiProps.Prop entry = MomijiProps.get(build, name);
                if(entry != null){
                    Object out = entry.object(build);
                    if(out != null){
                        result.setobj(out);
                    }else{
                        double value = entry.number(build);
                        if(Double.isNaN(value)){
                            result.setobj(null);
                        }else{
                            result.setnum(value);
                        }
                    }
                    return;
                }
            }

            result.setobj(null);
        }
    }

    /**
     * 解析属性名: 支持 {@code "prop"} (字符串常量) 与裸词 {@code prop} (会被解析成同名变量) 两种写法.
     */
    static String propName(LVar var){
        if(var.obj() instanceof CharSequence seq) return seq.toString();
        //裸词写法: 非数字 token 会被 LAssembler 建成本地变量, 这里取其名字
        if(!var.constant && var.name != null && !var.name.startsWith("___")) return var.name;
        return null;
    }
}
