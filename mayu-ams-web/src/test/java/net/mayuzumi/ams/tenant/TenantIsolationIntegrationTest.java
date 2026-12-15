package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockHttpServletResponse;

import net.mayuzumi.ams.IntegrationTestBase;

/**
 * テナント分離：NEEC とまったく同じコードを持つテナント TWIN（integration-twin-data.sql）を入れても、
 * - NEEC の画面・CSV が 1 文字も変わらない（件数・出席率・名前に TWIN の行が混ざらない）
 * - TWIN の画面に NEEC の名前が出ない
 * - 片方のテナントで書き込んでも、もう片方の行は 1 行も変わらない
 * ことを確かめる。コードが同じなので、SQL の JOIN やサブクエリーにテナントの条件がなければ、ここで見つかる。
 */
class TenantIsolationIntegrationTest extends IntegrationTestBase {

    private static final String NEEC = "NEEC";
    private static final String TWIN = "TWIN";

    private static final List<String> USERS = List.of("adm", "stf", "mgr", "tch", "tch2");

    private static final String L1 = "/lectures/L000000001";

    // ログインしたあとの画面（GET）。リストの CSV と、絞り込み・検索の条件付きのものも入れる
    private static final List<String> PAGES = List.of(
            "/",
            "/lectures", "/lectures?q=L0", "/lectures?attr_03=K", "/lectures?attr_03=K&attr_04=D1", "/lectures?size=100",
            "/lectures/new", "/lectures/upload", "/lectures/upload/template", "/lectures/upload/data", "/lectures/upload/data?attr_03=K", L1, L1 + "?iq=t", "/lectures/L000000002",
            L1 + "/attendances", L1 + "/attendances/months/2026-10", L1 + "/attendances/upload", L1 + "/attendances/upload/template", L1 + "/attendances/csv", L1 + "/periods/2026-10-05/1", L1 + "/periods/2026-10-06/2",
            "/students", "/students?q=S0", "/students?attr_01=K", "/students?year=2026&attr_01=K&attr_02=D1", "/students?size=300",
            "/students/new", "/students/upload", "/students/upload/template", "/students/upload/data", "/students/S00000001", "/students/S00000002", "/students/S00000003",
            "/students/S00000001/attendances", "/students/S00000001/attendances?from=2026-10-01", "/lectures/L000000001/attendances?from=2026-10-01", "/students/S00000001/attendances/months/2026-10",
            "/students/S00000001/attendances/upload", "/students/S00000001/attendances/upload/template", "/students/S00000001/attendances/csv",
            "/users", "/users?q=t", "/users?size=1000", "/users/new", "/users/upload", "/users/upload/template", "/users/upload/data", "/users/tch", "/users/adm",
            "/settings/attributes", "/settings/attributes/tree", "/settings/attendance-statuses", "/settings/roles",
            "/lists", "/bulk", "/bulk/attendances/upload", "/bulk/attendances/upload/template", "/bulk/attendances/download", "/bulk/attendances/download?run=1", "/bulk/attendances/download/csv",
            "/bulk/attendances/download/students", "/bulk/attendances/download/students?run=1", "/bulk/attendances/download/students/csv",
            "/lists/students-summary?run=1", "/lists/student-lectures?run=1", "/lists/lectures-summary?run=1",
            "/lists/lecture-students?run=1", "/lists/student-lectures?run=1&size=1000",
            "/lists/students-summary?run=1&attr_01=K&from=2026-10-01&to=2026-10-31",
            "/lists/lectures-summary?run=1&attr_03=K&attr_04=D1",
            "/lists/students-summary/csv", "/lists/student-lectures/csv", "/lists/lectures-summary/csv", "/lists/lecture-students/csv");

