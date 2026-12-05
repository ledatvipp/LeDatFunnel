package com.ledat.funnel.template.gui;

/**
 * Vị trí slot chuẩn toàn suite (references/gui-design.md §3) — dùng thay vì tự đặt số slot.
 */
public final class MenuLayouts {
    private MenuLayouts() {
    }

    /**
     * Slot các nút danh mục của HUB 27 slot (hàng giữa, đối xứng, chừa khoảng thở).
     * <pre>
     * 1: ....A....   2: ..A...B..   3: ..A.B.C..   4: .A.B.C.D.
     * 5: .AB.C.DE.   6: .ABC.DEF.   7: .ABCDEFG.
     * </pre>
     * Hơn 7 danh mục → gom bớt hoặc dùng lưới ({@link #grid}).
     */
    public static int[] hubSlots(int count) {
        return switch (count) {
            case 1 -> new int[]{13};
            case 2 -> new int[]{11, 15};
            case 3 -> new int[]{11, 13, 15};
            case 4 -> new int[]{10, 12, 14, 16};
            case 5 -> new int[]{10, 11, 13, 15, 16};
            case 6 -> new int[]{10, 11, 12, 14, 15, 16};
            case 7 -> new int[]{10, 11, 12, 13, 14, 15, 16};
            default -> throw new IllegalArgumentException("HUB chỉ 1–7 nút, nhận " + count);
        };
    }

    /** Lưới nội dung: số hàng nội dung (1–4), số hàng GUI, các slot nội dung (cột 1–7, có viền trống). */
    public record Grid(int contentRows, int guiRows, int[] contentSlots) {
        public int size() {
            return guiRows * 9;
        }

        public int pageSize() {
            return contentSlots.length;
        }
    }

    /**
     * Lưới co giãn theo số item: hàng 0 để header/thông tin, các hàng nội dung 7 slot, hàng cuối là nav bar.
     * ≤ 7 item → GUI 3 hàng; ... ; &gt; 28 item → 4 hàng nội dung (GUI 6 hàng) + phân trang.
     */
    public static Grid grid(int itemCount) {
        int contentRows = Math.max(1, Math.min(4, (itemCount + 6) / 7));
        int guiRows = contentRows + 2;
        int[] slots = new int[contentRows * 7];
        for (int row = 0; row < contentRows; row++) {
            for (int column = 0; column < 7; column++) {
                slots[row * 7 + column] = (row + 1) * 9 + column + 1;
            }
        }
        return new Grid(contentRows, guiRows, slots);
    }
}
