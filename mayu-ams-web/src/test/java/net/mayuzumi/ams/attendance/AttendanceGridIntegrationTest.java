package net.mayuzumi.ams.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.IntegrationTestBase;

/** 出席の一覧（学生が縦、実施日・時限が横）の画面 */
class AttendanceGridIntegrationTest extends IntegrationTestBase {

    private static final String L1 = "/lectures/L000000001";
    private static final String L2 = "/lectures/L000000002";
    private static final String GRID = L1 + "/attendances";

    // 履修者に追加できるのは、講義の属性と合う学生だけ。ここでは S00000001〜S00000003 を、
    // L000000001（蒲田・情報処理科）と合う 2026 年度の属性にしておく
    @BeforeEach
    void studentAttributes() {
        jdbc.sql("""
                INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02) VALUES
                  ('NEEC', 'S00000001', 2026, 'K', 'D1'),
                  ('NEEC', 'S00000002', 2026, 'K', 'D1'),
                  ('NEEC', 'S00000003', 2026, 'K', 'D1')
                ON DUPLICATE KEY UPDATE attr_01 = VALUES(attr_01), attr_02 = VALUES(attr_02)
                """).update();
    }

    private int attendances(String date, int periodNo) {
        return count("SELECT COUNT(*) FROM t_attendances WHERE tenant_code = 'NEEC' AND lecture_date = ? AND period_no = ?",
                date, periodNo);
    }

    private String statusOf(String studentCode, String date, int periodNo) {
        return jdbc.sql("SELECT status_code FROM t_attendances WHERE tenant_code = 'NEEC' AND student_code = ?"
                + " AND lecture_date = ? AND period_no = ?")
                .param(studentCode).param(date).param(periodNo)
                .query(String.class).single();
    }

    /** 出席の行がない時限を作る（VM に CSV からまとめて入れた時限と同じ状態） */
    private void insertPeriodWithoutAttendances(String lectureCode, String date, int periodNo) {
        jdbc.sql("INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES ('NEEC', ?, ?, ?)")
                .param(lectureCode).param(date).param(periodNo)
                .update();
    }

    @Test
    void teacherRegistersAttendanceOnGrid() throws Exception {
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1");
        insertPeriodWithoutAttendances("L000000001", "2026-10-06", 2);

        // 学生が縦、日付・時限が横。出席の行がない時限も、未入力で出る
        getAs("tch", GRID).andExpect(status().isOk())
                .andExpect(content().string(containsString("山田 太郎")))
                .andExpect(content().string(containsString("佐藤 花子")))
                .andExpect(content().string(containsString("10/5（月）")))
                .andExpect(content().string(containsString("10/6（火）")))
                // 送る欄の名前（a_実施日_時限_学籍番号）は、画面が見出しの data-col と行の data-s から作る
                .andExpect(content().string(containsString("data-col=\"2026-10-05_1\"")))
                .andExpect(content().string(containsString("data-col=\"2026-10-06_2\"")))
                .andExpect(content().string(containsString("<tr data-s=\"S00000001\">")))
                .andExpect(content().string(containsString("<tr data-s=\"S00000002\">")))
                // 出席の行がないマスは未入力
                .andExpect(content().string(containsString("<button type=\"button\" class=\"cell-status\" data-o=\"000\" data-v=\"000\">未入力</button>")))
                .andExpect(content().string(containsString("欠席")))
                // 履修者でない学生は出ない
                .andExpect(content().string(not(containsString("S00000003"))));

        postAs("tch", GRID,
                "a_2026-10-05_1_S00000001", "001", // 行がある → 更新
                "a_2026-10-05_1_S00000002", "000", // 変わらない
                "a_2026-10-06_2_S00000002", "002", // 行がない → 作る
                "a_2026-10-06_2_S00000001", "000", // 行がなく未入力のまま → 作らない
                "a_2026-10-06_2_S00000003", "001", // 履修者でない → 作らない
                "a_2026-10-07_1_S00000001", "001", // ない時限 → 作らない
                "a_bad_x_S00000001", "001") // 形の合わない欄 → 読み飛ばす
                .andExpect(redirectedUrl(GRID))
                .andExpect(flash().attribute("message", "出席を保存しました（2 件を変更）。"));
        assertThat(statusOf("S00000001", "2026-10-05", 1)).isEqualTo("001");
        assertThat(statusOf("S00000002", "2026-10-05", 1)).isEqualTo("000");
        assertThat(statusOf("S00000002", "2026-10-06", 2)).isEqualTo("002");
        assertThat(attendances("2026-10-06", 2)).isEqualTo(1);
        assertThat(attendances("2026-10-07", 1)).isZero();

        // 他のテナントの出席区分は受け付けない（行があってもなくても）
        postAs("tch", GRID, "a_2026-10-05_1_S00000002", "901", "a_2026-10-06_2_S00000001", "901")
                .andExpect(flash().attribute("message", "出席を保存しました（0 件を変更）。"));
        assertThat(statusOf("S00000002", "2026-10-05", 1)).isEqualTo("000");
        assertThat(attendances("2026-10-06", 2)).isEqualTo(1);

        // 保存した区分が選ばれた状態で出る。出席率も変わる
        getAs("tch", GRID)
                .andExpect(content().string(containsString("data-o=\"002\" data-v=\"002\">欠席</button>")))
                .andExpect(content().string(containsString("1 / 1（100%）")))
                .andExpect(content().string(containsString("0 / 1（0%）")));

        // 同じ内容をもう一度送っても、変わらない
        postAs("tch", GRID, "a_2026-10-05_1_S00000001", "001", "a_2026-10-06_2_S00000002", "002")
                .andExpect(flash().attribute("message", "出席を保存しました（0 件を変更）。"));

        // 未入力に戻す（行は残り、未入力になる）
        postAs("tch", GRID, "a_2026-10-06_2_S00000002", "000")
                .andExpect(flash().attribute("message", "出席を保存しました（1 件を変更）。"));
        assertThat(statusOf("S00000002", "2026-10-06", 2)).isEqualTo("000");
    }

