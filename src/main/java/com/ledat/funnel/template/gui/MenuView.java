package com.ledat.funnel.template.gui;

import java.util.Map;

/**
 * Một màn hình có thể dựng lại: id + trang + context bất biến.
 * Navigation stack lưu MenuView, không lưu Inventory hay ItemStack.
 */
public record MenuView(String menuId, int page, Map<String, Object> context) {
    public MenuView {
        if (menuId == null || menuId.isBlank()) {
            throw new IllegalArgumentException("menuId is required");
        }
        page = Math.max(0, page);
        context = context == null ? Map.of() : Map.copyOf(context);
    }

    public static MenuView of(String menuId) {
        return new MenuView(menuId, 0, Map.of());
    }

    public static MenuView of(String menuId, Map<String, Object> context) {
        return new MenuView(menuId, 0, context);
    }

    public MenuView withPage(int newPage) {
        return new MenuView(menuId, newPage, context);
    }

    public <T> T get(String key, Class<T> type, T fallback) {
        Object value = context.get(key);
        return type.isInstance(value) ? type.cast(value) : fallback;
    }
}