    // NEEC にだけある名前（TWIN の画面に出たら漏れている）。
    // 「情報処理科」は属性の木の画面の説明文（例：八王子 → ＩＴカレッジ → 情報処理科）にあるので入れない
    private static final List<String> NEEC_NAMES = List.of(
            "日本工学院", "プログラミング", "数学", "山田", "佐藤", "鈴木", "蒲田", "北海道", "機械科");

    @Autowired
    private DataSource dataSource;

    // NEEC にも、TWIN と同じ実施日・時限・出席と学生の属性を少し違う形で入れておく
    @BeforeEach
    void neecData() {
        jdbc.sql("""
                INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02) VALUES
                  ('NEEC', 'S00000001', 2026, 'K', 'D1'),
                  ('NEEC', 'S00000002', 2026, 'K', 'D1'),
                  ('NEEC', 'S00000003', 2026, 'K', 'D1')
                ON DUPLICATE KEY UPDATE attr_01 = VALUES(attr_01), attr_02 = VALUES(attr_02)
                """).update();
        jdbc.sql("""
                INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES
                  ('NEEC', 'L000000001', '2026-10-05', 1),
                  ('NEEC', 'L000000001', '2026-10-06', 2)
                """).update();
        jdbc.sql("""
                INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code, recorded_at) VALUES
                  ('NEEC', 'L000000001', '2026-10-05', 1, 'S00000001', '001', '2026-10-05 10:00:00'),
                  ('NEEC', 'L000000001', '2026-10-05', 1, 'S00000002', '001', '2026-10-05 10:00:00'),
                  ('NEEC', 'L000000001', '2026-10-06', 2, 'S00000001', '001', '2026-10-06 10:00:00')
                """).update();
    }

    private void loadTwin() {
        new ResourceDatabasePopulator(new ClassPathResource("integration-twin-data.sql")).execute(dataSource);
    }

    /** そのテナントのユーザーとして GET し、「状態コード + 本文」を返す（CSRF のトークンと最終アクセス日時は毎回変わるので消す） */
    private String page(String tenant, String userId, String url) throws Exception {
        // 最終アクセス日時は、それまでにどのユーザーで開いたかで変わるので、毎回空にしてそろえる
        jdbc.sql("UPDATE t_users SET last_accessed_at = NULL").update();
        MockHttpServletResponse response = mvc.perform(get(url).with(TestLogin.as(tenant, userId))).andReturn().getResponse();
        assertThat(response.getStatus()).as("%s %s %s", tenant, userId, url).isLessThan(500);
        String body = response.getContentAsString(StandardCharsets.UTF_8)
                .replaceAll("name=\"_csrf\" value=\"[^\"]*\"", "name=\"_csrf\"")
                .replaceAll("content=\"[A-Za-z0-9_-]{30,}\"", "content=\"\"")
                .replaceAll("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}", "(日時)");
        return response.getStatus() + "\n" + body;
    }

    private MockHttpServletResponse send(String tenant, String userId, String url, String... params) throws Exception {
        var request = post(url).with(TestLogin.as(tenant, userId)).with(csrf());
        for (int i = 0; i < params.length; i += 2) {
            request = request.param(params[i], params[i + 1]);
        }
        MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as("%s %s POST %s", tenant, userId, url).isLessThan(500);
        return response;
    }

    /**
     * そのテナントのテンプレートファイル（{base}/upload/template）の見出しの行に、values の 1 行を足した CSV。
     * 列が足りない分は空にする（見出しはテナントの属性・ID サービスで変わる）
     */
    private String csv(String tenant, String userId, String base, String... values) throws Exception {
        String template = mvc.perform(get(base + "/upload/template").with(TestLogin.as(tenant, userId)))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String header = template.substring(1, template.indexOf("\r\n"));
        List<String> row = new ArrayList<>(List.of(values));
        while (row.size() < header.split(",", -1).length) {
            row.add("");
        }
        return header + "\r\n" + String.join(",", row) + "\r\n";
    }

