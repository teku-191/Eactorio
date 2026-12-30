/* 作者: teku191, deepseek-flash */
package momijiLib.logic;

import arc.Events;
import arc.func.Prov;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.logic.LAssembler;
import mindustry.logic.LParser;
import mindustry.logic.LStatement;
import momijiLib.logic.statements.MjBulletChildStatement;
import momijiLib.logic.statements.MjCameraStatement;
import momijiLib.logic.statements.MjDialogStatement;
import momijiLib.logic.statements.MjBulletFindStatement;
import momijiLib.logic.statements.MjBulletStatement;
import momijiLib.logic.statements.MjEffectChildStatement;
import momijiLib.logic.statements.MjEffectStatement;
import momijiLib.logic.statements.MjGetStatement;
import momijiLib.logic.statements.MjSetStatement;

/**
 * 模组自定义逻辑语句的注册入口.
 *
 * <p>原版语句靠 {@code @RegisterStatement} 在编译期生成 {@code LogicIO.allStatements},
 * 模组拿不到注解处理器, 因此分两步:</p>
 * <ol>
 *   <li>注册到 {@link LAssembler#customParsers} —— 让 {@code LParser} 能解析, 这是必须的;</li>
 *   <li>反射把语句补进 {@code LogicIO.allStatements} —— 让"添加指令"面板能列出它们.</li>
 * </ol>
 *
 * <p>{@code LogicIO} 是编译期生成的类, 不在模组的 {@code dependencies.jar} 里, 只能用反射引用;
 * 而且不能用默认的 {@code Class.forName} —— 那会走 {@code ModClassLoader} 的父子规则并抛
 * {@code ClassNotFoundException}, 必须显式指定"能解析游戏逻辑类"的加载器.</p>
 */
public final class MomijiLogic{
    /** 当前已注册的自定义语句关键字, 便于外部查询/文档生成. */
    public static final String[] statements = {"mjget", "mjset", "mjbullet", "mjeffect", "mjbulletfind", "mjbulletchild", "mjeffectchild", "mjdialog", "mjcamera"};

    private static boolean installed;
    /** 是否成功把语句注入"添加指令"面板. */
    private static boolean injected;
    /** 语句是否已经加进 allStatements, 防止重试时重复添加. */
    private static boolean statementsAdded;

    private MomijiLogic(){
    }

    /** 在 {@code Mod.init()} 里调用一次即可; 重复调用会被忽略. */
    public static void install(){
        if(installed) return;
        installed = true;

        //顺序即面板里分栏的顺序: 通用 (mjget/mjset) 在上, 世界 (mjbullet) 在下
        register("mjget", tokens -> new MjGetStatement(tokens));
        register("mjset", tokens -> new MjSetStatement(tokens));
        register("mjbullet", tokens -> new MjBulletStatement(tokens));
        register("mjeffect", tokens -> new MjEffectStatement(tokens));
        register("mjbulletfind", tokens -> new MjBulletFindStatement(tokens));
        register("mjbulletchild", tokens -> new MjBulletChildStatement(tokens));
        register("mjeffectchild", tokens -> new MjEffectChildStatement(tokens));
        register("mjdialog", tokens -> new MjDialogStatement(tokens));
        register("mjcamera", tokens -> new MjCameraStatement(tokens));

        //触发分栏类的静态初始化, 确保两个 LCategory 已注册
        Log.info("[momiji-lib] 逻辑分栏: @ / @", MomijiCategories.general.name, MomijiCategories.world.name);

        injected = injectIntoAddDialog();

        //兜底: 初始化时 ui 可能还没建好, 客户端加载完成后再试一次 (此时能拿到逻辑对话框的加载器)
        Events.on(ClientLoadEvent.class, e -> {
            if(!injected){
                injected = injectIntoAddDialog();
            }
        });
    }

    /** 注册一条语句的解析器. 之后 {@code key ...} 开头的行会被交给 {@code parser}. */
    public static void register(String key, arc.func.Func<String[], LStatement> parser){
        LAssembler.customParsers.put(key, parser);
    }

