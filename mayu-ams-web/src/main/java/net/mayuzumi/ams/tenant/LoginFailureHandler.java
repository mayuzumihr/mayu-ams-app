package net.mayuzumi.ams.tenant;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * ID サービスでのログインが失敗したときの行き先を、理由で分ける。
 *
 * <ul>
 *   <li>アカウントが出席管理システムに登録されていない（{@link LoginOidcUserService#DENIED}）：今までどおり「利用できません」の画面
 *       （{@link LoginController#DENIED_PATH}。ログインしたアカウントを出す）</li>
 *   <li>ほかの理由（ログインの途中の情報が見つからない・期限を過ぎた、ID サービスの画面でやめた、ID サービスとの通信の失敗など）で、
 *       同じブラウザーの別の画面ですでにログインしている：トップ画面（{@code /}）</li>
 *   <li>ほかの理由で、ログインしていない：{@code /login?failed=1}（「ログインを完了できませんでした…」を出す。{@link LoginController}）</li>
 * </ul>
 * 失敗の詳しい中身（例外の文・合言葉・ID サービスから返ってきた値）は画面に出さない。ログ（INFO）には、エラーのコードだけを残す
 * （だれの・どのテナントかは書かない）。行き先はここで決めた場所だけで、URL やヘッダーからは決めない。
 * 本番のセキュリティの設定（{@link LoginSecurityConfig}）だけで使う。
 */
final class LoginFailureHandler implements AuthenticationFailureHandler {

    /** ログイン画面で「ログインを完了できませんでした…」を出す印のパラメーターの名前。 */
    static final String FAILED_PARAM = "failed";

    private static final Logger log = LoggerFactory.getLogger(LoginFailureHandler.class);

    private final AuthenticationFailureHandler denied = new SimpleUrlAuthenticationFailureHandler(LoginController.DENIED_PATH);
    private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();

    /**
     * オブジェクトの生成（{@link LoginSecurityConfig} が呼び出す）。
     */
    LoginFailureHandler() {
    }

    /**
     * ログインの失敗に答える。
     *
     * @param request   ID サービスから戻ってきたリクエスト
     * @param response  応答（行き先へのリダイレクト）
     * @param exception 失敗の理由
     * @throws IOException      応答を書けなかったとき
     * @throws ServletException 「利用できません」の画面に移れなかったとき
     */
    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException exception) throws IOException, ServletException {
        if (exception instanceof OAuth2AuthenticationException e
                && LoginOidcUserService.DENIED.equals(e.getError().getErrorCode())) {
            denied.onAuthenticationFailure(request, response, exception);
            return;
        }
        String code = exception instanceof OAuth2AuthenticationException e ? e.getError().getErrorCode()
                : exception.getClass().getSimpleName();
        boolean loggedIn = loggedIn(request);
        log.info("ID サービスでのログインを完了できませんでした（理由：{}、すでにログインしている：{}）", code, loggedIn);
        response.sendRedirect(request.getContextPath()
                + (loggedIn ? "/" : "/login?" + FAILED_PARAM + "=1"));
    }

    // このブラウザーのセッションが、すでにログインしているか（別の画面でログインしたとき）。
    // 失敗のときは Spring Security がこのリクエストのログインの情報を消してから呼ぶので、セッションに置いたものを読む
    private boolean loggedIn(HttpServletRequest request) {
        if (!contexts.containsContext(request)) {
            return false;
        }
        Authentication authentication = contexts.loadDeferredContext(request).get().getAuthentication();
        return authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof LoginUser;
    }
}
