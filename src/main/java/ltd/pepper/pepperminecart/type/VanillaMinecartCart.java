package ltd.pepper.pepperminecart.type;

import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import ltd.pepper.pepperminecart.api.CartType;
import ltd.pepper.pepperminecart.api.ManagedCart;
import ltd.pepper.pepperminecart.config.PluginConfig;
import org.bukkit.GameRule;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.CommandMinecart;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.entity.minecart.HopperMinecart;
import org.bukkit.entity.minecart.PoweredMinecart;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.entity.minecart.StorageMinecart;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 原版本来就有对应矿车的方块：箱子、漏斗、熔炉、TNT、命令方块。放上去后矿车直接变成原版的箱子矿车、
 * 漏斗矿车……，此后的一切（界面、漏斗吸取、熔炉推车、TNT 爆炸、执行命令、被破坏时的掉落）都是原版行为。
 *
 * <p>取下时反过来：容器内容装进方块物品、命令写回命令方块，矿车变回普通矿车。
 * 没经过本插件的原版矿车（例如合成出来的箱子矿车）同样可以取下，受 {@code vanilla-carts.allow-pickup} 控制。</p>
 */
public final class VanillaMinecartCart implements CartType {

    /** 沿用 1.0 版本的 id（special），已有存档无需迁移。 */
    public static final NamespacedKey ID = new NamespacedKey("pepperminecart", "special");

    private static final Map<Material, Class<? extends Minecart>> MINECART_FOR_BLOCK = Map.of(
            Material.CHEST, StorageMinecart.class,
            Material.HOPPER, HopperMinecart.class,
            Material.FURNACE, PoweredMinecart.class,
            Material.TNT, ExplosiveMinecart.class,
            Material.COMMAND_BLOCK, CommandMinecart.class,
            Material.CHAIN_COMMAND_BLOCK, CommandMinecart.class,
            Material.REPEATING_COMMAND_BLOCK, CommandMinecart.class
    );

    private static final Map<EntityType, Material> BLOCK_FOR_MINECART = Map.of(
            EntityType.CHEST_MINECART, Material.CHEST,
            EntityType.HOPPER_MINECART, Material.HOPPER,
            EntityType.FURNACE_MINECART, Material.FURNACE,
            EntityType.TNT_MINECART, Material.TNT,
            EntityType.COMMAND_BLOCK_MINECART, Material.COMMAND_BLOCK
    );

    private final PluginConfig config;
    private final Logger logger;

    public VanillaMinecartCart(PluginConfig config, Logger logger) {
        this.config = config;
        this.logger = logger;
    }

    @Override
    public NamespacedKey id() {
        return ID;
    }

    @Override
    public Set<Material> blocks() {
        return MINECART_FOR_BLOCK.keySet();
    }

    /** 原版矿车自己会画出它的方块。 */
    @Override
    public @Nullable BlockData displayBlock(ItemStack blockItem) {
        return null;
    }

    @Override
    public @Nullable ItemStack nativeBlock(Minecart minecart) {
        Material block = BLOCK_FOR_MINECART.get(minecart.getType());
        return block == null ? null : new ItemStack(block);
    }

    @Override
    public void onPlaced(ManagedCart cart, Player player) {
        ItemStack block = cart.blockItem();
        Minecart minecart = cart.convertTo(MINECART_FOR_BLOCK.get(block.getType()));

        // 箱子、漏斗里装的东西搬进矿车；装不下的（以及熔炉里的东西，熔炉矿车没有库存）掉在原地。
        // 先把方块物品的内容移出并落盘，再逐件处理超额掉落：dropItem 会同步触发 ItemSpawnEvent，
        // 若外部监听器移除矿车或中途抛异常，销毁/回滚路径不会把已掉在地上的物品再复制一份。
        ItemStack[] contents = BlockItems.contents(block);
        Inventory inventory = minecart instanceof InventoryHolder holder ? holder.getInventory() : null;
        if (minecart instanceof CommandMinecart commandMinecart) {
            commandMinecart.setCommand(BlockItems.command(block));
        }
        ItemStack[] remaining = contents.clone();
        for (int slot = 0; slot < remaining.length; slot++) {
            ItemStack content = remaining[slot];
            if (content == null || content.isEmpty()) {
                continue;
            }
            if (inventory != null && slot < inventory.getSize()) {
                inventory.setItem(slot, content);
                remaining[slot] = null;
            }
        }
        cart.setBlockItem(BlockItems.withContents(block, remaining));
        boolean anyKept = false;
        for (int slot = 0; slot < remaining.length; slot++) {
            ItemStack content = remaining[slot];
            if (content == null || content.isEmpty()) {
                continue;
            }
            remaining[slot] = null;
            cart.setBlockItem(BlockItems.withContents(block, remaining));
            boolean dropped;
            try {
                dropped = cart.dropItem(content);
            } catch (RuntimeException e) {
                remaining[slot] = content;
                if (cart.minecart().isValid()) {
                    cart.setBlockItem(BlockItems.withContents(block, remaining));
                }
                throw e;
            }
            if (!dropped) {
                remaining[slot] = content;
                anyKept = true;
                if (cart.minecart().isValid()) {
                    cart.setBlockItem(BlockItems.withContents(block, remaining));
                }
            }
            if (!cart.minecart().isValid()) {
                return;
            }
        }
        // 方块物品留作取下时的模板（保留自定义名等）；已装进矿车的内容由原版矿车保管、不再重复保存，
        // 只有没能掉出去的那几件继续留在里面
        cart.setBlockItem(BlockItems.withContents(block, anyKept ? remaining : new ItemStack[0]));
    }

