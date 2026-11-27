package com.freelancehub.compliance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.freelancehub.shared.ApiException;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * E8-SEC-05 : signature réencodée à mémoire bornée. Dimensions refusées dès l'en-tête, sans décodage ; traitements
 * simultanés bornés ; images réelles toujours réencodées, rognées et réduites.
 */
class SignatureImagesTest {

    // ---------- PNG construits octet par octet (comme le PNG « bombe » de l'audit) ----------

    private static byte[] chunk(String type, byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(type.getBytes(StandardCharsets.US_ASCII));
        crc.update(data);
        return ByteBuffer.allocate(12 + data.length).putInt(data.length).put(type.getBytes(StandardCharsets.US_ASCII))
                .put(data).putInt((int) crc.getValue()).array();
    }

    private static byte[] png(int width, int height, byte[] idat) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'});
        // IHDR : largeur, hauteur, 8 bits, RGBA (6), compression, filtre, entrelacement.
        out.write(chunk("IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put((byte) 8).put((byte) 6)
                .put((byte) 0).put((byte) 0).put((byte) 0).array()));
        out.write(chunk("IDAT", idat));
        out.write(chunk("IEND", new byte[0]));
        return out.toByteArray();
    }

    /** PNG RGBA uni de w × h, très compressé : petit fichier, image décodée énorme. */
    private static byte[] uniformPng(int width, int height) throws IOException {
        Deflater deflater = new Deflater(9);
        ByteArrayOutputStream idat = new ByteArrayOutputStream();
        byte[] row = new byte[1 + 4 * width];
        for (int x = 0; x < width; x++) {
            row[1 + 4 * x] = 0x10;
            row[2 + 4 * x] = 0x20;
            row[3 + 4 * x] = 0x30;
            row[4 + 4 * x] = (byte) 0xFF;
        }
        byte[] buffer = new byte[64 * 1024];
        for (int y = 0; y < height; y++) {
            deflater.setInput(row);
            while (!deflater.needsInput()) idat.write(buffer, 0, deflater.deflate(buffer));
        }
        deflater.finish();
        while (!deflater.finished()) idat.write(buffer, 0, deflater.deflate(buffer));
        deflater.end();
        return png(width, height, idat.toByteArray());
    }

    private static byte[] drawn(int width, int height, String format) throws IOException {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.setColor(Color.BLACK);
        g.fillRect(width / 4, height / 3, width / 2, width / 6); // rectangle 3:1 entouré de marges blanches
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, format, out);
        return out.toByteArray();
    }

    // ---------- Budget de pixels ----------

    @Test
    void audit_bomb_is_refused_from_its_header() throws Exception {
        byte[] bomb = uniformPng(4000, 4000);
        assertThat(bomb.length).as("petit fichier (≈ 69 Ko dans l'audit), sous la limite de 1 Mo")
                .isLessThan(ComplianceService.MAX_SIGNATURE_BYTES);
        assertThatThrownBy(() -> SignatureImages.normalize(bomb))
                .isInstanceOf(ApiException.Validation.class)
                .hasMessage("Image trop grande (4 mégapixels au plus) : recadrez la signature.");
    }

    @Test
    void huge_dimensions_are_refused_without_decoding_the_pixels() throws Exception {
        // 100 000 × 100 000 (10 Gpx, 40 Go décodés) et des données d'image illisibles : si le décodage était tenté, le
        // refus serait « Image illisible » (ou la mémoire épuisée) ; il intervient dès l'en-tête.
        byte[] header = png(100_000, 100_000, "pas un flux zlib".getBytes(StandardCharsets.US_ASCII));
        long start = System.nanoTime();
        assertThatThrownBy(() -> SignatureImages.normalize(header))
                .isInstanceOf(ApiException.Validation.class).hasMessageContaining("trop grande");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        // Même en-tête aux dimensions admises : décodage tenté, flux illisible.
        assertThatThrownBy(() -> SignatureImages.normalize(png(1000, 400, "pas un flux zlib".getBytes(StandardCharsets.US_ASCII))))
                .isInstanceOf(ApiException.Validation.class).hasMessage("Image illisible. Utilisez un PNG ou un JPG.");
    }

    @Test
    void images_within_the_budget_are_reencoded_trimmed_and_scaled() throws Exception {
        for (byte[] input : new byte[][] {drawn(2000, 2000, "png"), drawn(2560, 1560, "jpg"), drawn(800, 300, "png")}) {
            byte[] out = SignatureImages.normalize(input);
            assertThat(SignatureImages.isPng(out)).isTrue();
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(out));
            assertThat(img.getWidth()).isLessThanOrEqualTo(SignatureImages.MAX_WIDTH);
            assertThat(img.getHeight()).isLessThanOrEqualTo(SignatureImages.MAX_HEIGHT);
            assertThat(img.getType()).isEqualTo(BufferedImage.TYPE_4BYTE_ABGR);
            // Marges blanches rognées : le rectangle noir (rapport 3:1) remplit l'image.
            assertThat((double) img.getWidth() / img.getHeight()).isBetween(2.7, 3.3);
            Color center = new Color(img.getRGB(img.getWidth() / 2, img.getHeight() / 2), true);
            assertThat(center.getAlpha()).isEqualTo(255);
            assertThat(center.getRed() + center.getGreen() + center.getBlue()).as("noir (JPEG : à l'artefact près)").isLessThan(60);
        }
        // Exactement au budget : admise ; un pixel de plus : refusée.
        assertThat(SignatureImages.normalize(uniformPng(2000, 2000))).isNotEmpty();
        assertThatThrownBy(() -> SignatureImages.normalize(uniformPng(2001, 2000))).hasMessageContaining("trop grande");
    }

    // ---------- Concurrence bornée ----------

    @Test
    void image_processing_is_bounded_and_saturation_is_a_503() throws Exception {
        ImageSlots slots = new ImageSlots(1, Duration.ofMillis(100));
        CountDownLatch busy = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = Thread.ofPlatform().start(() -> slots.run(() -> {
            busy.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        assertThat(busy.await(5, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(() -> slots.run(() -> "décodage"))
                .isInstanceOfSatisfying(ApiException.Busy.class, e -> {
                    assertThat(e.status()).isEqualTo(503);
                    assertThat(e.type()).isEqualTo("/problems/busy");
                });
        release.countDown();
        holder.join(5_000);
        assertThat(slots.run(() -> "décodage")).isEqualTo("décodage");
        // Le créneau est rendu même si le traitement échoue.
        assertThatThrownBy(() -> slots.run(() -> {
            throw new ApiException.Validation("Image illisible. Utilisez un PNG ou un JPG.");
        })).isInstanceOf(ApiException.Validation.class);
        assertThat(slots.run(() -> "encore")).isEqualTo("encore");
        assertThat(ImageSlots.PERMITS).isEqualTo(2);
    }
}
