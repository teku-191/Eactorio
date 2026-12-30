/* 作者: teku191, deepseek-flash */
package momijiLib.type.world.blocks.defense.turrets;

import arc.math.Mathf;
import mindustry.gen.Building;
import mindustry.world.blocks.defense.turrets.PowerTurret;
import mindustry.world.blocks.power.PowerGraph;
import mindustry.world.consumers.Consume;
import mindustry.world.consumers.ConsumePower;
import mindustry.world.meta.Stat;
import mindustry.world.meta.StatUnit;
import mindustry.world.meta.Stats;

/**
 * 带电容量的电力炮塔: 在原版 {@link PowerTurret} 的基础上加一个"电池".
 *
 * <p>现在的行为 (和原版电网一致):</p>
 * <ul>
 *     <li>炮塔照常是电网的<b>消费者</b>: 装填/射击时耗电会计入电网需求 (PowerGraph.consumers),
 *         按电网 coverage 拿电 → 外接电池 (原版 Battery) 在亏电时照常会被用掉;</li>
 *     <li>同时它还有自己的<b>电池</b> (buffered 的 ConsumePower, capacity 默认 = 2 × usage × 60):
 *         放进原版电网的 batteries 池 —— 有余电时和别的电池一起被充, 亏电时和别的电池 (外接电池、其他炮塔的电容量) 一起被抽,
 *         所以断电后还能靠这些储能再撑一会 (2 秒满耗电量); 电池空了就按 coverage 降速/停机;</li>
 *     <li>默认 {@code conductivePower = true} (可以像电线一样把电传导给相邻建筑);</li>
 *     <li>电容量默认 = 2 × 每秒耗电 = 2 × usage × 60 (usage 是 JSON 里 "consumes": {"power": x} 的 x).
 *         不耗电 (usage ≤ 0) 就没有容量, 行为与原版 PowerTurret 一样.</li>
 * </ul>
 *
 * <p>实现: 原版 PowerGraph 的 add() 会把 buffered 的 ConsumePower 方块只归到 batteries 列表 (不归 consumers).
 * 我们用 {@link CapacitorPowerConsumer} (buffered, 但 {@code requestedPower} 按 usage 算而不是原版 buffered 的
 * (1-status)*capacity) 让 {@code getPowerNeeded} 统计到炮塔的耗电; {@code distributePower} 里 buffered consumer
 * 那一支会把 coverage 换算成电量加回 power.status (即"电网供给的电充进电池");
 * 另外在建筑的 updateTile 里手动把本建筑挂进 graph.consumers (PowerGraph.add 不会做这件事),
 * 并把消耗的电 (usage * delta) 从 power.status 里扣掉.</p>
 *
 * <p>存档: {@code power.status} 和原版电池一样由 PowerModule 存/读 (读档后接着用).</p>
 */
public class CapacitorPowerTurret extends PowerTurret{

    /**
     * 电容量 (电力单位, 和原版电池的 capacity 同一单位).
     * <p>默认 -1 = 自动: 2 × 每秒耗电 = 2 × usage × 60.
     * 例: JSON 里 "consumes": {"power": 2} → usage = 2 (游戏内显示 120/秒) → 电容量 240.</p>
     */
    public float powerCapacity = -1f;

    /**
     * 以前的"电网亏电时是否允许其他建筑从它的电容量里取电"开关.
     * 现在储能和原版电池一样统一进电网的电池池 (共享), 这个值不再影响行为 (保留仅为 JSON 兼容).
     */
    public boolean sharePowerToGrid = true;

    public CapacitorPowerTurret(String name){
        super(name);
        //默认可以传导电力 (和电力节点一样允许电网从它穿过)
        conductivePower = true;

        //自己指定建筑类 (CapacitorPowerTurretBuild 是静态嵌套类, 不走 Block.init 的内省发现)
        buildType = () -> new CapacitorPowerTurretBuild(this);
    }

