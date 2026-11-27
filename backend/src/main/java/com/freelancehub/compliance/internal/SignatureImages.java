package com.freelancehub.compliance.internal;

import com.freelancehub.shared.ApiException;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Réencodage d'une signature (équivalent de sharp dans {@code signature-actions.ts}) : format vérifié sur le
 * contenu (PNG ou JPEG), image décodée puis réécrite en PNG (métadonnées et contenu parasite supprimés), marges
 * uniformes rognées (seuil 25), réduite pour tenir dans 600 × 240 sans agrandissement.
 * Écart : l'orientation EXIF des JPEG n'est pas appliquée (sharp {@code rotate()}).
 */
final class SignatureImages {

    static final long MAX_PIXELS = 16_000_000L;
    private static final int THRESHOLD = 25;

    private SignatureImages() {}

    static boolean isPng(byte[] b) {
        return b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
    }

    static boolean isJpeg(byte[] b) {
        return b.length > 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF;
    }

    static byte[] normalize(byte[] input) {
        if (!isPng(input) && !isJpeg(input)) throw new ApiException.Validation("Format accepté : PNG ou JPG.");
        BufferedImage image;
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(input))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw illegible();
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > MAX_PIXELS) throw illegible();
                image = reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ApiException a) throw a;
            throw illegible();
        }
        BufferedImage argb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = argb.createGraphics();
        g.drawImage(image, 0, 0, null);
        g.dispose();
        BufferedImage trimmed = trim(argb);
        BufferedImage resized = fitInside(trimmed, 600, 240);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(resized, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw illegible();
        }
    }

    private static ApiException illegible() {
        return new ApiException.Validation("Image illisible. Utilisez un PNG ou un JPG.");
    }

    /** Rogne les bords proches de la couleur du coin supérieur gauche. */
    static BufferedImage trim(BufferedImage img) {
        int bg = img.getRGB(0, 0);
        int minX = img.getWidth(), minY = img.getHeight(), maxX = -1, maxY = -1;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if (differs(img.getRGB(x, y), bg)) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        if (maxX < 0) return img;
        return img.getSubimage(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }

    private static boolean differs(int a, int b) {
        for (int shift = 0; shift <= 24; shift += 8) {
            if (Math.abs(((a >>> shift) & 0xFF) - ((b >>> shift) & 0xFF)) > THRESHOLD) return true;
        }
        return false;
    }

    static BufferedImage fitInside(BufferedImage img, int maxW, int maxH) {
        double scale = Math.min(1.0, Math.min((double) maxW / img.getWidth(), (double) maxH / img.getHeight()));
        int w = Math.max(1, (int) Math.round(img.getWidth() * scale));
        int h = Math.max(1, (int) Math.round(img.getHeight() * scale));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(img, 0, 0, w, h, null);
        g.dispose();
        return out;
    }
}
