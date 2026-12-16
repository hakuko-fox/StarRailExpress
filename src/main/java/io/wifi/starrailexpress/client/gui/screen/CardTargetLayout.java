package io.wifi.starrailexpress.client.gui.screen;

/** Shared geometry for rendering, paging and hit testing the role picker. */
record CardTargetLayout(int panelWidth, int panelHeight, int rows) {
    static final int COLUMNS = 2;
    static final int PAD = 8;
    static final int HEADER_H = 44;
    static final int ROW_H = 22;
    private static final int ROW_GAP = 4;

    static int widthFor(int width) {
        return Math.min(width - 8, Math.clamp((int) (width * 0.72F), 330, 520));
    }

    static CardTargetLayout fit(int width, int height, int footerHeight) {
        int fixed = PAD * 2 + HEADER_H + footerHeight - ROW_GAP;
        int rows = Math.clamp((height - 8 - fixed) / (ROW_H + ROW_GAP), 1, 8);
        return new CardTargetLayout(widthFor(width), fixed + rows * (ROW_H + ROW_GAP), rows);
    }

    int rowOffset(int row) {
        return PAD + HEADER_H + row * (ROW_H + ROW_GAP);
    }

    int pageSize() {
        return rows * COLUMNS;
    }

    int pageCount(int total) {
        return Math.max(1, Math.ceilDiv(total, pageSize()));
    }

    int index(int page, int slot) {
        return page * pageSize() + slot;
    }
}
