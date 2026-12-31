package com.app.media;

import com.app.shared.TenantContext;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * Pictures served by this deployment. The bytes live in the database so an image works without an external drive, a
 * bucket or a key. Reading is public because the id is unguessable and the picture itself is not private; writing needs
 * a staff role.
 */
@RestController
@RequestMapping("/api/v1/images")
class ImageController {

    private static final int MAX_BYTES = 3 * 1024 * 1024;
    private static final java.util.Set<String> ALLOWED = java.util.Set.of("image/jpeg", "image/png", "image/webp");

    record Uploaded(UUID id, String url) {}

    private final JdbcTemplate db;

    ImageController(JdbcTemplate db) { this.db = db; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','VENDOR_MANAGER','SUPER_ADMIN','EMPLOYEE','SERVICE_COORDINATOR','OFFICE_PROVIDER','FINANCE_ADMIN')")
    Uploaded upload(@RequestHeader(value = "Content-Type", required = false) String contentType,
                    @RequestHeader(value = "Content-Length", required = false) Long declaredLength,
                    @RequestBody byte[] body) {
        String type = contentType == null ? "" : contentType.split(";")[0].trim().toLowerCase();
        if (!ALLOWED.contains(type)) throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Only JPEG, PNG or WebP");
        // Refuse an oversized upload before the bytes are buffered: a raw @RequestBody has no server-side size limit.
        if (declaredLength != null && declaredLength > MAX_BYTES) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Image is larger than 3 MB");
        if (body == null || body.length == 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Empty image");
        if (body.length > MAX_BYTES) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Image is larger than 3 MB");
        // The header is what the caller says; the first bytes are what the file is. A file renamed to .png is refused.
        if (!looksLike(type, body)) throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "The file is not a JPEG, PNG or WebP image");
        UUID id = UUID.randomUUID();
        db.update("insert into media.images(id, tenant_id, content_type, bytes, byte_size) values(?,?,?,?,?)",
                id, TenantContext.require(), type, body, body.length);
        return new Uploaded(id, "/api/v1/images/" + id);
    }

    /** Public on purpose: the app loads this URL with an image loader that carries no token. */
    @GetMapping("/{id}")
    ResponseEntity<byte[]> get(@PathVariable UUID id) {
        var rows = db.query("select content_type, bytes from media.images where id=?", (rs, n) -> new Object[]{rs.getString(1), rs.getBytes(2)}, id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Image not found");
        return ResponseEntity.ok().contentType(MediaType.parseMediaType((String) rows.get(0)[0]))
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body((byte[]) rows.get(0)[1]);
    }

    /** The first bytes of the file decide its type: JPEG (FF D8 FF), PNG (89 50 4E 47) or WebP (RIFF....WEBP). */
    private static boolean looksLike(String type, byte[] b) {
        return switch (type) {
            case "image/jpeg" -> b.length > 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF;
            case "image/png" -> b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
            case "image/webp" -> b.length > 12
                    && new String(b, 0, 4, java.nio.charset.StandardCharsets.US_ASCII).equals("RIFF")
                    && new String(b, 8, 4, java.nio.charset.StandardCharsets.US_ASCII).equals("WEBP");
            default -> false;
        };
    }
}
