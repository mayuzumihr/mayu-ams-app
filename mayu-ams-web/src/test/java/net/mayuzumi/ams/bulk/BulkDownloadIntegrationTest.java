package net.mayuzumi.ams.bulk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.csvjob.CsvAdmission;
import net.mayuzumi.ams.csvjob.CsvProgress;
import net.mayuzumi.ams.csvjob.CsvRun;
import net.mayuzumi.ams.tenant.TestLogin;

/** ファイル操作の出席の一括ダウンロード（条件に合う、出席を変えられる講義の、入力してある出席の行） */
class BulkDownloadIntegrationTest extends IntegrationTestBase {

    private static final String BASE = "/bulk/attendances/download";
    private static final String HEADER = "講義コード,実施日,時限,学籍番号,出席区分";

    @Autowired
    DataSource dataSource;

    @Autowired
    BulkAttendanceRepository repository;

    // L000000001（tch の担当。属性は蒲田 K・情報処理科 D1）に 3 行、L000000002（担当なし）に 1 行。OTHER の講義にも 1 行
    @BeforeEach
    void data() {
        jdbc.sql("INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on)"
                + " VALUES ('NEEC', 'S00000001', 'L000000002', 2026, '2026-10-01')").update();
        jdbc.sql("""
                INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES
                  ('NEEC', 'L000000001', '2026-10-05', 1), ('NEEC', 'L000000001', '2026-10-12', 2),
                  ('NEEC', 'L000000002', '2026-10-06', 1), ('OTHER', 'LX00000001', '2026-10-05', 1)
                """).update();
        jdbc.sql("""
                INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code) VALUES
                  ('NEEC', 'L000000001', '2026-10-12', 2, 'S00000001', '001'),
                  ('NEEC', 'L000000001', '2026-10-05', 1, 'S00000002', '002'),
                  ('NEEC', 'L000000001', '2026-10-05', 1, 'S00000001', '001'),
                  ('NEEC', 'L000000002', '2026-10-06', 1, 'S00000001', '002'),
                  ('OTHER', 'LX00000001', '2026-10-05', 1, 'SX0000001', '901')
                """).update();
    }

