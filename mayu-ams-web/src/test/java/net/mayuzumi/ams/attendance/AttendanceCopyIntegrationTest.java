package net.mayuzumi.ams.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.IntegrationTestBase;

/** 出席の時限のコピー（同じ日のほかの時限へ）。時限ごとの画面は「コピーして保存」、出席の一覧の画面は画面の選択を変えるだけ */
class AttendanceCopyIntegrationTest extends IntegrationTestBase {

    private static final String L1 = "/lectures/L000000001";
    private static final String PERIOD_1 = L1 + "/periods/2026-10-05/1";
    private static final String GRID = L1 + "/attendances";

    // L000000001（履修者 S00000001・S00000002）に、10-05 の 1〜3 限、10-06 の 1・2 限を作り、出席を入れる。
    // L000000002 にも 10-05 の 2 限を作る（ほかの講義の同じ日の出席が変わらないことを見る）
    @BeforeEach
    void periods() throws Exception {
        jdbc.sql("""
                INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02) VALUES
                  ('NEEC', 'S00000001', 2026, 'K', 'D1'),
                  ('NEEC', 'S00000002', 2026, 'K', 'D1')
                ON DUPLICATE KEY UPDATE attr_01 = VALUES(attr_01), attr_02 = VALUES(attr_02)
                """).update();
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1", "periodCount", "3");
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-06", "periodNo", "1", "periodCount", "2");
        postAs("adm", "/lectures/L000000002/periods", "lectureDate", "2026-10-05", "periodNo", "2");
        // 10-05 1 限：S1 出席・S2 未入力、2 限：S1 欠席・S2 出席、3 限：未入力のまま。10-06 1 限：S1 欠席・S2 出席、2 限：S1 出席
        // （テストのデータの出席区分は 000 未入力・001 出席・002 欠席だけ）
        postAs("tch", GRID, "a_2026-10-05_1_S00000001", "001",
                "a_2026-10-05_2_S00000001", "002", "a_2026-10-05_2_S00000002", "001",
                "a_2026-10-06_1_S00000001", "002", "a_2026-10-06_1_S00000002", "001",
                "a_2026-10-06_2_S00000001", "001");
    }

    private String statusOf(String studentCode, String date, int periodNo) {
        List<String> found = jdbc.sql("SELECT status_code FROM t_attendances WHERE tenant_code = 'NEEC'"
                + " AND lecture_code = 'L000000001' AND student_code = ? AND lecture_date = ? AND period_no = ?")
                .param(studentCode).param(date).param(periodNo)
                .query(String.class).list();
        return found.isEmpty() ? "（行なし）" : found.get(0);
    }

    /** コピー先にしない行（ほかの日付・ほかの講義・コピー元）をすべて並べたもの */
    private List<String> rowsOutside(String date, List<Integer> targets) {
        return jdbc.sql("SELECT CONCAT_WS('|', tenant_code, lecture_code, lecture_date, period_no, student_code, status_code, recorded_at)"
                + " FROM t_attendances ORDER BY 1")
                .query(String.class).list().stream()
                .filter(row -> targets.stream().noneMatch(no -> row.startsWith("NEEC|L000000001|" + date + "|" + no + "|")))
                .toList();
    }

