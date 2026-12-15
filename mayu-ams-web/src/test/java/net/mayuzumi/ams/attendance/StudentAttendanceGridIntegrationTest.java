package net.mayuzumi.ams.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.IntegrationTestBase;

/** 学生の出席の一覧（講義が縦、実施日・時限が横。2026-12-08） */
class StudentAttendanceGridIntegrationTest extends IntegrationTestBase {

    private static final String S1 = "/students/S00000001";
    private static final String GRID = S1 + "/attendances";

    // S00000001 は L000000001（蒲田・情報処理科、tch の担当）と L000000002（属性なし）を履修している。
    // 時限：L000000001 は 10/5 の 1 限、L000000002 は 10/5 の 2 限・11/2 の 1 限（どれも出席の行がない。VM に CSV から入れた時限と同じ状態）。
    // vw：レベル 4（L000000002 の担当）、rd：レベル 6（L000000001 の担当）
    @BeforeEach
    void data() {
        jdbc.sql("""
                INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on) VALUES
                  ('NEEC', 'S00000001', 'L000000002', 2026, '2026-10-01')
                """).update();
        jdbc.sql("""
                INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES
                  ('NEEC', 'L000000001', '2026-10-05', 1),
                  ('NEEC', 'L000000002', '2026-10-05', 2),
                  ('NEEC', 'L000000002', '2026-11-02', 1)
                """).update();
        jdbc.sql("""
                INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level, assignable_as_instructor, display_order) VALUES
                  ('NEEC', 'VIEWER', '参照できる教員', 4, TRUE, 5),
                  ('NEEC', 'READER', '参照だけの教員', 6, TRUE, 6)
                """).update();
        jdbc.sql("""
                INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name) VALUES
                  ('NEEC', 'vw', 'VIEWER', '閲覧', '四郎'),
                  ('NEEC', 'rd', 'READER', '参照', '六郎')
                """).update();
        jdbc.sql("""
                INSERT INTO t_lecture_instructors (tenant_code, lecture_code, user_id) VALUES
                  ('NEEC', 'L000000002', 'vw'),
                  ('NEEC', 'L000000001', 'rd')
                """).update();
    }

    private int attendances() {
        return count("SELECT COUNT(*) FROM t_attendances WHERE tenant_code = 'NEEC' AND student_code = 'S00000001'");
    }

    private String statusOf(String lectureCode, String date, int periodNo) {
        return jdbc.sql("SELECT status_code FROM t_attendances WHERE tenant_code = 'NEEC' AND student_code = 'S00000001'"
                + " AND lecture_code = ? AND lecture_date = ? AND period_no = ?")
                .param(lectureCode).param(date).param(periodNo)
                .query(String.class).single();
    }

