package net.mayuzumi.ams.tenant;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * ログインしてから決まった時間（本番は 8 時間、設定 {@code ams.login.max-duration}）がたったら、操作を続けていてもログインを切る。
 *
 * <p>操作がないときに切れる時間（{@code server.servlet.session.timeout}）とは別の上限。
 * ログインの時刻は、ログインしてから最初のリクエストでセッションに記録する（この機能を入れる前のセッションも、そこから数える）。
 * 時刻はセッションの中だけで使うので、DB の {@code NOW()} ではなく Java の時計で数える。
 * 本番のセキュリティの設定（{@link LoginSecurityConfig}）だけで使い、開発用の起動（local）には入らない。
 */
class LoginTimeLimitFilter extends OncePerRequestFilter {

    /** セッションに入れるログインの時刻（エポックからのミリ秒）の名前。 */
    static final String LOGIN_AT = LoginTimeLimitFilter.class.getName() + ".loginAt";

    private final Duration maxDuration;
    private final Clock clock;

    /**
     * オブジェクトの生成（{@link LoginSecurityConfig} が呼び出す、テストでは時計を差し替える）。
     *
     * @param maxDuration ログインからの上限の時間
     * @param clock       今の時刻を読む時計
     */
    LoginTimeLimitFilter(Duration maxDuration, Clock clock) {
        this.maxDuration = maxDuration;
        this.clock = clock;
    }

    /**
     * このリクエストで何もしないかを判定する。
     *
     * @param request 今のリクエスト
     * @return CSS（{@code /css/}）と画像（{@code /img/}）なら {@code true}
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri.startsWith("/css/") || uri.startsWith("/img/");
    }

    /**
     * ログインの時刻を記録し、上限を過ぎていればセッションを消してテナントのログイン画面に戻す。
     *
     * @param request  今のリクエスト
     * @param response 応答（上限を過ぎたときは、ログイン画面へのリダイレクト）
     * @param chain    次のフィルター
     * @throws ServletException 次の処理が失敗したとき
     * @throws IOException      応答を書けなかったとき
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        HttpSession session = request.getSession(false);
        if (session != null && authentication != null && authentication.getPrincipal() instanceof LoginUser loginUser) {
            long now = clock.millis();
            if (!(session.getAttribute(LOGIN_AT) instanceof Long loginAt)) {
                session.setAttribute(LOGIN_AT, now);
            } else if (now - loginAt >= maxDuration.toMillis()) {
                session.invalidate();
                SecurityContextHolder.clearContext();
                response.sendRedirect("/login/" + loginUser.currentUser().tenant().tenantCode());
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