    private String csv(String userId, String query) throws Exception {
        return getAs(userId, BASE + "/csv" + query).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("attendances-bulk_")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void onlyEditableLecturesInPrimaryKeyOrder() throws Exception {
        // 一般教員（レベル 5）は担当の講義だけ。並びは講義コード・実施日・時限・学籍番号
        getAs("tch", BASE + "?run=1").andExpect(status().isOk())
                .andExpect(content().string(containsString("3 行（講義 1 件）")))
                .andExpect(content().string(containsString("担当している講義（出席を変更できる講義）だけ")))
                .andExpect(content().string(containsString("data-csv-download")));
        assertThat(csv("tch", "")).isEqualTo("﻿" + HEADER + "\r\n"
                + "L000000001,2026-10-05,1,S00000001,001\r\n"
                + "L000000001,2026-10-05,1,S00000002,002\r\n"
                + "L000000001,2026-10-12,2,S00000001,001\r\n");
        // 事務職員はすべての講義（別のテナントの行は入らない）
        String all = csv("stf", "");
        assertThat(all).contains("L000000002,2026-10-06,1,S00000001,002").doesNotContain("LX00000001");
        // 条件：期間・キーワード・属性
        assertThat(csv("stf", "?from=2026-10-06&to=2026-10-12").lines().count()).isEqualTo(3);
        assertThat(csv("stf", "?q=l000000002").lines().count()).isEqualTo(2);
        assertThat(csv("stf", "?attr_03=k").lines().count()).isEqualTo(4);
    }

    @Test
    void downloadedFileCanBeUploadedAsIs() throws Exception {
        String file = csv("tch", "").substring(1);
        postAs("tch", "/bulk/attendances/upload/register", "csv", file).andExpect(status().isOk())
                .andExpect(content().string(containsString("1 件の講義の出席を登録しました。")));
    }

    @Test
    void chunksDoNotSkipOrRepeatRows() {
        // 区切りの大きさがどれでも（1 つの講義の途中で切れても、いくつかの講義が 1 つの区切りに入っても）、行が重ならず抜けない
        BulkDownloadCondition all = new BulkDownloadCondition("", Map.of(), null, null, null);
        for (int size = 1; size <= 5; size++) {
            assertThat(read(all, size)).as("区切り %d 行", size).containsExactly(
                    "L000000001/2026-10-05/1/S00000001", "L000000001/2026-10-05/1/S00000002",
                    "L000000001/2026-10-12/2/S00000001", "L000000002/2026-10-06/1/S00000001");
        }
        // 期間の条件も、講義ごとに読むときに効く
        BulkDownloadCondition period = new BulkDownloadCondition("", Map.of(), LocalDate.of(2026, 10, 6),
                LocalDate.of(2026, 10, 12), null);
        for (int size = 1; size <= 3; size++) {
            assertThat(read(period, size)).as("期間・区切り %d 行", size).containsExactly(
                    "L000000001/2026-10-12/2/S00000001", "L000000002/2026-10-06/1/S00000001");
        }
    }

    private List<String> read(BulkDownloadCondition condition, int size) {
        List<String> rows = new ArrayList<>();
        assertThat(repository.forEachAlone(TestLogin.tenant("NEEC"), "stf", BulkDownload.LECTURES, condition, CsvProgress.fixed(size),
                total -> CsvAdmission.Room.OK,
                r -> rows.add(r.lectureCode() + "/" + r.lectureDate() + "/" + r.periodNo() + "/" + r.studentCode())))
                .isEqualTo(CsvRun.DONE);
        return rows;
    }

    @Test
    void requiredAttributesAndPermissions() throws Exception {
        // 役割の「一括ダウンロードの属性レベル」で必ず選ぶ属性（テストの講義の属性は attr_no 3 学校・4 学科）。
        // 出席率リスト【講義別】の値は効かない（専用の設定。2026-12-02）
        jdbc.sql("UPDATE t_user_roles SET required_attr_level_lecture_lists = 10 WHERE tenant_code = 'NEEC' AND role_code = 'TEACHER'")
                .update();
        getAs("tch", BASE + "?run=1").andExpect(content().string(containsString("3 行（講義 1 件）")));
        jdbc.sql("UPDATE t_user_roles SET required_attr_level_bulk_download = 3 WHERE tenant_code = 'NEEC' AND role_code = 'TEACHER'")
                .update();
        getAs("tch", BASE).andExpect(content().string(containsString("<span>学校（必須）</span>")));
        getAs("tch", BASE + "?run=1").andExpect(content().string(containsString("学校を選んでください。")));
        getAs("tch", BASE + "/csv").andExpect(status().isBadRequest());
        assertThat(csv("tch", "?attr_03=K").lines().count()).isEqualTo(4);
        // 期間の日付の形
        getAs("stf", BASE + "?run=1&from=2026/10/01").andExpect(content().string(containsString("期間の日付は")));

        // 権限レベル 6 は 403
        jdbc.sql("INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level, assignable_as_instructor,"
                + " display_order) VALUES ('NEEC', 'READER', '参照', 6, TRUE, 6)").update();
        jdbc.sql("INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name)"
                + " VALUES ('NEEC', 'rd', 'READER', '参照', '六郎')").update();
        getAs("rd", BASE).andExpect(status().isForbidden());
        getAs("rd", BASE + "/csv").andExpect(status().isForbidden());
    }

    @Test
    void levelFourGetsAllLecturesIncludingViewOnly() throws Exception {
        // 権限レベル 4（担当以外の講義は見るだけ）は、見るだけの L000000002 も入る（2026-12-04。利用者の指示）。「担当の講義だけ」の説明は出さない
        jdbc.sql("INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level, assignable_as_instructor,"
                + " display_order) VALUES ('NEEC', 'VIEWER', '参照つき教員', 4, TRUE, 6)").update();
        jdbc.sql("INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name)"
                + " VALUES ('NEEC', 'v4', 'VIEWER', '参照', '四郎')").update();
        jdbc.sql("INSERT INTO t_lecture_instructors (tenant_code, lecture_code, user_id) VALUES ('NEEC', 'L000000001', 'v4')")
                .update();
        getAs("v4", BASE + "?run=1").andExpect(status().isOk())
                .andExpect(content().string(containsString("4 行（講義 2 件）")))
                .andExpect(content().string(not(containsString("担当している講義（出席を変更できる講義）だけ"))));
        String file = csv("v4", "");
        assertThat(file).isEqualTo(csv("stf", "")).contains("L000000002,").doesNotContain("LX00000001");
        // そのままアップロードすると、担当の講義だけを登録し、見るだけの講義は講義ごとのエラー（アップロードは今までどおり）
        postAs("v4", "/bulk/attendances/upload/register", "csv", file.substring(1)).andExpect(status().isOk())
                .andExpect(content().string(containsString("1 件の講義の出席を登録しました。")))
                .andExpect(content().string(containsString("講義コード「L000000002」の講義は、見つからないか、出席を変更できません。")));
    }

    @Test
    void memoryShortageIsReportedBeforeReading() {
        // 行を数えたあとにメモリーが足りなければ、1 行も読まない（ほかの処理のためなら NO_ROOM、それ以外は TOO_LARGE。大きさの上限を超えるなら OVER_FILE_LIMIT）
        BulkDownloadCondition condition = new BulkDownloadCondition("", Map.of(), null, null, null);
        List<Long> asked = new ArrayList<>();
        List<String> read = new ArrayList<>();
        assertThat(repository.forEachAlone(TestLogin.tenant("NEEC"), "stf", BulkDownload.LECTURES, condition, CsvProgress.fixed(50),
                rows -> {
                    asked.add(rows);
                    return CsvAdmission.Room.TOO_LARGE;
                }, row -> read.add(row.lectureCode()))).isEqualTo(CsvRun.TOO_LARGE);
        assertThat(repository.forEachAlone(TestLogin.tenant("NEEC"), "stf", BulkDownload.LECTURES, condition, CsvProgress.fixed(50),
                rows -> CsvAdmission.Room.BUSY, row -> read.add(row.lectureCode())))
                .isEqualTo(CsvRun.NO_ROOM);
        // 見込みが CSV 1 つの大きさの上限を超えるときも読まない（2026-12-07）
        assertThat(repository.forEachAlone(TestLogin.tenant("NEEC"), "stf", BulkDownload.LECTURES, condition, CsvProgress.fixed(50),
                rows -> CsvAdmission.Room.OVER_FILE_LIMIT, row -> read.add(row.lectureCode())))
                .isEqualTo(CsvRun.OVER_FILE_LIMIT);
        assertThat(asked).containsExactly(4L);
        assertThat(read).isEmpty();
    }

    @Test
    void sameUserCannotRunTwoAtOnce() throws Exception {
        try (Connection other = dataSource.getConnection()) {
            assertThat(lock(other, "GET_LOCK")).isEqualTo(1);
            try {
                getAs("stf", BASE + "/csv?q=L&dl=abcdef12345678").andExpect(status().isFound())
                        .andExpect(flash().attribute("csvError",
                                "前の CSV の処理（作成・ダウンロード・アップロード）が終わるまで、次の CSV は作成できません。"));
                // 件数も数えない（何度も押して DB の仕事を重ねない）。赤字は、前の処理が終わったら画面が消す
                getAs("stf", BASE + "?run=1").andExpect(status().isOk())
                        .andExpect(content().string(containsString("data-csv-busy=\"/csv/busy\" data-csv-message>前の処理（CSV の作成・ダウンロード・アップロード、件数を数える）が終わるまで、件数は数えられません。")))
                        .andExpect(content().string(org.hamcrest.Matchers.not(containsString("行（講義"))))
                        .andExpect(content().string(org.hamcrest.Matchers.not(containsString("data-csv-download"))));
            } finally {
                assertThat(lock(other, "RELEASE_LOCK")).isEqualTo(1);
            }
        }
        getAs("stf", BASE + "?run=1").andExpect(content().string(containsString("行（講義")));
        String file = getAs("stf", BASE + "/csv?dl=abcdef12345678").andExpect(status().isOk())
                .andExpect(header().stringValues("Set-Cookie", org.hamcrest.Matchers.hasItem(
                        org.hamcrest.Matchers.startsWith("ams_download=abcdef12345678;"))))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(file).startsWith("﻿" + HEADER);
    }

    @Test
    void attributesAndPeriodCanBeRemembered() throws Exception {
        // チェックを入れて「件数を数える」を押すと、ファイル操作の cookie（パス /bulk）に覚える
        MockHttpServletResponse counted = mvc.perform(get(BASE + "?run=1&attr_03=k&from=2026-10-01&to=2026-10-31"
                + "&remember_attrs=1&remember_period=1").with(TestLogin.as("NEEC", "stf"))).andReturn().getResponse();
        Cookie cookie = counted.getCookie("ams_cond_NEEC_bulk");
        assertThat(cookie).isNotNull();
        assertThat(cookie.getPath()).isEqualTo("/bulk");
        // メニューから開くと、覚えた属性（登録されている形）・期間とチェックを欄に入れる（件数は出さない）
        String page = mvc.perform(get(BASE).with(TestLogin.as("NEEC", "stf")).cookie(cookie)).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(page).contains("<option value=\"K\" selected=\"selected\">")
                .contains("name=\"from\" value=\"2026-10-01\"")
                .contains("name=\"remember_attrs\" value=\"1\" checked=\"checked\"")
                .doesNotContain("行（講義");
        // CSV のリンクには、記憶のチェックを付けない
        String run = mvc.perform(get(BASE + "?run=1&attr_03=K&remember_attrs=1").with(TestLogin.as("NEEC", "stf"))
                .cookie(cookie)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(run).contains("/bulk/attendances/download/csv?attr_03=K\"");
        // 「条件をクリア」で、覚えた条件を消す
        MockHttpServletResponse cleared = mvc.perform(get(BASE + "?clear=1").with(TestLogin.as("NEEC", "stf")).cookie(cookie))
                .andReturn().getResponse();
        assertThat(cleared.getCookie("ams_cond_NEEC_bulk").getMaxAge()).isZero();
        assertThat(cleared.getContentAsString(StandardCharsets.UTF_8)).doesNotContain("checked=\"checked\"");
    }

    // アプリと同じ名前のロック（stf）を、テストの接続で取る・外す（GET_LOCK は待たない）
    private static int lock(Connection connection, String function) throws Exception {
        String args = "GET_LOCK".equals(function) ? ", 0" : "";
        try (PreparedStatement statement = connection.prepareStatement("SELECT " + function
                + "(CONCAT('ams-rate-csv-', MD5(CONCAT('NEEC', '/', LOWER(?))))" + args + ")")) {
            statement.setString(1, "stf");
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }
}