    @Override
    public boolean canTakeOff(ManagedCart cart, Player player) {
        return config.vanillaCartPickupAllowed();
    }

    @Override
    public @Nullable ItemStack takeOff(ManagedCart cart) {
        ItemStack block = withCartState(cart);
        if (block == null) {
            return null;
        }
        // 先换实体，成功之后再落盘：换实体要过别的插件的生成与挂载事件，随时可能被取消。
        // 那时旧车必须原样留着——如果先把库存搬进方块物品、清空实体，再把方块物品写进 PDC，
        // 换实体一失败就会出现「库存已空、内容只在 PDC 里」的半成品；这种车再被摧毁时
        // onDestroyed 会按「原版会掉」直接返回，PDC 里的内容就跟着实体一起没了。
        Inventory oldInventory = cart.minecart() instanceof InventoryHolder holder ? holder.getInventory() : null;
        if (!(cart.minecart() instanceof RideableMinecart)) {
            cart.convertTo(RideableMinecart.class);
        }
        // 换实体成功后才清旧库存：换实体时互换的实体已经不在了，但库存对象还在，
        // 不清空的话原版移除实体时会把内容再撒一份，和方块物品里的那份重复（复制）。
        // 放在失败点之后清，转换被取消时库存仍原样留在旧车里。
        if (oldInventory != null) {
            oldInventory.clear();
        }
        // 内容这时只在这份方块物品里，必须写进（换过实体后就是新实体的）PDC
        cart.setBlockItem(block);
        return block;
    }

    @Override
    public void onDestroyed(ManagedCart cart, EntityRemoveEvent.Cause cause) {
        Minecart minecart = cart.minecart();
        if (cause == EntityRemoveEvent.Cause.EXPLODE) {
            return; // TNT 矿车爆炸了：TNT 已经用掉
        }
        if (cause == EntityRemoveEvent.Cause.DEATH && BLOCK_FOR_MINECART.containsKey(minecart.getType())
                && Boolean.TRUE.equals(minecart.getWorld().getGameRuleValue(GameRule.DO_ENTITY_DROPS))) {
            return; // 原版会掉落“箱子矿车”这类物品，方块已经包含在里面
        }
        // 其余移除方式原版不掉矿车物品，把方块补掉出来。容器内容像破坏箱子一样撒在地上
        // （原版移除容器矿车时通常已经撒过，这里只处理剩下的）。此时矿车正在消失，掉落再被取消就
        // 没有地方收留了，只能留下日志说明丢了什么
        if (minecart instanceof InventoryHolder holder) {
            for (ItemStack content : BlockItems.nonEmpty(holder.getInventory().getContents())) {
                if (!cart.dropItem(content)) {
                    logger.warning("矿车 " + minecart.getUniqueId() + " 被摧毁时内容物掉落被取消，"
                            + content.getType() + " x" + content.getAmount() + " 已丢失");
                }
            }
            holder.getInventory().clear();
        }
        ItemStack block = withCartState(cart);
        if (block != null && !cart.dropItem(block)) {
            logger.warning("矿车 " + minecart.getUniqueId() + " 被摧毁时方块掉落被取消，"
                    + block.getType() + " x" + block.getAmount() + " 已丢失");
        }
    }

    /** 方块物品加上矿车当前的状态：箱子/漏斗矿车的内容、命令矿车的命令。 */
    private @Nullable ItemStack withCartState(ManagedCart cart) {
        ItemStack block = cart.blockItem();
        if (block == null) {
            return null;
        }
        Minecart minecart = cart.minecart();
        if (minecart instanceof InventoryHolder holder) {
            block = BlockItems.withContents(block,
                    mergeContents(BlockItems.contents(block), holder.getInventory().getContents()));
        }
        if (minecart instanceof CommandMinecart command) {
            block = BlockItems.withCommand(block, command.getCommand());
        }
        return block;
    }

    /**
     * 合并方块物品里留下的内容与矿车库存：矿车占自己的槽位，矿车之外（当初装不下而留下的）
     * 保持原样，这样放置时没能掉出去的东西不会在取下时被库存覆盖掉。
     *
     * <p>同一个槽位两边都有东西时以矿车里的为准——内置的原版矿车不可能出现这种情况（方块物品
     * 与实体库存同尺寸、同槽位），这是给自定义类型留的余地，所以只记一条日志，不做腾挪。</p>
     */
    private ItemStack[] mergeContents(ItemStack[] kept, ItemStack[] live) {
        int size = Math.max(kept.length, live.length);
        ItemStack[] merged = new ItemStack[size];
        for (int slot = 0; slot < size; slot++) {
            ItemStack fromCart = slot < live.length ? live[slot] : null;
            ItemStack fromBlock = slot < kept.length ? kept[slot] : null;
            boolean cartHas = fromCart != null && !fromCart.isEmpty();
            merged[slot] = cartHas ? fromCart : fromBlock;
            if (cartHas && fromBlock != null && !fromBlock.isEmpty() && !fromBlock.isSimilar(fromCart)) {
                logger.warning("原版矿车取下时槽位 " + slot + " 两边都有东西，以矿车里的为准："
                        + fromBlock.getType() + " ×" + fromBlock.getAmount());
            }
        }
        return merged;
    }
}
