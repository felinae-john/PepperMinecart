package ltd.pepper.pepperminecart;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import ltd.pepper.pepperminecart.api.CartType;
import ltd.pepper.pepperminecart.api.ManagedCart;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** 潜行右键载着方块的矿车取下方块。 */
class TakeOffTest extends CartTestSupport {

    @Test
    void inventoryModeHandsTheBlockBack() {
        PlayerMock player = newPlayer();
        Minecart cart = placeOnNewCart(player, new ItemStack(Material.GRINDSTONE, 3));

        assertTrue(sneakRightClick(player, cart).isCancelled());

        assertEquals(3, countInInventory(player, Material.GRINDSTONE));
        assertNull(api.getCart(cart), "取下后是普通矿车");
        assertFalse(showsBlock(cart), "显示恢复为原版的空矿车");
        assertTrue(droppedItems(Material.GRINDSTONE).isEmpty());
    }

    @Test
    void leftoversOfAFullInventoryLandAtThePlayersFeet() {
        PlayerMock player = newPlayer();
        Minecart cart = placeOnNewCart(player, Material.GRINDSTONE);
        for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(Material.DIRT, 64));
        }

        sneakRightClick(player, cart);

        assertEquals(1, droppedItems(Material.GRINDSTONE).size(), "与原版 /give 一致：背包放不下就掉在玩家脚下");
    }

    @Test
    void dropModeDropsTheBlockNextToTheCart() {
        setConfig("take-off-mode", "DROP");
        PlayerMock player = newPlayer();
        Minecart cart = placeOnNewCart(player, new ItemStack(Material.GRINDSTONE, 3));

        sneakRightClick(player, cart);

        assertEquals(2, countInInventory(player, Material.GRINDSTONE));
        assertEquals(1, droppedItems(Material.GRINDSTONE).size());
        assertNull(api.getCart(cart));
    }

    @Test
    void nestedClickDuringDeliveryCannotTakeTheSameBlockTwice() {
        setConfig("take-off-mode", "DROP");
        PlayerMock player = newPlayer();
        PlayerMock other = newPlayer();
        Minecart cart = placeOnNewCart(player, Material.STONE);
        AtomicBoolean nested = new AtomicBoolean();
        listen(ItemSpawnEvent.class, event -> {
            if (nested.compareAndSet(false, true)) {
                sneakRightClick(other, cart);
            }
        });

        sneakRightClick(player, cart);

        assertTrue(nested.get());
        assertEquals(1, droppedItems(Material.STONE).size());
        assertNull(api.getCart(cart));
    }

    @Test
    void removingTheCartDuringDeliveryDoesNotDuplicateTheDrop() {
        setConfig("take-off-mode", "DROP");
        PlayerMock player = newPlayer();
        Minecart cart = placeOnNewCart(player, Material.STONE);
        AtomicBoolean removed = new AtomicBoolean();
        listen(ItemSpawnEvent.class, event -> {
            if (removed.compareAndSet(false, true)) {
                cart.remove();
            }
        });

        sneakRightClick(player, cart);

        assertFalse(cart.isValid());
        assertEquals(1, droppedItems(Material.STONE).size());
    }

    @Test
    void cancelledDeliveryKeepsTheBlockOnTheCart() {
        setConfig("take-off-mode", "DROP");
        PlayerMock player = newPlayer();
        Minecart cart = placeOnNewCart(player, Material.GRINDSTONE);
        cancelItemSpawns();

        sneakRightClick(player, cart);

        assertEquals(Material.GRINDSTONE, managed(cart).blockType(), "交付被取消时方块必须留在矿车上，不能凭空消失");
        assertTrue(showsBlock(cart));
        assertTrue(droppedItems(Material.GRINDSTONE).isEmpty());
        assertEquals(0, countInInventory(player, Material.GRINDSTONE));
    }

    @Test
    void cancelledDeliveryFromAFullInventoryAlsoKeepsTheBlock() {
        PlayerMock player = newPlayer();
        Minecart cart = placeOnNewCart(player, Material.GRINDSTONE);
        for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(Material.DIRT, 64));
        }
        cancelItemSpawns();

        sneakRightClick(player, cart);

        assertEquals(Material.GRINDSTONE, managed(cart).blockType(), "背包满了、掉落又被取消时也不能把方块弄丢");
        assertEquals(0, countInInventory(player, Material.GRINDSTONE));
    }

    @Test
    void partialDeliveryKeepsOnlyTheUndeliveredPart() {
        api.registerCartType(MockBukkit.createMockPlugin("five-stone"), new FiveStoneCart());
        PlayerMock player = newPlayer();
        Minecart cart = placeOnNewCart(player, Material.OAK_FENCE);
        for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(Material.DIRT, 64));
        }
        player.getInventory().setItem(0, new ItemStack(Material.STONE, 62)); // 只剩 2 个石头的空间
        cancelItemSpawns();

        assertTrue(sneakRightClick(player, cart).isCancelled());

        assertEquals(64, countInInventory(player, Material.STONE), "装得下的 2 个进背包");
        assertEquals(Material.STONE, managed(cart).blockItem().getType(), "没交付出去的部分必须回到矿车上");
        assertEquals(3, managed(cart).blockItem().getAmount(), "回到矿车上的是未交付的那 3 个，不能多也不能少");
        assertTrue(droppedItems(Material.STONE).isEmpty(), "掉落被取消，地上不该有石头");

        player.getInventory().setItem(1, null);
        sneakRightClick(player, cart);
        assertEquals(67, countInInventory(player, Material.STONE), "重试只能补齐剩余的 3 个");
        assertNull(api.getCart(cart));
    }

    @Test
    void partialDeliveryOfNonBlockRewardCannotBeUsedAndRetriesCleanly() {
        AtomicInteger rewards = new AtomicInteger();
        api.registerCartType(MockBukkit.createMockPlugin("gem-reward"), new CartType() {
            @Override
            public NamespacedKey id() {
                return new NamespacedKey("gem", "reward");
            }

            @Override
            public Set<Material> blocks() {
                return Set.of(Material.DIAMOND_ORE);
            }

            @Override
            public boolean onUse(ManagedCart cart, org.bukkit.entity.Player player) {
                throw new AssertionError("待交付奖励状态不该再触发原类型的 onUse");
            }

            @Override
            public ItemStack takeOff(ManagedCart cart) {
                rewards.incrementAndGet();
                return new ItemStack(Material.DIAMOND, 2);
            }
        });
        PlayerMock player = newPlayer();
        Minecart cart = placeOnNewCart(player, Material.DIAMOND_ORE);
        setConfig("take-off-mode", "DROP");
        Runnable allowDrops = listen(ItemSpawnEvent.class, event -> event.setCancelled(true));

        sneakRightClick(player, cart);

        assertEquals(1, rewards.get());
        assertEquals(Material.DIAMOND, managed(cart).blockType());
        assertTrue(rightClick(player, cart).isCancelled(), "待交付状态下右键不打开界面也不坐车");

        allowDrops.run();
        setConfig("take-off-mode", "INVENTORY");
        sneakRightClick(player, cart);

        assertEquals(1, rewards.get(), "重试直接交付暂存奖励，不再二次调用 takeOff");
        assertEquals(2, countInInventory(player, Material.DIAMOND));
        assertNull(api.getCart(cart));
    }

    @Test
    void disabledModeKeepsTheBlockOnTheCart() {
        setConfig("take-off-mode", "DISABLED");
        PlayerMock player = newPlayer();
        Minecart cart = placeOnNewCart(player, new ItemStack(Material.GRINDSTONE, 3));

        sneakRightClick(player, cart);

        assertEquals(2, countInInventory(player, Material.GRINDSTONE));
        assertEquals(Material.GRINDSTONE, managed(cart).blockType());
        assertTrue(showsBlock(cart));
    }

    @Test
    void cartsWithPassengersCannotBeEmptied() {
        api.registerCartType(MockBukkit.createMockPlugin("seats"), new SeatCart());
        PlayerMock player = newPlayer();
        Minecart cart = placeOnNewCart(player, Material.OAK_STAIRS);
        PlayerMock rider = newPlayer();
        assertTrue(cart.addPassenger(rider), "前置：该类型允许乘坐");

        sneakRightClick(player, cart);

        assertEquals(Material.OAK_STAIRS, managed(cart).blockType());
        assertEquals(0, countInInventory(player, Material.OAK_STAIRS));
    }

    @Test
    void takingOffClearsTheTypesDataButKeepsOtherPluginsData() {
        api.registerCartType(MockBukkit.createMockPlugin("seats"), new SeatCart());
        PlayerMock player = newPlayer();
        Minecart cart = placeOnNewCart(player, Material.OAK_STAIRS);
        NamespacedKey typeData = new NamespacedKey("seats", "wear");
        NamespacedKey otherData = new NamespacedKey("someoneelse", "owner");
        cart.getPersistentDataContainer().set(typeData, PersistentDataType.INTEGER, 3);
        cart.getPersistentDataContainer().set(otherData, PersistentDataType.STRING, "Steve");

        sneakRightClick(player, cart);

        assertFalse(cart.getPersistentDataContainer().has(typeData), "类型命名空间下的数据随方块一起清除");
        assertTrue(cart.getPersistentDataContainer().has(otherData), "其他插件的数据不受影响");
    }

    @Test
    void cartsOfAnUninstalledTypeStillGiveTheirBlockBack() {
        api.registerCartType(MockBukkit.createMockPlugin("seats"), new SeatCart());
        PlayerMock player = newPlayer();
        Minecart cart = placeOnNewCart(player, Material.OAK_STAIRS);
        api.unregisterCartType(SeatCart.ID);

        assertTrue(sneakRightClick(player, cart).isCancelled());

        assertEquals(1, countInInventory(player, Material.OAK_STAIRS), "类型不在了，方块也不会丢");
        assertNull(api.getCart(cart));
    }

    @Test
    void sneakClickingAnEmptyCartWithEmptyHandsDoesNothing() {
        PlayerMock player = newPlayer();
        RideableMinecart cart = spawnCart();

        assertFalse(sneakRightClick(player, cart).isCancelled());
        assertNull(api.getCart(cart));
    }

    @Test
    void returnedItemKeepsItsName() {
        PlayerMock player = newPlayer();
        ItemStack named = new ItemStack(Material.STONE);
        named.editMeta(meta -> meta.customName(net.kyori.adventure.text.Component.text("基石")));
        Minecart cart = placeOnNewCart(player, named);

        sneakRightClick(player, cart);

        ItemStack returned = findInInventory(player, Material.STONE);
        assertNotNull(returned);
        assertEquals(net.kyori.adventure.text.Component.text("基石"), returned.getItemMeta().customName());
    }

    /** 测试用扩展类型：取下时返还一堆石头，而不是原来的方块物品。 */
    static final class FiveStoneCart implements CartType {
        static final NamespacedKey ID = new NamespacedKey("test", "five-stone");

        @Override
        public NamespacedKey id() {
            return ID;
        }

        @Override
        public Set<Material> blocks() {
            return Set.of(Material.OAK_FENCE);
        }

        @Override
        public ItemStack takeOff(ManagedCart cart) {
            return new ItemStack(Material.STONE, 5);
        }
    }

    /** 测试用扩展类型：可以坐人的楼梯矿车。 */
    static final class SeatCart implements CartType {
        static final NamespacedKey ID = new NamespacedKey("seats", "stairs");

        @Override
        public NamespacedKey id() {
            return ID;
        }

        @Override
        public Set<Material> blocks() {
            return Set.of(Material.OAK_STAIRS);
        }

        @Override
        public boolean allowsPassengers() {
            return true;
        }
    }
}
