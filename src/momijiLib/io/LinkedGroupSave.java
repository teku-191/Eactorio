/* 作者: teku191, deepseek-flash */
package momijiLib.io;

import arc.Core;
import arc.Events;
import arc.files.Fi;
import arc.struct.IntSet;
import arc.struct.Seq;
import arc.util.Log;
import mindustry.Vars;
import mindustry.game.EventType.SaveWriteEvent;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import momijiLib.type.world.blocks.storage.LinkedBlock;
import momijiLib.type.world.blocks.storage.LinkedBlock.LinkedBuild;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;

/**
 * 链接方块的分组 sidecar.
 *
 * <p>问题: 分组原本没有存档, 读档后只能按 {@code regroup()} 的"排序切块"规则重新计算.
 * 而游戏内是"放置时局部合并", 两套规则在边界上会得到不同的分组 —— 重载后分组、容量归属、
 * 按组拼接的贴图都会变一次.</p>
 *
 * <p>解决: 存档时把每个组(组长 + 成员格位)写进同目录的 {@code <save>.linked} sidecar;
 * 读档时先按 sidecar 原样恢复, 校验失败(组长被拆/蓝图位置变了/旧档没有 sidecar)的组再回退到
 * {@code regroup()}. 因为完全不改 .msav 的字节格式, 旧存档天然走回退路径, 没有读档错位风险.</p>
 */
public final class LinkedGroupSave{

    private static final int MAGIC = 0x4D4A4C47; // MJLG
    private static final int VERSION = 1;

    private LinkedGroupSave(){
    }

    public static void init(){
        Events.on(SaveWriteEvent.class, e -> {
            if(Vars.headless || Vars.net.client() || !Vars.state.isGame()
                || Vars.control == null || Vars.control.saves == null) return;

            //与 HangarSaveManager 相同的时机处理: 自动/战役/退出存档在事件发生时就有目标文件,
            //手动新存档要等 SaveSlot.save() 设置 current 之后补写.
            Fi immediate = null;
            if(Vars.state.isCampaign() && Vars.state.rules.sector != null && Vars.state.rules.sector.save != null){
                immediate = Vars.state.rules.sector.save.file;
            }else{
                var slot = Vars.control.saves.getCurrent();
                if(slot != null && (slot.isAutosave() || slot.getSector() != null)){
                    immediate = slot.file;
                }
            }

            if(immediate != null) save(immediate);

            final Fi target = immediate;
            Core.app.post(() -> {
                var current = Vars.control.saves.getCurrent();
                if(current != null && (target == null || current.file != target)){
                    save(current.file);
                }
            });
        });
    }

    private static Fi sidecar(Fi saveFile){
        return saveFile.sibling(saveFile.name() + ".linked");
    }

    /**
     * 当前世界里所有链接方块的布局指纹.
     *
     * <p>只用"位置 + 方块 id"做可交换的累加/异或, 与遍历顺序无关;
     * 用来确认 sidecar 属于当前这张地图, 而不会把别的存档的分组套上来.</p>
     */
    private static int fingerprint(){
        int hash = 0;

        for(Building b : Groups.build){
            if(b instanceof LinkedBuild lb && lb.isValid() && !lb.linkRemoved()){
                //用方块名而不是 id: id 会随内容加载顺序(装/卸模组、内容加载失败)变化,
                //跨存档比较会误判"布局不同"。
                hash += (lb.tile.pos() * 31) ^ (lb.block.name.hashCode() * 131);
            }
        }

        return hash;
    }

    /** 当前应该读哪个存档的 sidecar; 战役扇区优先, 其次是当前存档槽位. */
    private static Fi currentSaveFile(){
        if(Vars.state != null && Vars.state.isCampaign()
            && Vars.state.rules.sector != null && Vars.state.rules.sector.save != null){
            return Vars.state.rules.sector.save.file;
        }

        if(Vars.control != null && Vars.control.saves != null){
            var slot = Vars.control.saves.getCurrent();
            if(slot != null) return slot.file;
        }

        return null;
    }

