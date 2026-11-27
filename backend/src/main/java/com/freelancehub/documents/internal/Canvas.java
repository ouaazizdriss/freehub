package com.freelancehub.documents.internal;

import java.awt.Color;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.util.Matrix;

/**
 * Surface de dessin aux conventions de pdfkit (utilisé par la version Next.js) : origine en haut à gauche, texte
 * placé par le haut de sa ligne (ligne de base = y + ascendante), interligne = boîte englobante de la police. Le
 * portage du PDF reste ainsi comparable ligne à ligne avec {@code src/lib/documents/pdf.ts}.
 */
final class Canvas {

    static final PDType1Font HELVETICA = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    static final PDType1Font HELVETICA_BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    static final PDType1Font COURIER = new PDType1Font(Standard14Fonts.FontName.COURIER);
    static final PDType1Font COURIER_BOLD = new PDType1Font(Standard14Fonts.FontName.COURIER_BOLD);

    enum Align { LEFT, CENTER, RIGHT }

    private final PDPageContentStream cs;
    private final float pageHeight;
    private PDType1Font font = HELVETICA;
    private float size = 12;
    private Color fill = Color.BLACK;
    private float charSpacing = 0;

    Canvas(PDPageContentStream cs, float pageHeight) {
        this.cs = cs;
        this.pageHeight = pageHeight;
    }

    Canvas font(PDType1Font font, float size) {
        this.font = font;
        this.size = size;
        return this;
    }

    Canvas color(String hex) {
        this.fill = Color.decode(hex);
        return this;
    }

    Canvas spacing(float charSpacing) {
        this.charSpacing = charSpacing;
        return this;
    }

