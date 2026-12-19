package com.app.notification.infrastructure;

import com.app.notification.domain.Device;
import com.app.notification.domain.DeviceRepository;
import com.app.notification.domain.PushSender;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Firebase Cloud Messaging through the HTTP v1 API, authenticated with a service account (no extra library).
 * Needs app.push.fcm.enabled=true and app.push.fcm.service-account-file pointing at the JSON key downloaded from the Firebase console.
 */
@Component
@ConditionalOnProperty(name = "app.push.fcm.enabled", havingValue = "true")
class FcmPushSender implements PushSender {

    private static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";

    private final DeviceRepository devices;
    private final RestClient http = RestClient.create();
    private final String projectId;
    private final String clientEmail;
    private final String tokenUri;
    private final PrivateKey key;

    private String accessToken;
    private Instant accessTokenExpires = Instant.EPOCH;

    FcmPushSender(DeviceRepository devices, @Value("${app.push.fcm.service-account-file}") String file) throws Exception {
        this.devices = devices;
        Map<String, Object> account = JSONObjectUtils.parse(Files.readString(Path.of(file)));
        this.projectId = (String) account.get("project_id");
        this.clientEmail = (String) account.get("client_email");
        this.tokenUri = (String) account.getOrDefault("token_uri", "https://oauth2.googleapis.com/token");
        String pem = ((String) account.get("private_key")).replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
        this.key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
    }

    @Override
    public void send(Collection<Device> targets, String title, String body, Map<String, String> data) {
        for (Device d : targets) {
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("token", d.token());
            message.put("data", data);
            message.put("android", Map.of("priority", "HIGH", "notification", Map.of("channel_id", "mealflow_orders")));
            try {
                http.post().uri("https://fcm.googleapis.com/v1/projects/" + projectId + "/messages:send")
                        .header("Authorization", "Bearer " + accessToken())
                        .contentType(MediaType.APPLICATION_JSON).body(Map.of("message", message)).retrieve().toBodilessEntity();
            } catch (HttpClientErrorException e) {
                String response = e.getResponseBodyAsString();
                if (response.contains("UNREGISTERED")) {
                    devices.deleteByToken(d.token());   // the app was removed
                } else {
                    throw e; // transient/rate-limit failures are retried by the durable outbox
                }
            }
        }
    }

    private synchronized String accessToken() {
        if (accessToken != null && Instant.now().isBefore(accessTokenExpires.minusSeconds(60))) return accessToken;
        try {
            Instant now = Instant.now();
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), new JWTClaimsSet.Builder()
                    .issuer(clientEmail).subject(clientEmail).audience(tokenUri).claim("scope", SCOPE)
                    .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(3600))).build());
            jwt.sign(new RSASSASigner(key));
            LinkedMultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer");
            form.add("assertion", jwt.serialize());
            @SuppressWarnings("unchecked")
            Map<String, Object> response = http.post().uri(tokenUri).contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(Map.class);
            accessToken = (String) response.get("access_token");
            accessTokenExpires = now.plusSeconds(((Number) response.getOrDefault("expires_in", 3600)).longValue());
            return accessToken;
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not sign the Firebase token request", e);
        }
    }
}
