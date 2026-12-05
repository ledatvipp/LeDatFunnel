package com.ledat.funnel.template.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;

import java.util.List;
import java.util.Map;

/**
 * Dựng ItemStack cho GUI từ language file, đúng Lore Style và không italic.
 *
 * <p>Key quy ước: {@code <base>.name} và {@code <base>.lore} (list). Ví dụ
 * {@code gui.daily.claim.name}, {@code gui.daily.claim.lore}.</p>
 */
public final class MenuItems {
    private final LeDatPlatformApi platform;
    private final Plugin plugin;

    public MenuItems(LeDatPlatformApi platform, Plugin plugin) {
        this.platform = platform;
        this.plugin = plugin;
    }

    /** Item từ {@code <base>.name} + {@code <base>.lore}. */
    public ItemStack fromLang(Material material, String locale, String base, Map<String, String> placeholders) {
        Component name = platform.languages().component(plugin, locale, base + ".name", placeholders);
        List<Component> lore = platform.languages().componentList(plugin, locale, base + ".lore", List.of(), placeholders);
        return of(material, name, lore, false);
    }

    /**
     * Item từ chuỗi MiniMessage do <b>admin</b> viết trong config (tên warp, tên danh mục…).
     * Chỉ dùng cho nội dung admin kiểm soát — <b>không bao giờ</b> cho text người chơi nhập.
     * Config một ngôn ngữ; muốn đa ngôn ngữ thì cho config dạng map {@code name: {vi_VN: ..., en_US: ...}}
     * và chọn theo locale trước khi gọi.
     */
    public ItemStack fromConfig(Material material, String adminName, List<String> adminLore) {
        net.kyori.adventure.text.minimessage.MiniMessage mini = net.kyori.adventure.text.minimessage.MiniMessage.miniMessage();
        Component name = mini.deserialize(adminName == null ? "" : adminName);
        List<Component> lore = adminLore == null ? List.of() : adminLore.stream().map(mini::deserialize).toList();
        return of(material, name, lore, false);
    }

    /** Như {@link #fromLang} nhưng có enchant glint — chỉ dùng cho hành động chính của màn hình. */
    public ItemStack primary(Material material, String locale, String base, Map<String, String> placeholders) {
        ItemStack item = fromLang(material, locale, base, placeholders);
        item.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        return item;
    }

    /** Dựng item từ Component đã render; tự tắt italic và ẩn tooltip phụ. */
    public ItemStack of(Material material, Component name, List<Component> lore, boolean glow) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(noItalic(name));
            meta.lore(lore.stream().map(MenuItems::noItalic).toList());
            // Từ 1.20.5 HIDE_ATTRIBUTES không ẩn thuộc tính MẶC ĐỊNH của item (kiếm, rìu, giáp…) nếu item
            // chưa có modifier → đặt modifier rỗng trước để icon không hiện "+7 Attack Damage".
            meta.setAttributeModifiers(com.google.common.collect.ImmutableMultimap.of());
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP, ItemFlag.HIDE_ENCHANTS);
            if (glow) {
                meta.setEnchantmentGlintOverride(true);
            }
        });
        return platform.guis().item(item);
    }

    /** Thay icon bằng head (giữ name/lore). Head async: hiển thị item gốc trước, đổi khi có. */
    public ItemStack withHead(ItemStack base, ItemStack head) {
        ItemStack result = head.clone();
        result.editMeta(meta -> {
            meta.displayName(base.getItemMeta().displayName());
            meta.lore(base.getItemMeta().lore());
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        });
        return platform.guis().item(result);
    }

    private static Component noItalic(Component component) {
        return component == null ? Component.empty() : component.decoration(TextDecoration.ITALIC, false);
    }
}
