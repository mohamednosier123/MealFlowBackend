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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Firebase Cloud Messaging through the HTTP v1 API, authenticated with a service account (no extra library).
 *
 * <p>The key can arrive two ways, and the first one is the one to use on a container platform because it needs no
 * mounted volume: {@code FCM_SERVICE_ACCOUNT_JSON} holds the whole service-account file as one line, and
 * {@code FCM_SERVICE_ACCOUNT_FILE} holds a path for local runs. Turning it on is {@code FCM_ENABLED=true}; with no key
 * the API still starts and push is only logged, so a missing or broken key never takes the app down.
 */
@Component
@ConditionalOnProperty(name = "app.push.fcm.enabled", havingValue = "true")
class FcmPushSender implements PushSender {

    private static final Logger log = LoggerFactory.getLogger(FcmPushSender.class);
    private static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
    private static final String OPEN_TARGET = "com.app.mealflow.OPEN_TARGET";

    private final DeviceRepository devices;
    private final RestClient http = RestClient.create();
    private String projectId;
    private String clientEmail;
    private String tokenUri;
    private PrivateKey key;
    private String unavailable;

    private String accessToken;
    private Instant accessTokenExpires = Instant.EPOCH;

    FcmPushSender(DeviceRepository devices,
                  @Value("${FCM_SERVICE_ACCOUNT_JSON:${app.push.fcm.service-account-json:}}") String accountJson,
                  @Value("${FCM_SERVICE_ACCOUNT_FILE:${app.push.fcm.service-account-file:}}") String file,
                  @Value("${FCM_PROJECT_ID:${app.push.fcm.project-id:}}") String projectOverride) throws Exception {
        this.devices = devices;
        try {
            String source = accountJson;
            if (source == null || source.isBlank()) {
                if (file == null || file.isBlank()) throw new IllegalStateException(
                        "no service account: set FCM_SERVICE_ACCOUNT_JSON to the whole key file on one line");
                source = Files.readString(Path.of(file.trim()));
            }
            Map<String, Object> account = JSONObjectUtils.parse(source.trim());
            String fromKey = (String) account.get("project_id");
            this.projectId = projectOverride == null || projectOverride.isBlank() ? fromKey : projectOverride.trim();
            this.clientEmail = (String) account.get("client_email");
            this.tokenUri = (String) account.getOrDefault("token_uri", "https://oauth2.googleapis.com/token");
            String pem = ((String) account.get("private_key")).replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
            this.key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
            if (projectId == null || projectId.isBlank()) throw new IllegalStateException("the service account has no project_id");
            log.info("Push is on: Firebase project {}", projectId);
        } catch (Exception e) {
            // A broken key must not take the API down: the app keeps working and the problem is loud in the log.
            this.unavailable = e.getMessage();
            log.error("Push is enabled but the Firebase key could not be read, messages will only be logged: {}", e.getMessage());
        }
    }

    @Override
    public void send(Collection<Device> targets, String title, String body, Map<String, String> data) {
        if (targets.isEmpty()) return;
        if (unavailable != null) {
            log.warn("Push not sent ({}): {} - {}", unavailable, title, body);
            return;
        }
        String token = accessToken();
        for (Device d : targets) {
            Map<String, Object> notification = new LinkedHashMap<>();
            notification.put("title", title == null ? "" : title);
            notification.put("body", body == null ? "" : body);
            Map<String, Object> androidNotification = new LinkedHashMap<>();
            androidNotification.put("channel_id", "mealflow_orders");
            androidNotification.put("sound", "default");
            // Where a tap lands: the app routes on this action and reads targetType/targetId from the data payload, so
            // opening a notification about an order shows that order instead of the home screen.
            androidNotification.put("click_action", OPEN_TARGET);
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("token", d.token());
            message.put("notification", notification);
            if (data != null && !data.isEmpty()) message.put("data", data);
            message.put("android", Map.of("priority", "HIGH", "notification", androidNotification));
            try {
                http.post().uri("https://fcm.googleapis.com/v1/projects/" + projectId + "/messages:send")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).body(Map.of("message", message)).retrieve().toBodilessEntity();
            } catch (HttpClientErrorException e) {
                String response = String.valueOf(e.getResponseBodyAsString());
                boolean gone = response.contains("UNREGISTERED") || response.contains("NOT_FOUND") || response.contains("INVALID_ARGUMENT");
                if (gone) {
                    // The app was removed or the token no longer belongs to a live install: stop sending to it.
                    log.info("Dropping a device token Firebase rejected: {}", response);
                    devices.deleteByToken(d.token());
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