    /** 是否已成功注入"添加指令"面板; 失败时语句仍可手动输入. */
    public static boolean injected(){
        return injected;
    }

    /**
     * {@code LogicIO} 由注解处理器生成, 落在 {@code mindustry.gen} 包里 (不是 {@code mindustry.logic}), 这里两个都试一下.
     */
    private static final String[] IO_CLASSES = {"mindustry.gen.LogicIO", "mindustry.logic.LogicIO"};

    /**
     * 找到能解析 {@code LogicIO} 的类加载器.
     *
     * <p>优先用普通 {@code Class.forName} (YukkuriLogic 已验证可行), 失败再显式指定
     * "能解析游戏逻辑类"的加载器, 绕开 {@code ModClassLoader} 的父子规则.</p>
     */
    private static @Nullable Class<?> findLogicIO(){
        ClassLoader[] extra = {
        LStatement.class.getClassLoader(),
        LParser.class.getClassLoader(),
        Thread.currentThread().getContextClassLoader()
        };

        for(String name : IO_CLASSES){
            Class<?> direct = tryLoad(name, null);
            if(direct != null){
                Log.info("[momiji-lib] LogicIO 解析成功: @", name);
                return direct;
            }

            for(ClassLoader loader : extra){
                Class<?> found = tryLoad(name, loader);
                if(found != null){
                    Log.info("[momiji-lib] LogicIO 解析成功: @ (加载器: @)", name, loader);
                    return found;
                }
            }
        }

        return null;
    }

    private static @Nullable Class<?> tryLoad(String name, @Nullable ClassLoader loader){
        try{
            return loader == null ? Class.forName(name) : Class.forName(name, true, loader);
        }catch(Throwable ignored){
            return null;
        }
    }

    /**
     * 把自定义语句补进"添加指令"面板 (反射 {@code mindustry.logic.LogicIO#allStatements}).
     *
     * @return 注入是否成功
     */
    private static boolean injectIntoAddDialog(){
        try{
            Class<?> logicIO = findLogicIO();

            if(logicIO == null){
                Log.err("[momiji-lib] 无法解析 LogicIO (mindustry.gen / mindustry.logic), 自定义指令不会出现在添加面板中 (仍可手动输入)");
                return false;
            }

            Object value = logicIO.getField("allStatements").get(null);

            if(!(value instanceof Seq<?> raw)){
                Log.warn("[momiji-lib] LogicIO.allStatements 类型不符: @, 自定义指令不会出现在添加面板中", value == null ? "null" : value.getClass());
                return false;
            }

            @SuppressWarnings("unchecked")
            Seq<Prov<LStatement>> list = (Seq<Prov<LStatement>>)raw;
            int before = list.size;

            if(!statementsAdded){
                try{
                    list.add(MjGetStatement::new);
                    list.add(MjSetStatement::new);
                    list.add(MjBulletStatement::new);
                    list.add(MjEffectStatement::new);
                    list.add(MjBulletFindStatement::new);
                    list.add(MjBulletChildStatement::new);
                    list.add(MjEffectChildStatement::new);
                    list.add(MjDialogStatement::new);
                    list.add(MjCameraStatement::new);
                }catch(Throwable addError){
                    //极端情况: 列表不可变, 换一个新列表塞回字段
                    Seq<Prov<LStatement>> copy = new Seq<>(list);
                    copy.add(MjGetStatement::new);
                    copy.add(MjSetStatement::new);
                    copy.add(MjBulletStatement::new);
                    logicIO.getField("allStatements").set(null, copy);
                    list = copy;
                    Log.warn("[momiji-lib] allStatements 无法直接追加 (@), 已替换为新列表", addError.toString());
                }
                statementsAdded = true;
            }

            Log.info("[momiji-lib] 自定义指令已加入添加面板: @ -> @ 条", before, list.size);
            return statementsAdded;
        }catch(Throwable t){
            Log.err("[momiji-lib] 无法向逻辑指令面板注册自定义指令 (仍可手动输入 mjget/mjset/mjbullet)");
            Log.err(t);
            return false;
        }
    }
}
