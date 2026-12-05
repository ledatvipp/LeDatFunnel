package com.ledat.funnel.template.gui;

import com.ledat.funnel.template.sound.SoundPalette;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;
import vn.ledat.platform.api.gui.GuiService;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Navigation stack cho Inventory GUI (platform không có sẵn Back/menu con).
 *
 * <pre>
 * HUB → LIST → DETAIL   open()  = đi sâu (push)
 *                       page()  = đổi trang tầng hiện tại
 *                       back()  = về tầng cha, giữ page cũ
 * </pre>
 *
 * <p>Thanh điều hướng chuẩn toàn suite (hàng cuối): C0 Back · C3 Prev · C4 Close · C5 Next ·
 * C8 Help. Gọi {@link #navBar} trong mỗi Screen để có cùng vị trí ở mọi GUI.</p>
 *
 * <p>Tất cả method gọi trên thread của player (callback click của platform đã ở đó).</p>
 *
 * <p>Phụ thuộc: {@code sound/SoundPalette} (copy cùng) và key language {@code gui.nav.{back,prev,next,close,help}.{name,lore}}
 * (mẫu trong examples/daily-reward). Constructor tự đăng ký listener PlayerQuitEvent để dọn stack.
 * Screen nên kẹp {@code view.page()} theo tổng trang thật trước khi gọi {@code page(...)} của builder.</p>
 */
public final class MenuNavigator implements Listener {

    /** Một màn hình: dựng PlatformGui từ (player, view). Không giữ state ngoài view. */
    @FunctionalInterface
    public interface Screen {
        GuiService.PlatformGui build(Player player, MenuView view, MenuNavigator nav);
    }

    public static final int COL_BACK = 0;
    public static final int COL_PREV = 3;
    public static final int COL_CLOSE = 4;
    public static final int COL_NEXT = 5;
    public static final int COL_FILTER = 7;
    public static final int COL_HELP = 8;

    private final LeDatPlatformApi platform;
    private final Plugin plugin;
    private final MenuItems items;
    private final Map<String, Screen> screens = new HashMap<>();
    private final Map<UUID, Deque<MenuView>> stacks = new ConcurrentHashMap<>();

    public MenuNavigator(LeDatPlatformApi platform, Plugin plugin) {
        this.platform = platform;
        this.plugin = plugin;
        this.items = new MenuItems(platform, plugin);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    public MenuNavigator register(String menuId, Screen screen) {
        screens.put(menuId, screen);
        return this;
    }

    public MenuItems items() {
        return items;
    }

    /** Mở màn hình gốc (xóa stack cũ) — dùng từ command. */
    public void openRoot(Player player, MenuView view) {
        Deque<MenuView> stack = new ArrayDeque<>();
        stack.push(view);
        stacks.put(player.getUniqueId(), stack);
        SoundPalette.OPEN.play(platform, plugin, player);
        render(player, view);
    }

    /** Đi sâu một tầng. */
    public void open(Player player, MenuView view) {
        stacks.computeIfAbsent(player.getUniqueId(), id -> new ArrayDeque<>()).push(view);
        SoundPalette.OPEN.play(platform, plugin, player);
        render(player, view);
    }

    /** Dựng lại tầng hiện tại (sau khi state đổi, ví dụ vừa nhận thưởng). */
    public void refresh(Player player) {
        MenuView top = current(player);
        if (top != null) {
            render(player, top);
        }
    }

    public void page(Player player, int newPage) {
        Deque<MenuView> stack = stacks.get(player.getUniqueId());
        if (stack == null || stack.isEmpty()) {
            return;
        }
        MenuView next = stack.pop().withPage(newPage);
        stack.push(next);
        SoundPalette.PAGE.play(platform, plugin, player);
        render(player, next);
    }

    public boolean back(Player player) {
        Deque<MenuView> stack = stacks.get(player.getUniqueId());
        if (stack == null || stack.size() < 2) {
            return false;
        }
        stack.pop();
        SoundPalette.BACK.play(platform, plugin, player);
        render(player, stack.peek());
        return true;
    }

    /** Đóng ở tick kế tiếp — không đóng inventory ngay trong InventoryClickEvent (gui-design §10). */
    public void close(Player player) {
        stacks.remove(player.getUniqueId());
        SoundPalette.CLICK.play(platform, plugin, player);
        platform.scheduler().scoped(plugin).runEntityLater(player, player::closeInventory, 1L);
    }

    /**
     * Map click trong vùng {@code paginated(items, contentSlots, ...)} về index của item trong list gốc.
     *
     * @return index ≥ 0, hoặc -1 nếu slot không thuộc vùng nội dung
     */
    public static int contentIndex(int[] contentSlots, int rawSlot, int page) {
        for (int i = 0; i < contentSlots.length; i++) {
            if (contentSlots[i] == rawSlot) {
                return page * contentSlots.length + i;
            }
        }
        return -1;
    }

    /** Số trang cho {@code itemCount} item trên {@code pageSize} slot (tối thiểu 1). */
    public static int totalPages(int itemCount, int pageSize) {
        return Math.max(1, (itemCount + pageSize - 1) / Math.max(1, pageSize));
    }

    public boolean hasParent(Player player) {
        Deque<MenuView> stack = stacks.get(player.getUniqueId());
        return stack != null && stack.size() > 1;
    }

    public MenuView current(Player player) {
        Deque<MenuView> stack = stacks.get(player.getUniqueId());
        return stack == null ? null : stack.peek();
    }

    /**
     * Thêm thanh điều hướng chuẩn vào hàng cuối.
     *
     * @param rows       số hàng của GUI (1–6)
     * @param totalPages tổng số trang (1 nếu không phân trang)
     * @param helpAction null nếu màn hình không có Help
     */
    public void navBar(GuiService.PlatformGui.Builder builder, Player player, MenuView view, int rows,
                       int totalPages, Runnable helpAction) {
        String locale = platform.languages().resolveLocale(player);
        int base = (rows - 1) * 9;
        int page = Math.min(view.page(), Math.max(0, totalPages - 1));   // dữ liệu ngắn đi sau reload → kẹp trang
        if (hasParent(player)) {
            builder.button(base + COL_BACK, items.fromLang(Material.ARROW, locale, "gui.nav.back", Map.of()),
                    click -> back(click.player()));
        }
        if (page > 0) {
            builder.button(base + COL_PREV, items.fromLang(Material.SPECTRAL_ARROW, locale, "gui.nav.prev",
                    Map.of("page", String.valueOf(page))), click -> page(click.player(), page - 1));
        }
        builder.button(base + COL_CLOSE, items.fromLang(Material.BARRIER, locale, "gui.nav.close", Map.of()),
                click -> close(click.player()));
        if (page + 1 < totalPages) {
            builder.button(base + COL_NEXT, items.fromLang(Material.SPECTRAL_ARROW, locale, "gui.nav.next",
                    Map.of("page", String.valueOf(page + 2))), click -> page(click.player(), page + 1));
        }
        if (helpAction != null) {
            builder.button(base + COL_HELP, items.fromLang(Material.BOOK, locale, "gui.nav.help", Map.of()),
                    click -> helpAction.run());
        }
    }

    /**
     * Mở ở tick kế tiếp: Javadoc InventoryClickEvent cấm openInventory/closeInventory ngay trong event
     * (platform guis().open chạy NGAY khi đang ở thread của player). Dựng GUI lúc mở để dùng state mới nhất;
     * bỏ qua nếu player đã rời menu này (stack đổi) trong lúc chờ.
     */
    private void render(Player player, MenuView view) {
        Screen screen = screens.get(view.menuId());
        if (screen == null) {
            plugin.getLogger().warning("Unknown menu: " + view.menuId());
            return;
        }
        platform.scheduler().scoped(plugin).runEntityLater(player, () -> {
            if (!player.isOnline() || current(player) != view) {
                return;
            }
            platform.guis().open(player, screen.build(player, view, this));
        }, 1L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        stacks.remove(event.getPlayer().getUniqueId());
    }

    /** Gọi trong onDisable. */
    public void shutdown() {
        stacks.clear();
    }
}