    /**
     * buffered 的 ConsumePower 子类.
     *
     * <p>原版 buffered 的 {@code requestedPower} 是 (1−power.status)*capacity —— 那是"充满电还要多少"的需求.
     * 这里炮塔的需求要像普通消费者一样按 usage 算 (shouldConsume 时是 usage, 否则 0),
     * 这样 getPowerNeeded 里才会有炮塔的耗电, 电网的供需/亏电计算才会把炮塔当消费者.</p>
     */
    public static class CapacitorPowerConsumer extends ConsumePower{
        public CapacitorPowerConsumer(float usage, float capacity){
            super(usage, capacity, true);
        }

        @Override
        public float requestedPower(Building entity){
            return usage * (entity.shouldConsume() ? 1f : 0f);
        }
    }

    @Override
    public void init(){
        super.init();

        if(consPower != null && consPower.usage > 0f && !(consPower instanceof CapacitorPowerConsumer)){
            float cap = powerCapacity >= 0f ? powerCapacity : consPower.usage * 60f * 2f;

            if(cap > 0f){
                makeCapacitorConsumer(this, consPower.usage, cap);

                //重建 consumers 等数组: buffered 的 ConsumePower ignore() 为 true, 会被排除出效率相关的数组,
                //efficiency 改由建筑自己按电量维持. super.init() 的 setBars() 也还按旧 consPower 抓过局部变量.
                reinitializeConsumers();
                setBars();
            }
        }
    }

    @Override
    public void setStats(){
        super.setStats();

        //buffered 的 ConsumePower.display 只显示容量, 不显示耗电, 这里把耗电补回来
        if(consPower != null && consPower.buffered && consPower.usage > 0f){
            stats.add(Stat.powerUse, consPower.usage * 60f, StatUnit.powerSecond);
        }
    }

    /** 把炮塔的 ConsumePower 换成我们的 buffered 版本, 并设好 outputsPower / conductivePower. */
    public static void makeCapacitorConsumer(PowerTurret turret, float usage, float capacity){
        turret.consume(new CapacitorPowerConsumer(usage, capacity));
        turret.outputsPower = true;
        turret.conductivePower = true;
    }

    /**
     * 把原版的一个 PowerTurret 方块原地改成带电容量的版本 (不替换 Block 实例, 只改字段 + buildType).
     *
     * <p>必须在 content.init() 之前 (loadContent) 调用: init() 会按这些值重建 consumers 数组和电池条.</p>
     */
    public static boolean convertVanilla(PowerTurret turret){
        if(turret == null) return false;

        ConsumePower power = turret.consPower;
        if(power == null || power.usage <= 0f || power instanceof CapacitorPowerConsumer) return false;

        float usage = power.usage;
        float cap = usage * 60f * 2f;

        makeCapacitorConsumer(turret, usage, cap);

        // buffered 的 ConsumePower.display 只显示容量, 补一个只显示"电力消耗"的 consumer
        if(!(turret.findConsumer(c -> c instanceof ConsumePowerUseDisplay) instanceof ConsumePowerUseDisplay)){
            turret.consume(new ConsumePowerUseDisplay(usage));
        }

        return true;
    }

