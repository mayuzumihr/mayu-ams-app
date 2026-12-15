package net.mayuzumi.ams.web;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import net.mayuzumi.ams.tenant.TenantContext;

/**
 * 一覧・リストの条件（属性・期間）を、上部のメニューごとにブラウザーの cookie に覚える。
 *
 * <p>「属性を記憶する」「期間を記憶する」のチェックボックスにチェックを入れて条件を送ると覚え、メニューから開き直したとき
 * （ログインし直したときも）に条件の欄に入れる。キーワード・ページの番号は覚えない。チェックを外して送ると、覚えた条件も消す。
 * 覚えるのはブラウザーごと（ユーザーごとではない。共有の PC は使わない前提。2026-11-16 に利用者が決めた）。
 *
 * <p>覚えるのは上部のメニューごと（{@link Menu}）。講義一覧・学生一覧は {@link #listAttributes}、出席率リストは
 * {@link #rateConditions} を使う。「条件をクリア」（{@link #CLEAR}）は欄を空にし、
 * 覚えた条件と「…を記憶する」のチェックも消す（2026-11-24。利用者の指示。前はチェックの状態を残していた）。{@link ListReturn}（詳細の画面から同じ条件の一覧へ戻る。セッションに持つ）とは別のもの。
 *
 * <p>cookie の名前にテナントのコードを入れ（{@code ams_cond_NEEC_lectures} など）、ほかのテナントの条件を読まない。
 * 値は {@code 名前=値&名前=値} の形（どちらも URL エンコード）。cookie は利用者が書き換えられるので、読んだ値は
 * 画面の入力と同じく確かめてから使う（属性は {@code AttributeCatalog.knownColumnValues}、日付は形を見る）。
 * 期限は {@code ams.cookie.conditions.max-age}（{@link CookieSettings}。今は 1 年）で、{@code HttpOnly}・{@code SameSite=Lax}、https では {@code Secure} を付ける。
 * パスはメニューの URL（{@code /lectures} など）にし、ほかの画面には送らない。
 */
@Component
public class RememberedConditions {

    /** 「属性を記憶する」のチェックボックスの名前（cookie の中でも同じ名前〈リストは系統の印を付ける〉で、値は {@code 1}）。 */
    public static final String REMEMBER_ATTRS = "remember_attrs";

    /** 「期間を記憶する」のチェックボックスの名前（リストだけ、cookie の中では系統の印を付けた名前で、値は {@code 1}）。 */
    public static final String REMEMBER_PERIOD = "remember_period";

    /** 条件の欄を空にして開くクエリーの名前（「条件をクリア」のリンク、覚えた条件も消す）。 */
    public static final String CLEAR = "clear";

    private static final String NAME_PREFIX = "ams_cond_";

    /** これより長い cookie の値は読まない・書かない（ブラウザーの上限は約 4 KB）。 */
    private static final int MAX_VALUE_LENGTH = 3000;

    // cookie の期限（ams.cookie.conditions.max-age）
    private final Duration maxAge;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param cookies cookie の設定（{@code ams.cookie}。条件の記憶の cookie の期限）
     */
    RememberedConditions(CookieSettings cookies) {
        this.maxAge = cookies.conditions().maxAge();
    }

    /**
     * 上部のメニュー。cookie の名前とパスに使う。
     */
    public enum Menu {
        /** 講義（講義一覧の講義の属性）。 */
        LECTURES("lectures"),
        /** 学生（学生一覧の学生の属性）。 */
        STUDENTS("students"),
        /** リスト（出席率リスト ①〜④。属性・期間・チェックの状態を、学生系〈①②〉と講義系〈③④〉で分けて持つ）。 */
        LISTS("lists"),
        /** ファイル操作（出席の一括ダウンロード。講義の属性・期間を、講義系〈{@code l_}〉の名前で持つ。2026-12-02）。 */
        BULK("bulk"),
        /**
         * 学生の出席の一覧（{@code /students/{学籍番号}/attendances} の講義の属性。2026-12-08）。
         * 学生一覧（{@link #STUDENTS}）と同じパスに送るが、学生の属性とは欄の名前が同じなので、cookie の名前を分ける。
         */
        STUDENT_ATTENDANCES("student_attendances", "students"),
        /**
         * 講義の出席の一覧（{@code /lectures/{講義コード}/attendances} の期間。2026-12-08）。
         * 講義一覧（{@link #LECTURES}）と同じパスに送るが、cookie の名前を分ける。
         */
        LECTURE_ATTENDANCES("lecture_attendances", "lectures");

