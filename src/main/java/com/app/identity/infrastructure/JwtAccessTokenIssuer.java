package com.app.identity.infrastructure;

import com.app.identity.Role;
import com.app.identity.domain.AccessTokenIssuer;
import com.app.identity.domain.User;
import java.time.Instant;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

@Component
class JwtAccessTokenIssuer implements AccessTokenIssuer {

    private final JwtEncoder encoder;
    private final JwtProperties props;

    JwtAccessTokenIssuer(JwtEncoder encoder, JwtProperties props) {
        this.encoder = encoder;
        this.props = props;
    }

    @Override
    public IssuedToken issue(User user) {
        Instant now = Instant.now();
        Instant expires = now.plus(props.ttl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(user.id().toString())
                .issuedAt(now)
                .expiresAt(expires)
                .claim("tenant_id", user.tenantId().toString())
                .claim("roles", user.roles().stream().map(Role::name).sorted().toList())
                .build();
        String value = encoder
                .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
        return new IssuedToken(value, expires);
    }
}
