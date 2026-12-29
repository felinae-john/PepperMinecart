package ltd.pepper.pepperminecart.protection;

import java.util.Optional;
import ltd.pepper.pepperminecart.api.event.CartBlockPlaceEvent;
import ltd.pepper.pepperminecart.api.event.CartBlockTakeOffEvent;
import ltd.pepper.pepperminecart.cart.CartData;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 伪事件后端：模拟原版方块事件，兼容只认 BlockPlaceEvent/BlockBreakEvent 的保护插件（1.0 版本的唯一保护手段）。
 *
 * <p>每个动作依次发两个事件，任一被取消即拒绝：</p>
 * <ol>
 *   <li>矿车语义事件 {@link CartBlockPlaceEvent}/{@link CartBlockTakeOffEvent}——保护插件按
 *       「往矿车上放/取方块」精确判定（携带矿车实体与方块材质）；</li>
 *   <li>兼容旧插件的原版方块事件模拟 {@link BlockPlaceEvent}/{@link BlockBreakEvent}——
 *       以矿车所在方块（通常为脚下铁轨）作为代理方块。</li>
 * </ol>
 *
 * <p><b>拿不到位置即拒绝</b>（与历史实现一致）：宁可拦下合法操作，也不静默绕过领地保护。</p>
 *
 * <p>矿车交互直接传入被点击的实体和方块材质。仅兼容旧的坐标调用时才就近查找矿车。</p>
 *
 * <p>{@link #blockUseFlag} 返回空、{@link #environmentDenied} 返回 false：伪事件策略天然
 * 无法覆盖「无对应方块事件的界面动作 / 无玩家来源的环境行为」，这两类由 Claim 后端负责。</p>
 */
public final class BukkitEventProtection implements ClaimProtection {

    /** 就近查找矿车的半径（格）：矿车 getLocation 为其中心，单辆车必命中。 */
    private static final double CART_LOOKUP_RADIUS = 0.5;

    @Override
    public boolean denied(Player player, Location location, String flagId) {
        return denied(player, location, flagId, null, Material.AIR);
    }

    @Override
    public boolean denied(Player player, Location location, String flagId, @Nullable Minecart cart, Material material) {
        if (player == null || location == null || location.getWorld() == null) {
            return true; // 等价历史实现：没有可信位置/发起者时按拒绝处理（fail-safe）
        }
        if (FLAG_PLACE.equals(flagId)) {
            return !checkPlace(player, location, cart == null ? cartAt(location) : cart, material);
        }
        if (FLAG_DESTROY.equals(flagId)) {
            if (cart == null) {
                cart = cartAt(location);
                material = originalMaterialOf(cart);
            }
            return !checkTakeOff(player, location, cart, material);
        }
        return false; // 本策略只覆盖放置/取下
    }

    @Override
    public Optional<String> blockUseFlag(Material material) {
        return Optional.empty();
    }

    @Override
    public boolean environmentDenied(Location location, String flagId) {
        return false;
    }

    /** 放置：语义事件 + 原版方块事件模拟；返回 false = 被保护插件拒绝。 */
    private boolean checkPlace(Player player, Location location, @Nullable Minecart cart, Material material) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        ItemStack item = material != null && !material.isAir() && hand.getType() != material
                ? new ItemStack(material)
                : hand.asOne();
        Material eventMaterial = material != null && !material.isAir() ? material : item.getType();
        if (cart != null) {
            CartBlockPlaceEvent cartEvent = new CartBlockPlaceEvent(player, cart, eventMaterial);
            player.getServer().getPluginManager().callEvent(cartEvent);
            if (cartEvent.isCancelled()) {
                return false;
            }
        }
        Block block = location.getBlock();
        Block against = block.getRelative(BlockFace.DOWN);
        BlockPlaceEvent event = new BlockPlaceEvent(block, block.getState(), against, item, player, true,
                EquipmentSlot.HAND);
        player.getServer().getPluginManager().callEvent(event);
        return !event.isCancelled() && event.canBuild();
    }

    /** 取下：语义事件 + 原版方块事件模拟；返回 false = 被保护插件拒绝。 */
    private boolean checkTakeOff(Player player, Location location, @Nullable Minecart cart, Material material) {
        if (cart != null) {
            CartBlockTakeOffEvent cartEvent = new CartBlockTakeOffEvent(player, cart, material);
            player.getServer().getPluginManager().callEvent(cartEvent);
            if (cartEvent.isCancelled()) {
                return false;
            }
        }
        Block block = location.getBlock();
        BlockBreakEvent event = new BlockBreakEvent(block, player);
        player.getServer().getPluginManager().callEvent(event);
        return !event.isCancelled();
    }

    /** 矿车上的方块：保存的方块物品优先；没有（例如原版箱子矿车）时取矿车显示的方块。 */
    private static Material originalMaterialOf(@Nullable Minecart cart) {
        if (cart == null) {
            return Material.AIR;
        }
        try {
            ItemStack stored = CartData.blockItem(cart);
            if (stored != null) {
                return stored.getType();
            }
        } catch (RuntimeException ignored) {
            // 数据损坏时按显示的方块判定
        }
        BlockData display = cart.getDisplayBlockData();
        return display == null ? Material.AIR : display.getMaterial();
    }

    private static @Nullable Minecart cartAt(Location location) {
        for (Entity entity : location.getWorld().getNearbyEntities(
                location, CART_LOOKUP_RADIUS, CART_LOOKUP_RADIUS, CART_LOOKUP_RADIUS)) {
            if (entity instanceof Minecart cart) {
                return cart;
            }
        }
        return null;
    }
}
