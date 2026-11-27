package com.freelancehub.compliance.internal;

import com.freelancehub.platform.FileResponses;
import com.freelancehub.shared.ApiException;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/compliance")
class ComplianceController {

    private final ComplianceService service;

    ComplianceController(ComplianceService service) {
        this.service = service;
    }

    private static byte[] bytes(MultipartFile file) {
        if (file == null) return null;
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new ApiException.Validation("Fichier illisible.");
        }
    }

    @PutMapping(path = "/signature", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Map<String, Boolean> uploadSignature(@RequestParam(name = "signature", required = false) MultipartFile signature) {
        service.uploadSignature(bytes(signature));
        return Map.of("ok", true);
    }

    @GetMapping("/signature")
    ResponseEntity<byte[]> signature() {
        byte[] png = service.mySignature().orElseThrow(ApiException.NotFound::new);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store").header("X-Content-Type-Options", "nosniff")
                .body(png);
    }

    record Created(String id) {}

    @PostMapping(path = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    Created uploadDocument(@RequestParam(required = false) String freelancerId, @RequestParam(required = false) String kind,
                           @RequestParam(required = false) String expiresAt,
                           @RequestParam(name = "file", required = false) MultipartFile file) {
        return new Created(service.uploadDocument(freelancerId, kind, expiresAt,
                file == null ? null : file.getOriginalFilename(), bytes(file)));
    }

    @GetMapping("/documents/{id}")
    ResponseEntity<byte[]> document(@PathVariable String id) {
        ComplianceService.StoredDocument doc = service.document(id).orElseThrow(ApiException.NotFound::new);
        return FileResponses.untrusted(doc.bytes(), doc.mimeType(),
                FileResponses.fileName(doc.fileName() == null ? "document" : doc.fileName()));
    }

    @GetMapping("/documents/mine")
    List<ComplianceService.MyDocument> myDocuments() {
        return service.myDocuments();
    }
}
