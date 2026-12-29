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
    Uploaded upload(@RequestHeader("Content-Type") String contentType, @RequestBody byte[] body) {
        String type = contentType == null ? "" : contentType.split(";")[0].trim().toLowerCase();
        if (!ALLOWED.contains(type)) throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Only JPEG, PNG or WebP");
        if (body == null || body.length == 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Empty image");
        if (body.length > MAX_BYTES) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Image is larger than 3 MB");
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
        return ResponseEntity.ok().contentType(MediaType.parseMediaType((String) rows.get(0)[0])).body((byte[]) rows.get(0)[1]);
    }
}
