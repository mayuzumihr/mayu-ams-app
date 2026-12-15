package net.mayuzumi.ams.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.http.Cookie;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/**
 * 一覧・リストの条件（属性・期間）を cookie に覚え、メニューから開き直したときに欄に入れること（{@link RememberedConditions}）。
 *
 * <p>どのリクエストも新しいログイン（セッションなし）で送り、ログインし直しても cookie だけで条件が戻ることを確かめる。
 */
class RememberedConditionsIntegrationTest extends IntegrationTestBase {

    private static final String LECTURES = "ams_cond_NEEC_lectures";
    private static final String STUDENTS = "ams_cond_NEEC_students";
    private static final String LISTS = "ams_cond_NEEC_lists";

    private MockHttpServletResponse open(String tenant, String userId, String url, Cookie... cookies)
            throws Exception {
        var request = get(url).with(TestLogin.as(tenant, userId));
        if (cookies.length > 0) {
            request = request.cookie(cookies);
        }
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse();
    }

    private MockHttpServletResponse open(String url, Cookie... cookies) throws Exception {
        return open("NEEC", "stf", url, cookies);
    }

    /** レスポンスが付けた、その名前の cookie の Set-Cookie ヘッダー（なければ null） */
    private static String setCookie(MockHttpServletResponse response, String name) {
        List<String> headers = response.getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(h -> h.startsWith(name + "=")).toList();
        assertThat(headers).hasSizeLessThanOrEqualTo(1);
        return headers.isEmpty() ? null : headers.get(0);
    }

    /** Set-Cookie ヘッダーから、ブラウザーが次に送る cookie を作る */
    private static Cookie cookieOf(String setCookie) {
        String pair = setCookie.substring(0, setCookie.indexOf(';'));
        int eq = pair.indexOf('=');
        return new Cookie(pair.substring(0, eq), pair.substring(eq + 1));
    }

    private static boolean selected(String html, String name, String value) {
        Pattern select = Pattern.compile("<select name=\"" + name + "\".*?</select>", Pattern.DOTALL);
        var matcher = select.matcher(html);
        return matcher.find()
                && Pattern.compile("<option value=\"" + value + "\"[^>]*selected=\"selected\"").matcher(matcher.group())
                        .find();
    }

    private static boolean checked(String html, String name) {
        return Pattern.compile("name=\"" + name + "\" value=\"1\" checked=\"checked\"").matcher(html).find();
    }

    @Test
    void lectureListRemembersAttributesOnlyWhenChecked() throws Exception {
        // はじめて開いたときは、今までどおり空欄で、チェックもない
        String first = open("/lectures").getContentAsString();
        assertThat(checked(first, "remember_attrs")).isFalse();
        assertThat(first).contains("href=\"/lectures?clear=1\">条件をクリア");

        // チェックを入れて絞り込むと、属性だけを、登録されている形で覚える（キーワード・ページは覚えない）
        assertThat(setCookie(open("/lectures?q=%E6%95%B0&remember_attrs=1"), LECTURES))
                .startsWith(LECTURES + "=remember_attrs=1;");
        MockHttpServletResponse searched = open("/lectures?q=&attr_03=k&attr_04=D1&remember_attrs=1&page=1");
        assertThat(searched.getContentAsString()).contains("1 件");
        String header = setCookie(searched, LECTURES);
        assertThat(header).startsWith(LECTURES + "=remember_attrs=1&attr_03=K&attr_04=D1;")
                .contains("Path=/lectures").contains("Max-Age=31536000").contains("HttpOnly").contains("SameSite=Lax")
                .doesNotContain("q=").doesNotContain("page");
        Cookie cookie = cookieOf(header);

        // ログインし直してメニューから開くと、欄に入れるだけで、一覧は絞り込まない
        MockHttpServletResponse reopened = open("/lectures", cookie);
        String html = reopened.getContentAsString();
        assertThat(selected(html, "attr_03", "K")).isTrue();
        assertThat(selected(html, "attr_04", "D1")).isTrue();
        assertThat(checked(html, "remember_attrs")).isTrue();
        assertThat(html).contains("2 件").doesNotContain("記憶した属性");
        assertThat(setCookie(reopened, LECTURES)).isNull();

        // 条件の欄から送っていない、属性の付いた URL は、その属性で絞り込み、覚えた条件は変えない
        MockHttpServletResponse linked = open("/lectures?attr_04=D2", cookie);
        assertThat(linked.getContentAsString()).contains("0 件");
        assertThat(selected(linked.getContentAsString(), "attr_03", "K")).isFalse();
        assertThat(setCookie(linked, LECTURES)).isNull();

        // 「条件をクリア」は欄を空にし、覚えた属性と「属性を記憶する」のチェックを消す（cookie を消す）
        MockHttpServletResponse cleared = open("/lectures?clear=1", cookie);
        assertThat(selected(cleared.getContentAsString(), "attr_03", "K")).isFalse();
        assertThat(checked(cleared.getContentAsString(), "remember_attrs")).isFalse();
        assertThat(setCookie(cleared, LECTURES)).startsWith(LECTURES + "=;").contains("Max-Age=0");

        // チェックを外して絞り込むと、覚えた条件を消す（cookie を消す）
        MockHttpServletResponse unchecked = open("/lectures?q=&attr_03=K", cookie);
        assertThat(setCookie(unchecked, LECTURES)).startsWith(LECTURES + "=;").contains("Max-Age=0");
        String plain = open("/lectures").getContentAsString();
        assertThat(checked(plain, "remember_attrs")).isFalse();
    }

