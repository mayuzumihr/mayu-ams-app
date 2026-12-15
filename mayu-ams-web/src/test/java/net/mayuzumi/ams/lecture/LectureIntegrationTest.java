package net.mayuzumi.ams.lecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/** 講義の実施日・時限、出席、履修者（教員は担当の講義だけ、事務職員・管理者はすべての講義） */
class LectureIntegrationTest extends IntegrationTestBase {

    private static final String L1 = "/lectures/L000000001";
    private static final String L2 = "/lectures/L000000002";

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

    @Test
    void enrolledStudentCodesLinkToStudentDetail() throws Exception {
        // 講義の詳細を開ける人（担当の一般教員・管理職教員・事務職員・管理者）は、履修者の詳細も開ける
        for (String userId : List.of("tch", "mgr", "stf", "adm")) {
            getAs(userId, L1).andExpect(status().isOk())
                    .andExpect(content().string(containsString("<td><a href=\"/students/S00000001\">S00000001</a></td>")))
                    .andExpect(content().string(containsString("<td><a href=\"/students/S00000002\">S00000002</a></td>")));
            getAs(userId, "/students/S00000001").andExpect(status().isOk());
        }
    }

    @Test
    void unrecordedFlagsAreCountedTheSameOnEveryScreen() throws Exception {
        // 出席の行がない時限は、講義の詳細・学生の詳細でも、出席率リストと同じく未入力（000）として数える。
        // 2 つの時限（行なし）を足し、S00000001 だけ 1 つ目を出席にする（S00000001 の行が 1 つできる）
        jdbc.sql("INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)"
                + " VALUES ('NEEC', 'L000000001', '2026-10-08', 1), ('NEEC', 'L000000001', '2026-10-08', 2)").update();
        postAs("tch", L1 + "/periods/2026-10-08/1", "status_S00000001", "001", "status_S00000002", "000");
        assertThat(count("SELECT COUNT(*) FROM t_attendances WHERE tenant_code = 'NEEC' AND lecture_code = 'L000000001'"))
                .isEqualTo(1);

        // 000 が「出席すべき時限に数える」でなければ、行のない時限は数えない（今までと同じ）
        getAs("tch", L1).andExpect(content().string(containsString("1 / 1（100%）")))
                .andExpect(content().string(containsString("<td>－</td>")));
        assertThat(rateInList("S00000001")).isEqualTo("100");

        // 000 を「出席すべき時限に数える」にすると、行のない時限も出席すべき時限になる。どの画面でも同じ数になる
        jdbc.sql("UPDATE t_attendance_statuses SET counts_as_required = TRUE"
                + " WHERE tenant_code = 'NEEC' AND status_code = '000'").update();
        getAs("tch", L1).andExpect(content().string(containsString("1 / 2（50%）")))
                .andExpect(content().string(containsString("0 / 2（0%）")));
        getAs("stf", "/students/S00000001").andExpect(content().string(containsString("1 / 2（50%）")));
        assertThat(rateInList("S00000001")).isEqualTo("50");
        assertThat(rateInList("S00000002")).isEqualTo("0");
    }

    // 出席率リスト ②（学生別 / 講義ごと）の CSV で、学生の L000000001 の行の時限出席率（いちばん右の列）
    private String rateInList(String studentCode) throws Exception {
        String csv = getAs("stf", "/lists/student-lectures/csv").andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        String line = csv.lines().filter(l -> l.startsWith(studentCode + ",") && l.contains(",L000000001,"))
                .findFirst().orElseThrow();
        return line.substring(line.lastIndexOf(',') + 1);
    }

    @Test
    void periodWithoutAttendanceRowsCountsAllStudents() throws Exception {
        // 取り込んだ時限（SQL で入れたもの）には出席の行がない。講義の詳細の「出席の入力」は、出席の行の数ではなく
        // 履修者の数（2 名）で出す（出席の入力の画面・リストと同じく、行がない学生は未入力）
        jdbc.sql("INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)"
                + " VALUES ('NEEC', 'L000000001', '2026-10-08', 1)").update();
        assertThat(attendances("2026-10-08", 1)).isZero();
        getAs("tch", L1).andExpect(content().string(containsString("0 / 2 名")))
                .andExpect(content().string(not(containsString("0 / 0 名"))));
        // 1 名だけ入力すると、その 1 名の行ができ、入力済みが 1 名になる
        postAs("tch", L1 + "/periods/2026-10-08/1", "status_S00000001", "001", "status_S00000002", "000");
        assertThat(attendances("2026-10-08", 1)).isEqualTo(1);
        getAs("tch", L1).andExpect(content().string(containsString("1 / 2 名")));
    }

    @Test
    void teacherManagesPeriodsAndAttendanceOfOwnLecture() throws Exception {
        // 時限を追加すると、履修者 2 名の出席が未入力で作られる
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "2")
                .andExpect(redirectedUrl(L1 + "?pm=2026-10"))
                .andExpect(flash().attribute("message", "2026-10-05 2 限 を追加しました。"));
        assertThat(attendances("2026-10-05", 2)).isEqualTo(2);
        getAs("tch", L1).andExpect(status().isOk())
                .andExpect(content().string(containsString("2026-10-05")))
                .andExpect(content().string(containsString("0 / 2 名")))
                // 時限とコマ数はプルダウン。選択肢は 1〜時限の最大番号（t_tenants。テストのデータは 10）。
                // コマ数は、時限を選ぶと lecture-periods.js が 1〜（最大番号 − 時限 + 1）に絞る
                .andExpect(content().string(containsString("<select name=\"periodNo\" required aria-label=\"時限\">")))
                .andExpect(content().string(containsString("<option value=\"10\">10 限</option>")))
                .andExpect(content().string(not(containsString("<option value=\"11\">11 限</option>"))))
                .andExpect(content().string(containsString(
                        "<select name=\"periodCount\" required aria-label=\"コマ数\" data-period-max=\"10\">")))
                .andExpect(content().string(containsString("<option value=\"10\">10 コマ</option>")))
                .andExpect(content().string(containsString("/js/lecture-periods.js")));

