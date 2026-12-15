package net.mayuzumi.ams.tenant;

import java.io.IOException;
import java.util.Optional;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * セッションのログインから、リクエストのログインしている人（{@link CurrentUser}）を決める（本番用）。
 *
 * <p>リクエストのたびに、ログインの登録（{@code t_user_identities}）とユーザーを DB から読み直し（{@link LoginService#reload}）、
 * 削除されていればセッションを終わらせて、テナントのログイン画面に戻す。続けられるときは、決まった人をリクエストの属性に入れる
 * （{@link TenantArgumentResolver#ATTRIBUTE}）。CSS と画像のリクエストでは何もしない。
 */
class CurrentUserFilter extends OncePerRequestFilter {

    private final LoginService login;

    /**
     * オブジェクトの生成（{@link LoginSecurityConfig} が呼び出す）。
     *
     * @param login ログインしている人を決める部品
     */
    CurrentUserFilter(LoginService login) {
        this.login = login;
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
     * ログインしている人を読み直し、リクエストの属性に入れる。
     *
     * @param request  今のリクエスト
     * @param response 応答（ログインを終わらせるときは、ログイン画面へのリダイレクト）
     * @param chain    次のフィルター
     * @throws ServletException 次の処理が失敗したとき
     * @throws IOException      応答を書けなかったとき
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof LoginUser loginUser) {
            CurrentUser saved = loginUser.currentUser();
            Optional<CurrentUser> user = login.reload(saved, loginUser.idpSubject());
            if (user.isEmpty()) {
                HttpSession session = request.getSession(false);
                if (session != null) {
                    session.invalidate();
                }
                SecurityContextHolder.clearContext();
                response.sendRedirect("/login/" + saved.tenant().tenantCode());
                return;
            }
            login.touch(user.get());
            request.setAttribute(TenantArgumentResolver.ATTRIBUTE, user.get());
        }
        chain.doFilter(request, response);
    }
}
