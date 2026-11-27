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
}
