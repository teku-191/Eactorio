package momijiLib.content;

import arc.util.Log;
import mindustry.content.TechTree;
import mindustry.type.Item;
import mindustry.type.ItemStack;
import mindustry.type.Liquid;
import mindustry.world.Block;
import mindustry.world.consumers.Consume;
import mindustry.world.consumers.ConsumeItems;
import mindustry.world.consumers.ConsumeLiquid;
import mindustry.world.consumers.ConsumePower;

import static mindustry.Vars.*;

/**
 * 运行期修改原版方块消耗的小工具.
 *
 * <p>这些改动必须在内容初始化之后做 (也就是 {@code Mod.init()} 里), 因为:</p>
 * <ul>
 *     <li>{@code Block.init()} 已经按当时的消费者算好了 {@code liquidCapacity}、{@code itemFilter}、
 *     {@code liquidFilter}、{@code consPower} 等字段;</li>
 *     <li>移除消费者之后需要调用 {@code reinitializeConsumers()} 把这些数组重建一遍.</li>
 * </ul>
 *
 * <p>注意数值单位: 方块的物品消耗是"每次合成"; 液体消耗是"每帧", 游戏内显示时乘 60,
 * 所以想填游戏内看到的 {@code 2/s} 要传 {@code 2f / 60f}.</p>
 *
 * @since 2026-11-06
 * @author teku191, deepseek-flash
 */
public final class BlockTweaks{

    private BlockTweaks(){
    }

    /**
     * 移除方块的全部电力消耗.
     *
     * <p>除了摘掉 {@link ConsumePower}, 还要把 {@code hasPower} 置 false ——
     * 否则新建的建筑仍会创建 {@code PowerModule}, 原来的电力条也会去读这个模块.
     * 电力条是 {@code Block.setBars()} 在 init 时按 {@code consPower} 加的, 这里一并摘掉.</p>
     *
     * @return 是否发生了改动
     */
    public static boolean removePower(Block block){
        if(block == null) return false;

        boolean found = false;
        for(Consume cons : block.consumers){
            if(cons instanceof ConsumePower){
                found = true;
                break;
            }
        }
        if(!found) return false;

        block.removeConsumers(c -> c instanceof ConsumePower);
        //DataPatcher 也是这么处理的: 没有电力消费者时 hasPower 必须是 false
        block.hasPower = false;
        block.removeBar("power");
        //重建 consumers / itemFilter / liquidFilter / consPower
        block.reinitializeConsumers();

        Log.info("[block-tweak] '@': 已移除电力消耗.", block.name);
        return true;
    }

    /**
     * 修改方块里某个物品的消耗数量.
     *
     * @return 是否找到并修改
     */
    public static boolean setItemAmount(Block block, Item item, int amount){
        if(block == null || item == null) return false;

        for(Consume cons : block.consumers){
            if(cons instanceof ConsumeItems items){
                for(ItemStack stack : items.items){
                    if(stack.item == item){
                        int old = stack.amount;
                        stack.amount = amount;
                        Log.info("[block-tweak] '@': 物品 '@' 消耗 @ -> @.", block.name, item.name, old, amount);
                        return true;
                    }
                }
            }
        }

        Log.warn("[block-tweak] '@' 没有找到物品 '@' 的消耗.", block.name, item.name);
        return false;
    }

    /**
     * 移除方块对某个物品的消耗.
     *
     * <p>{@link ConsumeItems#items} 是 {@code final} 数组, 长度改不了, 所以做法是:
     * 构造一个去掉该物品的新 {@link ConsumeItems}, 把原来的整条消费者换掉.
     * 改完必须 {@code reinitializeConsumers()}: {@code removeConsumers()}/{@code consume()}
     * 只改了 {@code consumeBuilder}, {@code consumers} / {@code itemFilter} 这些派生数组要重建.</p>
     *
     * @return 是否找到并移除
     */
    public static boolean removeItem(Block block, Item item){
        if(block == null || item == null) return false;

        ConsumeItems target = null;
        for(Consume cons : block.consumers){
            if(cons instanceof ConsumeItems items){
                for(ItemStack stack : items.items){
                    if(stack.item == item){
                        target = items;
                        break;
                    }
                }
            }
            if(target != null) break;
        }

        if(target == null){
            Log.warn("[block-tweak] '@' 没有找到物品 '@' 的消耗.", block.name, item.name);
            return false;
        }

        int matches = 0;
        for(ItemStack stack : target.items){
            if(stack.item == item) matches++;
        }

        ItemStack[] kept = new ItemStack[target.items.length - matches];
        for(int i = 0, k = 0; i < target.items.length; i++){
            if(target.items[i].item == item) continue;
            kept[k++] = target.items[i];
        }

        ConsumeItems toRemove = target;
        block.removeConsumers(c -> c == toRemove);
        //还有其它物品的话补一条新的消费者
        if(kept.length > 0){
            block.consume(new ConsumeItems(kept));
        }
        //重建 consumers / itemFilter / liquidFilter / consPower
        block.reinitializeConsumers();

        Log.info("[block-tweak] '@': 已移除物品 '@' 的消耗.", block.name, item.name);
        return true;
    }

    /**
     * 修改方块里某种液体的消耗速度.
     *
     * @param perSecond 游戏内显示的数值, 单位是每秒 (内部会换算成每帧)
     * @return 是否找到并修改
     */
    public static boolean setLiquidPerSecond(Block block, Liquid liquid, float perSecond){
        if(block == null || liquid == null) return false;

        for(Consume cons : block.consumers){
            if(cons instanceof ConsumeLiquid liq && liq.liquid == liquid){
                float old = liq.amount * 60f;
                liq.amount = perSecond / 60f;
                Log.info("[block-tweak] '@': 液体 '@' 消耗 @/s -> @/s.", block.name, liquid.name, old, perSecond);
                return true;
            }
        }

        Log.warn("[block-tweak] '@' 没有找到液体 '@' 的消耗.", block.name, liquid.name);
        return false;
    }

    /**
     * 用一个新实例顶替一个已存在的方块 (结构替换: 改了类).
     *
     * <p>保留原 id 与名字; 替换内容表里同一 id 的条目; 把科技树节点里指向旧实例的引用
     * 改到新实例, 并把 {@code techNode}/{@code techNodes} 也挪过去.</p>
     *
     * <p>必须在 JSON 内容解析之前调用 (即 {@code loadContent()} 里): 模组的同名 JSON 补丁
     * (例如 {@code pulverizer.json}) 是按名字找到内容对象后往上写字段的, 提前换掉类之后补丁
     * 才会写到新实例上.</p>
     */
    public static void replaceBlock(Block old, Block replacement){
        if(old == null || replacement == null) return;

        replacement.id = old.id;
        content.blocks().set(old.id, replacement);

        for(TechTree.TechNode node : TechTree.all){
            if(node.content == old){
                node.content = replacement;
            }
        }

        replacement.techNode = old.techNode;
        old.techNode = null;

        // techNodes (多科技树支持) 是较新的字段; 旧版本只有单个 techNode, 这里容错处理
        try{
            replacement.techNodes.clear();
            replacement.techNodes.addAll(old.techNodes);
            old.techNodes.clear();
        }catch(Throwable ignored){
            //忽略: 旧版本没有 techNodes
        }
    }
}
