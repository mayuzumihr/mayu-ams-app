package net.mayuzumi.ams.tenant;

import java.io.Serial;
import java.io.Serializable;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * ID サービスでのログインの途中の情報（合言葉 {@code state} など）を、セッションに合言葉ごとに置く。
 *
 * <p>Spring Security の既定（{@code HttpSessionOAuth2AuthorizationRequestRepository}）は、セッションに 1 つだけ置くので、
 * 同じブラウザーの 2 つの画面でほぼ同時に「ログイン」を押すと、あとの画面の情報で上書きされ、先の画面が戻ってきたときにログインが失敗した。
 * ここでは合言葉ごとに別の名前で置くので、どちらの画面のログインも続けられる（同時に押しても、別々の値になるので上書きし合わない）。
 *
 * <p>守ること（2026-11-24 に利用者と確かめた。どれも既定と同じ安全さを保つため）：
 * <ul>
 *   <li>置くのはそのブラウザーのセッションの中だけ。合言葉は Spring Security が 1 回ごとに乱数で作る</li>
 *   <li>1 回使ったら消す（同じ合言葉で 2 回ログインできない）</li>
 *   <li>1 つのセッションに {@code ams.login.pending.max-count}（今は 5）個まで（超えたら古いものから捨てる）</li>
 *   <li>作ってから {@code ams.login.pending.max-age}（今は 10 分）を過ぎたものは使えない（見つけたら消す）</li>
 * </ul>
 * 本番のセキュリティの設定（{@link LoginSecurityConfig}）だけで使う。値はセッション（Spring Session、DB の {@code SPRING_SESSION_ATTRIBUTES}）に入る。
 */
final class PendingLoginRepository implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

    /** セッションの値の名前の前置き（そのあとに合言葉を付ける）。 */
    static final String PREFIX = PendingLoginRepository.class.getName() + ".";

    // 合言葉として受ける長さの上限（Spring Security が作るものは 43 文字。値の名前の列〈200 文字〉に収めるため）
    private static final int MAX_STATE_LENGTH = 100;

    private final Clock clock;
    // 1 つのセッションに置ける数と、使える時間（作ってから、ID サービスの画面でアカウントを選ぶあいだ）
    private final int maxCount;
    private final Duration maxAge;

    /**
     * オブジェクトの生成（{@link LoginSecurityConfig} が呼び出す、テストでは時計を差し替える）。
     *
     * @param clock    今の時刻を読む時計
     * @param settings 置ける数と使える時間（{@code ams.login.pending}）
     */
    PendingLoginRepository(Clock clock, LoginSettings.Pending settings) {
        this.clock = clock;
        this.maxCount = settings.maxCount();
        this.maxAge = settings.maxAge();
    }

    /**
     * セッションに置く途中の情報 1 つ。
     *
     * @param request   ログインの途中の情報
     * @param createdAt 作った時刻（エポックからのミリ秒）
     */
    record Pending(OAuth2AuthorizationRequest request, long createdAt) implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
    }

    /**
     * ID サービスから戻ってきたリクエストの合言葉に合う途中の情報を返す（消さない）。
     *
     * @param request ID サービスから戻ってきたリクエスト
     * @return 合う途中の情報。なければ（期限を過ぎていれば）{@code null}
     */
    @Override
    public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
        String name = nameOf(request);
        HttpSession session = request.getSession(false);
        if (name == null || session == null || !(session.getAttribute(name) instanceof Pending pending)
                || expired(pending)) {
            return null;
        }
        return pending.request();
    }

    /**
     * 途中の情報をセッションに置く。期限を過ぎたものは消し、{@code ams.login.pending.max-count} 個を超えるときは古いものから消す。
     *
     * @param authorizationRequest 置く途中の情報（{@code null} なら、リクエストの合言葉に合うものを消す）
     * @param request              「ログイン」を押したリクエスト
     * @param response             応答
     */
    @Override
    public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorizationRequest, HttpServletRequest request,
            HttpServletResponse response) {
        if (authorizationRequest == null) {
            removeAuthorizationRequest(request, response);
            return;
        }
        HttpSession session = request.getSession();
        List<String> names = sweep(session);
        // 新しいものを入れて maxCount 個になるよう、古いものから消す（names は古い順）
        for (int i = 0; i <= names.size() - maxCount; i++) {
            session.removeAttribute(names.get(i));
        }
        session.setAttribute(PREFIX + authorizationRequest.getState(),
                new Pending(authorizationRequest, clock.millis()));
    }

    /**
     * ID サービスから戻ってきたリクエストの合言葉に合う途中の情報を、セッションから消して返す（1 回だけ使える）。
     *
     * @param request  ID サービスから戻ってきたリクエスト
     * @param response 応答
     * @return 合う途中の情報。なければ（期限を過ぎていれば）{@code null}
     */
    @Override
    public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
            HttpServletResponse response) {
        String name = nameOf(request);
        HttpSession session = request.getSession(false);
        if (name == null || session == null || !(session.getAttribute(name) instanceof Pending pending)) {
            return null;
        }
        session.removeAttribute(name);
        return expired(pending) ? null : pending.request();
    }

    // リクエストの合言葉から、セッションの値の名前を作る（合言葉がない・長すぎるときは null）
    private static String nameOf(HttpServletRequest request) {
        String state = request.getParameter(OAuth2ParameterNames.STATE);
        if (state == null || state.isEmpty() || state.length() > MAX_STATE_LENGTH) {
            return null;
        }
        return PREFIX + state;
    }

    private boolean expired(Pending pending) {
        return clock.millis() - pending.createdAt() > maxAge.toMillis();
    }

    // 期限を過ぎたものを消し、残った値の名前を古い順に返す
    private List<String> sweep(HttpSession session) {
        record Entry(String name, long createdAt) {
        }
        List<Entry> kept = new ArrayList<>();
        for (String name : Collections.list(session.getAttributeNames())) {
            if (!name.startsWith(PREFIX)) {
                continue;
            }
            if (session.getAttribute(name) instanceof Pending pending && !expired(pending)) {
                kept.add(new Entry(name, pending.createdAt()));
            } else {
                session.removeAttribute(name);
            }
        }
        kept.sort(Comparator.comparingLong(Entry::createdAt));
        return kept.stream().map(Entry::name).toList();
    }
}
