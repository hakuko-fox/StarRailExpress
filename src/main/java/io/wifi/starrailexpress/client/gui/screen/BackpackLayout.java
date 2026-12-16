package io.wifi.starrailexpress.client.gui.screen;

/** 行、点击区域和取消按钮使用同一套界面坐标。 */
record BackpackLayout(int x, int y, int width, int height, int rowHeight, int gap) {
    static final int PAD = 8;
    static final int HEADER_H = 34;
    static final int CANCEL_W = 76;
    private static final int FOOTER_H = 25;

    static BackpackLayout forScreen(int screenWidth, int screenHeight, int rows) {
        int width = Math.min(screenWidth - 8, Math.clamp((int) (screenWidth * .55f), 300, 360));
        int fixed = PAD * 2 + HEADER_H + FOOTER_H;
        boolean compact = screenHeight < fixed + 33 * rows + 5 * (rows - 1) + 4;
        int rowHeight = compact ? 25 : 33;
        int gap = compact ? 2 : 5;
        int height = fixed + rowHeight * rows + gap * (rows - 1);
        return new BackpackLayout((screenWidth - width) / 2, (screenHeight - height) / 2,
                width, height, rowHeight, gap);
    }

    int rowY(int index) {
        return y + PAD + HEADER_H + index * (rowHeight + gap);
    }

    int cancelX() {
        return x + width - PAD - CANCEL_W;
    }

    int cancelY() {
        return y + height - PAD - 20;
    }
}
