package momijiLib.planet;

import arc.files.Fi;
import arc.graphics.Color;
import arc.graphics.Pixmap;
import arc.struct.IntSeq;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.io.CounterInputStream;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.core.World;
import mindustry.ctype.UnlockableContent;
import mindustry.io.SaveIO;
import mindustry.io.SaveReadState;
import mindustry.io.SaveVersion;
import mindustry.maps.Map;
import mindustry.maps.generators.FileMapGenerator;
import mindustry.type.Sector;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.Tiles;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * 读地图文件, 生成预览图和资源清单.
 *
 * <p><b>做法</b>: 直接复用原版的读取器 {@code SaveVersion.read(...)}——地图编辑器和读图流程用的就是这套代码,
 * 所以任何版本的地图格式都不需要自己猜. 关键是绕开 {@code SaveIO.load}: 那里的第一步是 {@code logic.reset()},
 * 在游戏内打开界面会把玩家当前关卡重置换掉.</p>
 *
 * <p>具体是: 新开一个临时 {@link World}, 用它的 {@code context} 构造 {@link SaveReadState},
 * 原版读取器就会把瓦片读进<b>我们的</b> Tiles 里, 真实世界与存档都不受影响.
 * 读到的瓦片只用来上色, 实体数据即使读取中断也不影响地形.</p>
 *
 * @since 2026-11-29
 * @author Momiji142857 (with DeepSeek)
 */
public final class MapFilePreview{
    /** 单次解析结果. */
    public static class Result{
        public final Pixmap pixmap;
        public final Seq<UnlockableContent> items;

        Result(Pixmap pixmap, Seq<UnlockableContent> items){
            this.pixmap = pixmap;
            this.items = items;
        }
    }

    /** 预览图最大边长. */
    public static int maxOutputSize = 512;

    private MapFilePreview(){
    }

    /** 原版已经解析好的 Map(模组地图也在里面), 拿不到就 null. */
    public static @Nullable Map mapOf(Sector sector){
        if(sector == null || sector.preset == null || sector.preset.generator == null) return null;

        if(!(sector.preset.generator instanceof FileMapGenerator)) return null;

        return ((FileMapGenerator)sector.preset.generator).map;
    }

    /** 这个扇区对应的地图/存档文件: 战役地图文件, 或访问过的数字区块存档. */
    public static @Nullable Fi fileOf(Sector sector){
        if(sector == null) return null;

        //① 战役地图文件(原版已经解析好的 Map)
        if(sector.preset != null && sector.preset.generator instanceof FileMapGenerator){
            Map map = ((FileMapGenerator)sector.preset.generator).map;

            if(map != null && map.file != null && map.file.exists()){
                return map.file;
            }
        }

        //② 数字区块被访问过之后有存档文件, 格式和地图文件一样
        if(sector.save != null && sector.save.file != null && sector.save.file.exists()){
            return sector.save.file;
        }

        //③ 退路: 用反射拿到的文件名按原版的候选顺序找
        if(sector.preset != null){
            String name = PlanetUnwrap.mapFileName(sector.preset);

            if(name != null){
                for(String candidate : new String[]{sector.preset.planet.name + "/" + name, name}){
                    Fi file = Vars.tree.get("maps/" + candidate + ".msav");

                    if(file.exists()) return file;
                }
            }
        }

        return null;
    }

    /** 解析扇区的地图文件, 生成预览 + 资源清单. 失败返回 null. */
    public static @Nullable Result read(Sector sector){
        Fi file = fileOf(sector);

        if(file == null) return null;

        try{
            Tiles tiles = readTiles(file);

            if(tiles == null){
                Log.warn("[landing] 地图文件 '@' 没有读到瓦片.", file.name());
                return null;
            }

            return build(tiles);
        }catch(Throwable t){
            Log.warn("[landing] 读取地图文件 '@' 失败: @", file.name(), t.toString());
            return null;
        }
    }

    /** 用原版读取器把地图读进一份临时 Tiles(不碰 Vars.world, 也不 logic.reset()). */
    private static @Nullable Tiles readTiles(Fi file) throws IOException{
        byte[] raw = file.readBytes();

        DataInputStream stream = openStream(raw);
        if(stream == null) return null;

        try(DataInputStream in = stream){
            SaveIO.readHeader(in);
            int version = in.readInt();

            SaveVersion reader = SaveIO.getSaveWriter(version);

            if(reader == null){
                Log.warn("[landing] 不认识的地图版本 @.", version);
                return null;
            }

            World world = new World();
            SaveReadState state = new SaveReadState(world.context);

            //存档会带规则, 会写进 state.rules; 隔离掉, 免得污染玩家当前关卡
            mindustry.game.Rules originalRules = Vars.state == null ? null : Vars.state.rules;

            try{
                if(Vars.state != null) Vars.state.rules = new mindustry.game.Rules();

                CounterInputStream counter = new CounterInputStream(in);

                //读取时方块会真的被创建成 Building 并注册进全局 Groups.build / Groups.unit,
                //也就是会"出现在真实世界里". 记下读取前的数量, 读完把新增的全删掉.
                int buildsBefore = mindustry.gen.Groups.build.size();
                int unitsBefore = mindustry.gen.Groups.unit.size();

                try{
                    reader.read(new DataInputStream(counter), counter, state);
                }catch(Throwable t){
                    //实体/标记段可能因为没有世界而失败; 地形在这之前已经读完了
                    Log.debug("[landing] 地图 '@' 的非地形部分读取中断: @", file.name(), t.toString());
                }finally{
                    cleanupBuildings(buildsBefore);
                    cleanupUnits(unitsBefore);
                }

                Tiles tiles = world.tiles;

                if(tiles == null) return null;

                Log.info("[landing] 地图 '@' 已解析: @x@, 版本 @.", file.name(), tiles.width, tiles.height, version);
                return tiles;
            }finally{
                if(Vars.state != null && originalRules != null){
                    Vars.state.rules = originalRules;
                }
            }
        }
    }