    @Test
    void studentListRemembersAttributes() throws Exception {
        Cookie cookie = cookieOf(setCookie(open("/students?q=&attr_01=K&remember_attrs=1"), STUDENTS));
        String html = open("/students", cookie).getContentAsString();
        assertThat(selected(html, "attr_01", "K")).isTrue();
        assertThat(checked(html, "remember_attrs")).isTrue();
        // 学生の cookie は講義一覧では使わない（メニューごと）
        assertThat(selected(open("/lectures", cookie).getContentAsString(), "attr_03", "K")).isFalse();
        // 「条件をクリア」は、学生一覧でもチェックを外す（cookie を消す）
        MockHttpServletResponse cleared = open("/students?clear=1", cookie);
        assertThat(checked(cleared.getContentAsString(), "remember_attrs")).isFalse();
        assertThat(setCookie(cleared, STUDENTS)).startsWith(STUDENTS + "=;").contains("Max-Age=0");
    }

    @Test
    void storedValuesAreCheckedBeforeUse() throws Exception {
        // 選択肢にない値・定義のない欄は入れない。チェックがなければ値があっても入れない
        String unknown = open("/lectures", new Cookie(LECTURES, "remember_attrs=1&attr_03=ZZ&attr_04=D1&attr_09=K"))
                .getContentAsString();
        assertThat(selected(unknown, "attr_03", "ZZ")).isFalse();
        assertThat(selected(unknown, "attr_04", "D1")).isTrue();
        assertThat(unknown).doesNotContain("attr_09");
        assertThat(selected(open("/lectures", new Cookie(LECTURES, "attr_03=K")).getContentAsString(),
                "attr_03", "K")).isFalse();
        // 形の正しくない値は、画面を壊さずに使わない
        String broken = open("/lectures", new Cookie(LECTURES, "remember_attrs=1&attr_03=%ZZ")).getContentAsString();
        assertThat(checked(broken, "remember_attrs")).isFalse();
        String date = open("/lists/students-summary",
                new Cookie(LISTS, "s_remember_period=1&s_from=2026-13-40&s_to=2026-10-31")).getContentAsString();
        assertThat(date).contains("name=\"from\" value=\"\"").contains("name=\"to\" value=\"2026-10-31\"");
    }

    @Test
    void otherTenantDoesNotReadTheCookie() throws Exception {
        // NEEC の cookie を持ったブラウザーで、ほかのテナントの人が開いても入れない（名前にテナントのコードがある）
        Cookie cookie = cookieOf(setCookie(open("/lectures?q=&attr_03=K&remember_attrs=1"), LECTURES));
        String other = open("OTHER", "oadm", "/lectures", cookie).getContentAsString();
        assertThat(checked(other, "remember_attrs")).isFalse();
        assertThat(other).doesNotContain("記憶した属性");
    }

    @Test
    void listsWriteTheCookieOnlyWhenItChanges() throws Exception {
        // 小文字で送った値も、登録されている形で覚え、欄でも選んだ状態にする
        MockHttpServletResponse first = open("/lists/students-summary?q=&attr_01=k&remember_attrs=1&run=1");
        Cookie cookie = cookieOf(setCookie(first, LISTS));
        assertThat(cookie.getValue()).isEqualTo("s_remember_attrs=1&s_attr_01=K");
        assertThat(selected(first.getContentAsString(), "attr_01", "K")).isTrue();
        // ページ送り・行数の切り替え・先読みのように、同じ条件でもう一度開いても書き直さない
        assertThat(setCookie(open("/lists/students-summary?q=&attr_01=K&remember_attrs=1&run=1&page=2", cookie), LISTS))
                .isNull();
        // チェックを外して送れば消す
        assertThat(setCookie(open("/lists/students-summary?q=&attr_01=K&run=1", cookie), LISTS)).startsWith(LISTS + "=;");
    }

