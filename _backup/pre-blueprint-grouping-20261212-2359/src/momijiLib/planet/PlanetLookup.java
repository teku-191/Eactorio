package momijiLib.planet;

import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.mod.Mods;
import mindustry.type.Planet;

/**
 * 星球名字解析.
 *
 * <p>配置文件里写星球名有三种常见写法, 这里全部兼容:</p>
 * <ol>
 *     <li><b>内容表里的全名</b> —— 例如 {@code serpulo}, 或 JSON/Java 模组星球的
 *     {@code <模组内部名>-<文件名>};</li>
 *     <li><b>配置所在模组自己的短名</b> —— 例如配置在 {@code momiji-lib} 里写 {@code myplanet},
 *     会补成 {@code momiji-lib-myplanet} 再试;</li>
 *     <li><b>任意模组的短名</b> —— 跨模组时用户往往只记得文件名, 这里按 {@code <任意前缀>-<名字>}
 *     做后缀匹配; 只有唯一命中才采用, 命中多个会报错要求写全名.</li>
 * </ol>
 *
 * <p>找不到时会打印当前所有星球名, 方便直接抄一个正确的进去.</p>
 *
 * @since 2026-11-22
 * @author Momiji142857 (with DeepSeek)
 */
public final class PlanetLookup{
    private PlanetLookup(){
    }

    public static @Nullable Planet find(@Nullable Mods.LoadedMod sourceMod, @Nullable String rawName){
        if(rawName == null) return null;

        String name = rawName.trim();
        if(name.isEmpty()) return null;

        //1. 直接当内容名查
        Planet direct = Vars.content.planet(name);
        if(direct != null) return direct;

        //2. 补上"配置所在模组"的前缀
        if(sourceMod != null && sourceMod.name != null && !sourceMod.name.isEmpty()){
            Planet prefixed = Vars.content.planet(sourceMod.name + "-" + name);
            if(prefixed != null) return prefixed;
        }

        //3. 任意模组前缀的后缀匹配
        Seq<Planet> hits = new Seq<>();
        for(Planet planet : Vars.content.planets()){
            if(planet == null || planet.removed) continue;
            if(planet.name.equals(name) || planet.name.endsWith("-" + name)){
                hits.add(planet);
            }
        }

        if(hits.size == 1){
            Log.info("[planet-lookup] '@' 按后缀匹配到星球 '@'.", name, hits.first().name);
            return hits.first();
        }

        if(hits.size > 1){
            StringBuilder all = new StringBuilder();
            for(Planet planet : hits){
                all.append(planet.name).append(' ');
            }
            Log.err("[planet-lookup] '@' 匹配到多个星球, 请改用全名: @", name, all.toString());
            return null;
        }

        //一个都没命中: 找最接近的名字给个提示(中文名很容易写成同音/形近字)
        logSimilar(name, sourceMod);

        return null;
    }

    /**
     * 找不到时提示"最接近"的星球名.
     *
     * <p>因为星球名允许中文(JSON 星球直接用文件名), 手写时很容易写成形近字
     * (例如 塞 / 赛), 光看"当前所有星球"那张长列表很容易漏掉. 这里用编辑距离
     * 找最接近的一个, 距离足够小就直接点出来.</p>
     */
    private static void logSimilar(String name, @Nullable Mods.LoadedMod sourceMod){
        String best = null;
        int bestDistance = Integer.MAX_VALUE;

        for(Planet planet : Vars.content.planets()){
            if(planet == null || planet.removed) continue;

            //全名比一次
            int distance = distance(name, planet.name);
            if(distance < bestDistance){
                bestDistance = distance;
                best = planet.name;
            }

            //再去掉"本模组前缀"比一次, 这样 '赛普克尔' 能对上 'ei-core-赛普克尔'
            if(sourceMod != null && planet.name.startsWith(sourceMod.name + "-")){
                String shortName = planet.name.substring(sourceMod.name.length() + 1);
                int shortDistance = distance(name, shortName);
                if(shortDistance < bestDistance){
                    bestDistance = shortDistance;
                    best = planet.name;
                }
            }
        }

        //距离 <= 2 且不超过名字长度的 1/3 才算"错字", 避免乱猜
        if(best != null && bestDistance <= 2 && bestDistance * 3 <= Math.max(name.length(), 1)){
            Log.err("[planet-lookup] '@' 与 '@' 只差 @ 个字符, 是不是想写这个?", name, best, bestDistance);
        }
    }

    /** 标准 Levenshtein 距离, 两行滚动数组, 够小够快. */
    private static int distance(String a, String b){
        int la = a.length(), lb = b.length();
        if(la == 0) return lb;
        if(lb == 0) return la;

        int[] prev = new int[lb + 1];
        int[] cur = new int[lb + 1];

        for(int j = 0; j <= lb; j++){
            prev[j] = j;
        }

        for(int i = 1; i <= la; i++){
            cur[0] = i;
            char ca = a.charAt(i - 1);

            for(int j = 1; j <= lb; j++){
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }

            int[] swap = prev;
            prev = cur;
            cur = swap;
        }

        return prev[lb];
    }

    /** 解析失败时把可用名字打出来, 省得再猜. */
    public static void logAvailable(){
        StringBuilder all = new StringBuilder();
        for(Planet planet : Vars.content.planets()){
            if(planet == null || planet.removed) continue;
            all.append(planet.name).append(' ');
        }
        Log.err("[planet-lookup] 当前所有星球: @", all.toString());
    }
}
