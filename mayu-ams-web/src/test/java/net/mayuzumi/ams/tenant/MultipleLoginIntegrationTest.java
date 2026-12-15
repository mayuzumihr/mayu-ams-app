package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import jakarta.servlet.http.Cookie;
import net.mayuzumi.ams.IntegrationTestBase;

/**
 * 同じアカウントで、いくつもの場所から同時にログインしたとき（1 つのアカウントを何人かで使い回したとき）。
 * 同時のログインの数は制限せず、セッションはそれぞれ別に動く（本番と同じセキュリティの設定で確かめる）
 */
class MultipleLoginIntegrationTest extends IntegrationTestBase {

    /**
     * 1 つのブラウザー。返ってきた SESSION の cookie を次のリクエストに付ける。
     * テストのログイン（TestLogin）はリクエストごとに付ける（テストの部品はログインをセッションに残さないため。
     * セッションが同じかどうかは、SESSION の cookie と SPRING_SESSION の行で確かめる）
     */
    private final class Browser {

        private Cookie session;

        /** ログインする。セッションができる */
        Browser login() throws Exception {
            send(MockMvcRequestBuilders.get("/"));
            assertThat(session).isNotNull();
            return this;
        }

        /** このブラウザーのセッションの ID（SESSION の cookie の値は、セッションの ID を Base64 にしたもの） */
        String sessionId() {
            return new String(java.util.Base64.getDecoder().decode(session.getValue()), StandardCharsets.UTF_8);
        }

        <B extends AbstractMockHttpServletRequestBuilder<B>> ResultActions send(B request) throws Exception {
            if (session != null) {
                request = request.cookie(session);
            }
            ResultActions result = mvc.perform(request.with(TestLogin.as("NEEC", "stf")));
            Cookie cookie = result.andReturn().getResponse().getCookie("SESSION");
            if (cookie != null) {
                session = cookie;
            }
            return result;
        }

        ResultActions get(String url) throws Exception {
            return send(MockMvcRequestBuilders.get(url));
        }

        ResultActions post(String url, String... params) throws Exception {
            MockHttpServletRequestBuilder request = MockMvcRequestBuilders.post(url).with(csrf());
            for (int i = 0; i < params.length; i += 2) {
                request = request.param(params[i], params[i + 1]);
            }
            return send(request);
        }

        ResultActions upload(String url, String text) throws Exception {
            return send(multipart(url)
                    .file(new MockMultipartFile("file", "a.csv", "text/csv", text.getBytes(StandardCharsets.UTF_8)))
                    .with(csrf()));
        }
    }

    @Test
    void sessionsAreIndependentAndLogoutEndsOnlyOne() throws Exception {
        Browser a = new Browser().login();
        Browser b = new Browser().login();
        // 同じユーザーのセッションが 2 つ（数は制限しない。あとのログインで前のセッションを切らない）
        assertThat(a.sessionId()).isNotEqualTo(b.sessionId());
        a.get("/lectures").andExpect(status().isOk());
        b.get("/lectures").andExpect(status().isOk());
        assertThat(count("SELECT COUNT(*) FROM SPRING_SESSION WHERE SESSION_ID IN (?, ?)", a.sessionId(), b.sessionId()))
                .isEqualTo(2);

        // 片方がログアウトすると、そのセッションだけが消え、もう片方は同じセッションのまま使える
        String bSession = b.sessionId();
        a.post("/logout").andExpect(redirectedUrl("/login"));
        assertThat(count("SELECT COUNT(*) FROM SPRING_SESSION WHERE SESSION_ID = ?", a.sessionId())).isZero();
        assertThat(count("SELECT COUNT(*) FROM SPRING_SESSION WHERE SESSION_ID = ?", bSession)).isEqualTo(1);
        b.get("/lectures").andExpect(status().isOk());
        assertThat(b.sessionId()).isEqualTo(bSession);
    }

    @Test
    void roleChangeAppliesToEverySession() throws Exception {
        Browser a = new Browser().login();
        Browser b = new Browser().login();
        a.get("/lectures/new").andExpect(status().isOk());
        // 管理者が立場を変えると、どちらのセッションも次の操作から新しい立場（リクエストのたびに DB から読み直す）
        jdbc.sql("UPDATE t_users SET role_code = 'TEACHER' WHERE tenant_code = 'NEEC' AND user_id = 'stf'").update();
        a.get("/lectures/new").andExpect(status().isForbidden());
        b.get("/lectures/new").andExpect(status().isForbidden());
    }

