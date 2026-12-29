package ltd.pepper.pepperminecart;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Minecart;
import org.bukkit.event.entity.EntityRemoveEvent.Cause;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** 绑定在矿车上的界面：与原版矿车容器一样，矿车不在了、方块没了或人走远了就关闭。 */
class CartMenuTest extends CartTestSupport {

    private PlayerMock player;
    private Minecart cart;
    private Inventory menu;
    private final AtomicInteger closeCalls = new AtomicInteger();

    private void openMenuOnStoneCart() {
        player = newPlayer();
        cart = placeOnNewCart(player, Material.STONE);
        menu = server.createInventory(null, InventoryType.CHEST);
        assertNotNull(managed(cart).openInventory(player, menu, closeCalls::incrementAndGet));
    }

    private boolean menuOpen() {
        return player.getOpenInventory().getTopInventory() == menu;
    }

    @Test
    void menuStaysOpenWhileThePlayerIsNearby() {
        openMenuOnStoneCart();

        server.getScheduler().performTicks(5);

        assertTrue(menuOpen());
        assertEquals(0, closeCalls.get());
    }

    @Test
    void walkingAwayClosesTheMenu() {
        openMenuOnStoneCart();

        player.teleport(new Location(world, 30, 64, 0));
        server.getScheduler().performOneTick();

        assertNotSame(menu, player.getOpenInventory().getTopInventory());
        assertEquals(1, closeCalls.get(), "关闭回调恰好一次");
    }

    @Test
    void takingTheBlockOffClosesTheMenu() {
        openMenuOnStoneCart();
        PlayerMock other = newPlayer();

        sneakRightClick(other, cart);

        assertNotSame(menu, player.getOpenInventory().getTopInventory());
        assertEquals(1, closeCalls.get());
    }

    @Test
    void playerClosingMenuWhileCartIsRemovedDoesNotStartASecondClose() {
        openMenuOnStoneCart();
        AtomicInteger events = new AtomicInteger();
        listen(InventoryCloseEvent.class, event -> {
            if (event.getInventory() == menu && events.incrementAndGet() == 1) {
                cart.remove();
            }
        });

        player.closeInventory();

        assertEquals(1, events.get());
        assertEquals(1, closeCalls.get());
        assertEquals(1, droppedItems(Material.STONE).size());
    }

    @Test
    void removalFromInventoryCloseEventDoesNotCloseOrDropTwice() {
        openMenuOnStoneCart();
        PlayerMock other = newPlayer();
        AtomicInteger events = new AtomicInteger();
        listen(InventoryCloseEvent.class, event -> {
            if (event.getInventory() == menu && events.incrementAndGet() == 1) {
                cart.remove();
            }
        });

        sneakRightClick(other, cart);

        assertEquals(1, events.get());
        assertEquals(1, closeCalls.get());
        assertEquals(0, countInInventory(other, Material.STONE));
        assertEquals(1, droppedItems(Material.STONE).size());
    }

    @Test
    void removingCartOnCloseDoesNotAlsoGiveTheBlockToThePlayer() {
        player = newPlayer();
        cart = placeOnNewCart(player, Material.STONE);
        PlayerMock other = newPlayer();
        Inventory inventory = server.createInventory(null, InventoryType.CHEST);
        assertNotNull(managed(cart).openInventory(player, inventory, cart::remove));

        sneakRightClick(other, cart);

        assertFalse(cart.isValid());
        assertEquals(0, countInInventory(other, Material.STONE));
        assertEquals(1, droppedItems(Material.STONE).size());
    }

    @Test
    void passengerBoardingOnCloseStopsTakeOff() {
        api.registerCartType(MockBukkit.createMockPlugin("seats"), new TakeOffTest.SeatCart());
        player = newPlayer();
        cart = placeOnNewCart(player, Material.OAK_STAIRS);
        PlayerMock other = newPlayer();
        Inventory inventory = server.createInventory(null, InventoryType.CHEST);
        assertNotNull(managed(cart).openInventory(player, inventory, () -> cart.addPassenger(player)));

        sneakRightClick(other, cart);

        assertTrue(cart.getPassengers().contains(player));
        assertEquals(Material.OAK_STAIRS, managed(cart).blockType());
        assertEquals(0, countInInventory(other, Material.OAK_STAIRS));
        assertTrue(droppedItems(Material.OAK_STAIRS).isEmpty());
    }

    @Test
    void closingMayUpdateMetadataButCannotSubstituteAnotherBlock() {
        player = newPlayer();
        cart = placeOnNewCart(player, Material.STONE);
        PlayerMock other = newPlayer();
        Inventory inventory = server.createInventory(null, InventoryType.CHEST);
        assertNotNull(managed(cart).openInventory(player, inventory,
                () -> managed(cart).setBlockItem(new ItemStack(Material.DIRT))));

        sneakRightClick(other, cart);

        assertEquals(Material.DIRT, managed(cart).blockType());
        assertEquals(0, countInInventory(other, Material.DIRT));
        ItemStack renamed = new ItemStack(Material.DIRT);
        renamed.editMeta(meta -> meta.customName(Component.text("写回")));
        assertNotNull(managed(cart).openInventory(player, inventory, () -> managed(cart).setBlockItem(renamed)));
        sneakRightClick(other, cart);
        assertEquals(renamed, findInInventory(other, Material.DIRT));
    }

