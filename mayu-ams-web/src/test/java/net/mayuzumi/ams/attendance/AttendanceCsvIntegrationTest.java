package net.mayuzumi.ams.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.lecture.LecturePeriodRepository;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TestLogin;

/** 講義の出席の CSV ファイルのアップロードとテンプレートファイル（出席を入力できる人だけ） */
class AttendanceCsvIntegrationTest extends IntegrationTestBase {

    private static final String L1 = "/lectures/L000000001";
    private static final String BASE = L1 + "/attendances/upload";
    private static final String HEADER = "講義コード,実施日,時限,学籍番号,出席区分";

    @Autowired
    private AttendanceRepository attendanceRepository;

    // L000000001 の履修者は S00000001・S00000002（integration-data.sql）。時限を 2 つ作り、1 つ目にだけ出席の行を入れる
    @BeforeEach
    void periods() {
        jdbc.sql("""
                INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES
                  ('NEEC', 'L000000001', '2026-10-05', 1),
                  ('NEEC', 'L000000001', '2026-10-06', 2)
                """).update();
        jdbc.sql("""
                INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code) VALUES
                  ('NEEC', 'L000000001', '2026-10-05', 1, 'S00000001', '002'),
                  ('NEEC', 'L000000001', '2026-10-05', 1, 'S00000002', '000')
                """).update();
    }

    private ResultActions upload(String userId, String url, byte[] bytes) throws Exception {
        return mvc.perform(multipart(url)
                .file(new MockMultipartFile("file", "attendances.csv", "text/csv", bytes))
                .with(TestLogin.as("NEEC", userId)).with(csrf()));
    }

    private ResultActions upload(String userId, String text) throws Exception {
        return upload(userId, BASE, text.getBytes(StandardCharsets.UTF_8));
    }

    private String statusOf(String studentCode, String date, int periodNo) {
        return jdbc.sql("SELECT status_code FROM t_attendances WHERE tenant_code = 'NEEC' AND student_code = ?"
                + " AND lecture_date = ? AND period_no = ?")
                .param(studentCode).param(date).param(periodNo)
                .query(String.class).optional().orElse(null);
    }

    private int periodCount() {
        return count("SELECT COUNT(*) FROM t_lecture_periods WHERE tenant_code = 'NEEC' AND lecture_code = 'L000000001'");
    }

    private int attendances() {
        return count("SELECT COUNT(*) FROM t_attendances WHERE tenant_code = 'NEEC'");
    }

    @Test
    void detailShowsLinksRightOfGrid() throws Exception {
        getAs("tch", L1).andExpect(content().string(containsString(
                "出席の一覧（全員 × 全日付・時限で入力）</a>\n"
                        + "    <a href=\"/lectures/L000000001/attendances/upload\">CSV ファイルのアップロード</a>\n"
                        + "    <a href=\"/lectures/L000000001/attendances/csv\">出席データのダウンロード</a>\n"
                        + "    <a href=\"/lectures/L000000001/attendances/upload/template\">テンプレートファイルのダウンロード</a>")));
    }

