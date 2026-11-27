package com.freelancehub.documents.internal;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.oned.Code128Writer;
import java.awt.image.BufferedImage;
import java.util.Map;

/**
 * Code 128 réel du code d'authenticité (bwip-js côté Next.js : module de 2 px, 10 mm de haut à 72 dpi, sans
 * texte). Image noir et blanc sans marge, ajustée ensuite dans la zone du pied de page.
 */
final class Barcode {

    static final int MODULE = 2;
    static final int HEIGHT = 57; // 10 mm × 72 / 25,4 × 2

    private Barcode() {}

    static BufferedImage code128(String text) {
        BitMatrix bits = new Code128Writer().encode(text, BarcodeFormat.CODE_128, 0, 0, Map.of(EncodeHintType.MARGIN, 0));
        BufferedImage img = new BufferedImage(bits.getWidth() * MODULE, HEIGHT, BufferedImage.TYPE_BYTE_BINARY);
        for (int x = 0; x < bits.getWidth(); x++) {
            int rgb = bits.get(x, 0) ? 0x000000 : 0xFFFFFF;
            for (int dx = 0; dx < MODULE; dx++)
                for (int y = 0; y < HEIGHT; y++) img.setRGB(x * MODULE + dx, y, rgb);
        }
        return img;
    }
}
