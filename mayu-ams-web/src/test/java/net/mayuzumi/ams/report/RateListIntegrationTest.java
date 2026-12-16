package net.mayuzumi.ams.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import net.mayuzumi.ams.csvjob.CsvProgress;
import net.mayuzumi.ams.csvjob.CsvRun;
import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TestLogin;

/**
 * 上部メニュー「リスト」の出席率のリスト（①〜④）。
 * 出席（出席区分 001 出席・002 欠席・000 未入力）：
 *   L000000001（tch の担当）：S00000001 は 10-01 出席・10-08 欠席・11-05 出席、S00000002 は 10-01 出席・10-08 未入力
 *   L000000002（担当なし）  ：S00000001 は 10-02 欠席
 *   S00000003 は履修なし
 */
class RateListIntegrationTest extends IntegrationTestBase {

    @Autowired
    RateRepository rates;

    @BeforeEach
    void attendances() {
        jdbc.sql("""
                INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on) VALUES
                  ('NEEC', 'S00000001', 'L000000002', 2026, '2026-10-01')
                """).update();
        jdbc.sql("""
                INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES
                  ('NEEC', 'L000000001', '2026-10-01', 1),
                  ('NEEC', 'L000000001', '2026-10-08', 1),
                  ('NEEC', 'L000000001', '2026-11-05', 1),
                  ('NEEC', 'L000000002', '2026-10-02', 1),
                  ('OTHER', 'LX00000001', '2026-10-01', 1)
                """).update();
        jdbc.sql("""
                INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code) VALUES
                  ('NEEC', 'L000000001', '2026-10-01', 1, 'S00000001', '001'),
                  ('NEEC', 'L000000001', '2026-10-08', 1, 'S00000001', '002'),
                  ('NEEC', 'L000000001', '2026-11-05', 1, 'S00000001', '001'),
                  ('NEEC', 'L000000001', '2026-10-01', 1, 'S00000002', '001'),
                  ('NEEC', 'L000000001', '2026-10-08', 1, 'S00000002', '000'),
                  ('NEEC', 'L000000002', '2026-10-02', 1, 'S00000001', '002'),
                  ('OTHER', 'LX00000001', '2026-10-01', 1, 'SX0000001', '901')
                """).update();
        jdbc.sql("""
                INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02) VALUES
                  ('NEEC', 'S00000001', 2026, 'K', 'D1')
                ON DUPLICATE KEY UPDATE attr_01 = VALUES(attr_01), attr_02 = VALUES(attr_02)
                """).update();
    }

    @Test
    void menuIsShownToEveryone() throws Exception {
        for (String user : new String[] { "adm", "stf", "mgr", "tch" }) {
            getAs(user, "/").andExpect(content().string(containsString("href=\"/lists\"")))
                    .andExpect(content().string(containsString("時限出席率リスト 【学生別 / 講義全体】")))
                    .andExpect(content().string(containsString("時限出席率リスト 【講義別 / 学生全体】")))
                    .andExpect(content().string(containsString("時限出席率リスト 【講義別 / 学生ごと】")));
            getAs(user, "/lists").andExpect(status().isOk())
                    .andExpect(content().string(containsString("href=\"/lists/student-lectures\"")));
        }
        // メニュー画面は学生別・講義別に分け、リンクは短い名前だけ（ヘッダーのサブメニューにも同じリンクがあるので、見出しより後ろで探す）
        String menu = getAs("tch", "/lists").andReturn().getResponse().getContentAsString();
        assertThat(menu).contains("<h1>時限出席率リスト</h1>");
        // 上部メニューの名前は「リスト作成」（2026-12-02 に「リスト」から変えた）。トップ画面のカードとリストの画面の戻るリンクも同じ
        assertThat(menu).contains("<a href=\"/lists\">リスト作成</a>");
        getAs("tch", "/").andExpect(content().string(containsString("<span class=\"home-card-title\">リスト作成</span>")));
        getAs("tch", "/lists/students-summary").andExpect(content().string(containsString("← リスト作成</a>")));
        int students = menu.indexOf("<h2>学生別リスト</h2>");
        int lectures = menu.indexOf("<h2>講義別リスト</h2>");
        assertThat(students).isPositive().isLessThan(lectures);
        String[][] items = { { "students-summary", "講義全体", "すべての講義をまとめた時限出席率" },
                { "student-lectures", "講義ごと", "履修した講義ごとの時限出席率" },
                { "lectures-summary", "学生全体", "すべての学生をまとめた時限出席率" },
                { "lecture-students", "学生ごと", "履修した学生ごとの時限出席率" } };
        for (int i = 0; i < items.length; i++) {
            int at = menu.indexOf("href=\"/lists/" + items[i][0] + "\"", students);
            assertThat(at).as(items[i][0]).isGreaterThan(i < 2 ? students : lectures);
            if (i < 2) {
                assertThat(at).as(items[i][0]).isLessThan(lectures);
            }
            assertThat(menu.substring(at)).as(items[i][0])
                    .containsPattern("^[^>]*>" + items[i][1] + "</a>：<span>" + items[i][2] + "</span>");
        }
        getAs("tch", "/lists/students-summary").andExpect(status().isOk());
        getAs("tch", "/lists/unknown").andExpect(status().isNotFound());
    }

