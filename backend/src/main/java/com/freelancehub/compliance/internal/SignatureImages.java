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
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * Réencodage d'une signature (équivalent de sharp dans {@code signature-actions.ts}) : format vérifié sur le
 * contenu (PNG ou JPEG), image décodée puis réécrite en PNG (métadonnées et contenu parasite supprimés), marges
 * uniformes rognées (seuil 25), réduite pour tenir dans 600 × 240 sans agrandissement.
 * Écart : l'orientation EXIF des JPEG n'est pas appliquée (sharp {@code rotate()}).
 * <p>
 * Mémoire bornée (E8-SEC-05) : dimensions lues dans l'en-tête et refusées au-delà de {@link #MAX_PIXELS} avant tout
 * décodage ; pas de copie pleine taille de l'image décodée (rognage sur l'image décodée elle-même, seule l'image réduite
 * est copiée) ; flux lu en mémoire, sans fichier temporaire. La concurrence est bornée par l'appelant ({@link ImageSlots}).
 */
final class SignatureImages {

    /** Cadre de la signature réencodée : elle est affichée dans l'écran de saisie (76 px) et imprimée à ~227 × 74 pt. */
    static final int MAX_WIDTH = 600;
    static final int MAX_HEIGHT = 240;
    /**
     * Budget de pixels, lu dans l'en-tête avant tout décodage : 4 Mpx. Rapporté à l'usage réel, une signature réduite à
     * 600 × 240 (0,14 Mpx), il laisse une marge de plus de 25 fois pour une photo ou un scan grossièrement recadré dont les
     * marges sont rognées (2 000 × 2 000, 2 560 × 1 560…) et borne l'image décodée à 16 Mo (32 Mo en RGBA 16 bits).
     * L'ancienne limite (16 Mpx) laissait un PNG uni de 69 Ko occuper plus de 100 Mo de tas.
     */
    static final long MAX_PIXELS = 4_000_000L;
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
        BufferedImage image = decode(input);
        BufferedImage resized = fitInside(trim(image), MAX_WIDTH, MAX_HEIGHT);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(resized, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw illegible();
        }
    }

    /** Dimensions lues dans l'en-tête (IHDR, SOF), refusées au-delà du budget, puis seulement décodage de l'image. */
    private static BufferedImage decode(byte[] input) {
        try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(input))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw illegible();
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                long width = reader.getWidth(0), height = reader.getHeight(0);
                if (width <= 0 || height <= 0) throw illegible();
                if (width * height > MAX_PIXELS) throw tooLarge();
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ApiException a) throw a;
            throw illegible();
        }
    }

    private static ApiException illegible() {
        return new ApiException.Validation("Image illisible. Utilisez un PNG ou un JPG.");
    }

    private static ApiException tooLarge() {
        return new ApiException.Validation("Image trop grande (4 mégapixels au plus) : recadrez la signature.");
    }

    /**
     * Rogne les bords proches de la couleur du coin supérieur gauche. Lecture ligne par ligne, convertie en ARGB par le
     * modèle de couleurs de l'image : aucune copie de l'image ; le résultat est une vue (sous-image) de l'original.
     */
    static BufferedImage trim(BufferedImage img) {
        int width = img.getWidth(), height = img.getHeight();
        int bg = img.getRGB(0, 0);
        int minX = width, minY = height, maxX = -1, maxY = -1;
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            img.getRGB(0, y, width, 1, row, 0, width);
            for (int x = 0; x < width; x++) {
                if (differs(row[x], bg)) {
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

    /** Seule copie de l'image : la version réduite (au plus 600 × 240 en ARGB), dessinée depuis l'image décodée. */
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
