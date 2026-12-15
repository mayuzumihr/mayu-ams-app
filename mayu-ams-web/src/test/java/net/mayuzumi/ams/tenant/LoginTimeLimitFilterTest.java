package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

/** ログインから 8 時間で、操作を続けていてもログインを切る */
class LoginTimeLimitFilterTest {

    private static final Instant LOGIN = Instant.parse("2026-11-05T00:00:00Z");
    private static final Duration MAX = Duration.ofHours(8);

    private final MockHttpSession session = new MockHttpSession();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void login() {
        CurrentUser user = new CurrentUser(new TenantContext("NEEC"), "u1", "u1", null, CurrentUser.LOCAL_IDP,
                new Role("TEACHER", "一般教員", 5, false, true, 0, 0, 0, 0));
        OidcIdToken token = new OidcIdToken("token", LOGIN, LOGIN.plusSeconds(600), Map.of("sub", "u1"));
        LoginUser principal = new LoginUser(user, new DefaultOidcUser(List.of(), token));
        SecurityContextHolder.getContext()
                .setAuthentication(new OAuth2AuthenticationToken(principal, List.of(), "NEEC.TEST"));
    }

    /** その時刻にリクエストを送る。次のフィルターまで進んだら true */
    private boolean request(Instant at, MockHttpServletResponse response) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/lectures");
        request.setSession(session);
        MockFilterChain chain = new MockFilterChain();
        new LoginTimeLimitFilter(MAX, Clock.fixed(at, ZoneOffset.UTC)).doFilter(request, response, chain);
        return chain.getRequest() != null;
    }

    @Test
    void logsOutEightHoursAfterLogin() throws Exception {
        login();
        // 最初のリクエストでログインの時刻を記録する
        assertThat(request(LOGIN, new MockHttpServletResponse())).isTrue();
        assertThat(session.getAttribute(LoginTimeLimitFilter.LOGIN_AT)).isEqualTo(LOGIN.toEpochMilli());

        // 操作を続けていても、時刻は変えない。8 時間の直前までは使える
        assertThat(request(LOGIN.plus(Duration.ofHours(4)), new MockHttpServletResponse())).isTrue();
        assertThat(request(LOGIN.plus(MAX).minusSeconds(1), new MockHttpServletResponse())).isTrue();
        assertThat(session.getAttribute(LoginTimeLimitFilter.LOGIN_AT)).isEqualTo(LOGIN.toEpochMilli());

        // 8 時間たったら、セッションを終わらせてテナントのログイン画面へ
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(request(LOGIN.plus(MAX), response)).isFalse();
        assertThat(response.getRedirectedUrl()).isEqualTo("/login/NEEC");
        assertThat(session.isInvalid()).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void ignoresRequestsWithoutLogin() throws Exception {
        // ログインしていないリクエスト（ログイン画面など）は、時刻を記録しない
        assertThat(request(LOGIN, new MockHttpServletResponse())).isTrue();
        assertThat(session.getAttribute(LoginTimeLimitFilter.LOGIN_AT)).isNull();
    }
}