    /**
     * content.init() 之后再调用一次: 别的模组的 JSON 补丁改了这些炮塔的耗电时
     * ({@code "consumes": {"power": x}}), ContentParser 会走 {@code block.consumePower(x)} →
     * {@code new ConsumePower(x, 0, false)} 并 removeAll 掉我们的 CapacitorPowerConsumer (见 {@link #convertVanilla}),
     * 于是炮塔又变成了普通 PowerTurret 消费者 (电容量自然没生效).
     * 这里按 JSON 改过后的新 usage 重建 CapacitorPowerConsumer, 并重建 consumers 数组和电量条.
     */
    public static boolean reapplyVanilla(PowerTurret turret){
        if(turret == null) return false;

        ConsumePower power = turret.consPower;
        if(power == null || power.usage <= 0f) return false;

        float usage = power.usage;
        float cap = usage * 60f * 2f;
        boolean changed = false;

        if(!(power instanceof CapacitorPowerConsumer)){
            makeCapacitorConsumer(turret, usage, cap);
            changed = true;
        }else{
            if(power.capacity != cap){ power.capacity = cap; changed = true; }
            if(!turret.outputsPower){ turret.outputsPower = true; changed = true; }
            if(!turret.conductivePower){ turret.conductivePower = true; changed = true; }
        }

        // JSON 用了 "remove": "all" 的话, 这个只用于显示的 consumer 也会被清掉 → 补回来;
        // 它里面记的 usage 是 loadContent 时(JSON 补丁之前)的旧值 → 也要换成 JSON 改过之后的新 usage,
        // 不然详情面板"电力消耗"显示的还是原版数值 (容量是按新 usage 算的, 会出现两边对不上).
        Consume found = turret.findConsumer(c -> c instanceof ConsumePowerUseDisplay);
        if(found instanceof ConsumePowerUseDisplay display){
            if(display.usage != usage){
                display.usage = usage;
                changed = true;
            }
        }else{
            turret.consume(new ConsumePowerUseDisplay(usage));
            changed = true;
        }

        if(changed){
            turret.reinitializeConsumers();
            turret.setBars();
        }

        return changed;
    }

    /** 只用来在详情面板里补 "电力消耗: xxx/秒" 的占位 consumer (buffered 的 ConsumePower.display 不再显示 usage). */
    public static class ConsumePowerUseDisplay extends Consume{
        private float usage;

        public ConsumePowerUseDisplay(float usage){
            this.usage = usage;
            this.update = false;
        }

        @Override
        public void display(Stats stats){
            stats.add(Stat.powerUse, usage * 60f, StatUnit.powerSecond);
        }
    }

    /**
     * 带电容量的电力炮塔建筑. 做成 static 嵌套类, 这样一个建筑类既能用于本模组的
     * {@link CapacitorPowerTurret}, 也能用于被 {@link #convertVanilla(PowerTurret)} 原地改造的原版炮塔.
     */
    public static class CapacitorPowerTurretBuild extends PowerTurretBuild{

        public CapacitorPowerTurretBuild(PowerTurret outer){
            outer.super();
        }

        protected float capacity(){
            return block.consPower == null ? 0f : block.consPower.capacity;
        }

        protected float usage(){
            return block.consPower == null ? 0f : block.consPower.usage;
        }

        /**
         * 原版 PowerGraph.add() 只按 block 标志把有 buffered ConsumePower 的方块归进 batteries 列表.
         * 我们还希望它同时算作普通消费者 (耗电进 getPowerNeeded、distributePower 给它按 coverage 供电),
         * 所以手动把本建筑挂进 graph.consumers. 电网重组 (接/拆建筑 → PowerGraph.remove/reflow) 会重建
         * consumers 列表、把我们的手动条目冲掉 → 每帧检查补回.
         */
        protected void ensureGridConsumer(){
            if(power == null) return;
            PowerGraph graph = power.graph;
            if(graph != null && !graph.consumers.contains(this, true)){
                graph.consumers.add(this);
            }
        }

        @Override
        public void updateConsumption(){
            super.updateConsumption();

            //电量耗尽 → 效率 0 (buffered 消费者不参与原版 efficiency 计算, 原版这里给的是 1)
            if(power != null && power.status <= 0.00001f){
                efficiency = optionalEfficiency = potentialEfficiency = 0f;
            }
        }

        @Override
        public void updateTile(){
            ensureGridConsumer();

            //自己扣电: 和原版消费者耗电同样的量 (usage * delta), 有电时 efficiency 就是满的 (1).
            float cap = capacity();
            if(power != null && cap > 0f && efficiency > 0f){
                float need = usage() * delta() / cap;

                if(power.status >= need){
                    power.status -= need;
                }else{
                    // 电量不够这一帧的满效率消耗: 剩下的电量按比例给 efficiency (类似原版 coverage<1 时降速).
                    float frac = need <= 0f ? 1f : Mathf.clamp(power.status / need);
                    power.status = 0f;
                    efficiency *= frac;
                    optionalEfficiency *= frac;
                    potentialEfficiency *= frac;
                }
            }

            super.updateTile();
        }
    }
}
