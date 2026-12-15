package net.mayuzumi.ams.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.sql.DataSource;

import jakarta.servlet.http.Cookie;
import net.mayuzumi.ams.csvjob.CsvLimiter;
import net.mayuzumi.ams.csvjob.CsvAdmission;
import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/**
 * 出席率のリスト（{@code /lists/…}）のセキュリティ：ログイン、テナント・担当の範囲、不正な URL・入力・ヘッダー・cookie。
 * データは {@link RateListIntegrationTest} と同じ（S00000001・S00000002 は NEEC、tch は L000000001 の担当）。
 */
class RateListSecurityIntegrationTest extends IntegrationTestBase {

    private static final List<String> LISTS = List.of("students-summary", "student-lectures", "lectures-summary", "lecture-students");
    private static final String COOKIE = "ams_cond_NEEC_lists";

    @Autowired
    DataSource dataSource;

    @Autowired
    CsvLimiter limiter;

    @BeforeEach
    void attendances() {
        jdbc.sql("""
                INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES
                  ('NEEC', 'L000000001', '2026-10-01', 1)
                """).update();
        jdbc.sql("""
                INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code) VALUES
                  ('NEEC', 'L000000001', '2026-10-01', 1, 'S00000001', '001')
                """).update();
    }

    private String body(MockHttpServletResponse response) throws Exception {
        return response.getContentAsString(StandardCharsets.UTF_8);
    }

