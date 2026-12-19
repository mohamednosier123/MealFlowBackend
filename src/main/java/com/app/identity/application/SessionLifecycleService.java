package com.app.identity.application;

import com.app.identity.domain.AccessTokenIssuer;
import com.app.identity.domain.PasswordHasher;
import com.app.identity.domain.User;
import com.app.identity.domain.UserRepository;
import com.app.shared.UnauthorizedException;
import tools.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SessionLifecycleService {
    public record SessionTokens(String accessToken, Instant accessExpiresAt, String refreshToken, Instant refreshExpiresAt, User user) {}
    private static final Duration REFRESH_TTL=Duration.ofDays(30);
    private static final Duration RESET_TTL=Duration.ofMinutes(30);
    private final JdbcTemplate db;
    private final UserRepository users;
    private final AccessTokenIssuer issuer;
    private final PasswordHasher passwords;
    private final SecureRandom random=new SecureRandom();
    private final ObjectMapper mapper;

    public SessionLifecycleService(JdbcTemplate db,UserRepository users,AccessTokenIssuer issuer,PasswordHasher passwords,ObjectMapper mapper){
        this.db=db;this.users=users;this.issuer=issuer;this.passwords=passwords;this.mapper=mapper;
    }

    @Transactional
    public SessionTokens issue(User user){
        var access=issuer.issue(user); String raw=randomToken();
        Instant refreshExpiry=Instant.now().plus(REFRESH_TTL);
        db.update("insert into identity.refresh_tokens(id,user_id,tenant_id,token_hash,expires_at) values(?,?,?,?,?)",
            UUID.randomUUID(),user.id(),user.tenantId(),hash(raw),java.sql.Timestamp.from(refreshExpiry));
        return new SessionTokens(access.value(),access.expiresAt(),raw,refreshExpiry,user);
    }

    @Transactional
    public SessionTokens rotate(String raw){
        if(raw==null||raw.isBlank()) throw new UnauthorizedException("Invalid refresh token");
        var rows=db.query("select id,user_id,tenant_id,expires_at,revoked_at from identity.refresh_tokens where token_hash=? for update",
            (rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getObject(3,UUID.class),rs.getTimestamp(4).toInstant(),rs.getTimestamp(5)==null?null:rs.getTimestamp(5).toInstant()},hash(raw));
        if(rows.isEmpty()) throw new UnauthorizedException("Invalid refresh token");
        Object[] row=rows.get(0); UUID tokenId=(UUID)row[0],userId=(UUID)row[1];
        Instant expiry=(Instant)row[3],revoked=(Instant)row[4];
        if(revoked!=null||!expiry.isAfter(Instant.now())) throw new UnauthorizedException("Refresh token expired or revoked");
        User user=users.findById(userId).filter(User::active).orElseThrow(()->new UnauthorizedException("User is inactive"));
        db.update("update identity.refresh_tokens set revoked_at=now() where id=? and revoked_at is null",tokenId);
        return issue(user);
    }

    @Transactional
    public void revoke(String raw){
        if(raw==null||raw.isBlank()) return;
        db.update("update identity.refresh_tokens set revoked_at=now() where token_hash=? and revoked_at is null",hash(raw));
    }

    @Transactional
    public void requestPasswordReset(String email){
        if(email==null||email.isBlank()) return;
        users.findByEmail(email.trim().toLowerCase(Locale.ROOT)).filter(User::active).ifPresent(user->{
            String raw=randomToken(); UUID id=UUID.randomUUID();
            db.update("update identity.password_reset_tokens set used_at=now() where user_id=? and used_at is null",user.id());
            db.update("insert into identity.password_reset_tokens(id,user_id,token_hash,expires_at) values(?,?,?,?)",
                id,user.id(),hash(raw),java.sql.Timestamp.from(Instant.now().plus(RESET_TTL)));
            try{
                String payload=mapper.writeValueAsString(Map.of("token",raw,"expiresInMinutes",30));
                db.update("insert into identity.email_outbox(id,recipient,template,payload) values(?,?,?,cast(? as jsonb))",
                    UUID.randomUUID(),user.email(),"PASSWORD_RESET",payload);
            }catch(Exception e){throw new IllegalStateException("Could not queue password reset email",e);}
        });
    }

    @Transactional
    public void resetPassword(String raw,String newPassword){
        if(newPassword==null||newPassword.length()<10||newPassword.getBytes(StandardCharsets.UTF_8).length>72)
            throw new IllegalArgumentException("Password must be at least 10 characters and no more than 72 UTF-8 bytes");
        if(raw==null||raw.isBlank()) throw new UnauthorizedException("Invalid or expired reset token");
        var rows=db.query("select id,user_id from identity.password_reset_tokens where token_hash=? and used_at is null and expires_at>now() for update",
            (rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)},hash(raw));
        if(rows.isEmpty()) throw new UnauthorizedException("Invalid or expired reset token");
        Object[] row=rows.get(0); UUID resetId=(UUID)row[0],userId=(UUID)row[1];
        User user=users.findById(userId).filter(User::active).orElseThrow(()->new UnauthorizedException("User is inactive"));
        users.save(new User(user.id(),user.tenantId(),user.email(),passwords.hash(newPassword),user.roles(),true));
        db.update("update identity.password_reset_tokens set used_at=now() where id=?",resetId);
        db.update("update identity.refresh_tokens set revoked_at=now() where user_id=? and revoked_at is null",userId);
    }

    @org.springframework.scheduling.annotation.Scheduled(cron="0 20 3 * * *")
    @Transactional
    public void purgeExpiredCredentials(){
        db.update("delete from identity.refresh_tokens where expires_at<now()-interval '30 days' or revoked_at<now()-interval '30 days'");
        db.update("delete from identity.password_reset_tokens where expires_at<now()-interval '7 days' or used_at<now()-interval '7 days'");
        db.update("delete from identity.email_outbox where status in ('SENT','FAILED') and created_at<now()-interval '30 days'");
        db.update("delete from identity.auth_rate_limits where updated_at<now()-interval '30 days'");
    }

    private String randomToken(){byte[] bytes=new byte[48];random.nextBytes(bytes);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
    private static String hash(String value){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(Exception e){throw new IllegalStateException(e);}
    }
}
