package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

/**
 * ログインの途中の情報を、合言葉ごとにセッションに置く（PendingLoginRepository）。
 * 同じブラウザーの 2 つの画面から同時にログインしても両方を続けられ、1 回だけ使える・数の上限・期限を守る
 */
class PendingLoginRepositoryTest {

    /** 進められる時計 */
    private static final class TestClock extends Clock {
        long millis = 1_000_000;

        @Override
        public long millis() {
            return millis;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    private final TestClock clock = new TestClock();
    // application.yaml の ams.login.pending と同じ値（5 つまで・10 分）
    private static final LoginSettings.Pending SETTINGS = new LoginSettings.Pending(5, Duration.ofMinutes(10));

    private final PendingLoginRepository repository = new PendingLoginRepository(clock, SETTINGS);
    private final MockHttpSession session = new MockHttpSession();

    private static OAuth2AuthorizationRequest login(String state) {
        return OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
                .clientId("client")
                .redirectUri("https://example.test/login/oauth2/code/NEEC.GOOGLE")
                .state(state)
                .build();
    }

    // 「ログイン」を押したリクエスト
    private void start(String state) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/oauth2/authorization/NEEC.GOOGLE");
        request.setSession(session);
        repository.saveAuthorizationRequest(login(state), request, new MockHttpServletResponse());
    }

    // ID サービスから戻ってきたリクエスト
    private MockHttpServletRequest back(String state) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/NEEC.GOOGLE");
        request.setSession(session);
        if (state != null) {
            request.setParameter("state", state);
        }
        return request;
    }

    private OAuth2AuthorizationRequest finish(String state) {
        return repository.removeAuthorizationRequest(back(state), new MockHttpServletResponse());
    }

    private long pendingCount() {
        return Collections.list(session.getAttributeNames()).stream()
                .filter(name -> name.startsWith(PendingLoginRepository.PREFIX)).count();
    }

    @Test
    void twoScreensCanBothFinishAndEachOnlyOnce() {
        // 2 つの画面で続けて「ログイン」を押しても、先の画面の情報は上書きされない
        start("first");
        start("second");
        assertThat(repository.loadAuthorizationRequest(back("first")).getState()).isEqualTo("first");
        assertThat(finish("first").getState()).isEqualTo("first");
        assertThat(finish("second").getState()).isEqualTo("second");
        // 1 回使ったら消す（同じ合言葉で 2 回ログインできない）
        assertThat(finish("first")).isNull();
        assertThat(repository.loadAuthorizationRequest(back("second"))).isNull();
        assertThat(pendingCount()).isZero();
    }

    @Test
    void unknownMissingOrTooLongStateIsNotFound() {
        start("known");
        assertThat(finish("unknown")).isNull();
        assertThat(finish(null)).isNull();
        assertThat(finish("")).isNull();
        assertThat(finish("x".repeat(101))).isNull();
        // セッションがないとき
        MockHttpServletRequest noSession = new MockHttpServletRequest("GET", "/login/oauth2/code/NEEC.GOOGLE");
        noSession.setParameter("state", "known");
        assertThat(repository.loadAuthorizationRequest(noSession)).isNull();
        assertThat(finish("known")).isNotNull();
    }

    @Test
    void keepsAtMostTheNewestPending() {
        // 上限を超えたら、古いものから捨てる
        for (int i = 0; i <= SETTINGS.maxCount(); i++) {
            clock.millis += 1;
            start("s" + i);
        }
        assertThat(pendingCount()).isEqualTo(SETTINGS.maxCount());
        assertThat(finish("s0")).isNull();
        for (int i = 1; i <= SETTINGS.maxCount(); i++) {
            assertThat(finish("s" + i)).isNotNull();
        }
    }

    @Test
    void expiredPendingCannotBeUsedAndIsRemoved() {
        start("old");
        clock.millis += SETTINGS.maxAge().toMillis();
        start("young");
        // ちょうど期限までは使える。過ぎたら使えず、見つけたら消す
        assertThat(repository.loadAuthorizationRequest(back("old"))).isNotNull();
        clock.millis += 1;
        assertThat(repository.loadAuthorizationRequest(back("old"))).isNull();
        assertThat(finish("old")).isNull();
        assertThat(session.getAttribute(PendingLoginRepository.PREFIX + "old")).isNull();
        // 新しく押したときも、期限を過ぎたものを消す
        start("other");
        clock.millis += SETTINGS.maxAge().toMillis() + 1;
        start("newest");
        assertThat(pendingCount()).isEqualTo(1);
        assertThat(finish("newest")).isNotNull();
    }

    @Test
    void savingNothingRemovesTheMatchingPending() {
        start("one");
        repository.saveAuthorizationRequest(null, back("one"), new MockHttpServletResponse());
        assertThat(pendingCount()).isZero();
    }
}
