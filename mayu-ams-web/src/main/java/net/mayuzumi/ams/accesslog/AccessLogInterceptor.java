package net.mayuzumi.ams.accesslog;

import java.util.Set;

import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import net.mayuzumi.ams.tenant.CurrentUser;

/**
 * ログインしている人が画面を見た（GET）・フォームを送った（POST など）ことを、処理のあとに記録する。
 *
 * <p>記録しないもの：ログインしていないリクエスト（ログインの画面など）、コントローラーでないもの（CSS・画像）、
 * 画面が裏で何度も呼ぶもの（{@link #SKIPPED_PATTERNS}）、出席率リストの先読み（{@link #PREFETCH_HEADER}）。
 */
class AccessLogInterceptor implements HandlerInterceptor {

    /** 画面が裏で何度も呼ぶ URL の形（ログインの確認、CSV の進み具合）。 */
    static final Set<String> SKIPPED_PATTERNS = Set.of("/session", "/csv/progress", "/csv/busy");

    /** 出席率リストのページ送りの先読み（page-prefetch.js）に付けるヘッダー。人が見たのではないので記録しない。 */
    static final String PREFETCH_HEADER = "X-AMS-Prefetch";

    private final AccessLogRecorder recorder;

    /**
     * オブジェクトの生成（{@link AccessLogWebConfig} が呼び出す）。
     *
     * @param recorder アクセスログを記録する部品
     */
    AccessLogInterceptor(AccessLogRecorder recorder) {
        this.recorder = recorder;
    }

    /**
     * 処理が終わったあとに記録する。
     *
     * @param request  今のリクエスト
     * @param response 応答（状態コードを読む）
     * @param handler  処理した部品
     * @param ex       処理中の例外（なければ {@code null}）
     */
    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        if (!(handler instanceof HandlerMethod) || request.getHeader(PREFETCH_HEADER) != null) {
            return;
        }
        if (!(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) instanceof String pattern)
                || SKIPPED_PATTERNS.contains(pattern)) {
            return;
        }
        CurrentUser.of(request).ifPresent(user -> {
            String method = request.getMethod();
            AccessEventType type = "GET".equals(method) || "HEAD".equals(method)
                    ? AccessEventType.VIEW : AccessEventType.CHANGE;
            int status = ex != null && response.getStatus() < 400 ? 500 : response.getStatus();
            recorder.record(request, user, type, method, pattern, status);
        });
    }
}
