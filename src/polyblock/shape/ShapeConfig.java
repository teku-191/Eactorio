/* 作者: teku191, deepseek-flash */
package polyblock.shape;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 由一个数字字符串描述的多格形状。
 *
 * <p>纯逻辑，不依赖 arc 或 Mindustry，可以在任何 JDK 下单独编译与测试。</p>
 *
 * <h2>约定</h2>
 * <ul>
 *     <li>字符串按行优先排列，<b>第 0 行是最上面一行</b>；</li>
 *     <li>格子坐标 (x, y) 使用世界坐标（y 向上），所以第 r 行对应 y = n - 1 - r；</li>
 *     <li>{@code 0} = 空，{@code 1} = 附属格，{@code 2} = 主方块（恰好一个）；</li>
 *     <li>旋转以<b>主方块</b>为原点：rotation +1 = 世界坐标 +90° 逆时针，即 {@code (x,y) -> (-y,x)}；</li>
 *     <li>镜像 = 沿 y 轴翻转 {@code (x,y) -> (-x,y)}，绕主方块进行。</li>
 * </ul>
 *
 * <p>旋转方向来自引擎约定：{@code Building.nearby(int)} 中 0 = 东、1 = 北，
 * 而 {@code rotdeg() = rotation * 90}，两者一致，因此 +1 为逆时针。</p>
 */
public final class ShapeConfig{
    /** 允许的最大边长。全 1x1 拼接时，边长 n 最多产生 n*n-1 个附属实体。 */
    public static final int MAX_N = 6;
    /** 附属实体超过这个数量会给出性能警告。 */
    public static final int WARN_LINKS = 12;

    public static final byte EMPTY = 0;
    public static final byte LINK = 1;
    public static final byte CORE = 2;

    /** 清洗后用于解析的字符串（已去掉空白/引号/逗号）。 */
    public final String source;
    /** 边长。 */
    public final int n;
    /** n*n 的格子，行优先，行 0 = 最上面。 */
    public final byte[] cells;
    /** 主方块在网格中的坐标（y 向上）。 */
    public final int coreX, coreY;
    /** 附属格数量。 */
    public final int linkCount;
    /** 镜像形态无法由任何旋转得到时为 true，需要为它生成独立的 -mirror 方块。 */
    public final boolean chiral;
    /** 四个旋转下，附属格相对主方块的最大 |dx| / |dy|。用于 clipSize 与选中框。 */
    public final int extent;
    /** 所有非空格（含主方块）的包围盒，单位：格，y 向上。用于美术对齐与"裁掉空行/空列"。 */
    public final int minX, minY, maxX, maxY;
    /** rotation 0 时，<b>有效形状</b>的视觉中心相对主方块的偏移（单位：格，可能是 .5）。 */
    public final float centerOffsetX, centerOffsetY;
    /** 解析期产生的非致命提示。 */
    public final List<String> warnings;

    /** [rotation][index] 的附属格相对偏移，rotation 0..3。 */
    private final int[][] linkX = new int[4][];
    private final int[][] linkY = new int[4][];

    /** 四个旋转下形状包围盒的宽 / 高（格），用于拖动放置时的间隔。 */
    private final int[] spanX = new int[4];
    private final int[] spanY = new int[4];

