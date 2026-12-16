package net.mayuzumi.ams.accesslog;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.event.InteractiveAuthenticationSuccessEvent;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import net.mayuzumi.ams.tenant.CurrentUser;

/**
 * アクセスログを 1 件ずつ記録する。
 *
 * <p>記録に失敗しても、利用者の操作は止めない（ログに警告を書くだけ。ユーザー ID などは書かない）。
 */
@Component
class AccessLogRecorder {

    /** ID サービス（OIDC）でのログインの戻り先の、URL の形（Spring Security が処理するので、画面の URL の形がない）。 */
    static final String OIDC_CALLBACK = "/login/oauth2/code/{registrationId}";

    private static final Logger log = LoggerFactory.getLogger(AccessLogRecorder.class);

    private final AccessLogRepository logs;
    private final AccessLogSettings settings;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param logs     アクセスログの読み書き
     * @param settings アクセスログの設定（残す日数）
     */
    AccessLogRecorder(AccessLogRepository logs, AccessLogSettings settings) {
        this.logs = logs;
        this.settings = settings;
    }

    /**
     * ログインを記録する（ID サービスでのログインと、デモのボタンでのログイン。どちらも Spring Security の
     * {@link InteractiveAuthenticationSuccessEvent} で知らせる）。あわせて、そのテナントの古い記録を消す。
     *
     * @param event ログインが済んだこと
     */
    @EventListener
    void onLogin(InteractiveAuthenticationSuccessEvent event) {
        CurrentUser.of(event.getAuthentication()).ifPresent(user -> {
            HttpServletRequest request = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a
                    ? a.getRequest() : null;
            String pattern = request != null
                    && request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) instanceof String p
                    ? p : OIDC_CALLBACK;
            record(request, user, AccessEventType.LOGIN, request == null ? "POST" : request.getMethod(), pattern, 200);
            try {
                logs.deleteOlderThan(user.tenant(), settings.retentionDays());
            } catch (DataAccessException e) {
                log.warn("古いアクセスログを消せませんでした: tenant={} {}", user.tenant().tenantCode(), e.toString());
            }
        });
    }

    /**
     * 1 件記録する。
     *
     * @param request     今のリクエスト（セッションの印を作る。なければ {@code null}）
     * @param user        ログインしている人
     * @param type        種類
     * @param method      HTTP のメソッド
     * @param pathPattern 画面（URL の形）
     * @param status      HTTP の状態コード
     */
    void record(HttpServletRequest request, CurrentUser user, AccessEventType type, String method, String pathPattern,
            int status) {
        try {
            logs.insert(user.tenant(), new AccessLogRepository.Entry(sessionHash(request), user.userId(),
                    user.role().code(), user.idpCode(), type, method, truncate(pathPattern, 200), status));
        } catch (DataAccessException e) {
            log.warn("アクセスログを記録できませんでした: tenant={} type={} {}", user.tenant().tenantCode(), type, e.toString());
        }
    }

    /**
     * セッションの印を作る（セッション ID の SHA-256 の先頭 16 文字。訪問の数を数えるため。元の ID には戻せない）。
     *
     * @param request 今のリクエスト（なければ {@code null}）
     * @return 印。セッションがなければ {@code null}
     */
    static String sessionHash(HttpServletRequest request) {
        HttpSession session = request == null ? null : request.getSession(false);
        if (session == null) {
            return null;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(session.getId().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
