package net.mayuzumi.ams.tenant;

import java.io.IOException;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.csrf.CsrfException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 古くなった画面からフォームを送ったとき（CSRF のトークンが合わないとき）、エラー画面（403）ではなく、ログイン画面かトップ画面に戻す。
 *
 * <p>CSRF のトークンは、セッションが消えたとき（同じブラウザーの別の画面でログアウトした、操作がなく 30 分たった、ログインから 8 時間たった）と、
 * 同じブラウザーの別の画面でログインし直したとき（Spring Security はログインのたびにトークンを新しくする）に変わるので、
 * 残っている画面のフォームのトークンが合わなくなり、Spring Security が拒む。そのときの行き先：
 * <ul>
 *   <li>ログインしていない（セッションが消えている）：ログアウトのフォームなら、ログアウトしたあとと同じ {@code /login}。
 *       ほかのフォームなら {@code /login?expired=1}（「ログインが切れたため…」を出す。{@link LoginController}）</li>
 *   <li>ログインしている（別の画面でログインし直したなど）：ログアウトのフォームなら {@code /?stale=logout}
 *       （トップ画面を開いたら「ログアウトはまだ完了していません…ログアウトしますか？」のダイアログを出す。
 *       ダイアログのボタンは新しいトークンで送るので、そのままログアウトできる）。
 *       ほかのフォームなら {@code /?stale=1}（トップ画面に「画面が古くなっていたため…」を出す）</li>
 * </ul>
 * どの場合もフォームの内容は処理しない（守りの本体は「トークンが合わない送信を処理しないこと」で、それは変えない。
 * ほかのサイトからの送信でも、ログイン画面かトップ画面に移るだけで、何も行われない）。行き先はここで決めた場所だけで、URL やヘッダーからは決めない。
 * CSRF 以外で拒んだときは、今までどおり 403 にする。本番のセキュリティの設定（{@link LoginSecurityConfig}）だけで使う。
 */
public final class StaleFormAccessDeniedHandler implements AccessDeniedHandler {

    /** ログイン画面で「ログインが切れたため…」を出す印のパラメーターの名前。 */
    static final String EXPIRED_PARAM = "expired";

    /** トップ画面で「画面が古くなっていたため…」を出す印のパラメーターの名前（{@code home} パッケージのトップ画面が読む）。 */
    public static final String STALE_PARAM = "stale";

    /** {@link #STALE_PARAM} の値のうち、ログアウトのフォームだったことを表す値（トップ画面がログアウトのダイアログを出す）。 */
    public static final String STALE_LOGOUT = "logout";

    private final AccessDeniedHandler fallback = new AccessDeniedHandlerImpl();

    /**
     * オブジェクトの生成（{@link LoginSecurityConfig} が呼び出す）。
     */
    StaleFormAccessDeniedHandler() {
    }

    /**
     * 拒んだリクエストに答える。
     *
     * @param request  拒んだリクエスト
     * @param response 応答（ログイン画面かトップ画面へのリダイレクトか、403）
     * @param denied   拒んだ理由
     * @throws IOException      応答を書けなかったとき
     * @throws ServletException 403 の画面に切り替えられなかったとき
     */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException denied)
            throws IOException, ServletException {
        if (!(denied instanceof CsrfException)) {
            fallback.handle(request, response, denied);
            return;
        }
        String context = request.getContextPath();
        boolean logout = request.getRequestURI().equals(context + "/logout");
        if (loggedIn()) {
            response.sendRedirect(context + "/?" + STALE_PARAM + "=" + (logout ? STALE_LOGOUT : "1"));
            return;
        }
        response.sendRedirect(context + (logout ? "/login" : "/login?" + EXPIRED_PARAM + "=1"));
    }

    // セッションのログインが残っているか（CSRF を確かめる時点では、ログインしていなければ匿名の印もまだない）
    private static boolean loggedIn() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken);
    }
}