    private ShapeConfig(int n, byte[] cells, int coreX, int coreY, String source, List<String> warnings){
        this.n = n;
        this.cells = cells;
        this.coreX = coreX;
        this.coreY = coreY;
        this.source = source;
        this.warnings = warnings == null ? Collections.<String>emptyList() : warnings;

        int nonEmpty = 0;
        for(int i = 0; i < cells.length; i++){
            if(cells[i] != EMPTY) nonEmpty++;
        }
        this.linkCount = Math.max(0, nonEmpty - 1);

        // 基准（rotation 0）偏移
        int[] bx = new int[linkCount];
        int[] by = new int[linkCount];
        int k = 0;
        for(int row = 0; row < n; row++){
            for(int x = 0; x < n; x++){
                if(cells[row * n + x] == LINK){
                    bx[k] = x - coreX;
                    by[k] = (n - 1 - row) - coreY;
                    k++;
                }
            }
        }

        // 四个旋转
        for(int r = 0; r < 4; r++){
            linkX[r] = new int[linkCount];
            linkY[r] = new int[linkCount];
            for(int i = 0; i < linkCount; i++){
                int x = bx[i], y = by[i];
                for(int t = 0; t < r; t++){
                    int nx = -y, ny = x;
                    x = nx;
                    y = ny;
                }
                linkX[r][i] = x;
                linkY[r][i] = y;
            }
        }

        // 手性：把基准镜像后，能否与某个旋转后的基准重合
        boolean mirrorMatches = false;
        for(int r = 0; r < 4 && !mirrorMatches; r++){
            mirrorMatches = sameSet(bx, by, r, true);
        }
        this.chiral = !mirrorMatches;

        int ext = 0;
        for(int r = 0; r < 4; r++){
            for(int i = 0; i < linkCount; i++){
                ext = Math.max(ext, Math.abs(linkX[r][i]));
                ext = Math.max(ext, Math.abs(linkY[r][i]));
            }
        }
        this.extent = ext;

        // 每个旋转下的包围盒尺寸。拖动放置时，两块之间的核心间距至少要等于这个值，否则形状会重叠。
        for(int r = 0; r < 4; r++){
            int mnx = 0, mxx = 0, mny = 0, mxy = 0;
            for(int i = 0; i < linkCount; i++){
                mnx = Math.min(mnx, linkX[r][i]);
                mxx = Math.max(mxx, linkX[r][i]);
                mny = Math.min(mny, linkY[r][i]);
                mxy = Math.max(mxy, linkY[r][i]);
            }
            spanX[r] = mxx - mnx + 1;
            spanY[r] = mxy - mny + 1;
        }

        // 包围盒：只统计非空格，空行/空列不参与，这样"用 0 补齐成正方形"不会让美术整体偏移
        int bminX = n, bmaxX = -1, bminY = n, bmaxY = -1;
        for(int row = 0; row < n; row++){
            for(int x = 0; x < n; x++){
                if(cells[row * n + x] == EMPTY) continue;
                int y = n - 1 - row;
                if(x < bminX) bminX = x;
                if(x > bmaxX) bmaxX = x;
                if(y < bminY) bminY = y;
                if(y > bmaxY) bmaxY = y;
            }
        }
        this.minX = bminX;
        this.maxX = bmaxX;
        this.minY = bminY;
        this.maxY = bmaxY;

        this.centerOffsetX = (bminX + bmaxX) / 2f - coreX;
        this.centerOffsetY = (bminY + bmaxY) / 2f - coreY;
    }

    //region 解析

    /** 解析失败时抛出。 */
    public static final class ShapeException extends IllegalArgumentException{
        public final List<String> errors;

        public ShapeException(List<String> errors){
            super(joinErrors(errors));
            this.errors = errors;
        }

        private static String joinErrors(List<String> errors){
            StringBuilder sb = new StringBuilder("形状配置非法:");
            for(int i = 0; i < errors.size(); i++){
                sb.append(' ').append(errors.get(i)).append(';');
            }
            return sb.toString();
        }
    }

    /** 解析结果：config 为 null 表示失败。 */
    public static final class Result{
        public final ShapeConfig config;
        public final List<String> errors;
        public final List<String> warnings;

        private Result(ShapeConfig config, List<String> errors, List<String> warnings){
            this.config = config;
            this.errors = errors;
            this.warnings = warnings;
        }

        public boolean ok(){
            return config != null;
        }

        public String errorText(){
            StringBuilder sb = new StringBuilder();
            for(int i = 0; i < errors.size(); i++){
                if(i > 0) sb.append(" | ");
                sb.append(errors.get(i));
            }
            return sb.toString();
        }
    }