        // 同じ時限は追加しない（赤字のエラー）
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "2")
                .andExpect(flash().attribute("periodError", "2026-10-05 2 限 はすでにあります。"));

        // 出席の入力画面と保存
        getAs("tch", L1 + "/periods/2026-10-05/2").andExpect(status().isOk())
                .andExpect(content().string(containsString("山田 太郎")))
                .andExpect(content().string(containsString("status_S00000001")));
        postAs("tch", L1 + "/periods/2026-10-05/2", "status_S00000001", "001", "status_S00000002", "002")
                .andExpect(redirectedUrl(L1 + "/periods/2026-10-05/2"))
                .andExpect(flash().attribute("message", "出席を保存しました（2 名を変更）。"));
        assertThat(statusOf("S00000001", "2026-10-05", 2)).isEqualTo("001");
        assertThat(statusOf("S00000002", "2026-10-05", 2)).isEqualTo("002");
        // 出席率：山田は 1/1、佐藤は 0/1
        getAs("tch", L1).andExpect(content().string(containsString("1 / 1（100%）")))
                .andExpect(content().string(containsString("0 / 1（0%）")));

        // 他のテナントの出席区分や、履修者でない学生は受け付けない
        postAs("tch", L1 + "/periods/2026-10-05/2", "status_S00000001", "901", "status_S00000003", "001")
                .andExpect(flash().attribute("message", "出席を保存しました（0 名を変更）。"));
        assertThat(statusOf("S00000001", "2026-10-05", 2)).isEqualTo("001");

        // 未入力に戻す（出席の削除）
        postAs("tch", L1 + "/periods/2026-10-05/2", "status_S00000001", "000");
        assertThat(statusOf("S00000001", "2026-10-05", 2)).isEqualTo("000");
        postAs("tch", L1 + "/periods/2026-10-05/2", "status_S00000001", "001");

        // 日付・時限の変更：入力した出席も移る
        postAs("tch", L1 + "/periods/2026-10-05/2/edit", "newDate", "2026-10-06", "newPeriodNo", "3")
                .andExpect(redirectedUrl(L1 + "/periods/2026-10-06/3"));
        assertThat(attendances("2026-10-05", 2)).isZero();
        assertThat(statusOf("S00000001", "2026-10-06", 3)).isEqualTo("001");
        assertThat(statusOf("S00000002", "2026-10-06", 3)).isEqualTo("002");

        // 削除：出席もいっしょに消える
        postAs("tch", L1 + "/periods/selected/delete", "periods", "2026-10-06:3").andExpect(redirectedUrl(L1))
                .andExpect(flash().attribute("message", "1 件の実施日・時限を削除しました。"));
        assertThat(attendances("2026-10-06", 3)).isZero();
        assertThat(count("SELECT COUNT(*) FROM t_lecture_periods WHERE tenant_code = 'NEEC'")).isZero();
    }

    @Test
    void periodWithoutAttendanceRowsShowsAllStudents() throws Exception {
        // 出席の行がない時限（VM に CSV からまとめて入れた時限と同じ状態）
        jdbc.sql("INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)"
                + " VALUES ('NEEC', 'L000000001', '2026-10-08', 4)").update();

        // 履修者全員が未入力で出る
        getAs("tch", L1 + "/periods/2026-10-08/4").andExpect(status().isOk())
                .andExpect(content().string(containsString("山田 太郎")))
                .andExpect(content().string(containsString("佐藤 花子")))
                .andExpect(content().string(containsString("status_S00000001")))
                .andExpect(content().string(not(containsString("この時限の履修者はいません"))));

        // 未入力以外を選んだ学生だけ、行ができる。履修者でない学生や他のテナントの区分は受け付けない
        postAs("tch", L1 + "/periods/2026-10-08/4", "status_S00000001", "001", "status_S00000002", "000",
                "status_S00000003", "001")
                .andExpect(flash().attribute("message", "出席を保存しました（1 名を変更）。"));
        postAs("tch", L1 + "/periods/2026-10-08/4", "status_S00000002", "901")
                .andExpect(flash().attribute("message", "出席を保存しました（0 名を変更）。"));
        assertThat(statusOf("S00000001", "2026-10-08", 4)).isEqualTo("001");
        assertThat(attendances("2026-10-08", 4)).isEqualTo(1);

        // 保存した区分が選ばれた状態で出る
        getAs("tch", L1 + "/periods/2026-10-08/4")
                .andExpect(content().string(containsString("<option value=\"001\" selected=\"selected\">出席</option>")));
    }

    @Test
    void changeToExistingPeriodIsRefused() throws Exception {
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1");
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "2");
        postAs("tch", L1 + "/periods/2026-10-05/1/edit", "newDate", "2026-10-05", "newPeriodNo", "2")
                .andExpect(flash().attribute("periodError", "2026-10-05 2 限 はすでにあります。"));
        assertThat(attendances("2026-10-05", 1)).isEqualTo(2);
    }

    @Test
    void severalPeriodsAreAddedAtOnce() throws Exception {
        // 詳細の画面に時限とコマ数のプルダウン（どちらも初期値は空。先頭の選択肢は値が空の「時限」「コマ数」）
        getAs("tch", L1).andExpect(content().string(containsString("<option value=\"\">コマ数</option>")))
                .andExpect(content().string(containsString("<option value=\"\">時限</option>")));
        // 5 限・4 コマで 5〜8 限を 1 回で追加する。どの時限にも履修者 2 名の出席を未入力で作る
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "5", "periodCount", "4")
                .andExpect(redirectedUrl(L1 + "?pm=2026-10"))
                .andExpect(flash().attribute("message", "2026-10-05 5〜8 限（4 コマ）を追加しました。"));
        assertThat(jdbc.sql("SELECT period_no FROM t_lecture_periods WHERE tenant_code = 'NEEC'"
                + " AND lecture_code = 'L000000001' AND lecture_date = '2026-10-05' ORDER BY period_no")
                .query(Integer.class).list()).containsExactly(5, 6, 7, 8);
        for (int periodNo = 5; periodNo <= 8; periodNo++) {
            assertThat(attendances("2026-10-05", periodNo)).isEqualTo(2);
        }

        // 範囲の中に 1 つでもすでにある時限があれば、1 つも追加しない（3〜6 限のうち 5・6 限がある）
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "3", "periodCount", "4")
                .andExpect(flash().attribute("periodError",
                        "2026-10-05 5・6 限 はすでにあるため、2026-10-05 3〜6 限 は 1 つも追加しませんでした。"));
        assertThat(count("SELECT COUNT(*) FROM t_lecture_periods WHERE tenant_code = 'NEEC'"
                + " AND lecture_date = '2026-10-05' AND period_no IN (3, 4)")).isZero();

        // 最後の時限が 10 限を超えるとき、コマ数が 0 のときも追加しない
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-06", "periodNo", "8", "periodCount", "4")
                .andExpect(flash().attribute("periodError",
                        "コマ数は、最後の時限が 10 限までになるように入力してください（8 限からなら 1〜3）。追加していません。"));
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-06", "periodNo", "8", "periodCount", "0")
                .andExpect(flash().attribute("periodError",
                        "コマ数は、最後の時限が 10 限までになるように入力してください（8 限からなら 1〜3）。追加していません。"));
        // とても大きいコマ数（足し算があふれる数）も追加しない
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-06", "periodNo", "8", "periodCount", "2147483647")
                .andExpect(flash().attribute("periodError",
                        "コマ数は、最後の時限が 10 限までになるように入力してください（8 限からなら 1〜3）。追加していません。"));
        // 8 限から 3 コマ（8〜10 限）は追加できる。コマ数 1 は今までと同じ
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-06", "periodNo", "8", "periodCount", "3")
                .andExpect(flash().attribute("message", "2026-10-06 8〜10 限（3 コマ）を追加しました。"));
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-07", "periodNo", "1", "periodCount", "1")
                .andExpect(flash().attribute("message", "2026-10-07 1 限 を追加しました。"));
        assertThat(count("SELECT COUNT(*) FROM t_lecture_periods WHERE tenant_code = 'NEEC'")).isEqualTo(8);

        // 担当していない講義には追加できない（存在を知らせない）
        postAs("tch", "/lectures/L000000002/periods", "lectureDate", "2026-10-05", "periodNo", "1", "periodCount", "2")
                .andExpect(status().isNotFound());
    }

    @Test
    void periodNoOutOfRangeIsRefused() throws Exception {
        String error = "時限は 1〜10 で入力してください（10 限までです）。追加していません。";
        Cookie session = null;
        for (String periodNo : new String[] { "0", "11" }) {
            session = postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", periodNo)
                    .andExpect(redirectedUrl(L1))
                    .andExpect(flash().attribute("periodError", error))
                    .andReturn().getResponse().getCookie("SESSION");
        }
        assertThat(count("SELECT COUNT(*) FROM t_lecture_periods")).isZero();
        // 理由は、戻った詳細の画面の「実施日・時限」に赤字で出す（フラッシュは Spring Session にあるので、SESSION の cookie を付けて開く）
        mvc.perform(get(L1).with(TestLogin.as("NEEC", "tch")).cookie(session))
                .andExpect(content().string(containsString("<p class=\"error\">" + error + "</p>")));
    }

    @Test
    void periodMaxComesFromTenant() throws Exception {
        // 時限の最大番号はテナントの設定（t_tenants.lecture_period_max_value）。NEEC を 6 限までにする
        jdbc.sql("UPDATE t_tenants SET lecture_period_max_value = 6 WHERE tenant_code = 'NEEC'").update();
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "7")
                .andExpect(flash().attribute("periodError", "時限は 1〜6 で入力してください（6 限までです）。追加していません。"));
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "5", "periodCount", "3")
                .andExpect(flash().attribute("periodError",
                        "コマ数は、最後の時限が 6 限までになるように入力してください（5 限からなら 1〜2）。追加していません。"));
        assertThat(count("SELECT COUNT(*) FROM t_lecture_periods")).isZero();
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "5", "periodCount", "2")
                .andExpect(flash().attribute("message", "2026-10-05 5〜6 限（2 コマ）を追加しました。"));
        // 変更も同じ上限。変更できなかった理由は、時限の画面に赤字で出す
        String error = "時限は 1〜6 で入力してください（6 限までです）。変更していません。";
        Cookie session = postAs("tch", L1 + "/periods/2026-10-05/5/edit", "newDate", "2026-10-05", "newPeriodNo", "7")
                .andExpect(redirectedUrl(L1 + "/periods/2026-10-05/5"))
                .andExpect(flash().attribute("periodError", error))
                .andReturn().getResponse().getCookie("SESSION");
        mvc.perform(get(L1 + "/periods/2026-10-05/5").with(TestLogin.as("NEEC", "tch")).cookie(session))
                .andExpect(content().string(containsString("<p class=\"error\">" + error + "</p>")))
                .andExpect(content().string(not(containsString("max="))));
        assertThat(count("SELECT COUNT(*) FROM t_lecture_periods WHERE period_no = 7")).isZero();
        // 上限を上げれば、そのまま使える（キャッシュしない）
        jdbc.sql("UPDATE t_tenants SET lecture_period_max_value = 12 WHERE tenant_code = 'NEEC'").update();
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "11", "periodCount", "2")
                .andExpect(flash().attribute("message", "2026-10-05 11〜12 限（2 コマ）を追加しました。"));
    }

    @Test
    void deletesSelectedRowsAtOnce() throws Exception {
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1", "periodCount", "3");
        // 削除のボタンは一覧の見出しに 1 つ。各行はチェックボックス（講義担当の削除は、一般教員には出さない）
        getAs("tch", L1).andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"delete-periods\"")))
                // 「すべて選ぶ」はフォームの外（name がないので送られない）
                .andExpect(content().string(containsString("<input type=\"checkbox\" data-select-all=\"delete-periods\">")))
                .andExpect(content().string(containsString("data-select-all=\"delete-students\"")))
                .andExpect(content().string(containsString("form=\"delete-periods\" value=\"2026-10-05:2\"")))
                .andExpect(content().string(containsString("form=\"delete-students\" value=\"S00000001\"")))
                .andExpect(content().string(not(containsString("delete-instructors"))))
                .andExpect(content().string(not(containsString("/periods/2026-10-05/1/delete"))));

        // 何も選ばないと、何もしない
        postAs("tch", L1 + "/periods/selected/delete")
                .andExpect(flash().attribute("message", "削除する実施日・時限を選んでください。"));
        // 選んだものをまとめて削除する。ないものは理由を出す
        postAs("tch", L1 + "/periods/selected/delete", "periods", "2026-10-05:1", "periods", "2026-10-05:3",
                "periods", "2026-10-05:9")
                .andExpect(redirectedUrl(L1))
                .andExpect(flash().attribute("message", "2 件の実施日・時限を削除しました。 2026-10-05 9 限 は、ありません。"));
        assertThat(count("SELECT COUNT(*) FROM t_lecture_periods WHERE tenant_code = 'NEEC'")).isEqualTo(1);
        assertThat(attendances("2026-10-05", 1)).isZero();

        // 履修者も 1 回で（学籍番号の大文字・小文字の違いは問わない）
        postAs("tch", L1 + "/students/selected/delete", "studentCodes", "S00000001", "studentCodes", "s00000002")
                .andExpect(flash().attribute("message", "2 名を履修者から削除しました。"));
        assertThat(count("SELECT COUNT(*) FROM t_enrollments WHERE tenant_code = 'NEEC' AND lecture_code = 'L000000001'"))
                .isZero();
        // 一般教員は講義担当を削除できない
        postAs("tch", L1 + "/instructors/selected/delete", "userIds", "tch").andExpect(status().isForbidden());
    }

    @Test
    void addedStudentGetsAttendanceOfExistingPeriods() throws Exception {
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1");
        postAs("tch", L1 + "/students", "studentCodes", "S00000003")
                .andExpect(flash().attribute("message", "1 名を追加しました。"));
        assertThat(attendances("2026-10-05", 1)).isEqualTo(3);

        // 出席を入力済みの学生は外せない。未入力なら外せる
        postAs("tch", L1 + "/periods/2026-10-05/1", "status_S00000003", "001");
        postAs("tch", L1 + "/students/selected/delete", "studentCodes", "S00000003")
                .andExpect(flash().attribute("message", "0 名を履修者から削除しました。"))
                .andExpect(flash().attribute("studentErrors",
                        List.of("学籍番号 S00000003 は、出席を入力済みのため、削除できませんでした。")));
        postAs("tch", L1 + "/periods/2026-10-05/1", "status_S00000003", "000");
        postAs("tch", L1 + "/students/selected/delete", "studentCodes", "S00000003")
                .andExpect(flash().attribute("message", "1 名を履修者から削除しました。"))
                .andExpect(flash().attribute("studentErrors", nullValue()));
        assertThat(attendances("2026-10-05", 1)).isEqualTo(2);
    }

    @Test
    void onlyStudentsMatchingLectureAttributesAreAdded() throws Exception {
        // 講義の属性 attr_03 学校・attr_04 学科と、学生の属性 attr_01 学校・attr_02 学科は、選択肢の属性番号（3・4）が同じなので比べる。
        // S00000004 は北海道・機械科（合わない）、S00000005 は学科が空、S00000006 は属性の行がない
        jdbc.sql("""
                INSERT INTO t_students (tenant_code, student_code, family_name, given_name) VALUES
                  ('NEEC', 'S00000004', '田中', '次郎'),
                  ('NEEC', 'S00000005', '高橋', '三郎'),
                  ('NEEC', 'S00000006', '伊藤', '四郎')
                """).update();
        jdbc.sql("""
                INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02) VALUES
                  ('NEEC', 'S00000004', 2026, 'H', 'D2'),
                  ('NEEC', 'S00000005', 2026, 'K', NULL)
                ON DUPLICATE KEY UPDATE attr_01 = VALUES(attr_01), attr_02 = VALUES(attr_02)
                """).update();

        // 合わない学生は追加せず、入力の順に「登録できなかった学籍番号」として返す。学籍番号は DB の書き方で出す
        var added = postAs("stf", L1 + "/students", "studentCodes",
                "S00000004 s00000005 S00000006 S00000003 S99999999 S00000001")
                .andExpect(flash().attribute("message", "1 名を追加しました。"))
                .andExpect(flash().attribute("studentErrors", List.of(
                        "学籍番号 S99999999 は、見つからないため登録できませんでした。",
                        "学籍番号 S00000004, S00000005, S00000006 は、講義の属性と合わないため登録できませんでした。",
                        "学籍番号 S00000001 は、すでに履修しているため登録しませんでした。")));
        assertThat(count("SELECT COUNT(*) FROM t_enrollments WHERE lecture_code = 'L000000001'")).isEqualTo(3);
        // 戻った詳細の画面で、履修者の一覧の下に赤字で出す。フラッシュはセッション（Spring Session）にあるので、
        // 返ってきた SESSION の cookie を付けて開く
        Cookie session = added.andReturn().getResponse().getCookie("SESSION");
        mvc.perform(get(L1).with(TestLogin.as("NEEC", "stf")).cookie(session))
                .andExpect(content().string(containsString(
                        "<p class=\"rejected\">学籍番号 S99999999 は、見つからないため登録できませんでした。</p>")))
                .andExpect(content().string(containsString("<p class=\"rejected\">学籍番号 S00000004, S00000005, S00000006"
                        + " は、講義の属性と合わないため登録できませんでした。</p>")))
                .andExpect(content().string(containsString(
                        "<p class=\"rejected\">学籍番号 S00000001 は、すでに履修しているため登録しませんでした。</p>")));
        getAs("stf", L1).andExpect(content().string(not(containsString("登録できませんでした"))));

        // 一般教員も、合わない学生は追加できない（担当の講義）。全員が合わなければ 0 名。
        // すべての学生を見られないので、いない学生と属性の合わない学生を分けずに 1 行で、入力したままの形で出す
        // （担当していない学生がいるかどうかを知らせない）。すでに履修している学生は、今までどおり
        postAs("tch", L1 + "/students", "studentCodes", "s00000004 S99999999 S00000006 S00000001")
                .andExpect(flash().attribute("message", "0 名を追加しました。"))
                .andExpect(flash().attribute("studentErrors", List.of(
                        "学籍番号 s00000004, S99999999, S00000006 は、見つからないか、講義の属性と合わないため登録できませんでした。",
                        "学籍番号 S00000001 は、すでに履修しているため登録しませんでした。")));
        // 管理職教員はすべての学生を見られるので、事務職員と同じく分けて出す
        postAs("mgr", L1 + "/students", "studentCodes", "S00000004 S99999999")
                .andExpect(flash().attribute("studentErrors", List.of(
                        "学籍番号 S99999999 は、見つからないため登録できませんでした。",
                        "学籍番号 S00000004 は、講義の属性と合わないため登録できませんでした。")));

        // 講義の属性が空の列は比べない（L000000002 は属性を選んでいない）。講義の年度（2026）の属性の行がない学生は追加しない
        postAs("stf", L2 + "/students", "studentCodes", "S00000004 S00000005 S00000006")
                .andExpect(flash().attribute("message", "2 名を追加しました。"))
                .andExpect(flash().attribute("studentErrors", List.of("学籍番号 S00000006 は、講義の属性と合わないため登録できませんでした。")));
        jdbc.sql("UPDATE t_lecture_attributes SET attr_03 = 'H' WHERE tenant_code = 'NEEC' AND lecture_code = 'L000000002'")
                .update();
        postAs("stf", L2 + "/students", "studentCodes", "S00000001")
                .andExpect(flash().attribute("studentErrors", List.of("学籍番号 S00000001 は、講義の属性と合わないため登録できませんでした。")));
    }

    @Test
    void enrollmentNeedsStudentAttributesOfLectureYear() throws Exception {
        // 講義 L000000001 は 2026 年度。S00000007 は、属性は講義と合うが、2025 年度の行しかない
        jdbc.sql("""
                INSERT INTO t_students (tenant_code, student_code, family_name, given_name) VALUES
                  ('NEEC', 'S00000007', '渡辺', '五郎')
                """).update();
        jdbc.sql("""
                INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02) VALUES
                  ('NEEC', 'S00000007', 2025, 'K', 'D1')
                """).update();
        // 講義と同じ年度の属性の行で比べるので、ほかの年度の行が合っていても追加しない
        postAs("stf", L1 + "/students", "studentCodes", "S00000007 S00000003")
                .andExpect(flash().attribute("message", "1 名を追加しました。"))
                .andExpect(flash().attribute("studentErrors",
                        List.of("学籍番号 S00000007 は、講義の属性と合わないため登録できませんでした。")));
        // 履修の年度は、講義の年度
        assertThat(count("SELECT fiscal_year FROM t_enrollments WHERE tenant_code = 'NEEC'"
                + " AND lecture_code = 'L000000001' AND student_code = 'S00000003'")).isEqualTo(2026);

        // DB も外部キーで拒む：講義の年度と違う年度の履修と、その年度の学生の属性の行がない履修
        for (int year : new int[] { 2025, 2026 }) {
            assertThatThrownBy(() -> jdbc.sql("""
                    INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on)
                    VALUES ('NEEC', 'S00000007', 'L000000001', :year, '2026-10-01')
                    """).param("year", year).update()).isInstanceOf(DataIntegrityViolationException.class);
        }

        // 講義の年度の属性の行を足すと、追加できる
        postAs("stf", "/students/S00000007/years", "fiscalYear", "2026", "attr_01", "K", "attr_02", "D1");
        postAs("stf", L1 + "/students", "studentCodes", "S00000007")
                .andExpect(flash().attribute("message", "1 名を追加しました。"));
        // 履修している年度（2026）の属性は削除できない。履修していない年度（2025）は削除できる
        postAs("stf", "/students/S00000007/years/2026/delete")
                .andExpect(flash().attribute("message",
                        "2026 年度の講義を履修しているため、2026 年度の属性は削除できません。先に履修を削除してください。"));
        postAs("stf", "/students/S00000007/years/2025/delete")
                .andExpect(flash().attribute("message", "2025 年度の属性を削除しました。"));
        assertThat(jdbc.sql("SELECT fiscal_year FROM t_student_attributes WHERE tenant_code = 'NEEC'"
                + " AND student_code = 'S00000007'").query(Integer.class).list()).containsExactly(2026);
        // 履修を削除すると、その年度の属性も削除できる
        postAs("stf", L1 + "/students/selected/delete", "studentCodes", "S00000007");
        postAs("stf", "/students/S00000007/years/2026/delete")
                .andExpect(flash().attribute("message", "2026 年度の属性を削除しました。"));
    }

    @Test
    void mismatchedEnrollmentsAreWarnedButKept() throws Exception {
        // はじめは、履修者の属性は講義の属性と合っている（注意は出ない）
        getAs("stf", L1).andExpect(content().string(not(containsString("講義の属性と合わない履修者"))))
                .andExpect(content().string(not(containsString("（講義の属性と合わない）"))));
        getAs("stf", "/students/S00000001").andExpect(content().string(not(containsString("学生の属性と合わない"))));
        // 履修者に追加したあとで学生の属性が変わると、講義と学生の詳細に注意を出す。履修はそのまま残す
        int enrolled = count("SELECT COUNT(*) FROM t_enrollments WHERE lecture_code = 'L000000001'");
        jdbc.sql("UPDATE t_student_attributes SET attr_01 = 'H', attr_02 = 'D2'"
                + " WHERE tenant_code = 'NEEC' AND student_code = 'S00000001'").update();
        for (String user : List.of("stf", "tch")) {
            getAs(user, L1)
                    .andExpect(content().string(containsString("今の属性が講義の属性と合わない履修者が 1 名います")))
                    .andExpect(content().string(containsString("（講義の属性と合わない）")));
            getAs(user, "/students/S00000001")
                    .andExpect(content().string(containsString("学生の今の属性と合わない講義が 1 件あります")))
                    .andExpect(content().string(containsString("（学生の属性と合わない）")));
        }
        assertThat(count("SELECT COUNT(*) FROM t_enrollments WHERE lecture_code = 'L000000001'")).isEqualTo(enrolled);
    }

    @Test
    void fullWidthCodesAreConvertedToHalfWidth() throws Exception {
        // 全角の英数字は半角にし、全角の空白・カンマも区切りにする。大文字・小文字だけが違う重複は 1 つにする
        postAs("stf", L1 + "/students", "studentCodes", "Ｓ０００００００３　s00000003，Ｓ００００００01　Ｓ９９９９９９９９")
                .andExpect(flash().attribute("message", "1 名を追加しました。"))
                .andExpect(flash().attribute("studentErrors", List.of(
                        "学籍番号 S99999999 は、見つからないため登録できませんでした。",
                        "学籍番号 S00000001 は、すでに履修しているため登録しませんでした。")));
        assertThat(count("SELECT COUNT(*) FROM t_enrollments WHERE lecture_code = 'L000000001'"
                + " AND student_code = 'S00000003'")).isEqualTo(1);
        // 講義担当のユーザー ID も同じ
        postAs("adm", L2 + "/instructors", "userIds", "ｔｃｈ　ＴＣＨ２")
                .andExpect(flash().attribute("message", "2 名を講義担当に追加しました。"));
    }

    @Test
    void emptyOrTooManyStudentCodesAreRefused() throws Exception {
        // 区切りだけ：何もしない。上限を超えたとき：1 名も登録しない。どちらも一覧の下に赤字で出す（上のメッセージは出さない）
        postAs("stf", L1 + "/students", "studentCodes", " , 、")
                .andExpect(flash().attribute("message", (Object) null))
                .andExpect(flash().attribute("studentErrors", List.of("追加する学籍番号を入力してください。")));
        String many = java.util.stream.IntStream.rangeClosed(1, 501).mapToObj(i -> "S%08d".formatted(i))
                .collect(java.util.stream.Collectors.joining(" "));
        postAs("stf", L1 + "/students", "studentCodes", many)
                .andExpect(flash().attribute("message", (Object) null))
                .andExpect(flash().attribute("studentErrors",
                        List.of("一度に追加できるのは 500 名までです（501 名を入力しました）。1 名も登録していません。")));
        assertThat(count("SELECT COUNT(*) FROM t_enrollments WHERE lecture_code = 'L000000001'")).isEqualTo(2);
    }

    @Test
    void noStudentIsAddedWithoutCommonAttributes() throws Exception {
        // 講義と学生で選択肢の属性番号が同じ属性が 1 つもなければ、だれも追加しない（属性の設計が先）
        jdbc.sql("DELETE FROM t_attribute_definitions WHERE tenant_code = 'NEEC' AND target_type = 'STUDENT'").update();
        postAs("stf", L1 + "/students", "studentCodes", "S00000003")
                .andExpect(flash().attribute("message", "0 名を追加しました。"))
                .andExpect(flash().attribute("studentErrors", List.of("学籍番号 S00000003 は、講義の属性と合わないため登録できませんでした。")));
        assertThat(count("SELECT COUNT(*) FROM t_enrollments WHERE student_code = 'S00000003'")).isZero();
    }

    @Test
    void teacherCannotSeeOrManageOtherLectures() throws Exception {
        // 担当でない講義は 404（存在を知らせない）
        getAs("tch", L2).andExpect(status().isNotFound());
        postAs("tch", L2 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1").andExpect(status().isNotFound());
        postAs("tch", L2 + "/students", "studentCodes", "S00000003").andExpect(status().isNotFound());
        // 担当のない教員は、担当の講義も見えない
        getAs("tch2", L1).andExpect(status().isNotFound());
        getAs("tch2", L1 + "/periods/2026-10-05/1").andExpect(status().isNotFound());
        assertThat(count("SELECT COUNT(*) FROM t_lecture_periods")).isZero();
        assertThat(count("SELECT COUNT(*) FROM t_enrollments WHERE lecture_code = 'L000000002'")).isZero();
        // 講義担当の追加・削除は、教員にはできない
        postAs("tch", L1 + "/instructors", "userIds", "tch2").andExpect(status().isForbidden());
        getAs("tch", L1).andExpect(content().string(not(containsString("担当に追加"))));
        // 教員は、追加の候補を探せない（キーワードを付けても出ない）
        getAs("tch", L1 + "?iq=tch").andExpect(content().string(not(containsString("name=\"userIds\" value=\"tch2\""))));
    }

    @Test
    void staffSearchesAndAddsInstructors() throws Exception {
        String instructors = "SELECT COUNT(*) FROM t_lecture_instructors WHERE lecture_code = 'L000000002'";
        // 講義担当にできる立場（教員）だけが候補に出る。氏名でも探せる
        getAs("stf", L2 + "?iq=教員").andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"userIds\" value=\"tch\"")))
                .andExpect(content().string(containsString("name=\"userIds\" value=\"tch2\"")))
                .andExpect(content().string(containsString("教員 二郎")));
        getAs("stf", L2 + "?iq=adm").andExpect(content().string(containsString("見つかりません")));
        // すでに担当の人は候補に出ない（L1 の担当は tch）
        getAs("stf", L1 + "?iq=tch")
                .andExpect(content().string(not(containsString("name=\"userIds\" value=\"tch\""))))
                .andExpect(content().string(containsString("name=\"userIds\" value=\"tch2\"")));
        // 「%」は文字として探す（全員には一致しない）
        getAs("stf", L2 + "?iq=%").andExpect(content().string(containsString("見つかりません")));

        // 検索結果で選んだ教員を、まとめて追加する。追加のあとも同じ検索結果に戻る
        postAs("stf", L2 + "/instructors", "userIds", "tch", "userIds", "tch2", "iq", "tch")
                .andExpect(redirectedUrl(L2 + "?iq=tch"))
                .andExpect(flash().attribute("message", "2 名を講義担当に追加しました。"));
        assertThat(count(instructors)).isEqualTo(2);
        getAs("stf", L2).andExpect(content().string(containsString("教員")));
    }

    @Test
    void adminAddsInstructorsByUserIds() throws Exception {
        String instructors = "SELECT COUNT(*) FROM t_lecture_instructors WHERE lecture_code = 'L000000002'";
        // 改行・空白・カンマ区切り。大文字・小文字は区別しない。
        // 講義担当にできない立場（stf）、ないユーザー、別のテナントのユーザー（oadm）は追加しない
        postAs("adm", L2 + "/instructors", "userIds", "TCH, tch2\nnobody stf、oadm")
                .andExpect(redirectedUrl(L2))
                .andExpect(flash().attribute("message",
                        "2 名を講義担当に追加しました。 見つからない（または講義を担当することができない）ユーザー ID：nobody、stf、oadm。"));
        assertThat(count(instructors)).isEqualTo(2);
        // もう一度追加しても、増えない
        postAs("adm", L2 + "/instructors", "userIds", "tch tch2")
                .andExpect(flash().attribute("message", "0 名を講義担当に追加しました。 すでに担当：tch、tch2。"));
        assertThat(count(instructors)).isEqualTo(2);

        // 何も選ばない・入れないとき、上限を超えるとき
        postAs("adm", L2 + "/instructors")
                .andExpect(flash().attribute("message", "追加する教員を選ぶか、ユーザー ID を入力してください。"));
        String many = String.join(" ", java.util.stream.IntStream.rangeClosed(1, 101).mapToObj(i -> "u" + i).toList());
        postAs("adm", L2 + "/instructors", "userIds", many)
                .andExpect(flash().attribute("message", "一度に追加できるのは 100 名までです。"));
        assertThat(count(instructors)).isEqualTo(2);
    }

    @Test
    void lectureAttributesAreShownByValueName() throws Exception {
        // 講義の属性は、選択肢名（t_attribute_values.value_name）で出す。期の名前をプログラムで作らない
        // 教員（担当）は表示だけ、管理者は変更の欄（選んである選択肢）で出す
        getAs("tch", L1).andExpect(status().isOk())
                .andExpect(content().string(containsString("<dd>蒲田</dd>")))
                .andExpect(content().string(containsString("<dd>情報処理科</dd>")))
                .andExpect(content().string(not(containsString("後期"))));
        getAs("adm", L1).andExpect(status().isOk())
                .andExpect(content().string(containsString("selected=\"selected\">蒲田</option>")))
                .andExpect(content().string(containsString("selected=\"selected\">情報処理科</option>")))
                .andExpect(content().string(not(containsString("後期"))));
        getAs("adm", "/lectures").andExpect(status().isOk())
                .andExpect(content().string(containsString("<td>情報処理科</td>")))
                .andExpect(content().string(not(containsString("後期"))));
    }

    @Test
    void managerHandlesAllLecturesButCannotEditThem() throws Exception {
        // 管理職教員（mgr）：担当でなくても、すべての講義を扱える（講義担当・履修者・実施日・時限・出席）。
        // 講義の登録・変更・削除はできない（欄を出さず、送っても 403）
        getAs("mgr", "/lectures").andExpect(status().isOk())
                .andExpect(content().string(containsString("L000000002")))
                .andExpect(content().string(not(containsString("担当の講義だけを表示しています"))))
                .andExpect(content().string(not(containsString("講義を登録する"))));
        getAs("mgr", L2).andExpect(status().isOk())
                .andExpect(content().string(containsString("担当に追加")))
                .andExpect(content().string(not(containsString("講義の情報を変更"))))
                .andExpect(content().string(not(containsString("この講義を削除"))));
        postAs("mgr", L2 + "/instructors", "userIds", "tch2")
                .andExpect(flash().attribute("message", "1 名を講義担当に追加しました。"));
        postAs("mgr", L2 + "/instructors/selected/delete", "userIds", "tch2")
                .andExpect(flash().attribute("message", "1 名を講義担当から削除しました。"));
        assertThat(count("SELECT COUNT(*) FROM t_lecture_instructors WHERE lecture_code = 'L000000002'")).isZero();
        postAs("mgr", L2 + "/students", "studentCodes", "S00000003")
                .andExpect(flash().attribute("message", "1 名を追加しました。"));
        postAs("mgr", L2 + "/periods", "lectureDate", "2026-10-07", "periodNo", "1").andExpect(redirectedUrl(L2 + "?pm=2026-10"));
        postAs("mgr", L2 + "/periods/2026-10-07/1", "status_S00000003", "001");
        assertThat(statusOf("S00000003", "2026-10-07", 1)).isEqualTo("001");

        getAs("mgr", "/lectures/new").andExpect(status().isForbidden());
        postAs("mgr", "/lectures", "lectureCode", "L000000009", "lectureName", "x", "fiscalYear", "2026")
                .andExpect(status().isForbidden());
        postAs("mgr", L2, "lectureName", "変えた", "fiscalYear", "2026").andExpect(status().isForbidden());
        postAs("mgr", L1 + "/delete").andExpect(status().isForbidden());
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE tenant_code = 'NEEC'")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_name = '変えた'")).isZero();
    }

    @Test
    void staffAndAdminManageAllLectures() throws Exception {
        for (String userId : new String[] { "stf", "adm" }) {
            postAs(userId, L2 + "/students", "studentCodes", "S00000003");
            postAs(userId, L2 + "/periods", "lectureDate", "2026-10-07", "periodNo", "1").andExpect(redirectedUrl(L2 + "?pm=2026-10"));
            postAs(userId, L2 + "/periods/2026-10-07/1", "status_S00000003", "001");
            assertThat(statusOf("S00000003", "2026-10-07", 1)).isEqualTo("001");
            getAs(userId, L2).andExpect(status().isOk()).andExpect(content().string(containsString("担当に追加")));
            postAs(userId, L2 + "/periods/selected/delete", "periods", "2026-10-07:1")
                    .andExpect(flash().attribute("message", "1 件の実施日・時限を削除しました。"));
            postAs(userId, L2 + "/students/selected/delete", "studentCodes", "S00000003")
                    .andExpect(flash().attribute("message", "1 名を履修者から削除しました。"));
        }
    }

    @Test
    void otherTenantLectureIsNotFound() throws Exception {
        getAs("adm", "/lectures/LX00000001").andExpect(status().isNotFound());
        postAs("adm", "/lectures/LX00000001/periods", "lectureDate", "2026-10-05", "periodNo", "1")
                .andExpect(status().isNotFound());
        // 他のテナントの学生は履修者に追加できない
        postAs("adm", L2 + "/students", "studentCodes", "SX0000001")
                .andExpect(flash().attribute("message", "0 名を追加しました。"))
                .andExpect(flash().attribute("studentErrors",
                        List.of("学籍番号 SX0000001 は、見つからないため登録できませんでした。")));
    }

    @Test
    void lectureCodeIsNotCaseSensitive() throws Exception {
        jdbc.sql("""
                INSERT INTO t_lectures (tenant_code, lecture_code, lecture_name)
                VALUES ('NEEC', 'L00000009R', '大文字の講義'), ('NEEC', 'L00000009r_', '末尾に_を付けた講義')
                """).update();
        // 講義の年度と属性の行（年度がないと、履修者を追加できない）
        jdbc.sql("""
                INSERT INTO t_lecture_attributes (tenant_code, lecture_code, fiscal_year, attr_03, attr_04)
                VALUES ('NEEC', 'L00000009R', 2026, 'K', 'D1'), ('NEEC', 'L00000009r_', 2026, 'K', 'D1')
                """).update();
        // 大文字・小文字だけが違う講義コードは登録できない
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO t_lectures (tenant_code, lecture_code, lecture_name)
                VALUES ('NEEC', 'L00000009r', '小文字の講義')
                """).update()).isInstanceOf(DuplicateKeyException.class);

        // 講義の詳細は、大文字・小文字のどちらで指定しても同じ講義になる
        getAs("stf", "/lectures/l00000009r").andExpect(status().isOk())
                .andExpect(content().string(containsString("大文字の講義")));
        getAs("stf", "/lectures/L00000009r_").andExpect(status().isOk())
                .andExpect(content().string(containsString("末尾に_を付けた講義")));

        // 検索も区別しない。"_" は 1 文字の代わり（ワイルドカード）にならない
        getAs("stf", "/lectures?q=l00000009").andExpect(content().string(containsString("2 件")));
        getAs("stf", "/lectures?q=L00000009R_").andExpect(content().string(containsString("1 件")))
                .andExpect(content().string(containsString("末尾に_を付けた講義")));

        // 学籍番号も区別しない。小文字で入れても「見つからない」にならない
        postAs("stf", "/lectures/l00000009r/students", "studentCodes", "s00000001")
                .andExpect(flash().attribute("message", "1 名を追加しました。"));
        assertThat(count("SELECT COUNT(*) FROM t_enrollments WHERE lecture_code = 'L00000009R' AND student_code = 'S00000001'"))
                .isEqualTo(1);
    }
}
