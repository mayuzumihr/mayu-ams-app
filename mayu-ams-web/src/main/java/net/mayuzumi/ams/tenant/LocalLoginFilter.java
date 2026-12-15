package net.mayuzumi.ams.tenant;

import java.io.IOException;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 開発用（local プロファイル）のログイン。設定 {@code ams.local} のユーザーとしてログインしたことにする。
 *
 * <p>そのユーザーが {@code t_users} になければ、「利用できません」画面にする。
 * Cloud Run で local を使えないことは、{@code LocalSecurityConfig} で確かめている。
 */
@Component
@Profile("local")
class LocalLoginFilter extends OncePerRequestFilter {

    private final LoginService login;
    private final String tenantCode;
    private final String userId;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param login      ログインしている人を決める部品
     * @param tenantCode ログインしたことにするテナント（設定 {@code ams.local.tenant-code}）
     * @param userId     ログインしたことにするユーザー（設定 {@code ams.local.user-id}。環境変数 {@code AMS_LOCAL_USER_ID} で変えられる）
     */
    LocalLoginFilter(LoginService login,
            @Value("${ams.local.tenant-code}") String tenantCode,
            @Value("${ams.local.user-id}") String userId) {
        this.login = login;
        this.tenantCode = tenantCode;
        this.userId = userId;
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
     * 設定のユーザーをリクエストの属性に入れる（リクエストのたびに DB から読む）。
     *
     * @param request  今のリクエスト
     * @param response 応答
     * @param chain    次のフィルター
     * @throws ServletException 次の処理が失敗したとき
     * @throws IOException      応答を書けなかったとき
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<CurrentUser> user = login.loginAs(tenantCode, userId);
        if (user.isEmpty()) {
            LoginController.forwardDenied(request, response, tenantCode + " / " + userId);
            return;
        }
        request.setAttribute(TenantArgumentResolver.ATTRIBUTE, user.get());
        chain.doFilter(request, response);
    }
}