    /**
     * 解析形状字符串，永不抛出。供模组加载期使用：出错时只记录日志并隐藏该方块，
     * 而不是让整个内容表加载失败。
     */
    public static Result tryParse(String input){
        List<String> errors = new ArrayList<String>();
        List<String> warnings = new ArrayList<String>();

        if(input == null){
            errors.add("形状字符串为 null");
            return new Result(null, errors, warnings);
        }

        // 清洗：去掉无意义的分隔符，允许 '.' / '#' 作为可读性写法
        StringBuilder sb = new StringBuilder(input.length());
        for(int i = 0; i < input.length(); i++){
            char c = input.charAt(i);
            if(Character.isWhitespace(c) || c == '\uFEFF' || c == '"' || c == '\'' || c == ',' || c == ';' || c == '_' || c == '|'){
                continue;
            }
            char mapped = c;
            if(mapped == '.') mapped = '0';
            else if(mapped == '#') mapped = '1';

            if(mapped != '0' && mapped != '1' && mapped != '2'){
                errors.add("非法字符 '" + c + "'（原串位置 " + i + "），只允许 0 / 1 / 2");
                return new Result(null, errors, warnings);
            }
            sb.append(mapped);
        }

        String s = sb.toString();
        int len = s.length();

        if(len == 0){
            errors.add("形状字符串为空");
            return new Result(null, errors, warnings);
        }

        int n = (int)Math.sqrt(len);
        if(n * n != len){
            errors.add("长度 " + len + " 不是完全平方数，无法组成 n x n 网格");
            return new Result(null, errors, warnings);
        }
        if(n > MAX_N){
            errors.add("边长 " + n + " 超过上限 " + MAX_N + "（最坏情况下会产生 " + (n * n - 1) + " 个附属实体）");
            return new Result(null, errors, warnings);
        }

        int coreIndex = -1;
        int coreCount = 0;
        for(int i = 0; i < len; i++){
            if(s.charAt(i) == '2'){
                coreCount++;
                if(coreIndex < 0) coreIndex = i;
            }
        }
        if(coreCount == 0){
            errors.add("缺少主方块 '2'");
        }else if(coreCount > 1){
            errors.add("主方块 '2' 出现了 " + coreCount + " 次，必须恰好 1 次");
        }
        if(!errors.isEmpty()){
            return new Result(null, errors, warnings);
        }

        byte[] cells = new byte[len];
        int nonEmpty = 0;
        for(int i = 0; i < len; i++){
            cells[i] = (byte)(s.charAt(i) - '0');
            if(cells[i] != EMPTY) nonEmpty++;
        }

        int coreRow = coreIndex / n;
        int coreX = coreIndex % n;
        int coreY = n - 1 - coreRow;

        // 4 连通检查：从主方块出发
        boolean[] visited = new boolean[len];
        int[] stack = new int[len];
        int sp = 0;
        int start = coreRow * n + coreX;
        visited[start] = true;
        stack[sp++] = start;
        int seen = 0;

        while(sp > 0){
            int cur = stack[--sp];
            seen++;
            int cx = cur % n, cy = cur / n;
            // 四邻域（行坐标直接加减即可）
            for(int d = 0; d < 4; d++){
                int nx = cx + DX[d];
                int ny = cy + DY[d];
                if(nx < 0 || ny < 0 || nx >= n || ny >= n) continue;
                int ni = ny * n + nx;
                if(visited[ni] || cells[ni] == EMPTY) continue;
                visited[ni] = true;
                stack[sp++] = ni;
            }
        }

        if(seen != nonEmpty){
            StringBuilder bad = new StringBuilder();
            int badCount = 0;
            for(int row = 0; row < n; row++){
                for(int x = 0; x < n; x++){
                    int i = row * n + x;
                    if(cells[i] != EMPTY && !visited[i]){
                        if(badCount < 6){
                            if(badCount > 0) bad.append(' ');
                            bad.append('(').append(x).append(',').append(n - 1 - row).append(')');
                        }
                        badCount++;
                    }
                }
            }
            errors.add("有 " + badCount + " 个非空格与主方块不连通（4 邻接），例如 " + bad);
            return new Result(null, errors, warnings);
        }

        // 空腔检查（只警告）
        boolean[] outside = new boolean[len];
        sp = 0;
        for(int i = 0; i < len; i++){
            int x = i % n, y = i / n;
            boolean border = x == 0 || y == 0 || x == n - 1 || y == n - 1;
            if(border && cells[i] == EMPTY && !outside[i]){
                outside[i] = true;
                stack[sp++] = i;
            }
        }
        while(sp > 0){
            int cur = stack[--sp];
            int cx = cur % n, cy = cur / n;
            for(int d = 0; d < 4; d++){
                int nx = cx + DX[d];
                int ny = cy + DY[d];
                if(nx < 0 || ny < 0 || nx >= n || ny >= n) continue;
                int ni = ny * n + nx;
                if(outside[ni] || cells[ni] != EMPTY) continue;
                outside[ni] = true;
                stack[sp++] = ni;
            }
        }
        int holes = 0;
        for(int i = 0; i < len; i++){
            if(cells[i] == EMPTY && !outside[i]) holes++;
        }
        if(holes > 0){
            warnings.add("形状内部有 " + holes + " 个空格形成空腔，敌人/子弹可以从内部进入");
        }
        if(nonEmpty == 1){
            warnings.add("只有主方块、没有附属格（等价于普通 1x1 方块）");
        }
        if(nonEmpty - 1 > WARN_LINKS){
            warnings.add("附属实体数为 " + (nonEmpty - 1) + "，超过建议值 " + WARN_LINKS + "，注意性能");
        }

        return new Result(new ShapeConfig(n, cells, coreX, coreY, s, warnings), errors, warnings);
    }