    // ------------------------------------------------------------------
    // 写入
    // ------------------------------------------------------------------

    private static void save(Fi saveFile){
        if(saveFile == null || !Vars.state.isGame()) return;

        try(DataOutputStream out = new DataOutputStream(new BufferedOutputStream(sidecar(saveFile).write(false)))){
            out.writeInt(MAGIC);
            out.writeInt(VERSION);

            //地图尺寸 + 布局指纹: 读档时先比对, 防止"新开一局但存档槽位还停在上一个存档"时
            //误用别人的 sidecar(位置碰巧对上时才可能出错, 这里直接堵掉).
            out.writeInt(Vars.world.width());
            out.writeInt(Vars.world.height());
            out.writeInt(fingerprint());

            int groups = 0;
            for(Building b : Groups.build){
                if(b instanceof LinkedBuild lb && lb.isValid() && !lb.linkRemoved()
                    && lb.groupLeader == null && lb.groupSize > 1){
                    groups++;
                }
            }
            out.writeInt(groups);

            for(Building b : Groups.build){
                if(!(b instanceof LinkedBuild lb) || !lb.isValid() || lb.linkRemoved()
                    || lb.groupLeader != null || lb.groupSize <= 1) continue;

                Seq<LinkedBuild> members = lb.getGroupMembers();

                out.writeInt(lb.tile.x);
                out.writeInt(lb.tile.y);
                out.writeInt(members.size);

                for(LinkedBuild m : members){
                    out.writeInt(m.tile.x);
                    out.writeInt(m.tile.y);
                }
            }

            Log.info("[linked-save] 已写入 @ 个组 -> @", groups, sidecar(saveFile).path());
        }catch(Throwable t){
            Log.err("[linked-save] 写入失败: @", sidecar(saveFile).path(), t);
        }
    }

    // ------------------------------------------------------------------
    // 读取
    // ------------------------------------------------------------------

    /**
     * 按 sidecar 恢复分组; 已恢复的格位会放进 {@code done}, 让后续的 regroup 跳过它们.
     *
     * @return 是否至少恢复了一个组
     */
    public static boolean restoreInto(IntSet done){
        Fi file = currentSaveFile();
        if(file == null) return false;

        Fi sidecar = sidecar(file);
        if(!sidecar.exists()) return false;

        boolean restoredAny = false;

        try(DataInputStream in = new DataInputStream(new BufferedInputStream(sidecar.read()))){
            if(in.readInt() != MAGIC){
                Log.warn("[linked-save] sidecar 头不匹配, 跳过: @", sidecar.path());
                return false;
            }

            int version = in.readInt();
            if(version != VERSION){
                Log.warn("[linked-save] sidecar 版本 @ 不受支持, 跳过: @", version, sidecar.path());
                return false;
            }

            int width = in.readInt(), height = in.readInt(), savedFingerprint = in.readInt();

            if(width != Vars.world.width() || height != Vars.world.height()){
                Log.info("[linked-save] 地图尺寸不匹配 (@x@), 跳过: @", width, height, sidecar.path());
                return false;
            }

            if(savedFingerprint != fingerprint()){
                Log.info("[linked-save] 布局指纹不匹配, 跳过: @", sidecar.path());
                return false;
            }

            int groups = in.readInt();
            if(groups < 0 || groups > 100000){
                Log.warn("[linked-save] sidecar 组数异常 (@), 跳过: @", groups, sidecar.path());
                return false;
            }

            int restoredCount = 0;
            for(int g = 0; g < groups; g++){
                int leaderX = in.readInt(), leaderY = in.readInt();
                int count = in.readInt();

                if(count <= 0 || count > 4096){
                    Log.warn("[linked-save] sidecar 组大小异常 (@), 停止恢复: @", count, sidecar.path());
                    return restoredAny;
                }

                int[] xs = new int[count], ys = new int[count];
                for(int i = 0; i < count; i++){
                    xs[i] = in.readInt();
                    ys[i] = in.readInt();
                }

                if(restoreGroup(leaderX, leaderY, xs, ys, done)){
                    restoredAny = true;
                    restoredCount++;
                }
            }

            Log.info("[linked-save] 按 sidecar 恢复分组: @/@ 个组 <- @", restoredCount, groups, sidecar.path());
        }catch(Throwable t){
            Log.err("[linked-save] 读取失败: @", sidecar.path(), t);
        }

        return restoredAny;
    }

