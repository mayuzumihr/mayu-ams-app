package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.web.WebAttributes;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

/**
 * ID サービスでのログインが失敗したときの行き先（LoginFailureHandler）。
 * 登録されていないアカウントだけを「利用できません」に、ほかはログイン画面か（別の画面でログインしていれば）トップ画面へ
 */
class LoginFailureHandlerTest {

    private final LoginFailureHandler handler = new LoginFailureHandler();
    private final MockHttpSession session = new MockHttpSession();

    private MockHttpServletResponse fail(String errorCode) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/NEEC.GOOGLE");
        request.setSession(session);
        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationFailure(request, response,
                new OAuth2AuthenticationException(new OAuth2Error(errorCode, "secret-detail", null)));
        return response;
    }

    // 同じブラウザーの別の画面でログインしたことにする（セッションにログインを置く）
    private void loggedInElsewhere() {
        CurrentUser user = new CurrentUser(new TenantContext("NEEC"), "stf", "stf", null, "GOOGLE",
                new Role("TEACHER", "一般教員", 5, false, true, 0, 0, 0, 0));
        OidcIdToken token = new OidcIdToken("token", Instant.now(), Instant.now().plusSeconds(600), Map.of("sub", "stf"));
        Authentication authentication = new OAuth2AuthenticationToken(
                new LoginUser(user, new DefaultOidcUser(List.of(), token), null), List.of(), "NEEC.GOOGLE");
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(authentication));
    }

    @Test
    void unregisteredAccountStillGoesToTheDeniedPage() throws Exception {
        MockHttpServletResponse response = fail(LoginOidcUserService.DENIED);
        assertThat(response.getRedirectedUrl()).isEqualTo(LoginController.DENIED_PATH);
        assertThat(session.getAttribute(WebAttributes.AUTHENTICATION_EXCEPTION)).isNotNull();
        // 別の画面でログインしていても、登録されていないアカウントのことは知らせる
        loggedInElsewhere();
        assertThat(fail(LoginOidcUserService.DENIED).getRedirectedUrl()).isEqualTo(LoginController.DENIED_PATH);
    }

    @Test
    void otherFailuresGoBackToTheLoginPageWithoutDetails() throws Exception {
        for (String code : new String[] {"authorization_request_not_found", "invalid_state_parameter", "invalid_token_response"}) {
            MockHttpServletResponse response = fail(code);
            assertThat(response.getRedirectedUrl()).isEqualTo("/login?failed=1");
            assertThat(response.getRedirectedUrl()).doesNotContain("secret");
        }
        // 「利用できません」の画面に出すための例外も置かない
        assertThat(session.getAttribute(WebAttributes.AUTHENTICATION_EXCEPTION)).isNull();
    }

    @Test
    void otherFailuresGoToTheTopPageWhenAlreadyLoggedInElsewhere() throws Exception {
        loggedInElsewhere();
        assertThat(fail("authorization_request_not_found").getRedirectedUrl()).isEqualTo("/");
    }
}