    /** そのテナントの、tenant_code のあるすべての表の全行（並びをそろえた文字列） */
    private String rows(String tenant) {
        List<String> tables = jdbc.sql("""
                SELECT table_name FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND column_name = 'tenant_code'
                 ORDER BY table_name
                """).query(String.class).list();
        assertThat(tables).hasSizeGreaterThan(15);
        StringBuilder out = new StringBuilder();
        for (String table : tables) {
            List<Map<String, Object>> list = jdbc.sql("SELECT * FROM " + table + " WHERE tenant_code = ?")
                    .param(tenant).query().listOfRows();
            out.append(table).append('\n').append(list.stream().map(Object::toString).sorted()
                    .collect(Collectors.joining("\n"))).append('\n');
        }
        return out.toString();
    }

    @Test
    void neecPagesDoNotChangeWhenTwinExists() throws Exception {
        List<String> before = new ArrayList<>();
        for (String user : USERS) {
            for (String url : PAGES) {
                before.add(page(NEEC, user, url));
            }
        }
        loadTwin();
        int i = 0;
        for (String user : USERS) {
            for (String url : PAGES) {
                assertThat(page(NEEC, user, url)).as("NEEC %s %s", user, url).isEqualTo(before.get(i++));
            }
        }
    }

    @Test
    void twinPagesShowOnlyTwinData() throws Exception {
        loadTwin();
        for (String user : USERS) {
            for (String url : PAGES) {
                String body = page(TWIN, user, url);
                for (String name : NEEC_NAMES) {
                    assertThat(body).as("TWIN %s %s に NEEC の「%s」", user, url, name).doesNotContain(name);
                }
            }
        }
        // TWIN の件数は NEEC と違う（講義 2、L000000001 の履修者 3 名）
        assertThat(page(TWIN, "adm", "/lectures")).contains("2 件").contains("ツイン講義甲").contains("ツイン講義乙");
        assertThat(page(TWIN, "adm", L1)).contains("ツイン 学生丙").contains("ツイン本校");
        // TWIN の一般教員は、TWIN で担当の講義（L000000002 も）を見られる。NEEC の担当は関係しない
        assertThat(page(TWIN, "tch", "/lectures/L000000002")).startsWith("200");
        assertThat(page(NEEC, "tch", "/lectures/L000000002")).startsWith("404");
    }

    @Test
    void otherTenantCodesAreNotFound() throws Exception {
        loadTwin();
        // OTHER にだけあるコードは、TWIN からも 404
        assertThat(page(TWIN, "adm", "/lectures/LX00000001")).startsWith("404");
        assertThat(page(TWIN, "adm", "/students/SX0000001")).startsWith("404");
        assertThat(page(TWIN, "adm", "/users/oadm")).startsWith("404");
        assertThat(page(TWIN, "adm", "/lectures/LX00000001/attendances")).startsWith("404");
    }

    @Test
    void twinWritesDoNotChangeNeec() throws Exception {
        loadTwin();
        writesDoNotChangeOther(TWIN, NEEC);
    }

    @Test
    void neecWritesDoNotChangeTwin() throws Exception {
        loadTwin();
        writesDoNotChangeOther(NEEC, TWIN);
    }

