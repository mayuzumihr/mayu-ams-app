package net.mayuzumi.ams.web;

import org.springframework.web.util.UriComponentsBuilder;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/**
 * 一覧の画面の条件を覚え、詳細の画面から同じ条件の一覧へ戻れるようにする。
 *
 * <p>講義・学生・ユーザーの一覧の条件（絞り込み・キーワード・ページ・1 ページの行数）を覚えておき、詳細の画面の「← 一覧」と、
 * 削除のあとの戻り先に使う。ログインのセッションに、一覧ごとのクエリー文字列（? のあと）だけを持つ。テナントのデータは持たない。
 *
 * <p>覚えるのはログインしているあいだだけ。ログインし直しても残す条件（属性・期間）は、{@link RememberedConditions} が cookie に覚える。
 *
 * <p>戻り先のパスはプログラムで決めた一覧のパスだけなので、ほかのサイトへは飛ばない（オープンリダイレクトにならない）。
 */
public final class ListReturn {

    private static final String KEY_PREFIX = "ams.listQuery:";

    /** これより長いクエリー文字列は覚えない（画面から送る条件はこれより短い）。 */
    private static final int MAX_QUERY_LENGTH = 2000;

    private ListReturn() {
    }

    /**
     * 一覧を表示したときに、その条件を覚える。
     *
     * <p>条件がないとき、または長すぎるときは、覚えていた条件を消す（次に戻ると条件なしの一覧になる）。
     *
     * @param request  一覧の画面のリクエスト（クエリー文字列を読む）
     * @param listPath 一覧のパス（{@code /lectures} など。プログラムで決めた値だけを渡す）
     */
    public static void remember(HttpServletRequest request, String listPath) {
        String query = request.getQueryString();
        HttpSession session = request.getSession();
        if (query == null || query.isEmpty() || query.length() > MAX_QUERY_LENGTH) {
            session.removeAttribute(KEY_PREFIX + listPath);
        } else {
            session.setAttribute(KEY_PREFIX + listPath, query);
        }
    }

    /**
     * 覚えている条件の一覧の URL を返す。
     *
     * @param request  今のリクエスト（セッションを読む。セッションがなければ作らない）
     * @param listPath 一覧のパス（{@link #remember(HttpServletRequest, String)} と同じ値）
     * @return 覚えている条件を付けた一覧の URL。覚えていないとき、または条件の形が正しくないときは {@code listPath} のまま
     */
    public static String url(HttpServletRequest request, String listPath) {
        HttpSession session = request.getSession(false);
        if (session == null || !(session.getAttribute(KEY_PREFIX + listPath) instanceof String query)) {
            return listPath;
        }
        try {
            return UriComponentsBuilder.fromPath(listPath).query(query).build(true).toUriString();
        } catch (IllegalArgumentException e) {
            // 形の正しくないクエリー文字列は使わない
            return listPath;
        }
    }
}
