package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.web.csrf.InvalidCsrfTokenException;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.security.web.csrf.MissingCsrfTokenException;

/**
 * 古くなった画面から送ったフォーム（StaleFormAccessDeniedHandler）の行き先。
 * CSRF のエラーだけをログイン画面かトップ画面に戻し、ほかの拒否は 403 のまま
 */
class StaleFormAccessDeniedHandlerTest {

    private final StaleFormAccessDeniedHandler handler = new StaleFormAccessDeniedHandler();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void logIn() {
        CurrentUser user = new CurrentUser(new TenantContext("NEEC"), "stf", "stf", null, "GOOGLE",
                new Role("TEACHER", "一般教員", 5, false, true, 0, 0, 0, 0));
        OidcIdToken token = new OidcIdToken("token", Instant.now(), Instant.now().plusSeconds(600), Map.of("sub", "stf"));
        SecurityContextHolder.getContext().setAuthentication(new OAuth2AuthenticationToken(
                new LoginUser(user, new DefaultOidcUser(List.of(), token), null), List.of(), "NEEC.GOOGLE"));
    }

    private MockHttpServletResponse deny(String uri, AccessDeniedException denied) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.handle(new MockHttpServletRequest("POST", uri), response, denied);
        return response;
    }

    private static AccessDeniedException csrf() {
        return new InvalidCsrfTokenException(new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "new"), "old");
    }

    @Test
    void csrfErrorsGoToTheLoginPageOrTheTopPage() throws Exception {
        // ログインしていない（セッションが消えた）
        assertThat(deny("/logout", csrf()).getRedirectedUrl()).isEqualTo("/login");
        assertThat(deny("/students/new", new MissingCsrfTokenException("x")).getRedirectedUrl()).isEqualTo("/login?expired=1");
        // ログインしている（別の画面でログインし直した、ほかのサイトからの送信など）
        logIn();
        // ログアウトのフォームは、トップ画面でログアウトのダイアログを出す印
        assertThat(deny("/logout", csrf()).getRedirectedUrl()).isEqualTo("/?stale=logout");
        assertThat(deny("/students/new", csrf()).getRedirectedUrl()).isEqualTo("/?stale=1");
    }

    @Test
    void otherRefusalsStayForbidden() throws Exception {
        logIn();
        MockHttpServletResponse response = deny("/settings/roles", new AccessDeniedException("no"));
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getRedirectedUrl()).isNull();
    }
}