    @Test
    void cellsAreButtonsAndOneMenuHoldsTheStatuses() throws Exception {
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1");
        postAs("tch", GRID, "a_2026-10-05_1_S00000001", "002");
        String html = getAs("tch", GRID).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        // マスは区分の名前を出すボタン（data-o は保存してある区分、data-v は画面で選んでいる区分）。マスごとのプルダウンはない。
        // マスは数万になるので、タグのあいだに空白を入れない
        assertThat(html).contains("<td class=\"cell date-start\"><button type=\"button\" class=\"cell-status\" data-o=\"002\" data-v=\"002\">欠席</button></td>")
                .doesNotContain("<select class=\"status\"", "name=\"a_");
        // 区分を選ぶメニューは 1 つだけで、このテナントの区分を表示順に持つ（ほかのテナントの区分は出さない）
        assertThat(html.split("id=\"status-menu\"", -1)).hasSize(2);
        String menu = html.substring(html.indexOf("id=\"status-menu\""));
        menu = menu.substring(0, menu.indexOf("</div>"));
        assertThat(menu).contains("role=\"menu\"", "hidden",
                "<button type=\"button\" role=\"menuitemradio\" data-status=\"000\">未入力</button>",
                "<button type=\"button\" role=\"menuitemradio\" data-status=\"001\">出席</button>",
                "<button type=\"button\" role=\"menuitemradio\" data-status=\"002\">欠席</button>")
                .doesNotContain("901");
        assertThat(menu.indexOf("data-status=\"000\"")).isLessThan(menu.indexOf("data-status=\"001\""));
        // 変えたマスは、送るときに画面がこの中に欄を作る
        assertThat(html).contains("<div hidden data-grid-changes></div>", "/js/attendance-grid.js");

        // 履修者がいない・時限がないときは、メニューも出さない
        getAs("tch", L2 + "/attendances").andExpect(status().isNotFound());
        getAs("stf", L2 + "/attendances").andExpect(status().isOk())
                .andExpect(content().string(not(containsString("id=\"status-menu\""))));
    }