        // cookie の名前の終わり
        private final String key;
        // cookie を送るパス（上部のメニューの URL）
        private final String path;

        Menu(String path) {
            this(path, path);
        }

        Menu(String key, String path) {
            this.key = key;
            this.path = path;
        }
    }

    /**
     * 覚えた条件を読む。
     *
     * @param request 今のリクエスト
     * @param tenant  ログインしているテナント
     * @param menu    上部のメニュー
     * @return 名前 → 値（覚えていなければ・形が正しくなければ空）。値はまだ確かめていない
     */
    public static Map<String, String> read(HttpServletRequest request, TenantContext tenant, Menu menu) {
        Map<String, String> values = new LinkedHashMap<>();
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return values;
        }
        String name = cookieName(tenant, menu);
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                String value = cookie.getValue();
                if (value == null || value.length() > MAX_VALUE_LENGTH) {
                    return values;
                }
                try {
                    for (String pair : value.split("&")) {
                        int eq = pair.indexOf('=');
                        if (eq > 0) {
                            values.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                                    URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                        }
                    }
                } catch (IllegalArgumentException e) {
                    // 形の正しくない値は使わない
                    return new LinkedHashMap<>();
                }
                return values;
            }
        }
        return values;
    }

    /**
     * 条件を覚える。空なら cookie を消す。
     *
     * @param request  今のリクエスト（https かどうか、アプリのパス）
     * @param response 今のレスポンス（cookie を付ける）
     * @param tenant   ログインしているテナント
     * @param menu     上部のメニュー
     * @param values   名前 → 値（空の値は入れない）。長すぎるときは覚えない（cookie を消す）
     */
    public void write(HttpServletRequest request, HttpServletResponse response, TenantContext tenant,
            Menu menu, Map<String, String> values) {
        List<String> pairs = new ArrayList<>();
        values.forEach((key, value) -> {
            if (value != null && !value.isBlank()) {
                pairs.add(URLEncoder.encode(key, StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(value, StandardCharsets.UTF_8));
            }
        });
        String value = String.join("&", pairs);
        boolean remove = value.isEmpty() || value.length() > MAX_VALUE_LENGTH;
        ResponseCookie cookie = ResponseCookie.from(cookieName(tenant, menu), remove ? "" : value)
                .path(request.getContextPath() + "/" + menu.path)
                .maxAge(remove ? Duration.ZERO : maxAge)
                .httpOnly(true)
                .secure(request.isSecure())
                .sameSite("Lax")
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    /**
     * 講義一覧・学生一覧の属性の条件。
     *
     * @param filter   一覧の絞り込みに使う属性（欄の名前 → 選択肢コード）。覚えた条件は欄に入れるだけなので、開き直したときは空
     * @param form     条件の欄に出す属性（欄の名前 → 選択肢コード）
     * @param remember 「属性を記憶する」にチェックを入れて出すか
     */
    public record ListAttributes(Map<String, String> filter, Map<String, String> form, boolean remember) {
    }

    /**
     * 講義一覧・学生一覧の属性の条件を決め、覚える・消す。
     *
     * <p>条件を送ったとき（{@code submitted}）は、「属性を記憶する」にチェックがあれば属性を覚え、なければ覚えた条件を消す。
     * 「条件をクリア」（{@link #CLEAR}）では、覚えた属性と「属性を記憶する」のチェックを消す（cookie を消す）。
     * 条件の欄から送っていない、属性の付いた URL は、その属性で絞り込み、覚えた条件は変えない。
     * メニューから開いたとき（どれでもない）は、前回チェックがあれば、覚えた属性を欄に入れる（一覧は絞り込まない）。
     *
     * @param request   今のリクエスト
     * @param response  今のレスポンス
     * @param tenant    ログインしているテナント
     * @param menu      上部のメニュー
     * @param params    画面の入力
     * @param submitted 条件を送ったリクエストか（一覧の条件の欄から送ったか）
     * @param selected  画面の入力の属性（欄の名前 → 選択肢コード）
     * @param known     覚えた値から、今も選択肢にある属性だけを取り出す処理（{@code AttributeCatalog.knownColumnValues}）
     * @return 一覧と条件の欄に使う属性
     */
    public ListAttributes listAttributes(HttpServletRequest request, HttpServletResponse response,
            TenantContext tenant, Menu menu, Map<String, String> params, boolean submitted,
            Map<String, String> selected, UnaryOperator<Map<String, String>> known) {
        if (submitted) {
            boolean remember = checked(params, REMEMBER_ATTRS);
            Map<String, String> values = new LinkedHashMap<>();
            if (remember) {
                values.put(REMEMBER_ATTRS, "1");
                // 選択肢にある値だけを、登録されている形で覚える
                values.putAll(known.apply(selected));
            }
            write(request, response, tenant, menu, values);
            return new ListAttributes(selected, selected, remember);
        }
        Map<String, String> stored = read(request, tenant, menu);
        boolean remember = checked(stored, REMEMBER_ATTRS);
        if (!selected.isEmpty()) {
            // 条件の欄から送っていない、属性の付いた URL（ブックマークなど）は、今までどおり絞り込み、覚えた条件は変えない
            return new ListAttributes(selected, selected, remember);
        }
        if (params.containsKey(CLEAR)) {
            // チェックも外す（cookie を消す）
            write(request, response, tenant, menu, Map.of());
            return new ListAttributes(Map.of(), Map.of(), false);
        }
        Map<String, String> form = remember ? known.apply(stored) : Map.of();
        return new ListAttributes(Map.of(), form, remember);
    }

    /**
     * 出席率リストの系統（学生系・講義系）。リストの cookie には両方の系統の条件を入れるので、名前の先頭で分ける（欄の名前が同じため）。
     */
    public enum AttrGroup {
        /** 学生系（①②、{@code s_attr_01}・{@code s_from}・{@code s_remember_attrs} など）。 */
        STUDENT("s_"),
        /** 講義系（③④、{@code l_attr_03}・{@code l_from}・{@code l_remember_attrs} など）。 */
        LECTURE("l_");

        private final String prefix;

        AttrGroup(String prefix) {
            this.prefix = prefix;
        }
    }

    /**
     * 出席率リストの条件（覚えた条件を入れたあとの画面の入力と、チェックボックスの状態）。
     *
     * @param params   条件の欄に出す入力（画面の入力に、覚えた属性・期間を足したもの）
     * @param attrs    「属性を記憶する」にチェックを入れて出すか
     * @param period   「期間を記憶する」にチェックを入れて出すか
     */
    public record RateConditions(Map<String, String> params, boolean attrs, boolean period) {
    }

    /**
     * 出席率リストの条件（属性・期間）を決め、覚える・消す（{@link Menu#LISTS} の cookie は 4 つのリストで 1 つ）。
     *
     * <p>覚えるもの（属性・期間・2 つのチェックの状態）は、学生系（①②）と講義系（③④）で分ける（2026-11-24。利用者の指示）。
     * cookie の中の名前の先頭に {@link AttrGroup} の印を付け（{@code s_attr_01}・{@code s_from}・{@code l_remember_period} など）、
     * このリストの系統の名前だけを読み書きし、もう片方の系統の名前はそのまま残す。印のない名前（前の形の {@code from}・
     * {@code remember_attrs} など）は読まず、次に書くときに消す（引き継がない。利用者が決めた）。
     *
     * <p>「作成」（{@code run}）では、チェックがあれば覚え、なければ消す。「条件をクリア」（{@link #CLEAR}）では、この系統の属性・期間と
     * 2 つのチェックを消す（もう片方の系統の分は残す）。メニューから開いたとき（どれでもない）は、前回チェックがあれば、覚えた属性・期間を欄に入れる（結果は「作成」を押すまで出さない）。
     * ページ送り・行数の切り替え・先読みの URL にも {@code run} が付いているので、cookie は覚えている値と変わったときだけ書く。
     *
     * @param request  今のリクエスト
     * @param response 今のレスポンス
     * @param tenant   ログインしているテナント
     * @param group    このリストの系統（学生系か講義系か）
     * @param params   画面の入力
     * @param known    値から、今も選択肢にある属性だけを登録されている形で取り出す処理（{@code AttributeCatalog.knownColumnValues}）
     * @param date     日付を確かめる処理（正しい日付なら決まった形で、ほかは {@code null}）
     * @return 条件の欄に使う入力とチェックの状態
     */
    public RateConditions rateConditions(HttpServletRequest request, HttpServletResponse response,
            TenantContext tenant, AttrGroup group, Map<String, String> params, UnaryOperator<Map<String, String>> known,
            UnaryOperator<String> date) {
        return conditions(request, response, tenant, Menu.LISTS, group, params, known, date);
    }

    /**
     * 属性・期間の条件を決め、覚える・消す（{@link #rateConditions} と同じ決まりを、ほかのメニューの cookie で使う）。
     *
     * <p>出席の一括ダウンロード（{@link Menu#BULK}。講義の属性なので {@link AttrGroup#LECTURE}）で使う（2026-12-02。利用者の指示）。
     * 「作成」にあたるのは {@code run}（「件数を数える」）、「条件をクリア」は {@link #CLEAR}。
     *
     * @param request  今のリクエスト
     * @param response 今のレスポンス
     * @param tenant   ログインしているテナント
     * @param menu     cookie を分ける上部のメニュー
     * @param group    条件の系統（cookie の中の名前の先頭）
     * @param params   画面の入力
     * @param known    値から、今も選択肢にある属性だけを登録されている形で取り出す処理
     * @param date     日付を確かめる処理（正しい日付なら決まった形で、ほかは {@code null}）
     * @return 条件の欄に使う入力とチェックの状態
     */
    public RateConditions conditions(HttpServletRequest request, HttpServletResponse response,
            TenantContext tenant, Menu menu, AttrGroup group, Map<String, String> params,
            UnaryOperator<Map<String, String>> known, UnaryOperator<String> date) {
        String prefix = group.prefix;
        String other = (group == AttrGroup.STUDENT ? AttrGroup.LECTURE : AttrGroup.STUDENT).prefix;
        Map<String, String> all = read(request, tenant, menu);
        // この系統の分だけを、印を外した名前で取り出す
        Map<String, String> stored = new LinkedHashMap<>();
        all.forEach((key, value) -> {
            if (key.startsWith(prefix)) {
                stored.put(key.substring(prefix.length()), value);
            }
        });
        boolean submitted = params.containsKey("run");
        boolean clear = !submitted && params.containsKey(CLEAR);
        // 「条件をクリア」では、チェックも外す
        boolean attrs = !clear && checked(submitted ? params : stored, REMEMBER_ATTRS);
        boolean period = !clear && checked(submitted ? params : stored, REMEMBER_PERIOD);
        if (submitted || clear) {
            Map<String, String> own = new LinkedHashMap<>();
            if (attrs) {
                own.put(REMEMBER_ATTRS, "1");
                if (submitted) {
                    // 選択肢にある値だけを、登録されている形で覚える（講義一覧・学生一覧と同じ）
                    own.putAll(known.apply(params));
                }
            }
            if (period) {
                own.put(REMEMBER_PERIOD, "1");
                if (submitted) {
                    own.put("from", date.apply(params.get("from")));
                    own.put("to", date.apply(params.get("to")));
                }
            }
            Map<String, String> values = new LinkedHashMap<>();
            // もう片方の系統の分は残す（印のない前の形の名前は残さない）
            all.forEach((key, value) -> {
                if (key.startsWith(other)) {
                    values.put(key, value);
                }
            });
            own.forEach((key, value) -> values.put(prefix + key, value));
            values.values().removeIf(value -> value == null || value.isBlank());
            if (!values.equals(all)) {
                write(request, response, tenant, menu, values);
            }
            return new RateConditions(clear ? Map.of() : params, attrs, period);
        }
        Map<String, String> shown = new LinkedHashMap<>(params);
        if (attrs) {
            shown.putAll(known.apply(stored));
        }
        if (period) {
            for (String key : List.of("from", "to")) {
                String value = date.apply(stored.get(key));
                if (value != null) {
                    shown.put(key, value);
                }
            }
        }
        return new RateConditions(shown, attrs, period);
    }

    /**
     * 画面の入力で、チェックボックスにチェックが入っているかを判定する。
     *
     * @param params 画面の入力
     * @param name   チェックボックスの名前（{@link #REMEMBER_ATTRS}・{@link #REMEMBER_PERIOD}）
     * @return チェックが入っていれば {@code true}
     */
    public static boolean checked(Map<String, String> params, String name) {
        return "1".equals(params.get(name));
    }

    // テナントのコードは英数字と "-"・"_" なので、そのまま cookie の名前に使える。念のため、ほかの文字は "_" にする
    private static String cookieName(TenantContext tenant, Menu menu) {
        return NAME_PREFIX + tenant.tenantCode().replaceAll("[^A-Za-z0-9_-]", "_") + "_" + menu.key;
    }
}