    private MockHttpServletResponse as(String userId, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(TestLogin.as("NEEC", userId))).andReturn().getResponse();
    }

    @Test
    void loginIsRequired() throws Exception {
        // ログインしていなければ、画面も CSV もテナントのログイン画面へ移し、データを返さない
        for (String list : LISTS) {
            for (String url : List.of("/lists/" + list + "?run=1", "/lists/" + list + "/csv")) {
                MockHttpServletResponse response = mvc.perform(get(url)).andReturn().getResponse();
                assertThat(response.getStatus()).as(url).isEqualTo(302);
                assertThat(response.getRedirectedUrl()).as(url).startsWith("/login");
                assertThat(body(response)).doesNotContain("S00000001", "L000000001");
            }
        }
        // 偽の SESSION の cookie（ないセッション・形の正しくない値）も同じ
        for (String session : List.of("ZmFrZS1zZXNzaW9uLWlk", "%%%", "' OR 1=1 --")) {
            MockHttpServletResponse response = mvc.perform(get("/lists/students-summary?run=1")
                    .cookie(new Cookie("SESSION", session))).andReturn().getResponse();
            assertThat(response.getStatus()).as(session).isEqualTo(302);
            assertThat(body(response)).doesNotContain("S00000001");
        }
    }

    @Test
    void otherTenantSeesNothingOfNeec() throws Exception {
        // ほかのテナントの管理者は、NEEC の学生・講義を 1 つも見られない（URL・入力でテナントを変えることもできない）
        for (String list : LISTS) {
            for (String url : List.of("/lists/" + list + "?run=1&tenant=NEEC&tenant_code=NEEC",
                    "/lists/" + list + "/csv?tenant=NEEC")) {
                MockHttpServletResponse response = mvc.perform(get(url).with(TestLogin.as("OTHER", "oadm")))
                        .andReturn().getResponse();
                assertThat(response.getStatus()).as(url).isEqualTo(200);
                assertThat(body(response)).as(url).doesNotContain("S00000001", "S00000002", "L000000001", "L000000002");
            }
        }
    }

    @Test
    void viewerCannotBeWidenedByRequest() throws Exception {
        // 一般教員は担当の講義（L000000001）の分だけ。URL の viewer・user_id・tenant は使わない
        for (String list : LISTS) {
            String base = body(as("tch", get("/lists/" + list + "?run=1")));
            String spoofed = body(as("tch", get("/lists/" + list + "?run=1")
                    .param("viewer", "").param("viewerUserId", "adm").param("user_id", "adm").param("tenant", "OTHER")));
            assertThat(count(spoofed)).as(list).isEqualTo(count(base));
            assertThat(spoofed).as(list).doesNotContain("L000000002");
            // キーワードの % _ は文字として探す（担当以外の講義を探し出す道具にならない）
            assertThat(body(as("tch", get("/lists/" + list + "?run=1").param("q", "%")))).doesNotContain("L000000002");
            byte[] csv = as("tch", get("/lists/" + list + "/csv").param("viewer", "")).getContentAsByteArray();
            assertThat(new String(csv, StandardCharsets.UTF_8)).as(list).doesNotContain("L000000002");
        }
        // 担当のない一般教員は 0 件
        assertThat(body(as("tch2", get("/lists/lectures-summary?run=1&viewer=")))).contains("0 件");
    }

    // 画面の件数（「3 件」の 3）
    private static int count(String html) {
        var matcher = java.util.regex.Pattern.compile("(\\d+) 件").matcher(html);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : -1;
    }

    @Test
    void requiredAttributesCannotBeBypassed() throws Exception {
        // 必ず選ぶ属性（ここでは一般教員の ① の学校）：空白だけ・定義のない名前では満たさない。CSV は 400
        jdbc.sql("UPDATE t_user_roles SET required_attr_level_student_lists = 1 WHERE tenant_code = 'NEEC' AND role_code = 'TEACHER'")
                .update();
        assertThat(body(as("tch", get("/lists/students-summary?run=1").param("attr_01", "  ")))).contains("学校を選んでください。")
                .doesNotContain("S00000001");
        assertThat(body(as("tch", get("/lists/students-summary?run=1&attr_01x=K&ATTR_01=K")))).contains("学校を選んでください。");
        assertThat(as("tch", get("/lists/students-summary/csv").param("attr_01", " ")).getStatus()).isEqualTo(400);
        assertThat(as("tch", get("/lists/students-summary/csv")).getStatus()).isEqualTo(400);
        // ないコードを選んでも、担当の範囲は広がらない（0 件）
        assertThat(body(as("tch", get("/lists/students-summary?run=1&attr_01=NOPE")))).contains("0 件");
    }

    @Test
    void wrongUrlsAreNotFound() throws Exception {
        // 前の名前（/lists/students・/lists/lectures。2026-11-20 に -summary を付けた）も、ない種類
        for (String url : List.of("/lists/unknown", "/lists/STUDENTS-SUMMARY", "/lists/students", "/lists/lectures",
                "/lists/students-summary/csv/x", "/lists/students-summary/", "/lists/unknown/csv",
                "/lists/students-summary%2Fcsv")) {
            int status = as("adm", get(url)).getStatus();
            assertThat(status).as(url).isIn(400, 404);
        }
        // 書き込みの方法では受け付けない（CSRF のトークンがなければトップ画面に戻すだけ〈StaleFormAccessDeniedHandler〉、あっても GET だけ）
        MockHttpServletResponse noToken = as("adm", post("/lists/students-summary?run=1"));
        assertThat(noToken.getStatus()).isEqualTo(302);
        assertThat(noToken.getRedirectedUrl()).isEqualTo("/?stale=1");
        assertThat(as("adm", post("/lists/students-summary?run=1").with(csrf())).getStatus()).isEqualTo(405);
    }

    @Test
    void sqlLikeInputIsOnlyAValue() throws Exception {
        // キーワード・属性の値の SQL は、ただの文字として探す（0 件。エラーにも全件にもならない）
        for (String list : LISTS) {
            // 属性は、そのリストで定義のある列（学生系は学生の attr_01、講義系は講義の attr_03）
            String attr = list.startsWith("student") ? "attr_01" : "attr_03";
            for (String[] param : new String[][] { { "q", "' OR 1=1 -- " }, { "q", "\") OR (\"1\"=\"1" },
                    { attr, "K' OR '1'='1" }, { attr, "K') UNION SELECT 1 -- " } }) {
                MockHttpServletResponse response = as("adm", get("/lists/" + list + "?run=1").param(param[0], param[1]));
                assertThat(response.getStatus()).as(list + " " + param[1]).isEqualTo(200);
                assertThat(count(body(response))).as(list + " " + param[1]).isZero();
            }
        }
        // 属性の列名は定義から作るので、入力の名前に SQL を書いても使わない（条件なしと同じ件数）
        String base = body(as("adm", get("/lists/students-summary?run=1")));
        String injected = body(as("adm", get("/lists/students-summary?run=1").param("attr_01) OR (1", "1")
                .param("attr_11", "X").param("attr_1", "X")));
        assertThat(count(injected)).isEqualTo(count(base)).isPositive();
        // キーワードの NUL・改行などの制御文字は空白にして探し、検索の欄にもそのまま出さない（講義・学生・ユーザーの一覧も同じ）
        for (String url : List.of("/lists/students-summary?run=1", "/lists/lectures-summary?run=1", "/lectures", "/students", "/users")) {
            MockHttpServletResponse response = as("adm", get(url).param("q", " a\u0000b\r\nc\u2028 "));
            assertThat(response.getStatus()).as(url).isEqualTo(200);
            assertThat(body(response)).as(url).doesNotContain("\u0000", "\u2028").contains("value=\"a b  c\"");
        }
    }

    @Test
    void csvIsMadeOneAtATimePerUser() throws Exception {
        // 同じ人の CSV を作っている途中（DB の名前付きロックを、ほかの接続が持っているところ）に押すと、
        // CSV は作らず、同じ条件のリストの画面（run=1。印の dl は外す）に戻して理由を出す
        try (Connection other = dataSource.getConnection()) {
            assertThat(lock(other, "GET_LOCK", "adm")).isEqualTo(1);
            MockHttpServletResponse busy = mvc.perform(get("/lists/students-summary/csv?q=S0&dl=abcdef12345678")
                    .with(TestLogin.as("NEEC", "adm")))
                    .andExpect(status().isFound())
                    .andExpect(redirectedUrl("/lists/students-summary?q=S0&run=1"))
                    .andExpect(flash().attribute("csvError", containsString("前の CSV の処理（作成・ダウンロード・アップロード）が終わるまで")))
                    .andReturn().getResponse();
            // 戻った画面に理由を出す（ブラウザーと同じく、返ってきた SESSION の cookie を付けて開く。メッセージはセッションで渡る）
            assertThat(body(mvc.perform(get(busy.getRedirectedUrl()).cookie(busy.getCookie("SESSION"))
                    .with(TestLogin.as("NEEC", "adm"))).andReturn().getResponse()))
                    .contains("<p class=\"error\" data-csv-busy=\"/csv/busy\" data-csv-message>前の CSV の処理（作成・ダウンロード・アップロード）が終わるまで、次の CSV は作成できません。");
            assertThat(busy.getHeaders("Set-Cookie")).noneMatch(c -> c.startsWith("ams_download="));
            // ユーザー ID の大文字・小文字が違っても同じ人
            assertThat(lock(other, "RELEASE_LOCK", "adm")).isEqualTo(1);
            assertThat(lock(other, "GET_LOCK", "ADM")).isEqualTo(1);
            assertThat(as("adm", get("/lists/students-summary/csv")).getStatus()).isEqualTo(302);
            // ほかの人は作れる。HEAD は集計しないので、ロックを見ずにヘッダーだけを返す
            assertThat(as("stf", get("/lists/students-summary/csv")).getStatus()).isEqualTo(200);
            MockHttpServletResponse head = as("adm", head("/lists/students-summary/csv"));
            assertThat(head.getStatus()).isEqualTo(200);
            assertThat(head.getHeader("Content-Disposition")).startsWith("attachment; filename=\"attendance-rate-students-summary_");
            assertThat(head.getContentAsByteArray()).isEmpty();
            assertThat(lock(other, "RELEASE_LOCK", "ADM")).isEqualTo(1);
        }
        // ロックがなければ作る。印（dl）が正しい形なら、送り始めるときに同じ値の cookie を付ける（画面のスクリプトが読むので HttpOnly にしない）
        MockHttpServletResponse csv = as("adm", get("/lists/students-summary/csv?dl=abcdef12345678"));
        assertThat(csv.getStatus()).isEqualTo(200);
        assertThat(new String(csv.getContentAsByteArray(), StandardCharsets.UTF_8)).contains("S00000001");
        assertThat(csv.getHeaders("Set-Cookie")).anySatisfy(cookie -> assertThat(cookie)
                .startsWith("ams_download=abcdef12345678;").contains("Path=/;").doesNotContain("HttpOnly"));
        // 終わったらロックを外している（ほかの接続がすぐに取れる）
        try (Connection other = dataSource.getConnection()) {
            assertThat(lock(other, "GET_LOCK", "adm")).isEqualTo(1);
            assertThat(lock(other, "RELEASE_LOCK", "adm")).isEqualTo(1);
        }
        // 形の違う印には cookie を付けない（短い・記号・長すぎる）
        for (String token : List.of("abc", "<script>x</script>", "a".repeat(65), "abcdefgh;Path=/")) {
            MockHttpServletResponse response = as("adm", get("/lists/students-summary/csv").param("dl", token));
            assertThat(response.getStatus()).as(token).isEqualTo(200);
            assertThat(response.getHeaders("Set-Cookie")).as(token).noneMatch(c -> c.startsWith("ams_download="));
        }
    }

    @Test
    void csvIsRefusedWithoutWaitingWhenTheInstanceIsBusy() throws Exception {
        // このインスタンスの上限まで CSV を作っていれば（まだ見込みの出ていない CSV でふさぐ）、待たせずに
        // 同じ条件のリストの画面に戻して理由を出す（ほかの人がいることは言わない）。同じ人のロックは取らず、一時ファイルも残さない
        long before = temporaryFiles();
        List<CsvAdmission.Permit> held = new ArrayList<>();
        try {
            for (int i = 0; i < 20; i++) {
                CsvAdmission.Permit permit = limiter.tryAcquire(RateList.STUDENTS_SUMMARY);
                if (permit == null) {
                    break;
                }
                held.add(permit);
            }
            assertThat(held).isNotEmpty();
            mvc.perform(get("/lists/students-summary/csv?q=S0&dl=abcdef12345678").with(TestLogin.as("NEEC", "adm")))
                    .andExpect(status().isFound())
                    .andExpect(redirectedUrl("/lists/students-summary?q=S0&run=1"))
                    .andExpect(flash().attribute("csvError", containsString("混み合っているため、今は CSV を作成できません")));
            assertThat(temporaryFiles()).isEqualTo(before);
            try (Connection other = dataSource.getConnection()) {
                assertThat(lock(other, "GET_LOCK", "adm")).isEqualTo(1);
                assertThat(lock(other, "RELEASE_LOCK", "adm")).isEqualTo(1);
            }
        } finally {
            held.forEach(CsvAdmission.Permit::close);
        }
        // 空けば作れる
        assertThat(as("adm", get("/lists/students-summary/csv")).getStatus()).isEqualTo(200);
    }

    @Test
    void csvIsMadeInATemporaryFileAndSentWhole() throws Exception {
        // 一時ファイルにすべて書いてから送る。長さ（Content-Length）は付けない（Cloud Run の 1 回の応答の上限 32 MiB にかからないよう、
        // chunked で送る。2026-12-07）。送り終えたら一時ファイルを消す
        long before = temporaryFiles();
        MockHttpServletResponse csv = as("adm", get("/lists/student-lectures/csv"));
        assertThat(csv.getStatus()).isEqualTo(200);
        byte[] body = csv.getContentAsByteArray();
        assertThat(csv.getHeader("Content-Length")).isNull();
        assertThat(new String(body, StandardCharsets.UTF_8)).startsWith("\uFEFF学籍番号,").contains("S00000001");
        assertThat(temporaryFiles()).isEqualTo(before);
    }

    // 作りかけ・送りかけの CSV の一時ファイルの数
    private static long temporaryFiles() throws Exception {
        try (var files = java.nio.file.Files.list(java.nio.file.Path.of(System.getProperty("java.io.tmpdir")))) {
            return files.filter(f -> f.getFileName().toString().startsWith(RateListController.TEMP_PREFIX)).count();
        }
    }

    // アプリと同じ名前の CSV のロックを、テストの接続で取る・外す（GET_LOCK は待たない）
    private static int lock(Connection connection, String function, String userId) throws Exception {
        String args = "GET_LOCK".equals(function) ? ", 0" : "";
        try (PreparedStatement statement = connection.prepareStatement("SELECT " + function
                + "(CONCAT('ams-rate-csv-', MD5(CONCAT('NEEC', '/', LOWER(?))))" + args + ")")) {
            statement.setString(1, userId);
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    @Test
    void outOfRangeNumbersAndDates() throws Exception {
        // ページ・行数のあふれ・負・文字は、範囲の中に直す（エラーにしない）
        for (String query : List.of("page=-5", "page=99999999999", "page=2147483647&size=1000", "size=100000",
                "size=-1&page=abc", "size=2147483647&page=2147483647")) {
            MockHttpServletResponse response = as("adm", get("/lists/student-lectures?run=1&" + query));
            assertThat(response.getStatus()).as(query).isEqualTo(200);
            assertThat(count(body(response))).as(query).isPositive();
        }
        // ない日付・形の違う日付・DB の日付の範囲（1000〜9999 年）の外の年・4 桁でない年・全角の数字は、画面ではメッセージ、CSV では 400
        for (String date : List.of("2026-02-30", "2026/10/01", "x", "<script>", "+10000-01-01", "+999999999-12-31",
                "0000-01-01", "-0001-01-01", "0999-12-31", "26-10-01", "２０２６-10-01")) {
            assertThat(body(as("adm", get("/lists/students-summary?run=1").param("from", date))))
                    .as(date).contains("期間の日付は yyyy-MM-dd の形で入力してください。");
            assertThat(as("adm", get("/lists/students-summary/csv").param("to", date)).getStatus()).as(date).isEqualTo(400);
        }
        // 範囲の端の年は使える
        for (String date : List.of("1000-01-01", "9999-12-31")) {
            assertThat(body(as("adm", get("/lists/students-summary?run=1").param("from", date)))).as(date)
                    .doesNotContain("期間の日付は");
            assertThat(as("adm", get("/lists/students-summary/csv").param("from", date)).getStatus()).as(date).isEqualTo(200);
        }
        // 条件を覚える cookie の日付も同じ決まりで読む（扱えない年は欄に入れない）
        String html = body(as("adm", get("/lists/students-summary")
                .cookie(new Cookie(COOKIE, "s_remember_period=1&s_from=%2B10000-01-01&s_to=0000-01-01"))));
        assertThat(html).doesNotContain("10000-01-01", "0000-01-01");
    }

    @Test
    void inputIsEscapedInThePage() throws Exception {
        // 入力の値を画面に出すときはエスケープする（キーワード・期間・ページ送りや CSV の URL）
        String script = "\"><script>alert(1)</script>";
        String html = body(as("adm", get("/lists/students-summary?run=1").param("q", script).param("size", "100")));
        assertThat(html).doesNotContain("<script>alert(1)").contains("&lt;script&gt;alert(1)");
        html = body(as("adm", get("/lists/students-summary?run=1").param("from", "\"><img src=x onerror=alert(1)>")));
        assertThat(html).doesNotContain("<img src=x").contains("&lt;img src=x");
        // 属性の値は選択肢の中からだけ出す（入力の値をそのまま出さない）
        assertThat(body(as("adm", get("/lists/students-summary?run=1").param("attr_01", script)))).doesNotContain("<script>alert");
    }

    @Test
    void forgedHostHeadersAreNotUsed() throws Exception {
        // ページ送り・行数・CSV のリンクは、相対の URL（ほかのサイトを指さない）
        MockHttpServletResponse response = as("adm", get("/lists/students-summary?run=1&size=100")
                .header("Host", "evil.example")
                .header("X-Forwarded-Host", "evil.example")
                .header("Forwarded", "host=evil.example;proto=https")
                .header("X-Forwarded-Prefix", "/evil"));
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(body(response)).doesNotContain("evil");
        assertThat(response.getHeaderNames().stream().map(response::getHeader)).noneMatch(v -> v.contains("evil"));
    }

    @Test
    void tamperedCookieIsIgnored() throws Exception {
        // 条件を覚える cookie を書き換えても、今の選択肢にない値・日付でない値・形の正しくない値・長すぎる値は欄に入れない
        for (String value : List.of("s_remember_attrs=1&s_attr_01=NOPE&s_attr_09=X",
                "s_remember_attrs=1&s_attr_01=%3Cscript%3E",
                "s_remember_period=1&s_from=%3Cscript%3E&s_to=2026-13-40",
                "s_remember_attrs=1&s_attr_01=%zz",
                "s_remember_attrs=1&x=" + "a".repeat(3000))) {
            String html = body(as("adm", get("/lists/students-summary").cookie(new Cookie(COOKIE, value))));
            assertThat(html).as(value).doesNotContain("NOPE", "<script>", "2026-13-40");
            assertThat(attr01SelectsK(html)).as(value).isFalse();
        }
        // ほかのテナントの名前の cookie は読まない
        String html = body(as("adm", get("/lists/students-summary")
                .cookie(new Cookie("ams_cond_OTHER_lists", "s_remember_attrs=1&s_attr_01=K"))));
        assertThat(attr01SelectsK(html)).isFalse();
        // 正しい値なら欄に入れる（上の確認が、cookie を読んでいないために通っているのではないこと）
        html = body(as("adm", get("/lists/students-summary").cookie(new Cookie(COOKIE, "s_remember_attrs=1&s_attr_01=K"))));
        assertThat(attr01SelectsK(html)).isTrue();
    }

    /** 条件の欄の {@code attr_01} で、選択肢 {@code K} が選ばれているか（覚えた条件を欄に入れたかの目印）。 */
    private static boolean attr01SelectsK(String html) {
        var select = java.util.regex.Pattern.compile("<select name=\"attr_01\".*?</select>", java.util.regex.Pattern.DOTALL)
                .matcher(html);
        return select.find() && select.group().matches("(?s).*<option value=\"K\"[^>]*selected=\"selected\".*");
    }

    @Test
    void securityHeaders() throws Exception {
        // 画面も CSV も、キャッシュさせず、ほかのサイトに埋め込ませず、種類を推測させない
        for (String url : List.of("/lists/students-summary?run=1", "/lists/students-summary/csv")) {
            MockHttpServletResponse response = as("adm", get(url));
            assertThat(response.getHeader("Cache-Control")).as(url).contains("no-store");
            assertThat(response.getHeader("X-Content-Type-Options")).as(url).isEqualTo("nosniff");
            assertThat(response.getHeader("Content-Security-Policy")).as(url).contains("frame-ancestors 'none'");
        }
        // CSV のファイル名は、リストの種類と DB の日時だけで作る（入力を入れない）
        MockHttpServletResponse csv = as("adm", get("/lists/students-summary/csv").param("q", "\"\r\nX-Evil: 1"));
        assertThat(csv.getHeader("Content-Disposition"))
                .matches("attachment; filename=\"attendance-rate-students-summary_\\d{8}-\\d{6}\\.csv\"");
        assertThat(csv.getHeader("X-Evil")).isNull();
    }
}
