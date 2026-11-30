// test-credit harness v2
package com.example.app.component.dependencies;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * The company login service, replaced by a WireMock server that publishes one signing key. The app checks
 * every JWT against that key for real; steps get tokens signed with it from tokenWithScopes(...).
 *
 * <p>Optional. Copy it into the dependencies package only for an app that checks JWTs as an OAuth2 resource
 * server, add a field and a login() method to Dependencies, and give it the property the app reads the key-set
 * address from. The signing library comes with spring-boot-starter-oauth2-resource-server. It was written during
 * a trial of this skill and ran twelve scenarios there.
 *
 * <p>An app that also validates the issuer (issuer-uri, a JwtIssuerValidator) or the audience, or reads another
 * claim such as roles, rejects tokens that lack them, so every authorised scenario would answer 401. Pass the
 * values the app expects to the longer constructor; they go into every token. Never loosen the app's own
 * security configuration to make a test pass.
 *
 * <p>It also serves /.well-known/openid-configuration, whose issuer is this server's own base URL, for an app
 * that sets issuer-uri (the app then finds its key set by discovery, and checks every token's iss against the
 * issuer). Such an app calls issuerUriProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri") on this
 * object in Dependencies; the property is then pointed at this server, and every token carries that issuer
 * unless the longer constructor was given another.
 */
public final class LoginDependency implements Dependency {

    private static final String KEYS_PATH = "/.well-known/jwks.json";
    private static final String DISCOVERY_PATH = "/.well-known/openid-configuration";

    private final String keysProperty;
    // Plain-text HTTP/2 is off, as in ApiDependency.
    private final WireMockServer server = new WireMockServer(options().dynamicPort().http2PlainDisabled(true));
    private final RSAKey signingKey;
    private final RSAKey unknownKey;
    private String issuer;
    private String issuerProperty;
    private final String audience;
    private final Map<String, Object> extraClaims;

    /** @param keysProperty the property the app reads the login service's key-set address from */
    public LoginDependency(String keysProperty) {
        this(keysProperty, null, null, Map.of());
    }

    /**
     * @param keysProperty the property the app reads the login service's key-set address from
     * @param issuer the iss claim the app expects, or null if it does not check one
     * @param audience the aud claim the app expects, or null if it does not check one
     * @param extraClaims other claims every token should carry, such as roles; may be empty
     */
    public LoginDependency(String keysProperty, String issuer, String audience, Map<String, Object> extraClaims) {
        this.keysProperty = keysProperty;
        this.issuer = issuer;
        this.audience = audience;
        this.extraClaims = new LinkedHashMap<>(extraClaims);
        try {
            this.signingKey = new RSAKeyGenerator(2048).keyID("component-test").generate();
            this.unknownKey = new RSAKeyGenerator(2048).keyID("component-test").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        server.start();
        publishKeys();
    }

    /**
     * For an app that sets issuer-uri: the property that holds it. It is pointed at this server, which serves
     * the discovery document for it, and tokens carry this server's base URL as their issuer, unless an
     * issuer was given to the constructor.
     */
    public LoginDependency issuerUriProperty(String issuerUriProperty) {
        this.issuerProperty = issuerUriProperty;
        if (issuer == null) {
            issuer = server.baseUrl();
        }
        return this;
    }

    /** The WireMock server itself. */
    public WireMockServer server() {
        return server;
    }

    // ---- helpers ----

    /** A valid bearer token carrying these scopes, as the login service would issue it. */
    public String tokenWithScopes(String... scopes) {
        return sign(signingKey, issuer, audience, String.join(" ", scopes));
    }

    /** A token with the right scopes but signed by a key the login service never published. */
    public String forgedTokenWithScopes(String... scopes) {
        return sign(unknownKey, issuer, audience, String.join(" ", scopes));
    }

    /** A token with the right key and scopes but another issuer, for apps that check the issuer. */
    public String tokenFromWrongIssuer(String... scopes) {
        return sign(signingKey, "https://not-the-login-service.invalid", audience, String.join(" ", scopes));
    }

    /** A token with the right key and scopes but another audience, for apps that check the audience. */
    public String tokenForWrongAudience(String... scopes) {
        return sign(signingKey, issuer, "not-this-app", String.join(" ", scopes));
    }

    /** A token that was valid but ran out a minute ago. */
    public String expiredTokenWithScopes(String... scopes) {
        return sign(signingKey, issuer, audience, String.join(" ", scopes), Instant.now().minusSeconds(660), Instant.now().minusSeconds(60));
    }

    private String sign(RSAKey key, String iss, String aud, String scope) {
        return sign(key, iss, aud, scope, Instant.now(), Instant.now().plusSeconds(600));
    }

    private String sign(RSAKey key, String iss, String aud, String scope, Instant issuedAt, Instant expires) {
        try {
            JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                    .subject("component-test-caller")
                    .claim("scope", scope)
                    .issueTime(Date.from(issuedAt))
                    .expirationTime(Date.from(expires));
            if (iss != null) {
                builder.issuer(iss);
            }
            if (aud != null) {
                builder.audience(aud);
            }
            extraClaims.forEach(builder::claim);
            JWTClaimsSet claims = builder.build();
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private void publishKeys() {
        server.stubFor(get(urlPathEqualTo(KEYS_PATH)).willReturn(okJson(new JWKSet(signingKey.toPublicJWK()).toString())));
        // What Spring Security reads when the app sets issuer-uri: the issuer must equal the address it was read from.
        server.stubFor(get(urlPathEqualTo(DISCOVERY_PATH)).willReturn(okJson("{\"issuer\":\"" + server.baseUrl()
                + "\",\"jwks_uri\":\"" + server.baseUrl() + KEYS_PATH
                + "\",\"subject_types_supported\":[\"public\"],\"id_token_signing_alg_values_supported\":[\"RS256\"]}")));
    }

    // ---- for the harness ----

    @Override
    public void pointTheAppAtIt(DynamicPropertyRegistry registry) {
        registry.add(keysProperty, () -> server.baseUrl() + KEYS_PATH);
        if (issuerProperty != null) {
            registry.add(issuerProperty, server::baseUrl);
        }
    }

    /** Every call the login service received, oldest first, for the failure report. */
    @Override
    public String describe() {
        List<com.github.tomakehurst.wiremock.stubbing.ServeEvent> events = new java.util.ArrayList<>(server.getAllServeEvents());
        java.util.Collections.reverse(events);
        StringBuilder text = new StringBuilder("login (JWT key set) received " + events.size() + " call(s):");
        events.forEach(event -> text.append("\n  ").append(event.getRequest().getMethod()).append(' ').append(event.getRequest().getUrl())
                .append(event.getWasMatched() ? "" : "  -> NO STUB MATCHED"));
        return text.toString();
    }

    @Override
    public void reset() {
        server.resetAll();
        publishKeys();
    }

    @Override
    public void check() {
        List<String> unanswered = server.findAllUnmatchedRequests().stream()
                .map(call -> call.getMethod() + " " + call.getUrl()).collect(Collectors.toList());
        if (!unanswered.isEmpty()) {
            throw new AssertionError("login was called, but the scenario never said how it should answer: " + unanswered);
        }
    }
}
