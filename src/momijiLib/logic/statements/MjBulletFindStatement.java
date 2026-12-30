/* 作者: teku191, deepseek-flash */
package momijiLib.logic.statements;

import arc.math.Mathf;
import arc.scene.ui.Button;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Nullable;
import mindustry.core.World;
import mindustry.game.Team;
import mindustry.gen.Bullet;
import mindustry.gen.Groups;
import mindustry.logic.LAssembler;
import mindustry.logic.LCategory;
import mindustry.logic.LExecutor;
import mindustry.logic.LExecutor.LInstruction;
import mindustry.logic.LVar;
import mindustry.ui.Styles;
import momijiLib.logic.MomijiCategories;
import momijiLib.logic.MomijiStatement;

/**
 * {@code mjbulletfind mode result x:y range team dist}
 *
 * <p>按范围检索子弹, 类似原版 {@code query}, 但只处理子弹:</p>
 * <ul>
 *   <li>{@code all}: 把所有命中子弹打包成 {@link Seq} 写进 {@code result};
 *       之后可用 {@code read} 按位读取元素, 用 {@code sensor @size} 取数量;</li>
 *   <li>{@code nearest}: 只输出距离坐标最近的一颗子弹 (擦弹判定);</li>
 *   <li>{@code farthest}: 只输出距离坐标最远的一颗子弹.</li>
 * </ul>
 *
 * <p>输出的是子弹对象本身, 可以继续用 {@code sensor} 读它的 {@code @x}、{@code @y}、
 * {@code @velocityX}、{@code @team}、{@code @type} 等属性. 这是特权语句, 只能在世界处理器里用.</p>
 *
 * <p><b>注意:</b> 子弹是对象池复用的. 结果只在当帧可靠, 如果隔几帧再读, 那颗子弹可能已经
 * 死亡并被别的子弹复用.</p>
 */
public class MjBulletFindStatement extends MomijiStatement{
    /** 一次最多收集的子弹数, 防止超大范围把内存撑爆. */
    public static int maxResults = 500;

    private static final String[] modeNames = {"all", "nearest", "farthest"};

    //参数顺序即写入顺序, 共 6 个, 加上关键字是 7 个 token
    public int mode;
    public String result = "result", x = "x", y = "y", range = "10", team = "null", dist = "null";

    public MjBulletFindStatement(){}

    public MjBulletFindStatement(String[] tokens){
        if(tokens.length > 1 && tokens[1] != null) mode = indexOf(tokens[1], 0);
        if(tokens.length > 2 && tokens[2] != null) result = tokens[2];

        String posToken = tokens.length > 3 ? tokens[3] : null;
        if(posToken != null && posToken.indexOf(':') >= 0){
            String[] pos = posToken.split(":", 2);
            x = pos[0].isEmpty() ? "x" : pos[0];
            y = pos.length > 1 && !pos[1].isEmpty() ? pos[1] : "y";
        }

        if(tokens.length > 4 && tokens[4] != null) range = tokens[4];
        if(tokens.length > 5 && tokens[5] != null) team = tokens[5];
        if(tokens.length > 6 && tokens[6] != null) dist = tokens[6];
    }

    @Override
    public String key(){
        return "mjbulletfind";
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

        //模式选择
        table.table(t -> {
            Button btn = new Button(Styles.logict);
            btn.label(() -> localize("find." + modeNames[mode])).growX();
            btn.clicked(() -> showSelect(btn, modeNames, modeNames[mode], o -> {
                mode = indexOf(o, 0);
                //all 模式没有"距离"输出
                rebuild(table);
            }));
            t.add(btn).size(150f, 40f).pad(4f);
        });

        fields(table, "output", result, s -> result = s);
        table.row();

        fields(table, "x", x, s -> x = s);
        fields(table, "y", y, s -> y = s);
        fields(table, "range", range, s -> range = s);
        table.row();

        fields(table, "team", team, s -> team = s);

        //距离输出只对最近/最远有意义
        if(mode != 0){
            fields(table, "dist", dist, s -> dist = s);
        }
    }

    @Override
    public void write(StringBuilder builder){
        builder.append(key());
        token(builder, modeNames[mode]);
        token(builder, result);
        token(builder, pack2(x, y));
        token(builder, range);
        token(builder, team);
        token(builder, dist);
    }

    @Override
    public LInstruction build(LAssembler builder){
        return new MjBulletFindI(
        builder.var(result), builder.var(x), builder.var(y), builder.var(range), builder.var(team), builder.var(dist),
        mode);
    }

    static int indexOf(String value, int def){
        if(value != null){
            for(int i = 0; i < modeNames.length; i++){
                if(modeNames[i].equals(value)) return i;
            }
        }
        return def;
    }

    public static class MjBulletFindI implements LInstruction{
        public @Nullable LVar result, x, y, range, team, dist;
        public int mode;

        /** 复用的结果组: 和原版 query 一样, 每次执行都会清空重填. */
        private final Seq<Bullet> results = new Seq<>();
        private final Bullet[] best = new Bullet[1];
        private float bestDst;

        public MjBulletFindI(){}

        public MjBulletFindI(LVar result, LVar x, LVar y, LVar range, LVar team, LVar dist, int mode){
            this.result = result;
            this.x = x;
            this.y = y;
            this.range = range;
            this.team = team;
            this.dist = dist;
            this.mode = mode;
        }

        @Override
        public void run(LExecutor exec){
            float cx = World.unconv(x.numf()), cy = World.unconv(y.numf());
            float rad = Mathf.clamp(Math.abs(World.unconv(range.numf())), 0f, 16000f);
            Team filter = team.team();

            if(mode == 0){
                //全部枚举
                results.clear();

                Groups.bullet.intersect(cx - rad, cy - rad, rad * 2f, rad * 2f, b -> {
                    if(results.size >= maxResults) return;
                    addIfValid(b, cx, cy, rad, filter, results);
                });

                result.setobj(results);
                dist.setobj(null);
            }else{
                //最近 / 最远
                best[0] = null;
                bestDst = mode == 1 ? Float.MAX_VALUE : -1f;

                Groups.bullet.intersect(cx - rad, cy - rad, rad * 2f, rad * 2f, b -> {
                    if(!valid(b, cx, cy, rad, filter)) return;

                    float d2 = b.dst2(cx, cy);
                    boolean better = mode == 1 ? d2 < bestDst : d2 > bestDst;
                    if(better){
                        bestDst = d2;
                        best[0] = b;
                    }
                });

                result.setobj(best[0]);
                dist.setnum(best[0] == null ? Double.NaN : Mathf.sqrt(bestDst));
            }
        }

        private void addIfValid(Bullet b, float cx, float cy, float rad, @Nullable Team filter, Seq<Bullet> out){
            if(valid(b, cx, cy, rad, filter)) out.add(b);
        }

        private boolean valid(Bullet b, float cx, float cy, float rad, @Nullable Team filter){
            if(b == null || !b.isAdded()) return false;
            if(filter != null && b.team != filter) return false;
            //把子弹半径也算进范围, 和原版 query 的圆形判定一致
            return b.within(cx, cy, rad + b.hitSize / 2f);
        }
    }
}
