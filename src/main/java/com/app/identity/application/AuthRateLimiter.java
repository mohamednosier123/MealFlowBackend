package com.app.identity.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Service
public class AuthRateLimiter {
    private final JdbcTemplate db;
    public AuthRateLimiter(JdbcTemplate db){this.db=db;}

    public void check(String action,String identifier,int maxAttempts,Duration window){
        String key=hash(action+"|"+identifier);
        int minutes=(int)Math.max(1,window.toMinutes());
        var rows=db.query("""
            insert into identity.auth_rate_limits as existing(rate_key,window_started_at,attempts)
            values(?,now(),1)
            on conflict(rate_key) do update set
              attempts=case when existing.window_started_at < now()-(? * interval '1 minute') then 1 else existing.attempts+1 end,
              window_started_at=case when existing.window_started_at < now()-(? * interval '1 minute') then now() else existing.window_started_at end,
              blocked_until=case
                when existing.blocked_until>now() then existing.blocked_until
                when existing.window_started_at < now()-(? * interval '1 minute') then null
                when existing.attempts+1 >= ? then now()+(? * interval '1 minute')
                else null end,
              updated_at=now()
            returning attempts,blocked_until
            """,(rs,n)->new Object[]{rs.getInt(1),rs.getTimestamp(2)==null?null:rs.getTimestamp(2).toInstant()},
            key,minutes,minutes,minutes,maxAttempts,minutes);
        Object[] result=rows.get(0);
        Instant blocked=(Instant)result[1];
        if(blocked!=null&&blocked.isAfter(Instant.now()))
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Too many attempts. Try again later.");
    }

    /** A sign-in that worked clears the count: the limit is there for guessing, not for signing in often. */
    public void reset(String action, String identifier) {
        db.update("delete from identity.auth_rate_limits where rate_key=?", hash(action + "|" + identifier));
    }

    private static String hash(String value){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(Exception e){throw new IllegalStateException(e);}
    }
}