    @Test
    void conditionsOnlyUntilCreate() throws Exception {
        // 「作成」を押すまでは、条件の欄だけを出す。属性の欄は定義から作る（学生系は学生の属性、講義系は講義の属性）
        getAs("stf", "/lists/students-summary").andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"attr_02\"")))
                .andExpect(content().string(not(containsString("name=\"attr_03\""))))
                .andExpect(content().string(not(containsString("S00000001"))));
        getAs("stf", "/lists/lectures-summary").andExpect(content().string(containsString("name=\"attr_04\"")))
                .andExpect(content().string(not(containsString("name=\"attr_01\""))));
        // 結果がないときは、前後のページを先に読むスクリプトも結果の枠も出さない
        getAs("stf", "/lists/students-summary").andExpect(content().string(not(containsString("src=\"/js/page-prefetch.js\""))))
                .andExpect(content().string(not(containsString("id=\"rate-result\""))));
    }

    @Test
    void resultIsReplaceableForPrefetch() throws Exception {
        // 「作成」のあとは、結果（件数・ページ送り・表）を #rate-result にまとめ、前後のページを先に読むスクリプトを出す（page-prefetch.js）
        String html = getAs("adm", "/lists/students-summary?run=1").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("<div id=\"rate-result\">", "src=\"/js/page-prefetch.js\"");
        assertThat(html.indexOf("id=\"rate-result\"")).isLessThan(html.indexOf("<table class=\"rate-table\">"));
    }

    @Test
    void studentTotals() throws Exception {
        // ① 時限を全部足して割る：S00000001 は (2 + 0) / (3 + 1)。履修のない学生も出し、出席率は「－」
        getAs("stf", "/lists/students-summary?run=1").andExpect(status().isOk())
                .andExpect(content().string(containsString("3 件")))
                .andExpect(content().string(containsString("<td class=\"num\">50%</td>")))
                .andExpect(content().string(containsString("<td class=\"num\">100%</td>")))
                .andExpect(content().string(containsString("<td class=\"num\">－</td>")))
                .andExpect(content().string(not(containsString("SX0000001"))));
        // 期間：10 月だけ（S00000001 は 1 / 3）。片方だけでもよい
        getAs("stf", "/lists/students-summary?run=1&from=2026-10-01&to=2026-10-31")
                .andExpect(content().string(containsString("<td class=\"num\">33%</td>")));
        getAs("stf", "/lists/students-summary?run=1&to=2026-10-31")
                .andExpect(content().string(containsString("<td class=\"num\">33%</td>")));
        getAs("stf", "/lists/students-summary?run=1&from=2026-11-01")
                .andExpect(content().string(containsString("<td class=\"num\">100%</td>")))
                .andExpect(content().string(not(containsString("<td class=\"num\">50%</td>"))));
        // 学生の属性・キーワード
        getAs("stf", "/lists/students-summary?run=1&attr_01=K")
                .andExpect(content().string(containsString("1 件")))
                .andExpect(content().string(containsString("<td>情報処理科</td>")));
        getAs("stf", "/lists/students-summary?run=1&q=佐藤").andExpect(content().string(containsString("1 件")));
        // 一般教員は担当の講義の分だけ：S00000001 は L000000001 だけで 2 / 3
        getAs("tch", "/lists/students-summary?run=1")
                .andExpect(content().string(containsString("2 件")))
                .andExpect(content().string(containsString("<td class=\"num\">66%</td>")));
        getAs("tch2", "/lists/students-summary?run=1").andExpect(content().string(containsString("0 件")));
        // 担当以外の講義を扱えない立場には、リストのメニュー画面（/lists）で、すべてのリストに共通の注意を強調して出す。
        // 各リストの画面には出さない。担当以外の講義も扱える立場には出さない
        String warning = "担当していない講義の出席情報は含まれません。";
        getAs("tch", "/lists").andExpect(content().string(containsString("<p class=\"warning\"><strong>")))
                .andExpect(content().string(containsString(warning)));
        for (String path : List.of("students-summary", "student-lectures", "lectures-summary", "lecture-students")) {
            for (String query : List.of("", "?run=1")) {
                getAs("tch", "/lists/" + path + query)
                        .andExpect(content().string(not(containsString(warning))))
                        .andExpect(content().string(not(containsString("担当の講義の分だけ"))));
            }
        }
        for (String userId : List.of("adm", "stf", "mgr")) {
            getAs(userId, "/lists").andExpect(content().string(not(containsString(warning))));
        }
    }

    @Test
    void studentLectures() throws Exception {
        // ② 学生 × 講義
        getAs("stf", "/lists/student-lectures?run=1")
                .andExpect(content().string(containsString("3 件")))
                .andExpect(content().string(containsString("<td class=\"num\">66%</td>")))
                .andExpect(content().string(containsString("<td class=\"num\">0%</td>")))
                .andExpect(content().string(containsString("数学")));
        getAs("tch", "/lists/student-lectures?run=1")
                .andExpect(content().string(containsString("2 件")))
                .andExpect(content().string(not(containsString("数学"))));
    }

    @Test
    void lectureTotals() throws Exception {
        // ③ 講義ごと：L000000001 は (2 + 1) / (3 + 1)、履修者 2
        getAs("mgr", "/lists/lectures-summary?run=1")
                .andExpect(content().string(containsString("2 件")))
                .andExpect(content().string(containsString("<td class=\"num\">75%</td>")))
                .andExpect(content().string(containsString("<td class=\"num\">2</td>")))
                .andExpect(content().string(not(containsString("LX00000001"))));
        getAs("mgr", "/lists/lectures-summary?run=1&attr_03=K").andExpect(content().string(containsString("1 件")));
        getAs("mgr", "/lists/lectures-summary?run=1&q=数学").andExpect(content().string(containsString("1 件")));
        getAs("tch", "/lists/lectures-summary?run=1").andExpect(content().string(containsString("1 件")))
                .andExpect(content().string(not(containsString("数学"))));
        // ④ 講義 × 学生
        getAs("mgr", "/lists/lecture-students?run=1").andExpect(content().string(containsString("3 件")));
        getAs("mgr", "/lists/lecture-students?run=1&to=2026-10-31")
                .andExpect(content().string(containsString("<td class=\"num\">50%</td>")));
    }

    @Test
    void periodLimitsRowsToLecturesOpenedInIt() throws Exception {
        // 期間を指定すると、期間内に開講時限がある講義の行だけを出す（① は、その講義を履修している学生だけ）。
        // 開講時限：L000000001 は 10-01・10-08・11-05、L000000002 は 10-02
        // ③ 講義別
        getAs("mgr", "/lists/lectures-summary?run=1&from=2026-11-01")
                .andExpect(content().string(containsString("1 件")))
                .andExpect(content().string(not(containsString("数学"))));
        getAs("mgr", "/lists/lectures-summary?run=1&from=2026-10-02&to=2026-10-02")
                .andExpect(content().string(containsString("1 件")))
                .andExpect(content().string(containsString("数学")));
        getAs("mgr", "/lists/lectures-summary?run=1&from=2026-12-01")
                .andExpect(content().string(containsString("0 件")));
        // ④ 講義別・学生ごと
        getAs("mgr", "/lists/lecture-students?run=1&from=2026-11-01")
                .andExpect(content().string(containsString("2 件")))
                .andExpect(content().string(not(containsString("数学"))));
        getAs("mgr", "/lists/lecture-students?run=1&from=2026-11-30&to=2026-12-01")
                .andExpect(content().string(containsString("0 件")));
        // ② 学生別・講義ごと
        getAs("stf", "/lists/student-lectures?run=1&from=2026-10-02&to=2026-10-02")
                .andExpect(content().string(containsString("1 件")))
                .andExpect(content().string(containsString("数学")));
        // ① 学生別：履修のない S00000003 は、期間を指定すると出ない
        getAs("stf", "/lists/students-summary?run=1&from=2026-11-01")
                .andExpect(content().string(containsString("2 件")))
                .andExpect(content().string(not(containsString("S00000003"))));
        getAs("stf", "/lists/students-summary?run=1&from=2026-10-02&to=2026-10-02")
                .andExpect(content().string(containsString("1 件")))
                .andExpect(content().string(containsString("S00000001")))
                .andExpect(content().string(not(containsString("S00000002"))));
        // 一般教員の ① は、担当の講義が期間内に開講しているかで見る（L000000002 は担当でない）
        getAs("tch", "/lists/students-summary?run=1&from=2026-10-02&to=2026-10-07")
                .andExpect(content().string(containsString("0 件")));
        getAs("tch", "/lists/students-summary?run=1&from=2026-11-01")
                .andExpect(content().string(containsString("2 件")));
        // CSV も同じ行
        String csv = getAs("mgr", "/lists/lecture-students/csv?from=2026-11-01")
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv.split("\r\n")).hasSize(3);
        assertThat(csv).doesNotContain("L000000002");
        // 期間がなければ今までどおり（開講時限のない行も出す）
        getAs("stf", "/lists/students-summary?run=1").andExpect(content().string(containsString("3 件")));
    }

    @Test
    void wrongPeriod() throws Exception {
        getAs("stf", "/lists/students-summary?run=1&from=2026-11-01&to=2026-10-01")
                .andExpect(content().string(containsString("期間の開始日は、終了日と同じか前の日にしてください。")))
                .andExpect(content().string(not(containsString("件（"))));
        getAs("stf", "/lists/students-summary?run=1&from=2026-13-01")
                .andExpect(content().string(containsString("期間の日付は yyyy-MM-dd の形で入力してください。")));
        getAs("stf", "/lists/students-summary/csv?from=xx").andExpect(status().isBadRequest());
    }

    @Test
    void csv() throws Exception {
        byte[] body = getAs("stf", "/lists/student-lectures/csv?to=2026-10-31")
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("text/csv")))
                // ファイル名は、今の名前のあとに _日時（yyyyMMdd-HHmmss）を付け、拡張子を最後にする
                .andExpect(header().string("Content-Disposition",
                        matchesPattern(".*filename=\"attendance-rate-student-lectures_\\d{8}-\\d{6}\\.csv\".*")))
                .andReturn().getResponse().getContentAsByteArray();
        String csv = new String(body, StandardCharsets.UTF_8);
        // 集計の列：授業時限数、出席区分ごとの数（表示順）、出席すべき時限に数える区分の %、時限出席率
        assertThat(csv).startsWith("﻿学籍番号,氏名,学校,学科,講義コード,講義名,"
                + "授業時限数,未入力,出席,欠席,出席 (%),欠席 (%),時限出席率 (%)\r\n");
        assertThat(csv).contains("S00000001,山田 太郎,蒲田,情報処理科,L000000001,プログラミング,2,0,1,1,50,50,50\r\n");
        assertThat(csv).contains("S00000001,山田 太郎,蒲田,情報処理科,L000000002,数学,1,0,0,1,0,100,0\r\n");
        assertThat(csv.split("\r\n")).hasSize(4);
        // 出席すべき時限がない行の時限出席率は空（履修のない S00000003）
        String students = getAs("stf", "/lists/students-summary/csv")
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(students).containsPattern("\nS00000003,[^\r]*,0,0,0,0,,,\r\n");
    }

    @Test
    void statusCounts() throws Exception {
        // 未入力には、000 の行と、出席の行がない時限（履修者 × 開講時限）の両方を数える。
        // L000000001：時限 3 × 履修者 2 = 6、行 5（うち 000 が 1）→ 未入力 2・出席 3・欠席 1。出席すべき時限 4
        String lectures = getAs("mgr", "/lists/lectures-summary/csv")
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(lectures).containsPattern("\\nL000000001,[^\\r]*,2,4,2,3,1,75,25,75\r\n");
        // ④ S00000002 は 10-08 が 000、11-05 は行がない → 未入力 2・出席 1。期間で絞ると行のない時限も絞る
        String pairs = getAs("mgr", "/lists/lecture-students/csv")
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(pairs).containsPattern(",S00000002,[^,]*,1,2,1,0,100,0,100\r\n");
        String october = getAs("mgr", "/lists/lecture-students/csv?to=2026-10-31")
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(october).containsPattern(",S00000002,[^,]*,1,1,1,0,100,0,100\r\n");
        // 画面：見出しは区分の名前、% は出席すべき時限に数える区分だけ
        getAs("mgr", "/lists/lectures-summary?run=1")
                .andExpect(content().string(containsString("<th class=\"num\">授業時限数</th>")))
                .andExpect(content().string(containsString("<th class=\"num\">未入力</th>")))
                .andExpect(content().string(containsString("<th class=\"num\">欠席 (%)</th>")))
                .andExpect(content().string(not(containsString("未入力 (%)"))))
                .andExpect(content().string(containsString("<td class=\"num\">25%</td>")))
                // 未入力の数は、0 以外なら赤字・太字（unrecorded）。ほかの区分の数には付けない
                .andExpect(content().string(containsString("<td class=\"num unrecorded\">2</td>")))
                .andExpect(content().string(containsString("<td class=\"num\">3</td>")))
                .andExpect(content().string(not(containsString("<td class=\"num unrecorded\">0</td>"))));
        // 4 つのリストとも、0 以外の未入力の数に付け、0 には付けない
        for (String list : new String[] { "students-summary", "student-lectures", "lectures-summary", "lecture-students" }) {
            getAs("mgr", "/lists/" + list + "?run=1")
                    .andExpect(content().string(containsString("class=\"num unrecorded\"")))
                    .andExpect(content().string(not(containsString("<td class=\"num unrecorded\">0</td>"))));
        }
        // 未入力も出席すべき時限に数えると、未入力の % の列も出て、0 以外なら赤字・太字（0% には付けない）
        jdbc.sql("UPDATE t_attendance_statuses SET counts_as_required = TRUE WHERE tenant_code = 'NEEC' AND status_code = '000'")
                .update();
        getAs("mgr", "/lists/lectures-summary?run=1")
                .andExpect(content().string(containsString("<th class=\"num\">未入力 (%)</th>")))
                .andExpect(content().string(containsString("<td class=\"num unrecorded\">33%</td>")))
                .andExpect(content().string(not(containsString("<td class=\"num unrecorded\">0%</td>"))))
                .andExpect(content().string(not(containsString("<td class=\"num unrecorded\">－</td>"))));
        jdbc.sql("UPDATE t_attendance_statuses SET counts_as_required = FALSE WHERE tenant_code = 'NEEC' AND status_code = '000'")
                .update();
        // 一般教員の ① は、担当の講義の時限だけを数える（S00000001 は L000000001 の 3 時限）
        getAs("tch", "/lists/students-summary?run=1")
                .andExpect(content().string(containsString("<td class=\"num\">33%</td>")));
    }

    // 学生別（①②で共通）と講義別（③④で共通）の、必ず選ぶ属性の範囲
    private void setRequired(String roleCode, int studentLists, int lectureLists) {
        jdbc.sql("UPDATE t_user_roles SET required_attr_level_student_lists = ?, required_attr_level_lecture_lists = ?"
                + " WHERE tenant_code = 'NEEC' AND role_code = ?")
                .params(studentLists, lectureLists, roleCode).update();
    }

    @Test
    void requiredAttributes() throws Exception {
        // 事務職員：学生別（①②）は attr_no 1（学校）まで、講義別（③④）は 3（講義の学校）まで。
        // テストの属性：学生は 1 学校・2 学科、講義は 3 学校・4 学科（1・2 は定義がないので飛ばす）
        setRequired("STAFF", 1, 3);

        // はじめて開いたときは「（必須）」を付けるだけで、赤字は出さない
        getAs("stf", "/lists/students-summary").andExpect(status().isOk())
                .andExpect(content().string(containsString("<span>学校（必須）</span>")))
                .andExpect(content().string(containsString("<span>学科</span>")))
                .andExpect(content().string(not(containsString("を選んでください。"))));

        // 「作成」で、選んでいなければ結果を出さない。CSV は 400
        getAs("stf", "/lists/students-summary?run=1")
                .andExpect(content().string(containsString("学校を選んでください。")))
                .andExpect(content().string(not(containsString("S00000001"))));
        getAs("stf", "/lists/students-summary/csv").andExpect(status().isBadRequest());
        getAs("stf", "/lists/students-summary?run=1&attr_01=K").andExpect(content().string(containsString("1 件")))
                .andExpect(content().string(not(containsString("を選んでください。"))));
        getAs("stf", "/lists/students-summary/csv?attr_01=K").andExpect(status().isOk());

        // ② も ① と同じ値（学校だけ）
        getAs("stf", "/lists/student-lectures?run=1")
                .andExpect(content().string(containsString("学校を選んでください。")));
        getAs("stf", "/lists/student-lectures?run=1&attr_01=K")
                .andExpect(content().string(not(containsString("を選んでください。"))));
        getAs("stf", "/lists/student-lectures/csv").andExpect(status().isBadRequest());

        // ③④ は講義の学校（attr_03）だけ（同じ値）
        for (String list : new String[] { "lectures-summary", "lecture-students" }) {
            getAs("stf", "/lists/" + list + "?run=1&attr_04=D1")
                    .andExpect(content().string(containsString("学校を選んでください。")));
            getAs("stf", "/lists/" + list + "?run=1&attr_03=K").andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("を選んでください。"))));
            getAs("stf", "/lists/" + list + "/csv?attr_03=K").andExpect(status().isOk());
        }

        // 講義別を定義のあるすべて（10）にすると、③④ とも学校・学科の両方
        setRequired("STAFF", 1, 10);
        for (String list : new String[] { "lectures-summary", "lecture-students" }) {
            getAs("stf", "/lists/" + list + "?run=1&attr_03=K")
                    .andExpect(content().string(containsString("学科を選んでください。")));
            getAs("stf", "/lists/" + list + "/csv?attr_03=K&attr_04=D1").andExpect(status().isOk());
        }

        // ほかの立場には効かない（管理者は 0 のまま）。値を 0 に戻すと、次のリクエストから指定しなくてよい
        getAs("adm", "/lists/students-summary?run=1").andExpect(content().string(containsString("3 件")));
        setRequired("STAFF", 0, 0);
        getAs("stf", "/lists/students-summary?run=1").andExpect(content().string(containsString("3 件")))
                .andExpect(content().string(not(containsString("学校（必須）"))));
    }

    @Test
    void pageMatchesFullAggregation() {
        // 画面（find）はページの行、CSV（forEach）は区切りの行の分だけ集計する。同じ結果になることを、
        // 1 行ずつのページ・全部の行の 1 ページ・1〜3 行の区切り（区切りのつなぎ目で、行が重ならず抜けない）で、
        // 4 つのリスト・担当・期間・キーワード・属性を変えて確かめる。
        // 出席の講義コード・学籍番号を小文字で入れた行も、DB と同じく同じコードとして合わせる
        jdbc.sql("""
                INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code) VALUES
                  ('NEEC', 'l000000001', '2026-11-05', 1, 's00000002', '002')
                """).update();
        TenantContext neec = TestLogin.tenant("NEEC");
        List<RateStatus> statuses = rates.statuses(neec);
        List<RateCondition> conditions = new ArrayList<>();
        for (String viewer : new String[] { null, "tch", "tch2" }) {
            conditions.add(new RateCondition(null, Map.of(), null, null, viewer));
            conditions.add(new RateCondition(null, Map.of(), LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), viewer));
            conditions.add(new RateCondition(null, Map.of(), LocalDate.of(2026, 11, 1), null, viewer));
            conditions.add(new RateCondition("S00000001", Map.of(), null, null, viewer));
            // 属性：学生系は学生の属性（学生の属性の年度の行を選ぶ処理も通る）、講義系は講義の属性。合わない列の条件は 0 件になる
            conditions.add(new RateCondition(null, Map.of("attr_01", "K"), null, null, viewer));
            conditions.add(new RateCondition(null, Map.of("attr_03", "K"), LocalDate.of(2026, 10, 1), null, viewer));
        }
        for (RateList list : RateList.values()) {
            for (RateCondition condition : conditions) {
                List<RateRow> all = new ArrayList<>();
                rates.forEach(neec, list, condition, statuses, all::add);
                assertThat(rates.count(neec, list, condition)).isEqualTo(all.size());
                assertThat(rates.find(neec, list, condition, statuses, 0, 500)).as("%s %s", list, condition)
                        .isEqualTo(all);
                List<RateRow> oneByOne = new ArrayList<>();
                for (int offset = 0; offset < all.size(); offset++) {
                    oneByOne.addAll(rates.find(neec, list, condition, statuses, offset, 1));
                }
                assertThat(oneByOne).as("%s %s", list, condition).isEqualTo(all);
                assertThat(rates.find(neec, list, condition, statuses, all.size(), 50)).isEmpty();
                for (int chunk = 1; chunk <= 3; chunk++) {
                    List<RateRow> chunked = new ArrayList<>();
                    rates.forEach(neec, list, condition, statuses, chunk, chunked::add);
                    assertThat(chunked).as("%s %s 区切り %d 行", list, condition, chunk).isEqualTo(all);
                }
            }
        }
        // 小文字で入れた行も数えている（④ の S00000002 × L000000001 は、出席 1・欠席 1・未入力 1）
        RateRow pair = rates.find(neec, RateList.LECTURE_STUDENTS, new RateCondition("L000000001", Map.of(), null, null, null),
                statuses, 0, 50).stream().filter(row -> row.studentCode().equals("S00000002")).findFirst().orElseThrow();
        assertThat(pair.required()).isEqualTo(2);
        assertThat(pair.attended()).isEqualTo(1);
    }

    @Test
    void csvAsksChunkSizeReportsProgressAndCanBeStopped() {
        // CSV は、行の数を知らせ、区切りごとに大きさを聞き、読んだ行の数と時間を知らせる。やめさせたら残りは読まない
        TenantContext neec = TestLogin.tenant("NEEC");
        List<RateStatus> statuses = rates.statuses(neec);
        RateCondition condition = new RateCondition(null, Map.of(), null, null, null);
        RateList list = RateList.STUDENT_LECTURES;
        int rows = rates.count(neec, list, condition);
        assertThat(rows).isGreaterThan(2);
        List<Integer> read = new ArrayList<>();
        List<RateRow> stopped = new ArrayList<>();
        boolean finished = rates.forEach(neec, list, condition, statuses, new CsvProgress() {
            @Override
            public void started(long totalRows) {
            }

            @Override
            public int nextRows() {
                return 1;
            }

            @Override
            public boolean chunkDone(int readRows, long readNanos) {
                read.add(readRows);
                // 2 つ目のあとでやめさせる
                return read.size() < 2;
            }
        }, stopped::add);
        assertThat(finished).isFalse();
        assertThat(read).containsExactly(1, 1);
        assertThat(stopped).hasSize(2);
        // 区切りの大きさを途中で変えても、行は重ならず抜けない。やめさせなければ最後まで読み、行の数を始めに知らせる
        List<RateRow> all = new ArrayList<>();
        rates.forEach(neec, list, condition, statuses, all::add);
        List<RateRow> varied = new ArrayList<>();
        long[] total = new long[1];
        int[] sizes = { 2, 1, 3 };
        int[] calls = new int[1];
        CsvRun run = rates.forEachAlone(neec, "adm", list, condition, statuses, new CsvProgress() {
            @Override
            public void started(long totalRows) {
                total[0] = totalRows;
            }

            @Override
            public int nextRows() {
                return sizes[calls[0] % sizes.length];
            }

            @Override
            public boolean chunkDone(int readRows, long readNanos) {
                calls[0]++;
                assertThat(readNanos).isPositive();
                return true;
            }
        }, () -> { }, varied::add);
        assertThat(run).isEqualTo(CsvRun.DONE);
        assertThat(total[0]).isEqualTo(rows);
        assertThat(varied).isEqualTo(all);
    }
}