    @Test
    void lecturesAreRowsAndOnlyTheirPeriodsHaveCells() throws Exception {
        // 学生の詳細に、講義の詳細と同じ形のボタン
        getAs("adm", S1).andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/students/S00000001/attendances\"")))
                .andExpect(content().string(containsString("出席の一覧（全講義 × 全日付・時限で入力）")))
                .andExpect(content().string(not(containsString("出席の入力は、講義の画面で行います。"))));

        // 講義が縦。10 月の表の列は、どれかの講義に時限がある 10/5 の 1 限・2 限だけ。その講義に時限がないマスは空欄
        String page = getAs("adm", GRID).andExpect(status().isOk())
                .andExpect(content().string(containsString("出席の一覧 S00000001 山田 太郎")))
                .andExpect(content().string(containsString("<tr data-s=\"L000000001\">")))
                .andExpect(content().string(containsString("<tr data-s=\"L000000002\">")))
                .andExpect(content().string(containsString("data-col=\"2026-10-05_1\"")))
                .andExpect(content().string(containsString("data-col=\"2026-10-05_2\"")))
                .andExpect(content().string(not(containsString("data-col=\"2026-10-05_3\""))))
                .andExpect(content().string(containsString("class=\"cell date-start none\"")))
                .andExpect(content().string(containsString("class=\"cell none\"")))
                // 出席の行がないマスは未入力
                .andExpect(content().string(containsString("<button type=\"button\" class=\"cell-status\" data-o=\"000\" data-v=\"000\">未入力</button>")))
                // 日付ごとの「一括」
                .andExpect(content().string(containsString("class=\"set-date\" data-date=\"2026-10-05\"")))
                // 講義の画面の列の「一括」と時限のコピーはない
                .andExpect(content().string(not(containsString("set-column"))))
                .andExpect(content().string(not(containsString("quick-copy-button"))))
                // 11 月の表は、スクロールで近づいたときに読み込む
                .andExpect(content().string(containsString("data-src=\"/students/S00000001/attendances/months/2026-11\"")))
                .andReturn().getResponse().getContentAsString();
        assertThat(page).contains("2026 年 10 月", "2026 年 11 月");

        // 11 月の表は、11 月に時限がある L000000002 だけ
        getAs("adm", GRID + "/months/2026-11").andExpect(status().isOk())
                .andExpect(content().string(containsString("<tr data-s=\"L000000002\">")))
                .andExpect(content().string(not(containsString("<tr data-s=\"L000000001\">"))))
                .andExpect(content().string(containsString("data-col=\"2026-11-02_1\"")));
        // 時限のない月・形の違う月は 404
        getAs("adm", GRID + "/months/2026-12").andExpect(status().isNotFound());
        getAs("adm", GRID + "/months/2026-1x").andExpect(status().isNotFound());
    }

    @Test
    void savesSeveralLecturesAtOnce() throws Exception {
        // 欄は a_実施日_時限_講義コード（講義コードの大文字・小文字は問わない）。出席の行がないマスは、行を作る
        postAs("adm", GRID,
                "a_2026-10-05_1_L000000001", "001",
                "a_2026-10-05_2_l000000002", "002",
                "a_2026-11-02_1_L000000002", "000") // 未入力のままなら行を作らない
                .andExpect(redirectedUrl(GRID))
                .andExpect(flash().attribute("message", "出席を保存しました（2 件を変更）。"));
        assertThat(statusOf("L000000001", "2026-10-05", 1)).isEqualTo("001");
        assertThat(statusOf("L000000002", "2026-10-05", 2)).isEqualTo("002");
        assertThat(attendances()).isEqualTo(2);

        // 保存した区分が出る。その月の出席率と全体の出席率
        getAs("adm", GRID).andExpect(status().isOk())
                .andExpect(content().string(containsString("data-o=\"001\" data-v=\"001\">出席</button>")))
                .andExpect(content().string(containsString("data-o=\"002\" data-v=\"002\">欠席</button>")))
                .andExpect(content().string(containsString("title=\"10 月：1 / 1（100%）\"")))
                .andExpect(content().string(containsString("title=\"全体：0 / 1（0%）\"")));

        // 時限のないマス・形の違う欄は保存しない（エラーにしない）
        postAs("adm", GRID, "a_2026-10-06_1_L000000001", "001", "a_bad", "001")
                .andExpect(flash().attribute("message", "出席を保存しました（0 件を変更）。"));
        assertThat(attendances()).isEqualTo(2);
    }

    @Test
    void rowsAndEditingFollowTheLecturePermissions() throws Exception {
        // 一般教員（レベル 5）：担当の L000000001 だけを出し、変えられる
        getAs("tch", GRID).andExpect(status().isOk())
                .andExpect(content().string(containsString("<tr data-s=\"L000000001\">")))
                .andExpect(content().string(not(containsString("<tr data-s=\"L000000002\">"))));
        // 担当でない講義の欄があれば、どれも保存しない（見られない講義は 404）
        postAs("tch", GRID, "a_2026-10-05_1_L000000001", "001", "a_2026-10-05_2_L000000002", "001")
                .andExpect(status().isNotFound());
        assertThat(attendances()).isZero();
        postAs("tch", GRID, "a_2026-10-05_1_L000000001", "001").andExpect(status().is3xxRedirection());
        assertThat(statusOf("L000000001", "2026-10-05", 1)).isEqualTo("001");

        // レベル 4：すべての講義を出し、担当の L000000002 だけ変えられる。担当以外は区分名の札
        getAs("vw", GRID).andExpect(status().isOk())
                .andExpect(content().string(containsString("<span class=\"status-label\" data-status=\"001\">出席</span>")))
                .andExpect(content().string(containsString("data-o=\"000\" data-v=\"000\">未入力</button>")))
                .andExpect(content().string(containsString("title=\"プログラミング（参照のみ）\"")));
        // 見るだけの講義の欄があれば、どれも保存せずに 403
        postAs("vw", GRID, "a_2026-10-05_1_L000000001", "002", "a_2026-10-05_2_L000000002", "001")
                .andExpect(status().isForbidden());
        assertThat(statusOf("L000000001", "2026-10-05", 1)).isEqualTo("001");
        assertThat(attendances()).isEqualTo(1);

        // レベル 6：担当の L000000001 を見るだけ。保存のボタン・一括はなく、送ると 403
        getAs("rd", S1).andExpect(content().string(containsString("出席の一覧（全講義 × 全日付・時限）")));
        getAs("rd", GRID).andExpect(status().isOk())
                .andExpect(content().string(containsString("この学生の講義は、どれも参照のみです。")))
                .andExpect(content().string(not(containsString("出席を保存する"))))
                .andExpect(content().string(not(containsString("set-date"))))
                .andExpect(content().string(not(containsString("<tr data-s=\"L000000002\">"))));
        postAs("rd", GRID, "a_2026-10-05_1_L000000001", "002").andExpect(status().isForbidden());
        assertThat(statusOf("L000000001", "2026-10-05", 1)).isEqualTo("001");

        // 担当の講義の履修者でない学生は見られない（404）
        getAs("tch2", GRID).andExpect(status().isNotFound());
        getAs("tch2", GRID + "/months/2026-10").andExpect(status().isNotFound());
        postAs("tch2", GRID, "a_2026-10-05_1_L000000001", "002").andExpect(status().isNotFound());
        getAs("adm", "/students/S99999999/attendances").andExpect(status().isNotFound());
    }

    @Test
    void monthLinksShowTheYearOnlyWhenMonthsSpanYears() throws Exception {
        // 1 つの年の中なら「10 月」
        getAs("adm", GRID).andExpect(status().isOk())
                .andExpect(content().string(containsString(">10 月</a>")))
                .andExpect(content().string(containsString(">11 月</a>")))
                .andExpect(content().string(containsString("（10 月）")));
        // 年をまたぐと「2026/10 月」の形（同じ「10 月」が 2 つ出ないように）。あとから読み込む月の表の見出しも同じ
        jdbc.sql("INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES ('NEEC', 'L000000002', '2027-10-04', 1)")
                .update();
        getAs("adm", GRID).andExpect(status().isOk())
                .andExpect(content().string(containsString(">2026/10 月</a>")))
                .andExpect(content().string(containsString(">2027/10 月</a>")))
                .andExpect(content().string(containsString("（2026/10 月）")))
                .andExpect(content().string(not(containsString(">10 月</a>"))))
                .andExpect(content().string(containsString("title=\"2027 年 10 月 の表へ移動\"")));
        getAs("adm", GRID + "/months/2027-10").andExpect(status().isOk())
                .andExpect(content().string(containsString("（2027/10 月）")));
    }

    @Test
    void periodFiltersTheGridAndCanBeRemembered() throws Exception {
        // 条件の欄は期間だけ（年度・講義の属性の欄はない）
        getAs("adm", GRID).andExpect(status().isOk())
                .andExpect(content().string(containsString("<input type=\"date\" name=\"from\"")))
                .andExpect(content().string(containsString("<input type=\"date\" name=\"to\"")))
                .andExpect(content().string(not(containsString("name=\"fiscal_year\""))))
                .andExpect(content().string(not(containsString("name=\"attr_03\""))))
                .andExpect(content().string(not(containsString("name=\"remember_attrs\""))));
        // 期間で列を絞る（11 月だけ）：11 月に時限がある L000000002 だけで、10 月の表はなくなる。覚える
        getAs("adm", GRID + "?run=1&from=2026-11-01&to=2026-11-30&remember_period=1")
                .andExpect(status().isOk())
                .andExpect(header().stringValues("Set-Cookie", org.hamcrest.Matchers.hasItem(
                        containsString("ams_cond_NEEC_student_attendances=l_remember_period=1&l_from=2026-11-01&l_to=2026-11-30"))))
                .andExpect(content().string(containsString("<tr data-s=\"L000000002\">")))
                .andExpect(content().string(not(containsString("<tr data-s=\"L000000001\">"))))
                .andExpect(content().string(containsString("2026 年 11 月")))
                .andExpect(content().string(not(containsString("2026 年 10 月"))));
        // 期間に時限がなければ、そう出す
        getAs("adm", GRID + "?run=1&from=2027-01-01").andExpect(status().isOk())
                .andExpect(content().string(containsString("条件に合う実施日・時限がありません。")));
        // 保存のあとは、同じ条件の一覧に戻る
        postAs("adm", GRID + "?from=2026-10-01", "a_2026-10-05_1_L000000001", "001")
                .andExpect(redirectedUrl(GRID + "?from=2026-10-01"));
        // 月の表を受け取る URL にも条件を付ける。月の表も期間で列を絞る
        jdbc.sql("INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES ('NEEC', 'L000000001', '2026-11-09', 1)")
                .update();
        getAs("adm", GRID + "?from=2026-10-01&to=2026-11-05").andExpect(status().isOk())
                .andExpect(content().string(containsString(
                        "data-src=\"/students/S00000001/attendances/months/2026-11?from=2026-10-01&amp;to=2026-11-05\"")));
        getAs("adm", GRID + "/months/2026-11?to=2026-11-05").andExpect(status().isOk())
                .andExpect(content().string(containsString("data-col=\"2026-11-02_1\"")))
                .andExpect(content().string(not(containsString("2026-11-09"))));
        // 正しくない日付は赤字で、一覧は出さない（月の表は 404）
        getAs("adm", GRID + "?run=1&from=2026/10/01").andExpect(status().isOk())
                .andExpect(content().string(containsString("期間の日付は")))
                .andExpect(content().string(not(containsString("<tr data-s="))));
        getAs("adm", GRID + "?run=1&to=2026-10-01&from=2026-11-01").andExpect(status().isOk())
                .andExpect(content().string(containsString("期間の開始日は")));
        getAs("adm", GRID + "/months/2026-11?from=x").andExpect(status().isNotFound());
        // 条件をクリアすると、すべてに戻る
        getAs("adm", GRID + "?clear=1").andExpect(status().isOk())
                .andExpect(content().string(containsString("<tr data-s=\"L000000001\">")))
                .andExpect(content().string(containsString("<tr data-s=\"L000000002\">")));
    }
}