    @Test
    void listsKeepStudentAndLectureConditionsApart() throws Exception {
        // ① で学生の属性と期間を覚える（名前に学生系の印 s_ を付ける）
        MockHttpServletResponse students = open(
                "/lists/students-summary?q=&attr_01=K&from=2026-10-01&to=2026-10-31&remember_attrs=1&remember_period=1&run=1");
        Cookie cookie = cookieOf(setCookie(students, LISTS));
        assertThat(cookie.getValue())
                .isEqualTo("s_remember_attrs=1&s_attr_01=K&s_remember_period=1&s_from=2026-10-01&s_to=2026-10-31");

        // ② は学生の属性と期間が入る。結果は「作成」を押すまで出さない
        String pairs = open("/lists/student-lectures", cookie).getContentAsString();
        assertThat(selected(pairs, "attr_01", "K")).isTrue();
        assertThat(pairs).contains("name=\"from\" value=\"2026-10-01\"").doesNotContain("class=\"count\"", "記憶した");
        assertThat(checked(pairs, "remember_attrs")).isTrue();
        assertThat(checked(pairs, "remember_period")).isTrue();

        // ③ には何も入らない（期間もチェックの状態も、学生系と講義系で分ける）
        String lectures = open("/lists/lectures-summary", cookie).getContentAsString();
        assertThat(lectures).contains("name=\"from\" value=\"\"").contains("name=\"to\" value=\"\"")
                .doesNotContain("記憶した");
        assertThat(checked(lectures, "remember_attrs")).isFalse();
        assertThat(checked(lectures, "remember_period")).isFalse();

        // ③ で講義の属性と期間を覚えても、学生系の分は変わらない
        cookie = cookieOf(setCookie(open(
                "/lists/lectures-summary?q=&attr_03=K&from=2026-11-01&remember_attrs=1&remember_period=1&run=1", cookie),
                LISTS));
        assertThat(cookie.getValue()).isEqualTo("s_remember_attrs=1&s_attr_01=K&s_remember_period=1&s_from=2026-10-01"
                + "&s_to=2026-10-31&l_remember_attrs=1&l_attr_03=K&l_remember_period=1&l_from=2026-11-01");
        String pairsByLecture = open("/lists/lecture-students", cookie).getContentAsString();
        assertThat(selected(pairsByLecture, "attr_03", "K")).isTrue();
        assertThat(pairsByLecture).contains("name=\"from\" value=\"2026-11-01\"");
        assertThat(open("/lists/students-summary", cookie).getContentAsString())
                .contains("name=\"from\" value=\"2026-10-01\"");

        // ③ でチェックを外して送っても、学生系の分は残る
        Cookie unchecked = cookieOf(setCookie(open("/lists/lectures-summary?q=&attr_03=K&run=1", cookie), LISTS));
        assertThat(unchecked.getValue())
                .isEqualTo("s_remember_attrs=1&s_attr_01=K&s_remember_period=1&s_from=2026-10-01&s_to=2026-10-31");

        // 「条件をクリア」は、その系統の属性・期間と 2 つのチェックを消す（もう片方の系統の分は残す）
        MockHttpServletResponse cleared = open("/lists/students-summary?clear=1", cookie);
        assertThat(checked(cleared.getContentAsString(), "remember_attrs")).isFalse();
        assertThat(checked(cleared.getContentAsString(), "remember_period")).isFalse();
        cookie = cookieOf(setCookie(cleared, LISTS));
        assertThat(cookie.getValue()).isEqualTo("l_remember_attrs=1&l_attr_03=K&l_remember_period=1&l_from=2026-11-01");

        // CSV のダウンロードでは覚えない
        MockHttpServletResponse csv = mvc.perform(get("/lists/lectures-summary/csv?q=&attr_03=K")
                .with(TestLogin.as("NEEC", "stf")).cookie(cookie)).andReturn().getResponse();
        assertThat(setCookie(csv, LISTS)).isNull();
    }

    @Test
    void listsIgnoreTheOldSharedFormAndDropItOnTheNextWrite() throws Exception {
        // 印のない前の形（4 つで共通の期間・チェック）は読まない（引き継がない）
        Cookie old = new Cookie(LISTS, "remember_attrs=1&s_attr_01=K&remember_period=1&from=2026-10-01&to=2026-10-31");
        String html = open("/lists/students-summary", old).getContentAsString();
        assertThat(selected(html, "attr_01", "K")).isFalse();
        assertThat(html).contains("name=\"from\" value=\"\"").doesNotContain("記憶した");
        assertThat(checked(html, "remember_attrs")).isFalse();
        assertThat(checked(html, "remember_period")).isFalse();
        // 次に書くときに、前の形の名前は消える
        assertThat(cookieOf(setCookie(open("/lists/lectures-summary?q=&attr_03=K&remember_attrs=1&run=1", old), LISTS))
                .getValue()).isEqualTo("s_attr_01=K&l_remember_attrs=1&l_attr_03=K");
    }
}