    @Test
    void destroyingTheCartClosesTheMenuBeforeTheBlockDrops() {
        openMenuOnStoneCart();

        removeCart(cart, Cause.DEATH);

        assertNotSame(menu, player.getOpenInventory().getTopInventory());
        assertEquals(1, closeCalls.get());
    }

    @Test
    void openingAnotherCartMenuRunsPreviousCloseCallbackOnce() {
        openMenuOnStoneCart();
        Minecart second = world.spawn(cartLocation().add(1, 0, 0), org.bukkit.entity.minecart.RideableMinecart.class);
        player.getInventory().setItemInMainHand(new ItemStack(Material.DIRT));
        sneakRightClick(player, second);
        Inventory secondMenu = server.createInventory(null, InventoryType.CHEST);
        AtomicInteger secondCloses = new AtomicInteger();

        assertNotNull(managed(second).openInventory(player, secondMenu, secondCloses::incrementAndGet));

        assertEquals(1, closeCalls.get(), "第一个界面的关闭回调恰好执行一次");
        assertEquals(0, secondCloses.get());
        player.closeInventory();
        assertEquals(1, closeCalls.get());
        assertEquals(1, secondCloses.get());
    }

    @Test
    void closingTheMenuNormallyRunsTheCallbackOnce() {
        openMenuOnStoneCart();

        player.closeInventory();
        server.getScheduler().performOneTick();

        assertEquals(1, closeCalls.get());
    }

    @Test
    void disablingThePluginClosesAndSavesEveryMenu() {
        openMenuOnStoneCart();

        server.getPluginManager().disablePlugin(plugin);

        assertEquals(1, closeCalls.get());
    }

    @Test
    void throwingCloseCallbackDoesNotSkipOtherMenusOnDisable() {
        player = newPlayer();
        cart = placeOnNewCart(player, Material.STONE);
        Inventory badMenu = server.createInventory(null, InventoryType.CHEST);
        assertNotNull(managed(cart).openInventory(player, badMenu, () -> {
            throw new IllegalStateException("close boom");
        }));

        PlayerMock other = newPlayer();
        Minecart otherCart = world.spawn(cartLocation().add(1, 0, 0), org.bukkit.entity.minecart.RideableMinecart.class);
        other.getInventory().setItemInMainHand(new ItemStack(Material.DIRT));
        sneakRightClick(other, otherCart);
        Inventory goodMenu = server.createInventory(null, InventoryType.CHEST);
        AtomicInteger goodCloses = new AtomicInteger();
        assertNotNull(managed(otherCart).openInventory(other, goodMenu, goodCloses::incrementAndGet));

        server.getPluginManager().disablePlugin(plugin);

        assertEquals(1, goodCloses.get(), "一个界面回调抛异常不得阻止其余界面关闭写回");
    }

    @Test
    void removingCartDuringInventoryOpenEventClosesAndDoesNotRegisterMenu() {
        player = newPlayer();
        cart = placeOnNewCart(player, Material.STONE);
        menu = server.createInventory(null, InventoryType.CHEST);
        listen(org.bukkit.event.inventory.InventoryOpenEvent.class, event -> {
            if (event.getInventory() == menu) {
                cart.remove();
            }
        });

        assertEquals(null, managed(cart).openInventory(player, menu, closeCalls::incrementAndGet));
        assertNotSame(menu, player.getOpenInventory().getTopInventory());
        assertEquals(0, closeCalls.get());
    }

    @Test
    void containerCartsOpenTheirInventoryOnRightClick() {
        player = newPlayer();
        Minecart barrel = placeOnNewCart(player, Material.BARREL);
        PlayerMock other = newPlayer();

        assertTrue(rightClick(player, barrel).isCancelled());
        rightClick(other, barrel);

        assertEquals(InventoryType.BARREL, player.getOpenInventory().getTopInventory().getType());
        assertSame(player.getOpenInventory().getTopInventory(), other.getOpenInventory().getTopInventory());
    }

    @Test
    void forbiddenContainerPolicyKeepsTheBarrelOnTheCart() {
        setConfig("container-pickup-policy", "FORBIDDEN");
        player = newPlayer();
        Minecart barrel = placeOnNewCart(player, Material.BARREL);

        sneakRightClick(player, barrel);

        assertEquals(Material.BARREL, managed(barrel).blockType());
        assertEquals(0, countInInventory(player, Material.BARREL));
        assertEquals("容器类方块取下已在配置中禁止", player.nextMessage());
    }
}
