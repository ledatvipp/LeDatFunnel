package com.ledat.funnel.template.text;

/**
 * Design tokens màu của LeDat suite (nguồn: references/messages-style.md §1).
 *
 * <p>Ưu tiên viết màu trực tiếp trong file language. Class này dành cho code cần dựng
 * Component động (hologram, bossbar, item tạm) mà vẫn dùng đúng token.</p>
 */
public final class Palette {
    // Token chung
    public static final String TEXT = "<#BFC7D5>";
    public static final String VALUE = "<white>";
    public static final String SUCCESS = "<#55D68A>";
    public static final String ERROR = "<#FF5A6E>";
    public static final String WARNING = "<#FFA94D>";
    public static final String PLAYER = "<#57C7FF>";
    public static final String TIME = "<#5899EE>";
    public static final String HINT = "<#A8D8EA>";
    public static final String MUTED = "<dark_gray>";
    public static final String DEDUCT = "<#F63E55>";

    // Currency
    public static final String MONEY = "<#55D68A>";
    public static final String POINTS = "<#00A6B8>";
    public static final String EXP = "<#FFD700>";
    public static final String LEVEL = "<#B69AFF>";

    // Theme Tu Tiên
    public static final String LORE_ANCIENT = "<#97A6B2>";
    public static final String QI = "<#78C9A1>";
    public static final String TREASURE = "<#D9B96E>";
    public static final String REALM = "<#B69AFF>";

    // Giá trị ARGB/RGB cho glow, nền TextDisplay, particle dust
    public static final int RGB_SUCCESS = 0x55D68A;
    public static final int RGB_ERROR = 0xFF5A6E;
    public static final int RGB_WARNING = 0xFFA94D;
    public static final int RGB_HINT = 0xA8D8EA;
    public static final int RGB_EXP = 0xFFD700;
    public static final int RGB_REALM = 0xB69AFF;
    public static final int RGB_TREASURE = 0xD9B96E;

    private Palette() {
    }
}