    /** 校验并恢复一个组; 任何一项不满足就整组放弃, 交给 regroup 处理. */
    private static boolean restoreGroup(int leaderX, int leaderY, int[] xs, int[] ys, IntSet done){
        if(!inBounds(leaderX, leaderY)) return false;

        Building leaderBuild = Vars.world.build(leaderX, leaderY);
        if(!(leaderBuild instanceof LinkedBuild leader) || !leader.isValid() || leader.linkRemoved()) return false;
        if(leader.groupLeader != null) return false;

        //允许"已经恢复过"的组再校验一次: regroupAll 有兜底调用, 可能执行两次.
        //只要现有分组与 sidecar 完全一致就直接标记 done, 不改动任何东西.
        boolean already = leader.groupSize > 1;
        if(already && leader.groupSize != xs.length) return false;

        LinkedBlock block = (LinkedBlock)leader.block;
        if(block.linkLimit > 0 && xs.length > block.linkLimit) return false;

        LinkedBuild[] members = new LinkedBuild[xs.length];
        IntSet positions = new IntSet();

        for(int i = 0; i < xs.length; i++){
            if(!inBounds(xs[i], ys[i])) return false;

            Building b = Vars.world.build(xs[i], ys[i]);
            if(!(b instanceof LinkedBuild m) || !m.isValid() || m.linkRemoved()) return false;
            if(m.block != leader.block || m.team != leader.team) return false;

            if(already){
                if(m == leader){
                    if(m.groupSize != xs.length) return false;
                }else if(m.groupLeader != leader || m.groupSize != 1){
                    return false;
                }
            }else{
                //未分组的方格才能被恢复; 已被别的组占走就放弃
                if(m.groupLeader != null || m.groupSize > 1) return false;
            }

            if(!positions.add(m.tile.pos())) return false;
            members[i] = m;
        }

        //组长必须属于这个组
        if(!positions.contains(leader.tile.pos())) return false;

        //连通性: 只靠这些成员能互相走到, 才能保证恢复出来的组是合法连通块
        if(!connected(leader, positions)) return false;

        //物品: 读档时只有组长写了整组总量, 组员是空池, 所以直接共用组长的池子即可(不搬物品)
        for(LinkedBuild m : members){
            m.items = leader.items;
            m.groupSize = 1;
            m.groupLeader = m == leader ? null : leader;
        }

        leader.groupLeader = null;
        leader.groupSize = members.length;
        leader.markLinkDirty();

        for(LinkedBuild m : members){
            done.add(m.tile.pos());
        }

        return true;
    }

    private static boolean inBounds(int x, int y){
        return x >= 0 && y >= 0 && x < Vars.world.width() && y < Vars.world.height();
    }

    /** 成员集合是否连通(通过方块邻接). */
    private static boolean connected(LinkedBuild leader, IntSet positions){
        IntSet visited = new IntSet();
        Seq<LinkedBuild> queue = new Seq<>();

        visited.add(leader.tile.pos());
        queue.add(leader);

        for(int i = 0; i < queue.size; i++){
            LinkedBuild cur = queue.get(i);

            for(int j = 0; j < cur.proximity.size; j++){
                Building nb = cur.proximity.get(j);
                if(!(nb instanceof LinkedBuild lb)) continue;

                int pos = lb.tile.pos();
                if(!positions.contains(pos) || !visited.add(pos)) continue;

                queue.add(lb);
            }
        }

        return visited.size == positions.size;
    }
}
