package gesync;

import java.awt.image.BufferedImage;

// Both the sidebar and the Hub listing use the same pixel artwork.
final class SyncIcon {
    private static final String[] ROWS = {
        "          t     ",
        "   ttttttttt    ",
        "  tbbbbbbbttt   ",
        " tb       tb    ",
        " t    ggggb     ",
        "     gyhhyg     ",
        "    gyhyyyyo    ",
        "    ghyyoyyo    ",
        "    gyyyoyyo    ",
        "    oyyyyygo    ",
        "     oggggo     ",
        "     toooo    b ",
        "    tt       tb ",
        "   ttttttttttb  ",
        "    bbbbbbbbb   ",
        "     b          "
    };

    static BufferedImage draw(int scale) {
        BufferedImage image = new BufferedImage(16 * scale, 16 * scale, BufferedImage.TYPE_INT_ARGB);
        int[] colors = {0, 0xff7ff4dc, 0xff25b69e, 0xffffad21, 0xffffd54a, 0xfffff5b0, 0xffc66a16};
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, colors[" tbgyho".indexOf(ROWS[y / scale].charAt(x / scale))]);
            }
        }
        return image;
    }
}