    @Test
    void copiesSavedAttendanceToOtherPeriodsOfSameDay() throws Exception {
        List<String> before = rowsOutside("2026-10-05", List.of(2, 3));

        // 時限ごとの画面：同じ日のほかの時限（2・3 限）だけをコピー先に出す。確認のダイアログの JavaScript を読む
        getAs("tch", PERIOD_1).andExpect(status().isOk())
                .andExpect(content().string(containsString("同じ日の別の時限にコピー")))
                .andExpect(content().string(containsString("name=\"targets\" value=\"2\"")))
                .andExpect(content().string(containsString("name=\"targets\" value=\"3\"")))
                .andExpect(content().string(not(containsString("name=\"targets\" value=\"1\""))))
                .andExpect(content().string(containsString("data-original=\"001\"")))
                .andExpect(content().string(containsString("/js/attendance-changes.js")))
                .andExpect(content().string(containsString("/js/attendance.js")))
                .andExpect(content().string(not(containsString("/js/attendance-copy.js"))));

        postAs("tch", PERIOD_1 + "/copy", "targets", "2", "targets", "3", "targets", "9", "targets", "1")
                .andExpect(redirectedUrl(PERIOD_1))
                .andExpect(flash().attribute("message",
                        "出席を保存し（0 名を変更）、2026-10-05 1 限 の出席を、2・3 限 にコピーしました（3 件を変更）。（9 限 はこの日にないため、コピーしていません）"));

        // コピー先はコピー元と同じ（コピー元が未入力なら未入力に戻す）
        assertThat(statusOf("S00000001", "2026-10-05", 2)).isEqualTo("001");
        assertThat(statusOf("S00000002", "2026-10-05", 2)).isEqualTo("000");
        assertThat(statusOf("S00000001", "2026-10-05", 3)).isEqualTo("001");
        assertThat(statusOf("S00000002", "2026-10-05", 3)).isEqualTo("000");
        // コピー元・ほかの日付・ほかの講義の行は、記録日時も含めて 1 行も変わらない
        assertThat(rowsOutside("2026-10-05", List.of(2, 3))).isEqualTo(before);
        assertThat(statusOf("S00000001", "2026-10-06", 1)).isEqualTo("002");

        // もう一度コピーしても変わらない
        postAs("tch", PERIOD_1 + "/copy", "targets", "2")
                .andExpect(flash().attribute("message", "出席を保存し（0 名を変更）、2026-10-05 1 限 の出席を、2 限 にコピーしました（0 件を変更）。"));
    }

    @Test
    void copiesToPeriodWithoutAttendanceRows() throws Exception {
        // 出席の行がない時限（CSV からまとめて入れた時限）へは、未入力以外だけ行を作る
        jdbc.sql("INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)"
                + " VALUES ('NEEC', 'L000000001', '2026-10-05', 5)").update();
        postAs("tch", PERIOD_1 + "/copy", "targets", "5")
                .andExpect(flash().attribute("message", "出席を保存し（0 名を変更）、2026-10-05 1 限 の出席を、5 限 にコピーしました（1 件を変更）。"));
        assertThat(statusOf("S00000001", "2026-10-05", 5)).isEqualTo("001");
        assertThat(statusOf("S00000002", "2026-10-05", 5)).isEqualTo("（行なし）");
    }

    @Test
    void nothingIsCopiedWithoutTargets() throws Exception {
        List<String> before = rowsOutside("", List.of());
        postAs("tch", PERIOD_1 + "/copy")
                .andExpect(flash().attribute("copyError", "コピー先の時限を選んでください。コピーはしていません。"));
        postAs("tch", PERIOD_1 + "/copy", "targets", "1")
                .andExpect(flash().attribute("copyError", "コピー先の時限を選んでください。コピーはしていません。"));
        postAs("tch", PERIOD_1 + "/copy", "targets", "8")
                .andExpect(flash().attribute("copyError", "8 限 はこの日にないため、コピーはしていません。"));
        assertThat(rowsOutside("", List.of())).isEqualTo(before);
    }

    @Test
    void periodWithoutOtherPeriodsOnSameDay() throws Exception {
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-07", "periodNo", "1");
        getAs("tch", L1 + "/periods/2026-10-07/1")
                .andExpect(content().string(containsString("この日にはほかの時限がないため、コピーできません。")))
                .andExpect(content().string(not(containsString("選んだ時限にコピー"))));
    }