    /** 解析形状字符串，失败时抛出 {@link ShapeException}。 */
    public static ShapeConfig parse(String input){
        Result r = tryParse(input);
        if(!r.ok()) throw new ShapeException(r.errors);
        return r.config;
    }

    private static final int[] DX = {1, -1, 0, 0};
    private static final int[] DY = {0, 0, 1, -1};

    //endregion

    //region 查询

    /** 取格子，越界返回 {@link #EMPTY}。 */
    public byte at(int x, int y){
        if(x < 0 || y < 0 || x >= n || y >= n) return EMPTY;
        return cells[(n - 1 - y) * n + x];
    }

    public boolean isCore(int x, int y){
        return at(x, y) == CORE;
    }

    public boolean isLink(int x, int y){
        return at(x, y) == LINK;
    }

    /** 某个旋转下的附属格数量。 */
    public int links(int rotation){
        return linkX[rotation & 3].length;
    }

    /** 某个旋转下形状包围盒的宽（格）。 */
    public int spanX(int rotation){
        return spanX[rotation & 3];
    }

    /** 某个旋转下形状包围盒的高（格）。 */
    public int spanY(int rotation){
        return spanY[rotation & 3];
    }

    /**
     * 拖动放置时两个核心之间的最小间距（格）。
     *
     * <p>水平拖动时引擎会把方块朝向定为 0 / 2，垂直拖动定为 1 / 3；
     * 180° 旋转不改变包围盒尺寸，所以前两者取 spanX(0)、后两者取 spanY(1) 即可。</p>
     */
    public int lineStep(boolean horizontal){
        return Math.max(1, horizontal ? spanX(0) : spanY(1));
    }

    /** 某个旋转下第 i 个附属格相对主方块的 dx。 */
    public int linkX(int rotation, int index){
        return linkX[rotation & 3][index];
    }

    public int linkY(int rotation, int index){
        return linkY[rotation & 3][index];
    }

    /** 视觉中心在某个旋转下相对主方块的偏移（格，可能为 .5）。 */
    public float centerX(int rotation){
        return rotateX(centerOffsetX, centerOffsetY, rotation & 3);
    }

    public float centerY(int rotation){
        return rotateY(centerOffsetX, centerOffsetY, rotation & 3);
    }

    private static float rotateX(float x, float y, int r){
        for(int i = 0; i < r; i++){
            float nx = -y;
            y = x;
            x = nx;
        }
        return x;
    }

