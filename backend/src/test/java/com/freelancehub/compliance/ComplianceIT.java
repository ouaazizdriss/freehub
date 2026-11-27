package com.freelancehub.compliance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.freelancehub.shared.Role;
import com.freelancehub.support.ApiTest;
import com.jayway.jsonpath.JsonPath;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;

class ComplianceIT extends ApiTest {

    private static byte[] png(int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setColor(Color.BLACK);
        g.drawLine(100, 100, 700, 300);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    @Test
    void signature_is_reencoded_trimmed_and_only_readable_by_its_owner() throws Exception {
        String user = userWith(Role.FREELANCE, "Camille");
        String f = fx.freelancer(user);
        mvc.perform(as(user, multipart(HttpMethod.PUT, "/api/compliance/signature")
                .file(new MockMultipartFile("signature", "s.png", "image/png", png(1200, 800))))).andExpect(status().isOk());
        byte[] stored = mvc.perform(as(user, get("/api/compliance/signature"))).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png"))
                .andReturn().getResponse().getContentAsByteArray();
        BufferedImage img = ImageIO.read(new java.io.ByteArrayInputStream(stored));
        assertThat(img.getWidth()).isLessThanOrEqualTo(600);
        assertThat(img.getHeight()).isLessThanOrEqualTo(240);
        assertThat(fx.audits("Signature", f, "UPLOAD")).isEqualTo(1);
        mvc.perform(as(user, multipart(HttpMethod.PUT, "/api/compliance/signature")
                .file(new MockMultipartFile("signature", "s.png", "image/png", "GIF89a....".getBytes()))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail").value("Format accepté : PNG ou JPG."));
        String admin = userWith(Role.ADMIN, "Inès");
        mvc.perform(as(admin, get("/api/compliance/signature"))).andExpect(status().isForbidden());
    }

    @Test
    void documents_are_checked_on_content_and_served_as_untrusted_attachments() throws Exception {
        String manager = userWith(Role.MANAGER, "Mehdi");
        String outsider = userWith(Role.MANAGER, "Salma");
        String user = userWith(Role.FREELANCE, "Léa");
        String f = fx.freelancer(user);
        String mission = fx.mission("Refonte", manager, "MA", "2020-01-01", "2099-12-31");
        fx.contract(f, mission, 60000, "2020-01-01", "2099-12-31");
        String expires = LocalDate.now().plusMonths(3).toString();
        byte[] pdf = "%PDF-1.7\n%test\n".getBytes();

        mvc.perform(as(user, multipart("/api/compliance/documents").file(new MockMultipartFile("file", "a.txt", "text/plain", "bonjour".getBytes()))
                .param("kind", "URSSAF").param("expiresAt", expires)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail").value("Formats acceptés : PDF, PNG, JPG."));
        mvc.perform(as(user, multipart("/api/compliance/documents").file(new MockMultipartFile("file", "a.pdf", "application/pdf", pdf))
                .param("kind", "URSSAF").param("expiresAt", "")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].message").value("Date d'expiration obligatoire"));
        String res = mvc.perform(as(user, multipart("/api/compliance/documents")
                        .file(new MockMultipartFile("file", "Attestation <URSSAF>.pdf", "application/pdf", pdf))
                        .param("kind", "URSSAF").param("expiresAt", expires)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(res, "$.id");
        assertThat(fx.audits("FreelancerDocument", id, "UPLOAD")).isEqualTo(1);

        mvc.perform(as(manager, get("/api/compliance/documents/" + id))).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"Attestation-_URSSAF_.pdf\""))
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; sandbox"));
        mvc.perform(as(outsider, get("/api/compliance/documents/" + id))).andExpect(status().isNotFound());
        mvc.perform(as(user, get("/api/compliance/documents/mine"))).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].kind").value("URSSAF"));
    }

    /** PNG dont l'en-tête annonce w × h, avec des données d'image quelconques (jamais décodées si refusé d'emblée). */
    private static byte[] pngHeader(int w, int h) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'});
        byte[] ihdr = java.nio.ByteBuffer.allocate(13).putInt(w).putInt(h).put((byte) 8).put((byte) 6).put((byte) 0)
                .put((byte) 0).put((byte) 0).array();
        for (Object[] c : new Object[][] {{"IHDR", ihdr}, {"IDAT", new byte[64]}, {"IEND", new byte[0]}}) {
            byte[] type = ((String) c[0]).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            byte[] data = (byte[]) c[1];
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(type);
            crc.update(data);
            out.write(java.nio.ByteBuffer.allocate(12 + data.length).putInt(data.length).put(type).put(data)
                    .putInt((int) crc.getValue()).array());
        }
        return out.toByteArray();
    }

    /** E8-SEC-05 : un PNG de 4000 × 4000 (accepté auparavant, 16 Mpx) est refusé dès son en-tête, en 400. */
    @Test
    void signature_beyond_the_pixel_budget_is_refused_before_decoding() throws Exception {
        String user = userWith(Role.FREELANCE, "Karim");
        String f = fx.freelancer(user);
        mvc.perform(as(user, multipart(HttpMethod.PUT, "/api/compliance/signature")
                        .file(new MockMultipartFile("signature", "bombe.png", "image/png", pngHeader(4000, 4000)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Image trop grande (4 mégapixels au plus) : recadrez la signature."));
        assertThat(fx.audits("Signature", f, "UPLOAD")).isZero();
        mvc.perform(as(user, get("/api/compliance/signature"))).andExpect(status().isNotFound());
    }
}