    float width(String text) {
        try {
            float kern = 0;
            String[] names = glyphNames(font, text);
            for (int i = 1; i < names.length; i++) kern += kerning(font, names[i - 1], names[i]);
            return (font.getStringWidth(text) + kern) / 1000f * size + charSpacing * text.length(); // pdfkit compte l'espacement après chaque caractère
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---------- Crénage AFM (pdfkit l'applique aux polices standard : « Tr », « Ve », « AV »…) ----------

    private static final java.util.Map<String, java.util.Map<String, Float>> KERNING = new java.util.concurrent.ConcurrentHashMap<>();

    private static float kerning(PDType1Font font, String left, String right) {
        return KERNING.computeIfAbsent(font.getName(), name -> {
            java.util.Map<String, Float> pairs = new java.util.HashMap<>();
            // Les métriques chargées par PDFBox sont réduites (sans crénage) : lecture complète du fichier AFM.
            try (var in = PDType1Font.class.getResourceAsStream("/org/apache/pdfbox/resources/afm/" + name + ".afm")) {
                if (in == null) return pairs;
                var afm = new org.apache.fontbox.afm.AFMParser(in).parse(false);
                for (var kp : afm.getKernPairs())
                    pairs.put(kp.getFirstKernCharacter() + " " + kp.getSecondKernCharacter(), kp.getX());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return pairs;
        }).getOrDefault(left + " " + right, 0f);
    }

    private static String[] glyphNames(PDType1Font font, String text) throws IOException {
        byte[] codes = font.encode(text);
        String[] names = new String[codes.length];
        for (int i = 0; i < codes.length; i++) names[i] = font.getEncoding().getName(codes[i] & 0xff);
        return names;
    }

    /** Segments de texte séparés par les corrections de crénage (opérateur TJ, en millièmes d'em). */
    private static Object[] kerned(PDType1Font font, String text) throws IOException {
        String[] names = glyphNames(font, text);
        java.util.List<Object> parts = new java.util.ArrayList<>();
        StringBuilder run = new StringBuilder();
        int[] cps = text.codePoints().toArray();
        for (int i = 0; i < cps.length; i++) {
            if (i > 0 && i < names.length) {
                float k = kerning(font, names[i - 1], names[i]);
                if (k != 0) {
                    parts.add(run.toString());
                    parts.add(-k);
                    run.setLength(0);
                }
            }
            run.appendCodePoint(cps[i]);
        }
        parts.add(run.toString());
        return parts.toArray();
    }

    /** Interligne pdfkit : ascendante - descendante + écart (boîte englobante de la police). */
    float lineHeight() {
        org.apache.pdfbox.pdmodel.common.PDRectangle bbox;
        try {
            bbox = new org.apache.pdfbox.pdmodel.common.PDRectangle(font.getBoundingBox());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        float ascent = font.getFontDescriptor().getAscent();
        float descent = font.getFontDescriptor().getDescent();
        float gap = (bbox.getUpperRightY() - bbox.getLowerLeftY()) - (ascent - descent);
        return (ascent - descent + gap) / 1000f * size;
    }

    /** Texte d'une ligne ; {@code width} &gt; 0 pour aligner au centre ou à droite dans une boîte. */
    void text(String text, float x, float y, float width, Align align) {
        float w = width(text);
        float dx = width <= 0 ? 0 : align == Align.CENTER ? (width - w) / 2 : align == Align.RIGHT ? width - w : 0;
        float baseline = y + font.getFontDescriptor().getAscent() / 1000f * size;
        try {
            cs.beginText();
            cs.setFont(font, size);
            cs.setNonStrokingColor(fill);
            cs.setCharacterSpacing(charSpacing);
            cs.newLineAtOffset(x + dx, pageHeight - baseline);
            cs.showTextWithPositioning(kerned(font, text));
            cs.endText();
            if (charSpacing != 0) cs.setCharacterSpacing(0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        charSpacing = 0;
    }

    void text(String text, float x, float y) {
        text(text, x, y, 0, Align.LEFT);
    }

    /** Paragraphe coupé aux espaces dans la largeur donnée ; renvoie le y sous la dernière ligne. */
    float paragraph(String text, float x, float y, float width) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (width(candidate) <= width || line.isEmpty()) {
                line.setLength(0);
                line.append(candidate);
                continue;
            }
            // Comme pdfkit (règles de coupure Unicode) : une URL peut se couper après une barre oblique.
            int cut = -1;
            for (int i = word.indexOf('/'); i >= 0; i = word.indexOf('/', i + 1)) {
                if (width(line + " " + word.substring(0, i + 1)) <= width) cut = i + 1;
            }
            if (cut > 0 && cut < word.length()) {
                lines.add(line + " " + word.substring(0, cut));
                line.setLength(0);
                line.append(word.substring(cut));
            } else {
                lines.add(line.toString());
                line.setLength(0);
                line.append(word);
            }
        }
        if (!line.isEmpty()) lines.add(line.toString());
        float lh = lineHeight();
        for (String l : lines) {
            text(l, x, y);
            y += lh;
        }
        return y;
    }

    /** Tronque avec « … » pour tenir sur la largeur (port de fit()). */
    String fit(String text, float width) {
        String value = Fr.t(text);
        if (width(value) <= width) return value;
        String cut = value;
        while (cut.length() > 1 && width(cut + "…") > width) cut = cut.substring(0, cut.length() - 1);
        return cut.stripTrailing() + "…";
    }

    void fillRect(float x, float y, float w, float h, String hex) {
        try {
            cs.setNonStrokingColor(Color.decode(hex));
            cs.addRect(x, pageHeight - y - h, w, h);
            cs.fill();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void strokeRect(float x, float y, float w, float h, String hex, float lineWidth, float[] dash) {
        try {
            stroke(hex, lineWidth, dash);
            // Tracé depuis le coin haut gauche, dans le sens de pdfkit (même phase des tirets).
            cs.moveTo(x, pageHeight - y);
            cs.lineTo(x + w, pageHeight - y);
            cs.lineTo(x + w, pageHeight - y - h);
            cs.lineTo(x, pageHeight - y - h);
            cs.closePath();
            cs.stroke();
            undash();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void fillRoundedRect(float x, float y, float w, float h, float r, String hex) {
        try {
            cs.setNonStrokingColor(Color.decode(hex));
            roundedPath(x, y, w, h, r);
            cs.fill();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void strokeRoundedRect(float x, float y, float w, float h, float r, String hex, float lineWidth, float[] dash) {
        try {
            stroke(hex, lineWidth, dash);
            roundedPath(x, y, w, h, r);
            cs.stroke();
            undash();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void line(float x1, float y1, float x2, float y2, String hex, float lineWidth) {
        try {
            stroke(hex, lineWidth, null);
            cs.moveTo(x1, pageHeight - y1);
            cs.lineTo(x2, pageHeight - y2);
            cs.stroke();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Image ajustée dans la boîte (proportions conservées), centrée ou en haut à gauche. */
    void image(PDImageXObject img, float x, float y, float boxW, float boxH, boolean center) {
        float scale = Math.min(boxW / img.getWidth(), boxH / img.getHeight());
        float w = img.getWidth() * scale, h = img.getHeight() * scale;
        float ix = center ? x + (boxW - w) / 2 : x;
        float iy = center ? y + (boxH - h) / 2 : y;
        try {
            cs.drawImage(img, ix, pageHeight - iy - h, w, h);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Texte transparent tourné autour du centre de la page (filigrane). */
    void watermark(String text, float pageWidth, float angleDeg, float opacity) {
        try {
            cs.saveGraphicsState();
            PDExtendedGraphicsState gs = new PDExtendedGraphicsState();
            gs.setNonStrokingAlphaConstant(opacity);
            cs.setGraphicsStateParameters(gs);
            float cx = pageWidth / 2, cy = pageHeight / 2;
            cs.transform(Matrix.getTranslateInstance(cx, cy));
            cs.transform(Matrix.getRotateInstance(Math.toRadians(angleDeg), 0, 0));
            cs.transform(Matrix.getTranslateInstance(-cx, -cy));
            text(text, 0, pageHeight / 2 - 50, pageWidth, Align.CENTER);
            cs.restoreGraphicsState();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void stroke(String hex, float lineWidth, float[] dash) throws IOException {
        cs.setStrokingColor(Color.decode(hex));
        cs.setLineWidth(lineWidth);
        if (dash != null) cs.setLineDashPattern(dash, 0);
    }

    private void undash() throws IOException {
        cs.setLineDashPattern(new float[0], 0);
    }

    /** Rectangle à coins arrondis (approximation de Bézier, comme pdfkit). */
    private void roundedPath(float x, float y, float w, float h, float r) throws IOException {
        float k = 0.5523f * r;
        float top = pageHeight - y, bottom = pageHeight - y - h;
        cs.moveTo(x + r, top);
        cs.lineTo(x + w - r, top);
        cs.curveTo(x + w - r + k, top, x + w, top - r + k, x + w, top - r);
        cs.lineTo(x + w, bottom + r);
        cs.curveTo(x + w, bottom + r - k, x + w - r + k, bottom, x + w - r, bottom);
        cs.lineTo(x + r, bottom);
        cs.curveTo(x + r - k, bottom, x, bottom + r - k, x, bottom + r);
        cs.lineTo(x, top - r);
        cs.curveTo(x, top - r + k, x + r - k, top, x + r, top);
        cs.closePath();
    }
}