    private static float rotateY(float x, float y, int r){
        for(int i = 0; i < r; i++){
            float ny = x;
            x = -y;
            y = ny;
        }
        return y;
    }

    //endregion

    //region 变换

    /** 生成镜像形态（沿 y 轴翻转）。主方块与所有附属格一起翻转。 */
    public ShapeConfig mirrored(){
        byte[] out = new byte[cells.length];
        for(int row = 0; row < n; row++){
            for(int x = 0; x < n; x++){
                out[row * n + (n - 1 - x)] = cells[row * n + x];
            }
        }
        return new ShapeConfig(n, out, n - 1 - coreX, coreY, source, warnings);
    }

    /** 两个形状（忽略来源字符串与警告）是否完全一致。 */
    public boolean sameShape(ShapeConfig other){
        if(other == null || other.n != n || other.coreX != coreX || other.coreY != coreY) return false;
        for(int i = 0; i < cells.length; i++){
            if(cells[i] != other.cells[i]) return false;
        }
        return true;
    }

    /** 镜像是否与某个旋转等价。 */
    private boolean sameSet(int[] bx, int[] by, int r, boolean mirror){
        int k = bx.length;
        if(k == 0) return true;
        boolean[] used = new boolean[k];
        for(int i = 0; i < k; i++){
            int x = bx[i], y = by[i];
            if(mirror) x = -x;
            for(int t = 0; t < r; t++){
                int nx = -y, ny = x;
                x = nx;
                y = ny;
            }
            int found = -1;
            for(int j = 0; j < k; j++){
                if(!used[j] && bx[j] == x && by[j] == y){
                    found = j;
                    break;
                }
            }
            if(found < 0) return false;
            used[found] = true;
        }
        return true;
    }

    //endregion

    //region 调试输出

    /** 原始网格（第 0 行在最上面）。 */
    public String ascii(){
        StringBuilder sb = new StringBuilder(n * (n + 1));
        for(int row = 0; row < n; row++){
            if(row > 0) sb.append('\n');
            for(int x = 0; x < n; x++){
                sb.append((char)('0' + cells[row * n + x]));
            }
        }
        return sb.toString();
    }

    /** 某个旋转下的形状，按自身包围盒裁剪后输出。 */
    public String ascii(int rotation){
        int r = rotation & 3;
        int count = linkCount + 1;
        int[] xs = new int[count];
        int[] ys = new int[count];
        xs[0] = 0;
        ys[0] = 0;
        for(int i = 0; i < linkCount; i++){
            xs[i + 1] = linkX(r, i);
            ys[i + 1] = linkY(r, i);
        }
        int minX = 0, maxX = 0, minY = 0, maxY = 0;
        for(int i = 0; i < count; i++){
            minX = Math.min(minX, xs[i]);
            maxX = Math.max(maxX, xs[i]);
            minY = Math.min(minY, ys[i]);
            maxY = Math.max(maxY, ys[i]);
        }

        StringBuilder sb = new StringBuilder();
        for(int y = maxY; y >= minY; y--){
            if(y != maxY) sb.append('\n');
            for(int x = minX; x <= maxX; x++){
                char c = '0';
                for(int i = 0; i < count; i++){
                    if(xs[i] == x && ys[i] == y){
                        c = i == 0 ? '2' : '1';
                        break;
                    }
                }
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 一行摘要，适合写日志。 */
    public String describe(){
        StringBuilder sb = new StringBuilder();
        sb.append("shape ").append(n).append('x').append(n);
        sb.append(" | 主方块(").append(coreX).append(',').append(coreY).append(')');
        sb.append(" | 附属 ").append(linkCount);
        sb.append(" | 外接半径 ").append(extent);
        sb.append(" | 镜像").append(chiral ? "需要独立方块" : "可由旋转得到");
        if(!warnings.isEmpty()){
            sb.append(" | 警告 ").append(warnings.size());
        }
        return sb.toString();
    }

    @Override
    public String toString(){
        return describe();
    }

    //endregion
}