    @Test
    void templateHasHeaderAndThreeSamples() throws Exception {
        String template = getAs("tch", BASE + "/template")
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/csv; charset=UTF-8"))
                .andExpect(header().string("Content-Disposition", containsString("attendances-L000000001-template.csv")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        // 学籍番号は NEEC のルール（9 文字の固定長）の見本、実施日・時限は最初の時限、出席区分は未入力のほかを表示順に
        assertThat(template).isEqualTo("﻿" + HEADER + "\r\n"
                + "L000000001,2026-10-05,1,SAMPLE001,001\r\n"
                + "L000000001,2026-10-05,1,SAMPLE002,002\r\n"
                + "L000000001,2026-10-05,1,SAMPLE003,001\r\n");

        // 見本の行をそのままアップロードすると、履修者ではないのでエラー（1 件も保存しない）
        upload("tch", template).andExpect(status().isOk())
                .andExpect(content().string(containsString("2 行目：学籍番号「SAMPLE001」は、この講義の履修者ではありません。")))
                .andExpect(content().string(containsString("← プログラミング")));
    }

    @Test
    void uploadConfirmsThenSaves() throws Exception {
        // 全角・小文字の学籍番号、Excel の日付の形、前ゼロのない出席区分、全角の数字
        String csv = HEADER + "\r\n"
                + "Ｌ000000001,2026/10/5,1,ｓ００００００01,1\r\n"
                + "l000000001,2026-10-05,１,S00000002,2\r\n"
                + "L000000001,2026/10/06,2,s00000002,０１\r\n"
                + "L000000001,2026-10-06,2,S00000001,000\r\n";
        int before = attendances();
        upload("tch", csv).andExpect(status().isOk())
                .andExpect(content().string(containsString("次の 4 件を登録します")))
                .andExpect(content().string(containsString("<td>S00000001</td>")))
                .andExpect(content().string(containsString("002 欠席")))
                .andExpect(content().string(containsString("001 出席")))
                .andExpect(content().string(containsString("action=\"/lectures/L000000001/attendances/upload/register\"")))
                .andExpect(content().string(not(containsString("<td>ｓ"))));
        // 確認の画面では、まだ保存しない
        assertThat(attendances()).isEqualTo(before);
        assertThat(statusOf("S00000001", "2026-10-05", 1)).isEqualTo("002");

        postAs("tch", BASE + "/register", "csv", csv)
                .andExpect(redirectedUrl("/lectures/L000000001/attendances"))
                .andExpect(flash().attribute("message", "CSV ファイルから 4 件の出席を保存しました（3 件を変更）。"));
        // 上書き・作る・未入力のままは作らない
        assertThat(statusOf("S00000001", "2026-10-05", 1)).isEqualTo("001");
        assertThat(statusOf("S00000002", "2026-10-05", 1)).isEqualTo("002");
        assertThat(statusOf("S00000002", "2026-10-06", 2)).isEqualTo("001");
        assertThat(statusOf("S00000001", "2026-10-06", 2)).isNull();
    }

    // 講義コードの欄：全角は半角に・前後の空白は除いてから、大文字・小文字を区別せずに、開いている講義と比べる。
    // ほかの講義（別のテナントの講義も）と、DB だけが同じとみなす書き方（アクセント付きの文字）は、開いている講義とみなさない
    @Test
    void lectureCodeIsComparedAfterNormalizing() throws Exception {
        String ok = HEADER + "\r\n"
                + "Ｌ００００００００１,2026-10-05,1,S00000001,001\r\n"
                + " l000000001 ,2026-10-05,1,S00000002,001\r\n";
        upload("tch", ok).andExpect(status().isOk())
                .andExpect(content().string(containsString("次の 2 件を登録します")));
        postAs("tch", BASE + "/register", "csv", ok)
                .andExpect(flash().attribute("message", "CSV ファイルから 2 件の出席を保存しました（2 件を変更）。"));
        assertThat(statusOf("S00000001", "2026-10-05", 1)).isEqualTo("001");
        assertThat(statusOf("S00000002", "2026-10-05", 1)).isEqualTo("001");

        String bad = HEADER + "\r\n"
                + "L000000001,2026-10-05,1,S00000001,002\r\n"
                + "LX00000001,2026-10-05,1,S00000002,002\r\n"
                + "Ĺ000000001,2026-10-05,1,S00000002,002\r\n"
                + "L000000001X,2026-10-05,1,S00000002,002\r\n";
        int before = attendances();
        upload("tch", bad).andExpect(status().isOk())
                .andExpect(content().string(containsString("1 件も登録していません")))
                .andExpect(content().string(containsString("3 行目：講義コード「LX00000001」は、この講義（L000000001）ではありません。")))
                .andExpect(content().string(containsString("4 行目：講義コード「Ĺ000000001」は、この講義（L000000001）ではありません。")))
                .andExpect(content().string(containsString("5 行目：講義コード「L000000001X」は、この講義（L000000001）ではありません。")))
                .andExpect(content().string(not(containsString("2 行目："))));
        postAs("tch", BASE + "/register", "csv", bad).andExpect(status().isOk())
                .andExpect(content().string(containsString("3 行目：講義コード「LX00000001」は")));
        // 正しい行（2 行目）も保存しない
        assertThat(attendances()).isEqualTo(before);
        assertThat(statusOf("S00000001", "2026-10-05", 1)).isEqualTo("001");
    }

    @Test
    void statusCodeIsCaseInsensitive() throws Exception {
        jdbc.sql("""
                INSERT INTO t_attendance_statuses
                  (tenant_code, status_code, status_name, counts_as_attended, counts_as_required, display_order)
                VALUES ('NEEC', 'K01', '公欠', TRUE, TRUE, 3)
                """).update();
        postAs("tch", BASE + "/register", "csv", HEADER + "\r\nL000000001,2026-10-05,1,S00000001,ｋ01\r\n")
                .andExpect(flash().attribute("message", "CSV ファイルから 1 件の出席を保存しました（1 件を変更）。"));
        assertThat(statusOf("S00000001", "2026-10-05", 1)).isEqualTo("K01");
    }

    @Test
    void anyErrorSavesNothing() throws Exception {
        String csv = HEADER + "\r\n"
                + "L000000001,2026-10-05,1,S00000001,001\r\n"
                + "L000000001,2026-10-05,1,S00000003,001\r\n"
                + "L000000002,2026-10-07,1,S00000001,001\r\n"
                + "L000000001,2026-02-30,x,S00000001,001\r\n"
                + "L000000001,2026-10-05,1,S00000002,9\r\n"
                + "L000000001,2026/10/5,1,s00000001,002\r\n"
                + "L000000001,2026-10-06,2,S00000002,901\r\n"
                + ",2026-10-06,2,,\r\n"
                + "L000000001,2026-10-07,11,S00000002,001\r\n"
                + "L000000001,2026-10-07,0,S00000002,001\r\n";
        upload("tch", csv).andExpect(status().isOk())
                .andExpect(content().string(containsString("1 件も登録していません")))
                .andExpect(content().string(containsString("3 行目：学籍番号「S00000003」は、この講義の履修者ではありません。")))
                // 違う講義の行（講義にない実施日・時限は、エラーにせず追加する）
                .andExpect(content().string(containsString("4 行目：講義コード「L000000002」は、この講義（L000000001）ではありません。")))
                .andExpect(content().string(not(containsString("4 行目：実施日"))))
                .andExpect(content().string(containsString("5 行目：実施日「2026-02-30」は、yyyy-MM-dd か yyyy/MM/dd の形（月・日は 1 桁でもよい）で書いてください。")))
                .andExpect(content().string(containsString("5 行目：時限「x」は、1〜10 の数字で書いてください。")))
                .andExpect(content().string(containsString("6 行目：出席区分「9」は、登録されていません。")))
                .andExpect(content().string(containsString("7 行目：学籍番号「s00000001」の 2026-10-05 1 限は、2 行目と同じです。")))
                // 他のテナントの出席区分は使えない
                .andExpect(content().string(containsString("8 行目：出席区分「901」は、登録されていません。")))
                .andExpect(content().string(containsString("9 行目：講義コードを書いてください。")))
                .andExpect(content().string(containsString("9 行目：学籍番号を書いてください。")))
                .andExpect(content().string(containsString("10 行目：時限「11」は、1〜10 の数字で書いてください。")))
                .andExpect(content().string(containsString("11 行目：時限「0」は、1〜10 の数字で書いてください。")))
                .andExpect(content().string(containsString("9 行目：出席区分を書いてください。")));
        postAs("tch", BASE + "/register", "csv", csv).andExpect(status().isOk());
        assertThat(statusOf("S00000001", "2026-10-05", 1)).isEqualTo("002");
        assertThat(periodCount()).isEqualTo(2);

        // 見出しが違う、Shift_JIS も読める
        upload("tch", "学籍番号,実施日,時限,出席区分\r\nS00000001,2026-10-05,1,1\r\n")
                .andExpect(content().string(containsString("1 行目の見出しが、テンプレートファイルと違います。")));
        upload("tch", BASE, (HEADER + "\r\nL000000001,2026-10-05,1,S00000001,1\r\n").getBytes(Charset.forName("Windows-31J")))
                .andExpect(content().string(containsString("次の 1 件を登録します")));
    }

    @Test
    void onlyThoseWhoManageTheLecture() throws Exception {
        String csv = HEADER + "\r\nL000000001,2026-10-05,1,S00000001,001\r\n";
        // 担当でない教員・他のテナントの講義は 404
        getAs("tch2", BASE).andExpect(status().isNotFound());
        getAs("tch2", BASE + "/template").andExpect(status().isNotFound());
        getAs("tch2", L1 + "/attendances/csv").andExpect(status().isNotFound());
        getAs("adm", "/lectures/LX00000001/attendances/csv").andExpect(status().isNotFound());
        upload("tch2", csv).andExpect(status().isNotFound());
        postAs("tch2", BASE + "/register", "csv", csv).andExpect(status().isNotFound());
        getAs("adm", "/lectures/LX00000001/attendances/upload").andExpect(status().isNotFound());
        assertThat(statusOf("S00000001", "2026-10-05", 1)).isEqualTo("002");

        // 事務職員・管理者は、どの講義もできる。講義コードは大文字・小文字を区別しない
        getAs("stf", "/lectures/l000000001/attendances/upload").andExpect(status().isOk())
                .andExpect(content().string(containsString("出席の CSV ファイルのアップロード")))
                .andExpect(content().string(containsString("001")))
                .andExpect(content().string(not(containsString("901"))));
        postAs("adm", "/lectures/l000000001/attendances/upload/register", "csv", csv)
                .andExpect(redirectedUrl("/lectures/L000000001/attendances"));
        assertThat(statusOf("S00000001", "2026-10-05", 1)).isEqualTo("001");
    }

    @Test
    void downloadHasRegisteredRecordsInTemplateFormat() throws Exception {
        jdbc.sql("""
                INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code) VALUES
                  ('NEEC', 'L000000001', '2026-10-06', 2, 'S00000002', '001')
                """).update();
        String file = getAs("tch", L1 + "/attendances/csv")
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/csv; charset=UTF-8"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.matchesPattern(".*attendances-L000000001_\\d{8}-\\d{6}\\.csv.*")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        // テンプレートファイルと同じ見出し。登録されている出席の行だけ（未入力 000 の行も出す。行のない S00000001 の 10-06 は出さない）を、
        // 実施日・時限・学籍番号の順に
        assertThat(file).isEqualTo("﻿" + HEADER + "\r\n"
                + "L000000001,2026-10-05,1,S00000001,002\r\n"
                + "L000000001,2026-10-05,1,S00000002,000\r\n"
                + "L000000001,2026-10-06,2,S00000002,001\r\n");

        // ダウンロードしたファイルは、そのままアップロードできる（変わるものはない）
        upload("tch", file).andExpect(status().isOk())
                .andExpect(content().string(containsString("次の 3 件を登録します")));
        postAs("tch", BASE + "/register", "csv", file)
                .andExpect(flash().attribute("message", "CSV ファイルから 3 件の出席を保存しました（0 件を変更）。"));

        // 出席の行がなければ、見出しだけ
        jdbc.sql("DELETE FROM t_attendances WHERE tenant_code = 'NEEC'").update();
        assertThat(getAs("tch", L1 + "/attendances/csv").andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8)).isEqualTo("﻿" + HEADER + "\r\n");
    }

    @Test
    void attendanceAllowsUpTo5000Rows() throws Exception {
        // 画面の説明は 5000 行（講義・学生・ユーザーは 1000 行のまま）
        getAs("tch", BASE).andExpect(content().string(containsString("1 つのファイルで <span>5000</span> 行・<span>1 MB</span> まで")));
        getAs("stf", "/lectures/upload").andExpect(content().string(containsString("1 つのファイルで <span>1000</span> 行・<span>1 MB</span> まで")));

        // 2 人 × 2500 時限（250 日 × 10 限）＝ 5000 行は、確認の画面まで進む（講義にない時限は追加するので、エラーにならない）
        StringBuilder rows = new StringBuilder(HEADER + "\r\n");
        java.time.LocalDate first = java.time.LocalDate.of(2027, 1, 1);
        for (int day = 0; day < 250; day++) {
            for (int no = 1; no <= 10; no++) {
                for (String student : java.util.List.of("S00000001", "S00000002")) {
                    rows.append("L000000001,").append(first.plusDays(day)).append(',').append(no).append(',')
                            .append(student).append(",1\r\n");
                }
            }
        }
        upload("tch", rows.toString()).andExpect(status().isOk())
                .andExpect(content().string(containsString("次の 5000 件を登録します")));

        // 5001 行はエラー
        rows.append("L000000001,2026-10-05,1,S00000001,1\r\n");
        upload("tch", rows.toString()).andExpect(status().isOk())
                .andExpect(content().string(containsString("1 つのファイルで登録できるのは 5000 行までです（5001 行ありました）。")));
    }

    @Test
    void newPeriodsAreAddedWithAttendances() throws Exception {
        // 11-09 の 3・4 限は講義にない。S00000001 の分だけを書く（S00000002 の行は未入力で作る）
        String csv = HEADER + "\r\n"
                + "L000000001,2026/11/9,4,S00000001,1\r\n"
                + "L000000001,2026-11-09,3,S00000001,2\r\n"
                + "L000000001,2026-10-05,1,S00000002,001\r\n";
        upload("tch", csv).andExpect(status().isOk())
                .andExpect(content().string(containsString(
                        "講義にない次の 2 件の実施日・時限を追加します（履修者全員の出席を未入力で作成します）：2026-11-09 3 限、2026-11-09 4 限")))
                .andExpect(content().string(containsString("（新しい実施日・時限）")));
        assertThat(periodCount()).isEqualTo(2);

        postAs("tch", BASE + "/register", "csv", csv)
                .andExpect(redirectedUrl("/lectures/L000000001/attendances"))
                .andExpect(flash().attribute("message",
                        "CSV ファイルから 3 件の出席を保存しました（3 件を変更。実施日・時限を 2 件追加）。"));
        assertThat(periodCount()).isEqualTo(4);
        assertThat(statusOf("S00000001", "2026-11-09", 4)).isEqualTo("001");
        assertThat(statusOf("S00000001", "2026-11-09", 3)).isEqualTo("002");
        assertThat(statusOf("S00000002", "2026-11-09", 3)).isEqualTo("000");
        assertThat(statusOf("S00000002", "2026-11-09", 4)).isEqualTo("000");
        assertThat(statusOf("S00000002", "2026-10-05", 1)).isEqualTo("001");

        // もう一度同じファイルを登録すると、時限はもうあるので追加しない
        postAs("tch", BASE + "/register", "csv", csv)
                .andExpect(flash().attribute("message", "CSV ファイルから 3 件の出席を保存しました（0 件を変更）。"));
        assertThat(periodCount()).isEqualTo(4);
    }

    @Test
    void savesNothingWhenARowCannotBeSaved() {
        // チェックのあとで、履修者が外された・出席区分が消された場面（履修者でない学生、ほかのテナントの出席区分）
        TenantContext neec = TestLogin.tenant("NEEC");
        LocalDate newDate = LocalDate.parse("2026-10-08");
        List<LecturePeriodRepository.PeriodKey> newPeriods = List.of(new LecturePeriodRepository.PeriodKey(newDate, 3));
        AttendanceRepository.GridCell ok = new AttendanceRepository.GridCell("S00000001", LocalDate.parse("2026-10-06"), 2, "001");
        for (AttendanceRepository.GridCell bad : List.of(
                new AttendanceRepository.GridCell("S00000003", LocalDate.parse("2026-10-06"), 2, "001"),
                new AttendanceRepository.GridCell("S00000002", LocalDate.parse("2026-10-06"), 2, "901"))) {
            assertThatThrownBy(() -> attendanceRepository.saveWithPeriods(neec, "L000000001", newPeriods, List.of(ok, bad)))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        // 時限の追加も、正しい行の出席も取り消す
        assertThat(periodCount()).isEqualTo(2);
        assertThat(statusOf("S00000001", "2026-10-06", 2)).isNull();
        assertThat(attendances()).isEqualTo(2);
        // すべて保存できれば、今までどおり保存する
        assertThat(attendanceRepository.saveWithPeriods(neec, "L000000001", newPeriods, List.of(ok)))
                .isEqualTo(new AttendanceRepository.UploadResult(1, 1));
    }
}