    @Test
    void periodPageHasSaveButtonsAboveAndBelowTable() throws Exception {
        // 時限ごとの出席の画面は、「この出席を保存する」を表の上と下の 2 か所に出す（どちらも同じフォームを送る）
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1");
        String html = getAs("tch", L1 + "/periods/2026-10-05/1").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html.split("<button type=\"submit\">この出席を保存する</button>", -1)).hasSize(3);
        // 変えた欄の色と数（attendance-changes.js）：フォームの印、数を出す場所、欄の保存してある区分
        assertThat(html).contains("data-attendance-form", "data-unit=\"名\"", "class=\"count changed-count\"", "data-original=\"",
                "/js/attendance-changes.js", "data-discards-attendance");
        assertThat(html).doesNotContain("data-changed-only");
        // 上のボタンは「全員を〇〇にする」と表のあいだ、下のボタンは表のあと
        String form = html.substring(html.indexOf("class=\"set-all\""));
        form = form.substring(0, form.indexOf("</form>"));
        assertThat(form.indexOf("この出席を保存する")).isLessThan(form.indexOf("<table"));
        assertThat(form.lastIndexOf("この出席を保存する")).isGreaterThan(form.indexOf("</table>"));

        // 履修者がいなければ、どちらも出さない
        insertPeriodWithoutAttendances("L000000002", "2026-10-05", 1);
        getAs("stf", L2 + "/periods/2026-10-05/1").andExpect(status().isOk())
                .andExpect(content().string(not(containsString("出席を保存する"))));
    }

    @Test
    void eachMonthShowsItsOwnRateNextToTheWholeLectureRate() throws Exception {
        // 10 月に 2 時限・11 月に 1 時限。S00000001 は 10 月が出席・欠席、11 月が出席。
        // S00000002 は 10 月が出席・未入力（行なし）で、11 月は行がない（未入力は出席すべき時限に数えない）
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1");
        postAs("tch", L1 + "/periods", "lectureDate", "2026-11-02", "periodNo", "1");
        insertPeriodWithoutAttendances("L000000001", "2026-10-06", 2);
        postAs("tch", GRID,
                "a_2026-10-05_1_S00000001", "001", "a_2026-10-06_2_S00000001", "002", "a_2026-11-02_1_S00000001", "001",
                "a_2026-10-05_1_S00000002", "001");

        // 11 月の表は、画面がスクロールで近づいたときに受け取る（月の表の URL）。ここでは画面と 11 月の表をつないで確かめる
        String html = getAs("tch", GRID).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8)
                + getAs("tch", GRID + "/months/2026-11").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        // 見出しは月の表ごとに「出席率（10 月）」「出席率（全体）」
        assertThat(html).contains("<span>（10 月）</span>", "<span>（11 月）</span>", "出席率<br>（全体）");
        // S00000001：10 月 1 / 2、11 月 1 / 1、全体 2 / 3。全体の値は、どの月の表にも同じものを出す
        assertThat(html).contains("title=\"10 月：1 / 2（50%）\">50%</td>", "title=\"11 月：1 / 1（100%）\">100%</td>")
                .contains("title=\"全体：2 / 3（66%）\">66%</td>");
        assertThat(html.split("title=\"全体：2 / 3（66%）\"", -1)).hasSize(3);
        // S00000002：10 月 1 / 1、11 月は出席すべき時限がないので「－」、全体 1 / 1
        assertThat(html).contains("title=\"10 月：1 / 1（100%）\">100%</td>", "title=\"11 月：－\">－</td>",
                "title=\"全体：1 / 1（100%）\">100%</td>");
    }

    @Test
    void periodFiltersTheColumnsAndCanBeRemembered() throws Exception {
        // 10 月に 2 時限・11 月に 1 時限。S00000001 は 10/5 が出席、11/2 が欠席
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1");
        postAs("tch", L1 + "/periods", "lectureDate", "2026-11-02", "periodNo", "1");
        insertPeriodWithoutAttendances("L000000001", "2026-10-20", 2);
        postAs("tch", GRID, "a_2026-10-05_1_S00000001", "001", "a_2026-11-02_1_S00000001", "002");
        // 条件の欄は期間だけ
        getAs("tch", GRID).andExpect(status().isOk())
                .andExpect(content().string(containsString("<input type=\"date\" name=\"from\"")))
                .andExpect(content().string(containsString("<input type=\"date\" name=\"to\"")))
                .andExpect(content().string(containsString("data-col=\"2026-10-05_1\"")));
        // 期間で列を絞る：10/10〜11/30 なら 10/20 と 11/2 だけ。覚える
        String html = getAs("tch", GRID + "?run=1&from=2026-10-10&to=2026-11-30&remember_period=1")
                .andExpect(status().isOk())
                .andExpect(header().stringValues("Set-Cookie", org.hamcrest.Matchers.hasItem(
                        containsString("ams_cond_NEEC_lecture_attendances=l_remember_period=1&l_from=2026-10-10&l_to=2026-11-30"))))
                .andExpect(header().stringValues("Set-Cookie", org.hamcrest.Matchers.hasItem(containsString("Path=/lectures"))))
                .andExpect(content().string(containsString("value=\"2026-10-10\"")))
                .andExpect(content().string(containsString("data-col=\"2026-10-20_2\"")))
                .andExpect(content().string(not(containsString("data-col=\"2026-10-05_1\""))))
                // 保存のフォーム・月の表の URL にも条件を付ける
                .andExpect(content().string(containsString(
                        "action=\"/lectures/L000000001/attendances?from=2026-10-10&amp;to=2026-11-30\"")))
                .andExpect(content().string(containsString(
                        "data-src=\"/lectures/L000000001/attendances/months/2026-11?from=2026-10-10&amp;to=2026-11-30\"")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        // 月の出席率は期間の中の時限だけ（10 月は 10/20 の未入力 1 時限だけ）。全体は講義のすべての時限
        // （未入力は出席すべき時限に数えないので「－」。絞らなければ 10/5 の出席で 1 / 1）。全体は 10/5・11/2 で 1 / 2
        assertThat(html).contains("title=\"10 月：－\">－</td>", "title=\"全体：1 / 2（50%）\">50%</td>");
        // 月の表も期間で絞る
        getAs("tch", GRID + "/months/2026-11?from=2026-11-03").andExpect(status().isNotFound());
        getAs("tch", GRID + "/months/2026-11?to=2026-11-30").andExpect(status().isOk())
                .andExpect(content().string(containsString("data-column=\"2026-11-02_1\"")));
        // 保存のあとは、同じ条件の一覧に戻る
        postAs("tch", GRID + "?from=2026-10-10", "a_2026-10-20_2_S00000001", "001")
                .andExpect(redirectedUrl(GRID + "?from=2026-10-10"));
        // 期間に時限がなければ、そう出す。正しくない日付は赤字で、表は出さない（月の表は 404）
        getAs("tch", GRID + "?run=1&from=2027-01-01").andExpect(status().isOk())
                .andExpect(content().string(containsString("条件に合う実施日・時限がありません。")))
                .andExpect(content().string(not(containsString("data-grid-form"))));
        getAs("tch", GRID + "?run=1&from=2026/10/01").andExpect(status().isOk())
                .andExpect(content().string(containsString("期間の日付は")))
                .andExpect(content().string(not(containsString("data-grid-form"))));
        getAs("tch", GRID + "/months/2026-10?from=x").andExpect(status().isNotFound());
        // 条件をクリアすると、すべてに戻る
        getAs("tch", GRID + "?clear=1").andExpect(status().isOk())
                .andExpect(content().string(containsString("data-col=\"2026-10-05_1\"")));
    }

    @Test
    void monthLinksShowTheYearOnlyWhenMonthsSpanYears() throws Exception {
        // 1 つの年の中なら「10 月」
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1");
        postAs("tch", L1 + "/periods", "lectureDate", "2026-11-02", "periodNo", "1");
        getAs("tch", GRID).andExpect(status().isOk())
                .andExpect(content().string(containsString(">10 月</a>")))
                .andExpect(content().string(containsString(">11 月</a>")))
                .andExpect(content().string(containsString("（10 月）")));
        // 年をまたぐと「2026/10 月」の形（同じ「10 月」が 2 つ出ないように）。あとから読み込む月の表の見出しも同じ
        insertPeriodWithoutAttendances("L000000001", "2027-10-04", 1);
        getAs("tch", GRID).andExpect(status().isOk())
                .andExpect(content().string(containsString(">2026/10 月</a>")))
                .andExpect(content().string(containsString(">2027/10 月</a>")))
                .andExpect(content().string(containsString("（2026/10 月）")))
                .andExpect(content().string(not(containsString(">10 月</a>"))))
                .andExpect(content().string(containsString("title=\"2027 年 10 月 の表へ移動\"")));
        getAs("tch", GRID + "/months/2027-10").andExpect(status().isOk())
                .andExpect(content().string(containsString("（2027/10 月）")));
        getAs("tch", GRID + "/months/2026-11").andExpect(status().isOk())
                .andExpect(content().string(containsString("（2026/11 月）")));
    }

    @Test
    void bothAttendanceScreensCarryTheStatusColors() throws Exception {
        // 出席区分の色（t_attendance_statuses.display_color）。色のない区分（未入力 000 など）は出さない（白のまま）
        jdbc.sql("UPDATE t_attendance_statuses SET display_color = '#D9F2DC' WHERE tenant_code = 'NEEC' AND status_code = '001'")
                .update();
        jdbc.sql("UPDATE t_attendance_statuses SET display_color = '#FBD9D9' WHERE tenant_code = 'NEEC' AND status_code = '002'")
                .update();
        jdbc.sql("UPDATE t_attendance_statuses SET display_color = '#123456' WHERE tenant_code = 'OTHER' AND status_code = '901'")
                .update();
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1");

        // 時限ごとの画面と出席の一覧の両方に、区分ごとの色と、色を付けるスクリプト（status-colors.js）を出す
        for (String page : new String[] { L1 + "/periods/2026-10-05/1", GRID }) {
            getAs("tch", page).andExpect(status().isOk())
                    .andExpect(content().string(containsString("data-status-palette")))
                    .andExpect(content().string(containsString("data-code=\"001\" data-color=\"#D9F2DC\"")))
                    .andExpect(content().string(containsString("data-code=\"002\" data-color=\"#FBD9D9\"")))
                    .andExpect(content().string(not(containsString("data-code=\"000\""))))
                    // ほかのテナントの区分の色は出さない
                    .andExpect(content().string(not(containsString("#123456"))))
                    .andExpect(content().string(containsString("/js/status-colors.js")));
        }
    }

    @Test
    void gridWithoutPeriodsOrStudents() throws Exception {
        getAs("tch", GRID).andExpect(status().isOk())
                .andExpect(content().string(containsString("実施日・時限がまだありません")))
                .andExpect(content().string(not(containsString("出席を保存"))));
        // 講義の画面から一覧へ行ける
        getAs("tch", L1).andExpect(content().string(containsString("href=\"/lectures/L000000001/attendances\"")));

        insertPeriodWithoutAttendances("L000000002", "2026-10-05", 1);
        getAs("stf", L2 + "/attendances").andExpect(status().isOk())
                .andExpect(content().string(containsString("履修者はいません")));
    }

    @Test
    void onlyThoseWhoManageTheLectureCanUseGrid() throws Exception {
        // 履修者を先に入れる（時限があとなので、出席の行はない）
        postAs("stf", L2 + "/students", "studentCodes", "S00000003");
        insertPeriodWithoutAttendances("L000000002", "2026-10-05", 1);

        // 担当でない講義・担当のない教員・他のテナントの講義は 404
        getAs("tch", L2 + "/attendances").andExpect(status().isNotFound());
        postAs("tch", L2 + "/attendances", "a_2026-10-05_1_S00000003", "001").andExpect(status().isNotFound());
        getAs("tch2", GRID).andExpect(status().isNotFound());
        getAs("adm", "/lectures/LX00000001/attendances").andExpect(status().isNotFound());
        postAs("adm", "/lectures/LX00000001/attendances", "a_2026-10-05_1_SX0000001", "001")
                .andExpect(status().isNotFound());
        assertThat(attendances("2026-10-05", 1)).isZero();

        // 事務職員・管理者は、どの講義も入力できる。講義コードは大文字・小文字を区別しない
        postAs("stf", "/lectures/l000000002/attendances", "a_2026-10-05_1_S00000003", "001")
                .andExpect(flash().attribute("message", "出席を保存しました（1 件を変更）。"));
        postAs("adm", L2 + "/attendances", "a_2026-10-05_1_S00000003", "002")
                .andExpect(flash().attribute("message", "出席を保存しました（1 件を変更）。"));
        assertThat(statusOf("S00000003", "2026-10-05", 1)).isEqualTo("002");
    }
}