    @Test
    void listConditionsAreKeptPerSession() throws Exception {
        Browser a = new Browser().login();
        Browser b = new Browser().login();
        a.get("/lectures?attr_03=K").andExpect(status().isOk());
        b.get("/lectures?attr_03=H").andExpect(status().isOk());
        // 「← 一覧」は、それぞれのセッションで最後に開いた一覧の条件
        a.get("/lectures/L000000001").andExpect(content().string(containsString("href=\"/lectures?attr_03=K\">← 講義一覧")));
        b.get("/lectures/L000000001").andExpect(content().string(containsString("href=\"/lectures?attr_03=H\">← 講義一覧")));
    }

    @Test
    void bothConfirmTheSameCsvAndOnlyTheFirstRegisters() throws Exception {
        Browser a = new Browser().login();
        Browser b = new Browser().login();
        String csv = "講義コード,講義名,備考,年度,属性：学校,属性：学科\nL9,英語,,2026,,\n";
        // 2 人とも確認の画面まで進む（確認の画面の値はセッションに入れないので、ぶつからない）
        a.upload("/lectures/upload", csv).andExpect(content().string(containsString("次の 1 件を登録します。")));
        b.upload("/lectures/upload", csv).andExpect(content().string(containsString("次の 1 件を登録します。")));
        a.post("/lectures/upload/register", "csv", csv).andExpect(redirectedUrl("/lectures"));
        // あとの人は、「登録」のチェックで止まる（エラーの画面にはならず、2 件にもならない）
        b.post("/lectures/upload/register", "csv", csv)
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("2 行目：講義コード「L9」は、すでに登録されています。")));
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE tenant_code = 'NEEC' AND lecture_code = 'L9'")).isEqualTo(1);
    }

    @Test
    void sameAttendanceSavedFromTwoSessionsKeepsTheLaterValue() throws Exception {
        jdbc.sql("""
                INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)
                VALUES ('NEEC', 'L000000001', '2026-10-05', 1)
                """).update();
        Browser a = new Browser().login();
        Browser b = new Browser().login();
        String base = "/lectures/L000000001/attendances/upload";
        String header = "講義コード,実施日,時限,学籍番号,出席区分\n";
        // 2 人が同じ学生・時限を、違う区分で保存する。あとの保存の値になる（どちらもエラーにはならない）
        a.post(base + "/register", "csv", header + "L000000001,2026-10-05,1,S00000001,001\n")
                .andExpect(redirectedUrl("/lectures/L000000001/attendances"));
        b.post(base + "/register", "csv", header + "L000000001,2026-10-05,1,S00000001,002\n")
                .andExpect(redirectedUrl("/lectures/L000000001/attendances"));
        assertThat(jdbc.sql("""
                SELECT status_code FROM t_attendances
                 WHERE tenant_code = 'NEEC' AND lecture_code = 'L000000001' AND lecture_date = '2026-10-05'
                   AND period_no = 1 AND student_code = 'S00000001'
                """).query(String.class).single()).isEqualTo("002");
    }

    // 画面のフォームに入っている CSRF のトークン（ログアウトのフォームなど。画面を出すたびに形が変わる）
    private static String csrfToken(MockHttpServletResponse page) throws Exception {
        return csrfToken(page.getContentAsString(StandardCharsets.UTF_8));
    }

    private static String csrfToken(String html) {
        Matcher m = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(html);
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    // ログインしていないブラウザーとして送る（ログアウトしたあと。テストのログインを付けない）
    private MockHttpServletResponse postWithout(Cookie session, String url, String token, String... params) throws Exception {
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders.post(url).cookie(session).param("_csrf", token);
        for (int i = 0; i < params.length; i += 2) {
            request = request.param(params[i], params[i + 1]);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    @Test
    void logoutFromTheSecondScreenAfterTheFirstGoesToTheLoginPage() throws Exception {
        // 同じブラウザーの 2 つの画面（同じ SESSION の cookie）。片方でログアウトすると、セッションが消える
        Browser browser = new Browser().login();
        Cookie session = browser.session;
        String first = csrfToken(browser.get("/lectures").andReturn().getResponse());
        String second = csrfToken(browser.get("/students").andReturn().getResponse());
        browser.send(MockMvcRequestBuilders.post("/logout").param("_csrf", first))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/login"));
        // もう片方の画面のログアウトは、トークンが合わないが、エラー画面（403）ではなく、ログアウトしたあとと同じ画面へ
        MockHttpServletResponse again = postWithout(session, "/logout", second);
        assertThat(again.getStatus()).isEqualTo(302);
        assertThat(again.getRedirectedUrl()).isEqualTo("/login");
    }

    @Test
    void formSentAfterLoginEndedGoesToTheLoginPageWithAMessage() throws Exception {
        Browser browser = new Browser().login();
        Cookie session = browser.session;
        String token = csrfToken(browser.get("/students/new").andReturn().getResponse());
        browser.send(MockMvcRequestBuilders.post("/logout").param("_csrf", csrfToken(browser.get("/").andReturn().getResponse())))
                .andExpect(status().isFound());
        int students = count("SELECT COUNT(*) FROM t_students");
        // 残っている画面のフォーム（ここでは学生の登録）は、保存せずにログイン画面へ。「ログインが切れたため…」を出す
        MockHttpServletResponse sent = postWithout(session, "/students/new", token, "studentCode", "EXPIRED01", "familyName", "a");
        assertThat(sent.getStatus()).isEqualTo(302);
        assertThat(sent.getRedirectedUrl()).isEqualTo("/login?expired=1");
        assertThat(count("SELECT COUNT(*) FROM t_students")).isEqualTo(students);
        String message = "ログインが切れたため、前の画面の操作は行われませんでした。もう一度ログインしてください。";
        // /login は、最後に開いたテナントのログイン画面に、印を付けたまま戻す
        mvc.perform(MockMvcRequestBuilders.get("/login?expired=1").cookie(new Cookie("ams_tenant", "NEEC")))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/login/NEEC?expired=1"));
        mvc.perform(MockMvcRequestBuilders.get("/login/NEEC?expired=1"))
                .andExpect(status().isOk()).andExpect(content().string(containsString(message)));
        mvc.perform(MockMvcRequestBuilders.get("/login?expired=1"))
                .andExpect(status().isOk()).andExpect(content().string(containsString(message)));
        // ふつうに開いたときは出さない
        mvc.perform(MockMvcRequestBuilders.get("/login/NEEC"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(containsString(message))));
        mvc.perform(MockMvcRequestBuilders.get("/login"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(containsString(message))));
    }

    @Test
    void staleTokenWhileLoggedInGoesToTheTopPageAndDoesNothing() throws Exception {
        // ログインしているのにトークンが合わないとき（別の画面でログインし直して、トークンが新しくなったときなど）は、
        // エラー画面（403）ではなくトップ画面に戻して理由を出す。フォームは処理しない（ほかのサイトからの送信でも、何も行われない）
        Browser browser = new Browser().login();
        String old = csrfToken(browser.get("/students/new").andReturn().getResponse());
        // 別の画面でログインし直したことにする（ログインすると Spring Security がトークンを新しくする。ここではセッションのトークンを消す）
        jdbc.sql("DELETE FROM SPRING_SESSION_ATTRIBUTES WHERE ATTRIBUTE_NAME LIKE '%CsrfToken%'").update();
        int students = count("SELECT COUNT(*) FROM t_students");
        browser.send(MockMvcRequestBuilders.post("/students/new").param("_csrf", old)
                        .param("studentCode", "STALE01").param("familyName", "a"))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/?stale=1"));
        assertThat(count("SELECT COUNT(*) FROM t_students")).isEqualTo(students);
        browser.send(MockMvcRequestBuilders.post("/students/new").param("_csrf", "wrong"))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/?stale=1"));
        // ログアウトも、トップ画面に戻すだけでログアウトはしない。トップ画面でログアウトのダイアログを出す（?stale=logout）
        browser.send(MockMvcRequestBuilders.post("/logout").param("_csrf", old))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/?stale=logout"));
        browser.send(MockMvcRequestBuilders.post("/logout"))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/?stale=logout"));
        String message = "画面が古くなっていたため（別の画面でログインし直したなど）、操作は行われませんでした。もう一度操作してください。";
        String dialog = "<dialog id=\"logout-dialog\"";
        String dialogTitle = "ログアウトはまだ完了していません";
        browser.get("/?stale=1").andExpect(status().isOk()).andExpect(content().string(containsString(message)))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString(dialog))));
        browser.get("/").andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString(message))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString(dialog))));
        // ログアウトのときは赤字を出さず、ダイアログ（とそのスクリプト）だけを出す
        String page = browser.get("/?stale=logout").andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString(message))))
                .andExpect(content().string(containsString(dialog)))
                .andExpect(content().string(containsString(dialogTitle)))
                .andExpect(content().string(containsString("/js/logout-dialog.js")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        // ダイアログの「ログアウトする」のフォームは、新しいトークンで /logout に送る（そのままログアウトできる）
        String form = page.substring(page.indexOf(dialog), page.indexOf("</dialog>"));
        assertThat(form).contains("action=\"/logout\"");
        String fresh = csrfToken(form);
        browser.send(MockMvcRequestBuilders.post("/logout").param("_csrf", fresh))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/login"));
    }

    @Test
    void loginStartedFromTwoScreensKeepsBothAndOtherFailuresGoBackToTheLoginPage() throws Exception {
        // 同じブラウザーの 2 つの画面で「ログイン」を押す（まだログインしていない。同じ SESSION の cookie）
        MockHttpServletResponse first = mvc.perform(MockMvcRequestBuilders.get("/oauth2/authorization/NEEC.GOOGLE"))
                .andReturn().getResponse();
        assertThat(first.getStatus()).isEqualTo(302);
        Cookie session = first.getCookie("SESSION");
        MockHttpServletResponse second = mvc.perform(MockMvcRequestBuilders.get("/oauth2/authorization/NEEC.GOOGLE")
                .cookie(session)).andReturn().getResponse();
        String firstState = stateOf(first.getRedirectedUrl());
        String secondState = stateOf(second.getRedirectedUrl());
        assertThat(firstState).isNotEqualTo(secondState);
        // 途中の情報は、どちらもセッションに残る（前は、あとの画面の情報で上書きされた）
        assertThat(count("SELECT COUNT(*) FROM SPRING_SESSION_ATTRIBUTES WHERE ATTRIBUTE_NAME IN (?, ?)",
                PendingLoginRepository.PREFIX + firstState, PendingLoginRepository.PREFIX + secondState)).isEqualTo(2);
        // 合言葉の合わない戻り（ほかの理由の失敗）は、「利用できません」ではなく、ログイン画面に理由を出す
        mvc.perform(MockMvcRequestBuilders.get("/login/oauth2/code/NEEC.GOOGLE").cookie(session)
                        .param("state", "unknown").param("code", "x"))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/login?failed=1"));
        String message = "ログインを完了できませんでした。もう一度ログインしてください。";
        mvc.perform(MockMvcRequestBuilders.get("/login?failed=1").cookie(new Cookie("ams_tenant", "NEEC")))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/login/NEEC?failed=1"));
        mvc.perform(MockMvcRequestBuilders.get("/login?expired=1&failed=1").cookie(new Cookie("ams_tenant", "NEEC")))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/login/NEEC?expired=1&failed=1"));
        mvc.perform(MockMvcRequestBuilders.get("/login/NEEC?failed=1"))
                .andExpect(status().isOk()).andExpect(content().string(containsString(message)));
        mvc.perform(MockMvcRequestBuilders.get("/login?failed=1"))
                .andExpect(status().isOk()).andExpect(content().string(containsString(message)));
        mvc.perform(MockMvcRequestBuilders.get("/login/NEEC"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(containsString(message))));
    }

    // ID サービスへのリダイレクトの URL から合言葉（state）を取り出す
    private static String stateOf(String url) {
        Matcher m = Pattern.compile("[?&]state=([^&]+)").matcher(url);
        assertThat(m.find()).isTrue();
        return java.net.URLDecoder.decode(m.group(1), StandardCharsets.UTF_8);
    }
}