    /** 依次尝试 zlib / gzip / 不压缩. */
    private static @Nullable DataInputStream openStream(byte[] raw){
        if(checkCompressed(raw, false)){
            try{
                return new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(raw)));
            }catch(Throwable ignored){
            }
        }

        if(checkCompressed(raw, true)){
            try{
                return new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(raw)));
            }catch(Throwable ignored){
            }
        }

        if(raw.length > 8 && isMsav(raw)){
            return new DataInputStream(new ByteArrayInputStream(raw));
        }

        Log.warn("[landing] 无法解压地图文件: @", hex(raw, 16));
        return null;
    }

    private static boolean checkCompressed(byte[] raw, boolean gzip){
        try(java.io.InputStream in = gzip
            ? new GZIPInputStream(new ByteArrayInputStream(raw))
            : new InflaterInputStream(new ByteArrayInputStream(raw))){

            byte[] head = new byte[4];
            new DataInputStream(in).readFully(head);
            return isMsav(head);
        }catch(Throwable t){
            return false;
        }
    }

    /** 魔数: 原版写的是大写 MSAV, 两种大小写都接受. */
    private static boolean isMsav(byte[] b){
        return b.length >= 4
            && (b[0] == 'M' || b[0] == 'm')
            && (b[1] == 'S' || b[1] == 's')
            && (b[2] == 'A' || b[2] == 'a')
            && (b[3] == 'V' || b[3] == 'v');
    }

    private static String hex(byte[] data, int max){
        StringBuilder sb = new StringBuilder();

        for(int i = 0; i < Math.min(max, data.length); i++){
            if(i > 0) sb.append(' ');
            sb.append(String.format("%02X", data[i]));
        }

        return sb.toString();
    }

    /**
     * 删掉读取过程中新增的建筑.
     *
     * <p>必须用 {@code Groups.build.remove(...)}：直接改底层 Seq 不会更新 EntityGroup 的
     * 空间索引(quadtree), 索引里还留着这些建筑, 于是它们照样会被渲染到真实世界上.</p>
     */
    private static void cleanupBuildings(int sizeBefore){
        for(int i = mindustry.gen.Groups.build.size() - 1; i >= sizeBefore; i--){
            mindustry.gen.Building building = mindustry.gen.Groups.build.index(i);

            if(building != null){
                mindustry.gen.Groups.build.remove(building);
            }
        }
    }

    /** 同上, 单位也有空间索引. */
    private static void cleanupUnits(int sizeBefore){
        for(int i = mindustry.gen.Groups.unit.size() - 1; i >= sizeBefore; i--){
            mindustry.gen.Unit unit = mindustry.gen.Groups.unit.index(i);

            if(unit != null){
                mindustry.gen.Groups.unit.remove(unit);
            }
        }
    }

    /** 把瓦片采样成预览图, 顺便收集矿脉方块. */
    private static Result build(Tiles tiles){
        int width = tiles.width, height = tiles.height;
        int out = Math.max(32, Math.min(maxOutputSize, Math.max(width, height)));

        Pixmap pixmap = new Pixmap(out, out);
        Color color = new Color();
        Seq<UnlockableContent> items = new Seq<>();
        IntSeq seen = new IntSeq();

        for(int y = 0; y < out; y++){
            for(int x = 0; x < out; x++){
                int sx = Math.min(width - 1, (int)((x + 0.5f) * width / out));
                int sy = Math.min(height - 1, (int)((y + 0.5f) * height / out));

                Tile tile = tiles.getn(sx, sy);

                if(tile == null || tile.floor() == null){
                    pixmap.set(x, y, Color.black);
                    continue;
                }

                color.set(tile.floor().mapColor);

                Block overlay = tile.overlay();

                if(overlay != null && overlay != Blocks.air){
                    color.set(overlay.mapColor);

                    if(!seen.contains(overlay.id)){
                        seen.add(overlay.id);
                        items.add(overlay);
                    }
                }

                Block block = tile.block();

                if(block != null && block != Blocks.air){
                    color.set(block.mapColor);
                }

                color.a = 1f;
                pixmap.set(x, y, color);
            }
        }

        return new Result(pixmap, items);
    }
}