    @Test
    void onlyThoseWhoManageTheLectureCanCopy() throws Exception {
        List<String> before = rowsOutside("", List.of());
        // 担当でない一般教員には、講義があることを知らせない（404）
        postAs("tch2", PERIOD_1 + "/copy", "targets", "2").andExpect(status().isNotFound());
        // ない時限をコピー元にすると 404
        postAs("tch", L1 + "/periods/2026-10-05/7/copy", "targets", "2").andExpect(status().isNotFound());
        assertThat(rowsOutside("", List.of())).isEqualTo(before);
        // 管理者・管理職教員はできる
        postAs("adm", PERIOD_1 + "/copy", "targets", "2").andExpect(flash().attributeExists("message"));
    }

    @Test
    void periodPageCopiesToAllOrLaterPeriods() throws Exception {
        // コピーの欄は「全員を〇〇にする」と、上の「この出席を保存する」のあいだ。「すべての時限」「これ以降の時限」のボタンもある
        String html = getAs("tch", L1 + "/periods/2026-10-05/2").andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        int setAll = html.indexOf("class=\"set-all\"");
        int copy = html.indexOf("同じ日の別の時限にコピー");
        int save = html.indexOf(">この出席を保存する</button>");
        assertThat(setAll).isPositive().isLessThan(copy);
        assertThat(copy).isLessThan(save);
        assertThat(html).contains("name=\"scope\" value=\"all\"", "選んだ時限にコピーして保存", "すべての時限にコピーして保存",
                "これ以降の時限にコピーして保存", "data-source-no=\"2\"",
                "formaction=\"/lectures/L000000001/periods/2026-10-05/2/copy\"");
        // コピーのボタンは「この出席を保存する」と同じフォーム（画面の出席もいっしょに送る）
        assertThat(html.split("<form method=\"post\" data-attendance-form data-unit=\"名\" action=\"/lectures/L000000001/periods/2026-10-05/2\"", -1)).hasSize(2);
        int form = html.indexOf("<form method=\"post\" data-attendance-form data-unit=\"名\" action=\"/lectures/L000000001/periods/2026-10-05/2\"");
        assertThat(form).isPositive().isLessThan(setAll);
        assertThat(html.indexOf("</form>", form)).isGreaterThan(html.lastIndexOf(">この出席を保存する</button>"));
        // 2 限のあとには 3 限があるので、「これ以降」は押せる。3 限（その日の最後）では押せない
        assertThat(html).doesNotContain("value=\"after\" disabled");
        assertThat(getAs("tch", L1 + "/periods/2026-10-05/3").andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .containsPattern("name=\"scope\" value=\"after\"[^>]*title=\"この日には、この時限より後の時限がありません\"[^>]*disabled=\"disabled\"");

        List<String> outsideAfter = rowsOutside("2026-10-05", List.of(3));
        // これ以降（2 限 → 3 限）。選んだ時限（targets）は使わない
        postAs("tch", L1 + "/periods/2026-10-05/2/copy", "scope", "after", "targets", "1")
                .andExpect(flash().attribute("message", "出席を保存し（0 名を変更）、2026-10-05 2 限 の出席を、3 限 にコピーしました（2 件を変更）。"));
        assertThat(statusOf("S00000001", "2026-10-05", 3)).isEqualTo("002");
        assertThat(statusOf("S00000002", "2026-10-05", 3)).isEqualTo("001");
        assertThat(statusOf("S00000001", "2026-10-05", 1)).isEqualTo("001");
        assertThat(rowsOutside("2026-10-05", List.of(3))).isEqualTo(outsideAfter);

        // すべて（3 限 → 1・2 限）
        List<String> outsideAll = rowsOutside("2026-10-05", List.of(1, 2));
        postAs("tch", L1 + "/periods/2026-10-05/3/copy", "scope", "all")
                .andExpect(flash().attribute("message", "出席を保存し（0 名を変更）、2026-10-05 3 限 の出席を、1・2 限 にコピーしました（2 件を変更）。"));
        assertThat(statusOf("S00000001", "2026-10-05", 1)).isEqualTo("002");
        assertThat(statusOf("S00000002", "2026-10-05", 1)).isEqualTo("001");
        assertThat(rowsOutside("2026-10-05", List.of(1, 2))).isEqualTo(outsideAll);

        // 最後の時限の「これ以降」、ほかに時限のない日の「すべて」、知らない決め方は、何もしない
        List<String> before = rowsOutside("", List.of());
        postAs("tch", L1 + "/periods/2026-10-05/3/copy", "scope", "after")
                .andExpect(flash().attribute("copyError", "この日には 2026-10-05 3 限 より後の時限がないため、コピーはしていません。"));
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-07", "periodNo", "1");
        before = rowsOutside("", List.of());
        postAs("tch", L1 + "/periods/2026-10-07/1/copy", "scope", "all")
                .andExpect(flash().attribute("copyError", "この日には 2026-10-07 1 限 のほかに時限がないため、コピーはしていません。"));
        postAs("tch", PERIOD_1 + "/copy", "scope", "every", "targets", "2")
                .andExpect(flash().attribute("copyError", "コピー先の決め方が正しくありません。コピーはしていません。"));
        assertThat(rowsOutside("", List.of())).isEqualTo(before);
    }

    @Test
    void periodPageSavesThenCopies() throws Exception {
        // 画面の出席（S1 欠席・S2 出席）を 1 限に保存してから、3 限にコピーする
        List<String> outside = rowsOutside("2026-10-05", List.of(1, 3));
        postAs("tch", PERIOD_1 + "/copy", "status_S00000001", "002", "status_S00000002", "001", "targets", "3")
                .andExpect(redirectedUrl(PERIOD_1))
                .andExpect(flash().attribute("message",
                        "出席を保存し（2 名を変更）、2026-10-05 1 限 の出席を、3 限 にコピーしました（2 件を変更）。"));
        assertThat(statusOf("S00000001", "2026-10-05", 1)).isEqualTo("002");
        assertThat(statusOf("S00000002", "2026-10-05", 1)).isEqualTo("001");
        assertThat(statusOf("S00000001", "2026-10-05", 3)).isEqualTo("002");
        assertThat(statusOf("S00000002", "2026-10-05", 3)).isEqualTo("001");
        assertThat(rowsOutside("2026-10-05", List.of(1, 3))).isEqualTo(outside);

        // コピーできないとき（3 限の「これ以降」）も、画面の出席は保存する
        postAs("tch", L1 + "/periods/2026-10-05/3/copy", "status_S00000001", "001", "status_S00000002", "001", "scope", "after")
                .andExpect(flash().attribute("message", "出席を保存しました（1 名を変更）。"))
                .andExpect(flash().attribute("copyError", "この日には 2026-10-05 3 限 より後の時限がないため、コピーはしていません。"));
        assertThat(statusOf("S00000001", "2026-10-05", 3)).isEqualTo("001");
        // ほかの時限の学生の欄の名前を送っても、保存するのはこの時限だけ
        assertThat(statusOf("S00000001", "2026-10-05", 2)).isEqualTo("002");
    }

    @Test
    void gridCopiesOnScreenOnly() throws Exception {
        // 見出しの 4 段目に、時限ごとの「<->」（すべて）と「-->」（これ以降）。画面の選択を変えるだけのボタンで、フォームを送らない
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-07", "periodNo", "1");
        String html = getAs("tch", GRID).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(html).contains("class=\"head-copy\"", "&lt;-&gt;", "--&gt;", "rowspan=\"4\"",
                "/js/attendance-grid.js", "data-grid-form", "data-grid-changes",
                "class=\"count changed-count\"", "class=\"grid-month\">2026 年 10 月</h2>");
        assertThat(html.split("<button type=\"button\" class=\"quick-copy-button\"", -1)).hasSize(6 * 2 + 1);
        // 保存するのは「出席を保存する」（表の上と下）だけ。コピーの欄・コピーして保存のボタン・コピーの URL はない
        assertThat(html.split("<button type=\"submit\">出席を保存する</button>", -1)).hasSize(3);
        // 月が 1 つだけでも、月へ移るリンクを出す（上と下の保存のボタンの右）
        assertThat(html.split("href=\"#month-2026-10\" title=\"2026 年 10 月 の表へ移動\">10 月</a>", -1)).hasSize(2 + 1);
        assertThat(html).contains("<p id=\"month-2026-10\" class=\"actions\">");
        assertThat(html.split("type=\"submit\"", -1)).hasSize(4 + 1); // ほかの 2 つはヘッダーのログアウトと期間の「絞り込む」
        assertThat(html).doesNotContain("formaction", "attendances/copy", "copySource", "name=\"targets\"", "name=\"scope\"",
                "コピーして保存", "/js/attendance-copy.js",
                // マスはプルダウンではなくボタン（区分は #status-menu で選ぶ）。時限ごとの画面のスクリプトは使わない
                "<select class=\"status\"", "/js/attendance-changes.js", "data-attendance-form");
        // どの「<->」「-->」も押せる（その日の最初の時限の「<->」、最後の時限の「-->」、時限が 1 つの日も。2026-11-15、利用者の指示）
        assertThat(html).containsPattern("data-scope=\"all\" data-date=\"2026-10-05\" data-no=\"1\"");
        assertThat(html).containsPattern("data-scope=\"after\" data-date=\"2026-10-05\" data-no=\"3\"");
        assertThat(html).containsPattern("data-scope=\"all\" data-date=\"2026-10-07\" data-no=\"1\"");
        assertThat(html).doesNotContainPattern("class=\"quick-copy-button\"[^>]*disabled");

        // 一覧の画面のコピーの URL はなくなった（送っても DB は変わらない）
        List<String> before = rowsOutside("", List.of());
        postAs("tch", GRID + "/copy?scope=all&source=2026-10-05_1", "a_2026-10-05_1_S00000002", "002",
                "targets", "2026-10-05_2")
                .andExpect(status().is4xxClientError());
        assertThat(rowsOutside("", List.of())).isEqualTo(before);

        // 画面で写したマスは、変えたマスとして「出席を保存する」で送る（10-05 の 1 限〈S1 出席・S2 未入力〉を 2 限へ写したときの値）
        postAs("tch", GRID, "a_2026-10-05_2_S00000001", "001", "a_2026-10-05_2_S00000002", "000")
                .andExpect(redirectedUrl(GRID))
                .andExpect(flash().attribute("message", "出席を保存しました（2 件を変更）。"));
        assertThat(statusOf("S00000001", "2026-10-05", 2)).isEqualTo("001");
        assertThat(statusOf("S00000002", "2026-10-05", 2)).isEqualTo("000");
    }

    @Test
    void gridIsSplitByMonth() throws Exception {
        // 10 月（BeforeEach の 5 時限）に、11 月と翌年 1 月の時限を足す。表は月ごとで、月の表ごとに「出席を保存する」
        postAs("tch", L1 + "/periods", "lectureDate", "2026-11-02", "periodNo", "1", "periodCount", "2");
        postAs("tch", L1 + "/periods", "lectureDate", "2027-01-12", "periodNo", "4");
        String html = getAs("tch", GRID).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        int october = html.indexOf("class=\"grid-month\">2026 年 10 月</h2>");
        int november = html.indexOf("class=\"grid-month\">2026 年 11 月</h2>");
        int january = html.indexOf("class=\"grid-month\">2027 年 1 月</h2>");
        assertThat(october).isPositive().isLessThan(november);
        assertThat(november).isLessThan(january);
        assertThat(html.split("class=\"grid-month\"", -1)).hasSize(3 + 1);
        // 画面に入れる表は最初の月（10 月）だけ。ほかの月は枠だけで、スクロールで近づいたときに月の表の URL から受け取る（attendance-grid.js）
        assertThat(html.split("<table class=\"grid\" data-month-table>", -1)).hasSize(1 + 1);
        assertThat(html).contains("data-src=\"/lectures/L000000001/attendances/months/2026-10\"",
                "data-src=\"/lectures/L000000001/attendances/months/2026-11\">",
                "data-src=\"/lectures/L000000001/attendances/months/2027-01\">", "data-rows=\"2\"");
        // 読み込んだ印（data-state="loaded"）は、最初の月の枠だけ
        assertThat(html.split("data-state=\"loaded\"", -1)).hasSize(2);
        assertThat(html.indexOf("data-state=\"loaded\"")).isBetween(october, november);
        assertThat(html.split("スクロールで近づくと、この月の表を読み込みます。", -1)).hasSize(2 + 1);
        // 保存のボタンは、いちばん上と、月の表ごとの下（月と月のあいだ・最後の月の下）。フォームは 1 つ
        String save = "<button type=\"submit\">出席を保存する</button>";
        assertThat(html.split(save, -1)).hasSize(4 + 1);
        assertThat(html.indexOf(save)).isLessThan(october);
        assertThat(html.substring(october, november)).contains("</table>", save, "data-column=\"2026-10-06_2\"")
                .doesNotContain("data-column=\"2026-11-02_1\"");
        assertThat(html.substring(november)).doesNotContain("data-column=", "</table>");
        assertThat(html.lastIndexOf(save)).isGreaterThan(january);
        assertThat(html.split("id=\"attendance-grid\"", -1)).hasSize(2);
        assertThat(html.indexOf("</form>", html.indexOf("id=\"attendance-grid\""))).isGreaterThan(html.lastIndexOf(save));

        // 月の表の URL は、その月の表だけを返す（どの月の表にも、履修者 2 人の行がある）
        String nov = getAs("tch", GRID + "/months/2026-11").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(nov.strip()).startsWith("<table class=\"grid\" data-month-table>").endsWith("</table>");
        assertThat(nov).contains("data-column=\"2026-11-02_1\"", "data-column=\"2026-11-02_2\"", "<span>（2026/11 月）</span>")
                .doesNotContain("data-column=\"2026-10-05_1\"", "data-column=\"2027-01-12_4\"", "<html", "出席を保存する");
        String jan = getAs("tch", GRID + "/months/2027-01").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(jan).contains("data-column=\"2027-01-12_4\"").doesNotContain("data-column=\"2026-11-02_1\"");
        for (String month : new String[] { html.substring(october, november), nov, jan }) {
            assertThat(month.split("<td class=\"fix fix-1\">S00000001</td>", -1)).hasSize(2);
            assertThat(month.split("<tr data-s=\"S00000002\">", -1)).hasSize(2);
        }
        // 時限のない月・月の形が違う URL・扱えない講義は 404
        getAs("tch", GRID + "/months/2026-12").andExpect(status().isNotFound());
        getAs("tch", GRID + "/months/2026-1").andExpect(status().isNotFound());
        getAs("tch", GRID + "/months/x").andExpect(status().isNotFound());
        getAs("tch2", GRID + "/months/2026-10").andExpect(status().isNotFound());
        getAs("adm", "/lectures/LX00000001/attendances/months/2026-10").andExpect(status().isNotFound());
        // 保存のボタンの右（変えた件数の右）に、すべての月へ移るリンク（同じページの中。どの保存のボタンにも 3 つ。年をまたぐので「2026/10 月」の形）。
        // 移る先は、その月の表の上の保存のボタンの段（いちばん上の段が 10 月、月と月のあいだの段が 11 月・1 月。最後の段には付けない）
        assertThat(html.split("<p id=\"month-", -1)).hasSize(3 + 1);
        int octAnchor = html.indexOf("<p id=\"month-2026-10\" class=\"actions\">");
        int novAnchor = html.indexOf("<p id=\"month-2026-11\" class=\"actions\">");
        int janAnchor = html.indexOf("<p id=\"month-2027-01\" class=\"actions\">");
        assertThat(octAnchor).isPositive().isLessThan(html.indexOf(save)).isLessThan(october);
        assertThat(html.substring(octAnchor, october)).contains(save).doesNotContain("</table>");
        assertThat(novAnchor).isGreaterThan(html.indexOf("</table>", october)).isLessThan(november);
        assertThat(html.substring(novAnchor, november)).contains(save).doesNotContain("</table>");
        assertThat(janAnchor).isGreaterThan(novAnchor).isLessThan(january);
        assertThat(html.split("<span class=\"month-jump\">", -1)).hasSize(4 + 1);
        assertThat(html.split("href=\"#month-2026-10\" title=\"2026 年 10 月 の表へ移動\">2026/10 月</a>", -1)).hasSize(4 + 1);
        assertThat(html.split("href=\"#month-2026-11\" title=\"2026 年 11 月 の表へ移動\">2026/11 月</a>", -1)).hasSize(4 + 1);
        assertThat(html.split("href=\"#month-2027-01\" title=\"2027 年 1 月 の表へ移動\">2027/1 月</a>", -1)).hasSize(4 + 1);
        int firstSave = html.indexOf(save);
        assertThat(html.indexOf("class=\"count changed-count\"", firstSave)).isLessThan(html.indexOf("class=\"month-jump\"", firstSave));

        // 月の違うマスも、1 回の保存で送れる
        postAs("tch", GRID, "a_2026-11-02_1_S00000001", "002", "a_2027-01-12_4_S00000002", "001")
                .andExpect(flash().attribute("message", "出席を保存しました（2 件を変更）。"));
        assertThat(statusOf("S00000001", "2026-11-02", 1)).isEqualTo("002");
        assertThat(statusOf("S00000002", "2027-01-12", 4)).isEqualTo("001");
    }

    @Test
    void lecturePageShowsPeriodsByMonth() throws Exception {
        // 講義の詳細の「実施日・時限」は 1 か月ごと。時限のある月だけを「← 前の月」「次の月 →」でたどる（12 月は飛ばす）
        postAs("tch", L1 + "/periods", "lectureDate", "2026-11-02", "periodNo", "1", "periodCount", "2")
                .andExpect(redirectedUrl(L1 + "?pm=2026-11"));
        postAs("tch", L1 + "/periods", "lectureDate", "2027-01-12", "periodNo", "4")
                .andExpect(redirectedUrl(L1 + "?pm=2027-01"));

        String november = getAs("tch", L1 + "?pm=2026-11").andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(november).contains("<strong>2026 年 11 月</strong>", "2 件（全 8 件）",
                "href=\"/lectures/L000000001?pm=2026-10#periods\">← 前の月</a>",
                "href=\"/lectures/L000000001?pm=2027-01#periods\">次の月 →</a>",
                "id=\"periods\"", "value=\"2026-11-02:1\"", "value=\"2026-11-02:2\"",
                "<input type=\"hidden\" name=\"pm\" value=\"2026-11\">");
        assertThat(november).doesNotContain("value=\"2026-10-05:1\"", "value=\"2027-01-12:4\"");

        // 最初の月には「← 前の月」、最後の月には「次の月 →」のリンクがない
        String october = getAs("tch", L1 + "?pm=2026-10").andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(october).contains("<strong>2026 年 10 月</strong>", "5 件（全 8 件）", "value=\"2026-10-06:2\"",
                "?pm=2026-11#periods\">次の月 →</a>", "<span class=\"disabled\" aria-disabled=\"true\">← 前の月</span>");
        assertThat(october).doesNotContain("← 前の月</a>", "value=\"2026-11-02:1\"");
        String january = getAs("tch", L1 + "?pm=2027-01").andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(january).contains("<strong>2027 年 1 月</strong>", "1 件（全 8 件）",
                "?pm=2026-11#periods\">← 前の月</a>", "<span class=\"disabled\" aria-disabled=\"true\">次の月 →</span>");

        // 月を選ばないとき・時限のない月・形の違う値は、今日の月（なければ今日より前でいちばん近い月、それもなければ最初の月）
        java.time.YearMonth today = java.time.YearMonth.from(
                jdbc.sql("SELECT CURDATE()").query(java.time.LocalDate.class).single());
        java.util.TreeSet<java.time.YearMonth> months = new java.util.TreeSet<>(List.of(
                java.time.YearMonth.of(2026, 10), java.time.YearMonth.of(2026, 11), java.time.YearMonth.of(2027, 1)));
        java.time.YearMonth expected = months.floor(today) != null ? months.floor(today) : months.first();
        String label = "<strong>" + expected.getYear() + " 年 " + expected.getMonthValue() + " 月</strong>";
        for (String url : List.of(L1, L1 + "?pm=2026-12", L1 + "?pm=abc", L1 + "?pm=")) {
            getAs("tch", url).andExpect(status().isOk()).andExpect(content().string(containsString(label)));
        }

        // まとめての削除のあとは、同じ月の一覧に戻る。月の時限がなくなったら、ほかの月を出す
        postAs("tch", L1 + "/periods/selected/delete", "periods", "2026-11-02:1", "pm", "2026-11")
                .andExpect(redirectedUrl(L1 + "?pm=2026-11"));
        postAs("tch", L1 + "/periods/selected/delete", "periods", "2026-11-02:2", "pm", "x")
                .andExpect(redirectedUrl(L1));
        getAs("tch", L1 + "?pm=2026-11").andExpect(status().isOk())
                .andExpect(content().string(not(containsString("2026 年 11 月"))));

        // 時限が 1 つもない講義には、月の切り替えを出さない
        postAs("adm", "/lectures/L000000002/periods/selected/delete", "periods", "2026-10-05:2");
        getAs("adm", "/lectures/L000000002").andExpect(status().isOk())
                .andExpect(content().string(containsString("まだ登録されていません")))
                .andExpect(content().string(not(containsString("month-pager"))));
    }

    @Test
    void periodPageLinksToPreviousAndNextPeriods() throws Exception {
        // 時限は 10-05 の 1〜3 限、10-06 の 1・2 限（BeforeEach）。前後の時限は、実施日・時限の順で、日付をまたぐ
        String first = getAs("tch", PERIOD_1).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(first).contains("<span class=\"disabled\" aria-disabled=\"true\">← 前の時限</span>",
                "href=\"/lectures/L000000001/periods/2026-10-05/2\"\n       title=\"2026-10-05 2 限\">次の時限 →</a>");
        assertThat(first).doesNotContain("← 前の時限</a>");
        // 「← 講義」は、この時限の月の一覧に戻る
        assertThat(first).contains("href=\"/lectures/L000000001?pm=2026-10\">← プログラミング</a>");
        // 前後の時限は、見出しと出席のフォームのあいだ
        assertThat(first.indexOf("<h1>")).isLessThan(first.indexOf("period-pager"));
        assertThat(first.indexOf("period-pager")).isLessThan(first.indexOf("data-attendance-form"));

        String lastOfDay = getAs("tch", L1 + "/periods/2026-10-05/3").andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(lastOfDay).contains(
                "href=\"/lectures/L000000001/periods/2026-10-05/2\"\n       title=\"2026-10-05 2 限\">← 前の時限</a>",
                "href=\"/lectures/L000000001/periods/2026-10-06/1\"\n       title=\"2026-10-06 1 限\">次の時限 →</a>");

        String last = getAs("tch", L1 + "/periods/2026-10-06/2").andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(last).contains("<span class=\"disabled\" aria-disabled=\"true\">次の時限 →</span>",
                "href=\"/lectures/L000000001/periods/2026-10-06/1\"\n       title=\"2026-10-06 1 限\">← 前の時限</a>");
        assertThat(last).doesNotContain("次の時限 →</a>");

        // ほかの講義の時限（L000000002 の 10-05 2 限）へは移らない。時限が 1 つだけの講義は、どちらも文字だけ
        String only = getAs("adm", "/lectures/L000000002/periods/2026-10-05/2").andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(only).contains("<span class=\"disabled\" aria-disabled=\"true\">← 前の時限</span>", "<span class=\"disabled\" aria-disabled=\"true\">次の時限 →</span>");
        assertThat(only).doesNotContain("← 前の時限</a>", "次の時限 →</a>");
    }
}