    // actor のテナントで、同じコードの行を書き換える操作を一通りする。other の行は変わらず、actor の行は変わること
    private void writesDoNotChangeOther(String actor, String other) throws Exception {
        String otherBefore = rows(other);
        String actorBefore = rows(actor);

        // 講義・履修者・講義担当・実施日・時限・出席
        send(actor, "adm", L1, "lectureName", "書き換えた講義", "note", "書き換えた備考", "fiscalYear", "2026",
                "attr_03", "K", "attr_04", "D1");
        send(actor, "stf", L1 + "/students", "studentCodes", "S00000003");
        send(actor, "stf", L1 + "/students/selected/delete", "studentCodes", "S00000002");
        send(actor, "adm", L1 + "/instructors", "userIds", "mgr");
        send(actor, "adm", L1 + "/instructors/selected/delete", "userIds", "tch");
        send(actor, "mgr", L1 + "/periods", "lectureDate", "2026-10-09", "periodNo", "1");
        send(actor, "mgr", L1 + "/periods", "lectureDate", "2026-10-10", "periodNo", "5", "periodCount", "3");
        send(actor, "mgr", L1 + "/periods/2026-10-05/1", "status_S00000001", "002", "status_S00000003", "001");
        send(actor, "mgr", L1 + "/attendances", "a_2026-10-06_2_S00000001", "002", "a_2026-10-09_1_S00000003", "001");
        // 学生の出席の一覧（講義が縦。2026-12-08）
        send(actor, "mgr", "/students/S00000001/attendances", "a_2026-10-05_1_L000000001", "001");
        // 学生の詳細からの出席の CSV ファイルのアップロード（2026-12-08。この学生の行だけ、時限は追加しない）
        assertThat(send(actor, "mgr", "/students/S00000001/attendances/upload/register", "csv",
                "講義コード,実施日,時限,学籍番号,出席区分\r\nL000000001,2026-10-06,2,S00000001,001\r\n")
                .getContentAsString(StandardCharsets.UTF_8)).contains("1 件の講義の出席を登録しました。");
        assertThat(send(actor, "mgr", L1 + "/attendances/upload/register", "csv",
                "講義コード,実施日,時限,学籍番号,出席区分\r\nL000000001,2026-10-05,1,S00000003,2\r\n"
                        + "l000000001,2026/10/6,2,s00000001,1\r\nL000000001,2026-10-11,3,S00000001,1\r\n").getRedirectedUrl())
                .isEqualTo(L1 + "/attendances");
        send(actor, "mgr", L1 + "/periods/2026-10-06/2/edit", "newDate", "2026-10-06", "newPeriodNo", "4");
        send(actor, "mgr", L1 + "/periods/selected/delete", "periods", "2026-10-09:1", "periods", "2026-10-10:6");
        // 時限のコピー（時限ごとの画面。出席の一覧のコピーは画面の選択を変えるだけで、書き込まない）
        send(actor, "mgr", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "2");
        send(actor, "mgr", L1 + "/periods/2026-10-05/1/copy", "targets", "2");
        // 時限の画面の 1 件の削除（2026-12-10 に足した）
        send(actor, "mgr", L1 + "/periods", "lectureDate", "2026-10-12", "periodNo", "1");
        send(actor, "mgr", L1 + "/periods/2026-10-12/1/delete");
        // ファイル操作の出席の一括アップロード（講義ごとに登録する）
        send(actor, "mgr", "/bulk/attendances/upload/register", "csv",
                "講義コード,実施日,時限,学籍番号,出席区分\r\nL000000001,2026-10-08,3,S00000001,001\r\n");
        send(actor, "stf", "/lectures", "lectureCode", "L000000009", "lectureName", "新しい講義", "fiscalYear", "2026");
        send(actor, "stf", "/lectures/L000000009/delete");
        assertThat(send(actor, "stf", "/lectures/upload/register", "csv",
                csv(actor, "stf", "/lectures", "L000000008", "CSV の講義", "備考", "2026", "K", "D1")).getRedirectedUrl())
                .isEqualTo("/lectures");

        // 学生
        send(actor, "stf", "/students/S00000002", "familyName", "書き換え", "givenName", "学生",
                "familyNameKana", "かきかえ", "note", "書き換えた備考");
        send(actor, "stf", "/students/S00000002/years", "fiscalYear", "2027", "attr_01", "H", "attr_02", "D2");
        send(actor, "stf", "/students/S00000002/years/2026/delete");
        send(actor, "stf", "/students", "studentCode", "S00000009", "familyName", "新", "givenName", "学生",
                "fiscalYear", "2026");
        send(actor, "stf", "/students/S00000009/delete");
        assertThat(send(actor, "stf", "/students/upload/register", "csv",
                csv(actor, "stf", "/students", "S00000008", "CSV", "学生", "しーえすぶい", "", "備考", "2026", "K", "D1")).getRedirectedUrl())
                .isEqualTo("/students");

        // ユーザー
        send(actor, "adm", "/users/tch2", "role", "MANAGER", "familyName", "書き換え", "givenName", "教員",
                "familyNameKana", "かきかえ");
        send(actor, "adm", "/users/tch2/identities", "idpCode", "GOOGLE", "value", "tch2@example.jp");
        send(actor, "adm", "/users/adm/identities/selected/delete", "idpCodes", "GOOGLE");
        send(actor, "adm", "/users", "userId", "new.user", "role", "TEACHER", "familyName", "新", "givenName", "人",
                "idp_GOOGLE", "new.user@example.jp");
        send(actor, "adm", "/users/new.user/delete");
        assertThat(send(actor, "adm", "/users/upload/register", "csv",
                csv(actor, "adm", "/users", "csv.user", "TEACHER", "新", "人", "しん", "", "", "csv.user@example.jp"))
                .getRedirectedUrl()).isEqualTo("/users");

        // 設定（属性・木・出席区分・立場）
        send(actor, "adm", "/settings/attributes/definitions/STUDENT/2", "attrName", "書き換え", "displayOrder", "5",
                "valueSetNo", "4");
        send(actor, "adm", "/settings/attributes/values/D3", "valueName", "書き換え", "displayOrder", "7");
        send(actor, "adm", "/settings/attributes/tree/K-D1", "displayOrder", "8");
        send(actor, "adm", "/settings/attributes/tree", "parentNodeCode", "K", "valueCode", "D3", "displayOrder", "2");
        send(actor, "adm", "/settings/attributes/tree/selected/delete", "nodeCodes", "H-D2");
        send(actor, "adm", "/settings/attendance-statuses/002", "statusName", "書き換え", "countsAsRequired", "true",
                "displayColor", "#fbd9d9", "displayOrder", "5");
        send(actor, "adm", "/settings/roles/MANAGER", "roleName", "書き換え", "permissionLevel", "3",
                "managesInstructors", "true", "assignableAsInstructor", "true", "requiredAttrLevelStudentLists", "1", "displayOrder", "3");
        // 設定の追加（同じコードがもう片方のテナントにあっても、自分のテナントにだけ作る。2026-12-10 に足した）
        send(actor, "adm", "/settings/attributes/definitions", "targetType", "LECTURE", "attrNo", "5", "attrName", "追加",
                "displayOrder", "9", "valueSetNo", "4");
        send(actor, "adm", "/settings/attributes/values", "valueCode", "D9", "valueSetNo", "4", "valueName", "追加",
                "displayOrder", "9");
        send(actor, "adm", "/settings/attendance-statuses", "statusCode", "009", "statusName", "追加", "displayOrder", "9");
        send(actor, "adm", "/settings/roles", "roleCode", "NEWROLE", "roleName", "追加", "permissionLevel", "5",
                "assignableAsInstructor", "true", "displayOrder", "9");
        // 設定の一覧のまとめての削除（使っているものは削除しないが、SQL は実行する）
        send(actor, "adm", "/settings/attributes/definitions/selected/delete", "definitions", "STUDENT:6",
                "definitions", "LECTURE:3");
        send(actor, "adm", "/settings/attributes/values/selected/delete", "valueCodes", "D3", "valueCodes", "D1");
        send(actor, "adm", "/settings/attendance-statuses/selected/delete", "statusCodes", "003");
        send(actor, "adm", "/settings/roles/selected/delete", "roleCodes", "MANAGER");

        assertThat(rows(other)).as("%s の書き込みで %s の行が変わった", actor, other).isEqualTo(otherBefore);
        assertThat(rows(actor)).as("%s の書き込みが効いていない", actor).isNotEqualTo(actorBefore);
    }
}
