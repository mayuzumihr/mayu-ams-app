package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

class LoginSecurityConfigTest {

    private final ClientRegistration google = ClientRegistration.withRegistrationId("NEEC.GOOGLE")
            .clientId("client")
            .clientSecret("dummy")
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
            .scope("openid", "email", "profile")
            .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
            .tokenUri("https://oauth2.googleapis.com/token")
            .jwkSetUri("https://www.googleapis.com/oauth2/v3/certs")
            .build();

    @Test
    void asksToSelectAccountEveryTime() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/oauth2/authorization/NEEC.GOOGLE");
        request.setServletPath("/oauth2/authorization/NEEC.GOOGLE");

        OAuth2AuthorizationRequest authorization = LoginSecurityConfig
                .selectAccountResolver(new InMemoryClientRegistrationRepository(google))
                .resolve(request);

        assertThat(authorization).isNotNull();
        assertThat(authorization.getAuthorizationRequestUri()).contains("prompt=select_account");
        // もとからの PKCE と nonce は消えない
        assertThat(authorization.getAuthorizationRequestUri()).contains("code_challenge=", "nonce=");
    }
}
