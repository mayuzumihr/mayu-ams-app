package net.mayuzumi.ams.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/**
 * 画面の制限のすり抜け：画面（GUI）だけで止めていることを、サーバーも同じく止めているかを確かめる。
 *
 * <p>ブラウザーの開発者ツールを使えば、隠したボタンの URL に送る・押せない部品（disabled）を押せるようにする・
 * 入力欄の maxlength・min・max・required を外す・hidden の値を書き換える・スクリプトを止める、のどれもできる。
 * 画面の制限は使いやすさのためのもので、業務の決まりとセキュリティを守るのはサーバーだけ。
 * ここでは、画面の制限を 1 つずつ外した送信をサーバーに直接送り、次の 2 つを確かめる。
 * <ul>
 * <li>サーバーが断る（403・404・400、または理由のメッセージ）。500 にならない</li>
 * <li>DB のどの表も、1 行も変わらない（送る前と後で、すべての表の行の数と全列の CRC32 が同じ。{@code IntegrationTestBase#dbFingerprint}）</li>
 * </ul>
 *
 * <p>節は次の 6 つ。画面を足したり、画面で止める制限を足したりしたら、ここにも足す（テナント分離のテストと同じ扱い）。
 * <ol>
 * <li>権限で隠している操作：すべての書き込みの URL を、権限のない人・見るだけの人・CSRF のトークンなしで送る
 * （トークンなしは、ログインしていればトップ画面の「画面が古くなっていた」に戻す。何も処理しない）</li>
 * <li>押せない・選べない値と、チェックボックスを出さない行（disabled の選択肢、削除できない行）</li>
 * <li>入力欄の制約（maxlength・min・max・required）を超えた値</li>
 * <li>hidden の値・画面が作る値（2 段の登録、CSV の確認、出席のマス、月・コピー先の値）</li>
 * <li>スクリプトの制限（ファイルの大きさ、コマ数の上限、排他のチェック、外せないチェック）</li>
 * <li>読み取りの制限（役割が必ず選ばせる属性、見せないダウンロードのリンク・画面）。これだけは DB の指紋ではなく応答で確かめる</li>
 * </ol>
 */
class ScreenBypassIntegrationTest extends IntegrationTestBase {

    private static final String L1 = "/lectures/L000000001";
    private static final String L2 = "/lectures/L000000002";
    private static final String S1 = "/students/S00000001";
    private static final String S3 = "/students/S00000003";

    /**
     * テストのデータに足すもの：権限レベル 4（担当以外の講義を見るだけ）の v4、権限レベル 6（担当の講義を見るだけ）で L1 の担当の v6、
     * L1・L2 の時限と出席、L2 の履修者 S00000003（tch が担当していない講義の履修者）。
     */
    @BeforeEach
    void addData() {
        jdbc.sql("""
                INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level, manages_instructors,
                                          assignable_as_instructor, display_order) VALUES
                  ('NEEC', 'REF4', '参照4', 4, FALSE, TRUE, 5),
                  ('NEEC', 'REF6', '参照6', 6, FALSE, TRUE, 6)
                """).update();
        jdbc.sql("""
                INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name) VALUES
                  ('NEEC', 'v4', 'REF4', '参照', '四郎'),
                  ('NEEC', 'v6', 'REF6', '参照', '六郎')
                """).update();
        jdbc.sql("INSERT INTO t_lecture_instructors (tenant_code, lecture_code, user_id) VALUES ('NEEC', 'L000000001', 'v6')")
                .update();
        jdbc.sql("INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year) VALUES ('NEEC', 'S00000003', 2026)")
                .update();
        jdbc.sql("""
                INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on) VALUES
                  ('NEEC', 'S00000003', 'L000000002', 2026, '2026-10-01')
                """).update();
        jdbc.sql("""
                INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES
                  ('NEEC', 'L000000001', '2026-10-05', 1), ('NEEC', 'L000000001', '2026-10-05', 2),
                  ('NEEC', 'L000000002', '2026-10-05', 1), ('NEEC', 'L000000002', '2026-10-05', 2)
                """).update();
        jdbc.sql("""
                INSERT INTO t_attendances
                  (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code, recorded_at) VALUES
                  ('NEEC', 'L000000001', '2026-10-05', 1, 'S00000001', '001', '2026-10-05 10:00:00'),
                  ('NEEC', 'L000000002', '2026-10-05', 1, 'S00000003', '001', '2026-10-05 10:00:00')
                """).update();
    }

    // ---------------------------------------------------------------------------------------------
    // 1. 権限で隠している操作
    // ---------------------------------------------------------------------------------------------

    /** 書き込みの URL と、そのまま通れば書き込みになる値（管理者なら成功する値）。 */
    private record Write(String url, String[] params, boolean file) {
    }

    private static Write w(String url, String... params) {
        return new Write(url, params, false);
    }

    private static Write file(String url) {
        return new Write(url, new String[0], true);
    }

    // 講義 1 つの、出席などを変える書き込み（担当の講義を変えられる人だけ）
    private List<Write> lectureEdits(String lecture, String csv) {
        return List.of(
                w(lecture + "/attendances", "a_2026-10-05_1_S00000001", "002", "a_2026-10-05_1_S00000003", "002"),
                file(lecture + "/attendances/upload"),
                w(lecture + "/attendances/upload/register", "csv", csv),
                w(lecture + "/students", "studentCodes", "S00000002"),
                w(lecture + "/students/selected/delete", "studentCodes", "S00000001", "studentCodes", "S00000003"),
                w(lecture + "/periods", "lectureDate", "2026-10-20", "periodNo", "3", "periodCount", "1"),
                w(lecture + "/periods/2026-10-05/1", "status_S00000001", "002", "status_S00000003", "002"),
                w(lecture + "/periods/2026-10-05/1/copy", "status_S00000001", "002", "status_S00000003", "002", "targets", "2"),
                w(lecture + "/periods/2026-10-05/1/edit", "newDate", "2026-10-06", "newPeriodNo", "3"),
                w(lecture + "/periods/2026-10-05/2/delete"),
                w(lecture + "/periods/selected/delete", "periods", "2026-10-05:2", "pm", "2026-10"));
    }

    // 講義担当の追加・削除（「講義担当者を操作できる」の人だけ）
    private static List<Write> instructorEdits(String lecture) {
        return List.of(
                w(lecture + "/instructors", "userIds", "tch2"),
                w(lecture + "/instructors/selected/delete", "userIds", "tch"));
    }

    // 講義・学生のデータの登録・変更・削除（権限レベル 1・2）
    private List<Write> dataEdits() {
        return List.of(
                w("/lectures/new", "lectureCode", "NEW0001", "lectureName", "新講義"),
                w("/lectures/new/back", "lectureCode", "NEW0001", "lectureName", "新講義"),
                w("/lectures", "lectureCode", "NEW0001", "lectureName", "新講義", "fiscalYear", "2026"),
                file("/lectures/upload"),
                w("/lectures/upload/register", "csv", template("/lectures/upload/template")),
                w(L1, "lectureName", "書き換え", "fiscalYear", "2026"),
                w(L2 + "/delete"),
                w("/students/new", "studentCode", "S00000009", "familyName", "新", "givenName", "学生"),
                w("/students/new/back", "studentCode", "S00000009", "familyName", "新", "givenName", "学生"),
                w("/students", "studentCode", "S00000009", "familyName", "新", "givenName", "学生", "fiscalYear", "2026"),
                file("/students/upload"),
                w("/students/upload/register", "csv", template("/students/upload/template")),
                w(S1, "familyName", "書き換え", "givenName", "太郎"),
                w("/students/S00000003/delete"),
                w(S1 + "/years", "fiscalYear", "2027"),
                w("/students/S00000003/years/2026/delete"));
    }

    // ユーザーの管理と設定（権限レベル 1）
    private List<Write> adminEdits() {
        return List.of(
                w("/users/new", "userId", "newuser", "role", "TEACHER", "familyName", "新", "givenName", "教員"),
                w("/users/new/back", "userId", "newuser", "role", "TEACHER", "familyName", "新", "givenName", "教員"),
                w("/users", "userId", "newuser", "role", "TEACHER", "familyName", "新", "givenName", "教員"),
                file("/users/upload"),
                w("/users/upload/register", "csv", template("/users/upload/template")),
                w("/users/tch", "role", "ADMIN", "familyName", "教員", "givenName", "一郎"),
                w("/users/tch2/delete"),
                w("/users/tch/identities", "idpCode", "GOOGLE", "value", "tch@example.com"),
                w("/users/tch/identities/selected/delete", "idpCodes", "GOOGLE"),
                w("/settings/attributes/definitions", "targetType", "LECTURE", "attrNo", "5", "attrName", "学年",
                        "displayOrder", "3", "valueSetNo", "4"),
                w("/settings/attributes/definitions/LECTURE/3", "attrName", "書き換え", "displayOrder", "1", "valueSetNo", "3"),
                w("/settings/attributes/definitions/selected/delete", "definitions", "LECTURE:4"),
                w("/settings/attributes/values", "valueCode", "D9", "valueSetNo", "4", "valueName", "新学科", "displayOrder", "9"),
                w("/settings/attributes/values/D3", "valueName", "書き換え", "displayOrder", "3"),
                w("/settings/attributes/values/selected/delete", "valueCodes", "D3"),
                w("/settings/attributes/tree", "parentNodeCode", "K", "valueCode", "D3", "displayOrder", "2"),
                w("/settings/attributes/tree/K-D1", "displayOrder", "9"),
                w("/settings/attributes/tree/selected/delete", "nodeCodes", "H-D2"),
                w("/settings/roles", "roleCode", "NEWROLE", "roleName", "新役割", "permissionLevel", "1", "displayOrder", "9"),
                w("/settings/roles/TEACHER", "roleName", "一般教員", "permissionLevel", "1", "assignableAsInstructor", "true",
                        "displayOrder", "4"),
                w("/settings/roles/selected/delete", "roleCodes", "REF4"),
                w("/settings/attendance-statuses", "statusCode", "009", "statusName", "新区分", "displayOrder", "9"),
                w("/settings/attendance-statuses/001", "statusName", "書き換え", "displayOrder", "1"),
                w("/settings/attendance-statuses/selected/delete", "statusCodes", "002"));
    }

    // 学生の出席（学生の詳細から。学生の講義ごとに変えられるかを確かめる）
    private List<Write> studentAttendanceEdits(String student, String lectureCode) {
        String cell = "a_2026-10-05_1_" + lectureCode;
        String csv = "講義コード,実施日,時限,学籍番号,出席区分\r\n" + lectureCode + ",2026-10-05,1,"
                + student.substring(student.lastIndexOf('/') + 1) + ",002\r\n";
        return List.of(
                w(student + "/attendances", cell, "002"),
                file(student + "/attendances/upload"),
                w(student + "/attendances/upload/register", "csv", csv));
    }

    // 出席の一括アップロード（権限レベル 1〜5）
    private List<Write> bulkUploads() {
        String csv = "講義コード,実施日,時限,学籍番号,出席区分\r\nL000000001,2026-10-05,1,S00000001,002\r\n";
        return List.of(
                file("/bulk/attendances/upload"),
                w("/bulk/attendances/upload/register", "csv", csv));
    }

    /**
     * 権限で隠している操作：一般教員（権限レベル 5、L1 の担当）は、設定・ユーザー・講義と学生のデータの変更・講義担当の操作を 403、
     * 担当していない講義 L2 とその履修者 S00000003 への書き込みを 404（あることも知らせない）。DB は変わらない。
     */
    @Test
    void levelFiveCannotSendHiddenOperations() throws Exception {
        Map<String, String> before = dbFingerprint();
        expectAll("tch", adminEdits(), 403);
        expectAll("tch", dataEdits(), 403);
        expectAll("tch", instructorEdits(L1), 403);
        expectAll("tch", lectureEdits(L2, attendanceCsv("L000000002", "S00000003")), 404);
        expectAll("tch", studentAttendanceEdits(S3, "L000000002"), 404);
        assertThat(dbFingerprint()).isEqualTo(before);
    }

    /**
     * 見るだけの講義：権限レベル 4 の v4 は担当以外の講義を見られるが変えられないので 403。権限レベル 6 の v6 は担当の講義 L1 も 403、
     * 出席の一括アップロードも 403。学生の詳細からの出席の保存・CSV も、変えられない講義なら 403。DB は変わらない。
     */
    @Test
    void viewOnlyUsersCannotSendEdits() throws Exception {
        Map<String, String> before = dbFingerprint();
        expectAll("v4", lectureEdits(L1, attendanceCsv("L000000001", "S00000001")), 403);
        expectAll("v4", lectureEdits(L2, attendanceCsv("L000000002", "S00000003")), 403);
        expectAll("v4", instructorEdits(L1), 403);
        // 学生の詳細からの出席：マスの保存は 403。CSV は、確認の画面と登録の結果で、変えられない講義の行をエラーにする（書き込まない）
        expect("v4", studentAttendanceEdits(S1, "L000000001").get(0), 403);
        for (Write write : studentAttendanceEdits(S1, "L000000001").subList(1, 3)) {
            refused("v4", write);
        }
        expectAll("v4", dataEdits(), 403);
        expectAll("v4", adminEdits(), 403);
        expectAll("v6", lectureEdits(L1, attendanceCsv("L000000001", "S00000001")), 403);
        expectAll("v6", instructorEdits(L1), 403);
        expectAll("v6", studentAttendanceEdits(S1, "L000000001"), 403);
        expectAll("v6", bulkUploads(), 403);
        expectAll("v6", dataEdits(), 403);
        assertThat(dbFingerprint()).isEqualTo(before);
    }

    /**
     * 事務職員（権限レベル 2）は、ユーザーの管理と設定だけ 403。管理職教員（レベル 3）は、講義・学生のデータの変更も 403。DB は変わらない。
     */
    @Test
    void middleLevelsCannotSendUpperOperations() throws Exception {
        Map<String, String> before = dbFingerprint();
        expectAll("stf", adminEdits(), 403);
        expectAll("mgr", adminEdits(), 403);
        expectAll("mgr", dataEdits(), 403);
        // 役割の追加・変更は、属性レベルの数字が正しくなくても、権限のない人には 403
        for (String userId : List.of("stf", "mgr", "tch")) {
            expect(userId, w("/settings/roles", "roleCode", "NEWROLE", "roleName", "x", "permissionLevel", "5",
                    "displayOrder", "9", "requiredAttrLevelStudentLists", "abc"), 403);
            expect(userId, w("/settings/roles/TEACHER", "roleName", "x", "permissionLevel", "5", "displayOrder", "4",
                    "requiredAttrLevelLectureLists", "-1"), 403);
        }
        assertThat(dbFingerprint()).isEqualTo(before);
    }

    /** CSRF のトークンがない送信は、管理者でも、すべての書き込みの URL で処理せず、トップ画面（{@code /?stale=1}）に戻す。DB は変わらない。 */
    @Test
    void everyWriteNeedsTheCsrfToken() throws Exception {
        Map<String, String> before = dbFingerprint();
        List<Write> all = new ArrayList<>();
        all.addAll(adminEdits());
        all.addAll(dataEdits());
        all.addAll(instructorEdits(L1));
        all.addAll(lectureEdits(L1, attendanceCsv("L000000001", "S00000001")));
        all.addAll(studentAttendanceEdits(S1, "L000000001"));
        all.addAll(bulkUploads());
        all.add(w("/csv/cancel", "token", "abcdefgh"));
        for (Write write : all) {
            // ログインしているときは、トークンの合わない送信を処理せず、トップ画面（「画面が古くなっていた」）に戻す
            MvcResult result = mvc.perform(request(write).with(TestLogin.as("NEEC", "adm"))).andReturn();
            assertThat(result.getResponse().getRedirectedUrl()).as("CSRF なし：%s", write.url()).isEqualTo("/?stale=1");
        }
        assertThat(dbFingerprint()).isEqualTo(before);
    }

    // ---------------------------------------------------------------------------------------------
    // 2. 押せない・選べない値と、チェックボックスを出さない行
    // ---------------------------------------------------------------------------------------------

    /**
     * 画面で選べない値（disabled の選択肢）と、出さないボタン・欄：自分の役割の変更、自分の役割の権限レベル、講義担当がいる役割の
     * 「講義を担当することができる」、データがある属性の選択肢の属性番号、履修者がいる講義の年度。URL の書き方を変えても同じ。DB は変わらない。
     */
    @Test
    void disabledChoicesAreRefused() throws Exception {
        Map<String, String> before = dbFingerprint();
        refused("adm", "/users/adm", "role", "STAFF", "familyName", "管理", "givenName", "太郎");
        refused("adm", "/users/ADM", "role", "STAFF", "familyName", "管理", "givenName", "太郎");
        refused("adm", "/users/ａｄｍ", "role", "STAFF", "familyName", "管理", "givenName", "太郎");
        refused("adm", "/settings/roles/ADMIN", "roleName", "管理者", "permissionLevel", "2", "managesInstructors", "true",
                "displayOrder", "1");
        refused("adm", "/settings/roles/admin", "roleName", "管理者", "permissionLevel", "2", "managesInstructors", "true",
                "displayOrder", "1");
        refused("adm", "/settings/roles/TEACHER", "roleName", "一般教員", "permissionLevel", "5", "displayOrder", "4");
        refused("adm", "/settings/attributes/definitions/LECTURE/3", "attrName", "学校", "displayOrder", "1",
                "valueSetNo", "4");
        refused("adm", L1, "lectureName", "プログラミング", "fiscalYear", "2027");
        assertThat(dbFingerprint()).isEqualTo(before);
    }

    /**
     * まとめての削除で画面がチェックボックスを出さない行（使っている出席区分・未入力 000・使っている役割・使っている属性と選択肢・
     * 下にノードがあるか使っているノード）と、1 件の削除ボタンを出さないもの（自分自身、講義担当のユーザー、履修者がいる講義・学生、
     * 履修している年度の属性）を、直接送っても削除しない。DB は変わらない。
     */
    @Test
    void rowsWithoutDeleteCheckboxesAreNotDeleted() throws Exception {
        Map<String, String> before = dbFingerprint();
        refused("adm", "/settings/attendance-statuses/selected/delete", "statusCodes", "000", "statusCodes", "０００",
                "statusCodes", "001");
        refused("adm", "/settings/roles/selected/delete", "roleCodes", "ADMIN", "roleCodes", "TEACHER");
        refused("adm", "/settings/attributes/definitions/selected/delete", "definitions", "LECTURE:3",
                "definitions", "lecture:3");
        refused("adm", "/settings/attributes/values/selected/delete", "valueCodes", "K", "valueCodes", "D1");
        refused("adm", "/settings/attributes/tree/selected/delete", "nodeCodes", "K", "nodeCodes", "K-D1");
        refused("adm", "/users/adm/delete");
        refused("adm", "/users/ADM/delete");
        refused("adm", "/users/tch/delete");
        refused("adm", L1 + "/delete");
        refused("adm", S1 + "/delete");
        refused("adm", S1 + "/years/2026/delete");
        assertThat(dbFingerprint()).isEqualTo(before);
    }

    // ---------------------------------------------------------------------------------------------
    // 3. 入力欄の制約（maxlength・min・max・required）
    // ---------------------------------------------------------------------------------------------

    /**
     * 入力欄の maxlength・min・max・required を外して送った値を、サーバーも断る（500 にならず、DB も変わらない）。
     * 登録・変更の画面と、設定の画面のすべての欄の上限を 1 つずつ超える。
     */
    @Test
    void inputConstraintsAreCheckedByTheServer() throws Exception {
        Map<String, String> before = dbFingerprint();
        String n21 = "あ".repeat(21);
        String n31 = "a".repeat(31);
        String n51 = "あ".repeat(51);
        String n101 = "あ".repeat(101);
        String note1001 = "あ".repeat(1001);
        // 講義（名前 100・備考 1000・年度 2000〜2100・コードの文字数）
        refused("adm", "/lectures", "lectureCode", "NEW0001", "lectureName", n101, "fiscalYear", "2026");
        refused("adm", "/lectures", "lectureCode", "NEW0001", "lectureName", "x", "note", note1001, "fiscalYear", "2026");
        refused("adm", "/lectures", "lectureCode", "NEW0001", "lectureName", "x", "fiscalYear", "1999");
        refused("adm", "/lectures", "lectureCode", "NEW0001", "lectureName", "x", "fiscalYear", "2101");
        refused("adm", "/lectures", "lectureCode", "NEW0001", "lectureName", "", "fiscalYear", "2026");
        refused("adm", "/lectures", "lectureCode", "A".repeat(11), "lectureName", "x", "fiscalYear", "2026");
        refused("adm", "/lectures", "lectureCode", "", "lectureName", "x", "fiscalYear", "2026");
        refused("adm", L2, "lectureName", n101, "fiscalYear", "2026");
        refused("adm", L2, "lectureName", "x", "note", note1001, "fiscalYear", "2026");
        refused("adm", L2, "lectureName", "x", "fiscalYear", "2101");
        refused("adm", L2, "lectureName", " ", "fiscalYear", "2026");
        // 学生（氏名 50・フリガナ 100・備考 1000・年度・学籍番号の文字数〈NEEC のテストのデータは 9 文字だけ〉）
        refused("adm", "/students", "studentCode", "S00000009", "familyName", n51, "givenName", "x", "fiscalYear", "2026");
        refused("adm", "/students", "studentCode", "S00000009", "familyName", "x", "givenName", "x",
                "familyNameKana", n101, "fiscalYear", "2026");
        refused("adm", "/students", "studentCode", "S00000009", "familyName", "x", "givenName", "x", "note", note1001,
                "fiscalYear", "2026");
        refused("adm", "/students", "studentCode", "S00000009", "familyName", "x", "givenName", "x", "fiscalYear", "1999");
        refused("adm", "/students", "studentCode", "S0000009", "familyName", "x", "givenName", "x", "fiscalYear", "2026");
        refused("adm", "/students", "studentCode", "S00000009", "familyName", "", "givenName", "x", "fiscalYear", "2026");
        refused("adm", S1, "familyName", n51, "givenName", "太郎");
        refused("adm", S1, "familyName", "山田", "givenName", "太郎", "givenNameKana", n101);
        refused("adm", S1, "familyName", "山田", "givenName", "太郎", "note", note1001);
        refused("adm", S1 + "/years", "fiscalYear", "2101");
        refused("adm", S1 + "/years", "fiscalYear", "1999");
        // ユーザー（ID 30・氏名 50・フリガナ 100・略称 50・メールアドレス 254 と @）
        refused("adm", "/users", "userId", n31, "role", "TEACHER", "familyName", "x", "givenName", "x");
        refused("adm", "/users", "userId", "newuser", "role", "TEACHER", "familyName", n51, "givenName", "x");
        refused("adm", "/users", "userId", "newuser", "role", "TEACHER", "familyName", "x", "givenName", "x",
                "familyNameKana", n101);
        refused("adm", "/users", "userId", "newuser", "role", "TEACHER", "familyName", "x", "givenName", "x",
                "shortName", n51);
        refused("adm", "/users", "userId", "newuser", "role", "TEACHER", "familyName", "x", "givenName", "x",
                "email", "a".repeat(250) + "@x.jp");
        refused("adm", "/users", "userId", "newuser", "role", "TEACHER", "familyName", "x", "givenName", "x",
                "email", "no-at-mark");
        refused("adm", "/users", "userId", "newuser", "role", "NOROLE", "familyName", "x", "givenName", "x");
        refused("adm", "/users/tch", "role", "TEACHER", "familyName", n51, "givenName", "一郎");
        refused("adm", "/users/tch", "role", "TEACHER", "familyName", "教員", "givenName", "一郎", "email", "no-at-mark");
        refused("adm", "/users/tch/identities", "idpCode", "GOOGLE", "value", "a".repeat(255));
        // 属性（属性名 50・選択肢名 100・選択肢コード 30 と英数字だけ・表示順 0〜255 / 0〜65535）
        refused("adm", "/settings/attributes/definitions", "targetType", "LECTURE", "attrNo", "5", "attrName", n51,
                "displayOrder", "3", "valueSetNo", "4");
        refused("adm", "/settings/attributes/definitions", "targetType", "LECTURE", "attrNo", "5", "attrName", "x",
                "displayOrder", "256", "valueSetNo", "4");
        refused("adm", "/settings/attributes/definitions", "targetType", "LECTURE", "attrNo", "11", "attrName", "x",
                "displayOrder", "3", "valueSetNo", "4");
        refused("adm", "/settings/attributes/definitions", "targetType", "OTHER", "attrNo", "5", "attrName", "x",
                "displayOrder", "3", "valueSetNo", "4");
        refused("adm", "/settings/attributes/definitions/LECTURE/3", "attrName", n51, "displayOrder", "1", "valueSetNo", "3");
        refused("adm", "/settings/attributes/values", "valueCode", n31, "valueSetNo", "4", "valueName", "x", "displayOrder", "1");
        refused("adm", "/settings/attributes/values", "valueCode", "D-9", "valueSetNo", "4", "valueName", "x", "displayOrder", "1");
        refused("adm", "/settings/attributes/values", "valueCode", "D9", "valueSetNo", "4", "valueName", n101, "displayOrder", "1");
        refused("adm", "/settings/attributes/values", "valueCode", "D9", "valueSetNo", "4", "valueName", "x",
                "displayOrder", "65536");
        refused("adm", "/settings/attributes/values/D3", "valueName", n101, "displayOrder", "3");
        refused("adm", "/settings/attributes/values/D3", "valueName", "x", "displayOrder", "-1");
        refused("adm", "/settings/attributes/tree", "parentNodeCode", "K", "valueCode", "D3", "displayOrder", "65536");
        refused("adm", "/settings/attributes/tree/K-D1", "displayOrder", "65536");
        // 役割（コード 20・名前 50・表示順 0〜255・権限レベル 1〜6・属性レベル 0〜10）
        refused("adm", "/settings/roles", "roleCode", "R".repeat(21), "roleName", "x", "permissionLevel", "5", "displayOrder", "9");
        refused("adm", "/settings/roles", "roleCode", "NEWROLE", "roleName", n51, "permissionLevel", "5", "displayOrder", "9");
        refused("adm", "/settings/roles", "roleCode", "NEWROLE", "roleName", "x", "permissionLevel", "7", "displayOrder", "9");
        refused("adm", "/settings/roles", "roleCode", "NEWROLE", "roleName", "x", "permissionLevel", "0", "displayOrder", "9");
        refused("adm", "/settings/roles", "roleCode", "NEWROLE", "roleName", "x", "permissionLevel", "5", "displayOrder", "256");
        refused("adm", "/settings/roles", "roleCode", "NEWROLE", "roleName", "x", "permissionLevel", "5", "displayOrder", "9",
                "requiredAttrLevelStudentLists", "11");
        refused("adm", "/settings/roles/TEACHER", "roleName", "x", "permissionLevel", "9", "assignableAsInstructor", "true",
                "displayOrder", "4");
        // 出席区分（コード 3 文字・名前 20・表示順 0〜255・表示色）
        refused("adm", "/settings/attendance-statuses", "statusCode", "0009", "statusName", "x", "displayOrder", "9");
        refused("adm", "/settings/attendance-statuses", "statusCode", "009", "statusName", n21, "displayOrder", "9");
        refused("adm", "/settings/attendance-statuses", "statusCode", "009", "statusName", "x", "displayOrder", "256");
        refused("adm", "/settings/attendance-statuses", "statusCode", "009", "statusName", "x", "displayOrder", "9",
                "displayColor", "red");
        refused("adm", "/settings/attendance-statuses/001", "statusName", n21, "displayOrder", "1");
        // 時限（時限 1〜最大番号・コマ数 1 以上）
        refused("adm", L1 + "/periods", "lectureDate", "2026-10-20", "periodNo", "0", "periodCount", "1");
        refused("adm", L1 + "/periods", "lectureDate", "2026-10-20", "periodNo", "11", "periodCount", "1");
        refused("adm", L1 + "/periods", "lectureDate", "2026-10-20", "periodNo", "1", "periodCount", "0");
        refused("adm", L1 + "/periods/2026-10-05/1/edit", "newDate", "2026-10-06", "newPeriodNo", "11");
        refused("adm", L1 + "/periods/2026-10-05/1/edit", "newDate", "2026-10-05", "newPeriodNo", "2");
        assertThat(dbFingerprint()).isEqualTo(before);
    }

    // ---------------------------------------------------------------------------------------------
    // 4. hidden の値・画面が作る値
    // ---------------------------------------------------------------------------------------------

    /**
     * 2 段の登録：1 ページ目の値は 2 ページ目の hidden の欄で持つので、2 ページ目の「登録」に直接送っても、サーバーがすべてをもう一度確かめる。
     * すでにあるコード（書き方を変えたものも）、決まりに合わないコード、ない役割・ない属性の値は登録しない。DB は変わらない。
     */
    @Test
    void secondStepOfRegistrationChecksEverythingAgain() throws Exception {
        Map<String, String> before = dbFingerprint();
        refused("adm", "/lectures", "lectureCode", "L000000001", "lectureName", "x", "fiscalYear", "2026");
        refused("adm", "/lectures", "lectureCode", "l000000001", "lectureName", "x", "fiscalYear", "2026");
        refused("adm", "/lectures", "lectureCode", "new", "lectureName", "x", "fiscalYear", "2026");
        refused("adm", "/lectures", "lectureCode", "-L0001", "lectureName", "x", "fiscalYear", "2026");
        refused("adm", "/lectures", "lectureCode", "NEW0001", "lectureName", "x", "fiscalYear", "2026", "attr_03", "ZZ");
        refused("adm", "/lectures", "lectureCode", "NEW0001", "lectureName", "x", "fiscalYear", "2026", "attr_03", "OX");
        refused("adm", "/lectures", "lectureCode", "NEW0001", "lectureName", "x", "fiscalYear", "2026",
                "attr_03", "H", "attr_04", "D1");
        refused("adm", "/students", "studentCode", "S00000001", "familyName", "x", "givenName", "x", "fiscalYear", "2026");
        refused("adm", "/students", "studentCode", "s00000001", "familyName", "x", "givenName", "x", "fiscalYear", "2026");
        refused("adm", "/students", "studentCode", "S00000009", "familyName", "x", "givenName", "x", "fiscalYear", "2026",
                "attr_01", "D1");
        refused("adm", "/users", "userId", "tch", "role", "TEACHER", "familyName", "x", "givenName", "x");
        refused("adm", "/users", "userId", "TCH", "role", "TEACHER", "familyName", "x", "givenName", "x");
        refused("adm", "/users", "userId", "upload", "role", "TEACHER", "familyName", "x", "givenName", "x");
        assertThat(dbFingerprint()).isEqualTo(before);
    }

    /**
     * CSV の確認の画面：ファイルの文字は hidden の欄で持つので、「登録」に書き換えた文字を送っても、サーバーがすべてをもう一度確かめ、
     * 1 行でもエラーがあれば 1 件も登録しない。担当していない講義・ほかの学生・ない区分の出席も登録しない。DB は変わらない。
     */
    @Test
    void confirmedCsvIsCheckedAgainOnRegister() throws Exception {
        Map<String, String> before = dbFingerprint();
        String header = "講義コード,実施日,時限,学籍番号,出席区分\r\n";
        refused("adm", "/lectures/upload/register", "csv", template("/lectures/upload/template") + "L000000001,重複,2026\r\n");
        refused("adm", "/students/upload/register", "csv", "学籍番号\r\nS00000009\r\n");
        String users = template("/users/upload/template");
        refused("adm", "/users/upload/register", "csv", users + users.substring(users.indexOf('\n') + 1));
        refused("tch", L1 + "/attendances/upload/register", "csv", header + "L000000001,2026-10-05,1,S00000001,ZZZ\r\n");
        refused("tch", L1 + "/attendances/upload/register", "csv", header + "L000000002,2026-10-05,1,S00000003,002\r\n");
        refused("tch", "/bulk/attendances/upload/register", "csv", header + "L000000002,2026-10-05,1,S00000003,002\r\n");
        refused("tch", "/bulk/attendances/upload/register", "csv", header + "L000000001,2026-10-05,1,S00000003,002\r\n");
        refused("tch", S1 + "/attendances/upload/register", "csv", header + "L000000001,2026-10-05,1,S00000002,002\r\n");
        refused("tch", S1 + "/attendances/upload/register", "csv", header + "L000000001,2026-10-07,1,S00000001,002\r\n");
        assertThat(dbFingerprint()).isEqualTo(before);
    }

    /**
     * 出席の画面が作る値：出席の一覧のマス（a_実施日_時限_学籍番号）・時限ごとの欄（status_学籍番号）・学生の出席の一覧のマス
     * （a_実施日_時限_講義コード）を書き換え、ない区分・ほかのテナントの区分・履修していない学生・ない時限・担当していない講義を送っても、
     * 保存しない。コピー先の決め方（scope）・月（pm）の値を書き換えても、ほかの日の出席は変わらない。DB は変わらない。
     */
    @Test
    void attendanceValuesMadeByTheScreenAreCheckedAgain() throws Exception {
        Map<String, String> before = dbFingerprint();
        refused("tch", L1 + "/attendances", "a_2026-10-05_1_S00000001", "ZZZ", "a_2026-10-05_1_S00000003", "002",
                "a_2026-10-07_1_S00000001", "002", "a_2026-10-05_1_SX0000001", "002", "a_bad_x_S00000001", "002");
        refused("tch", L1 + "/attendances", "a_2026-10-05_1_S00000001", "OX1");
        refused("tch", L1 + "/periods/2026-10-05/1", "status_S00000001", "ZZZ", "status_S00000003", "002");
        refused("tch", L1 + "/periods/2026-10-05/1/copy", "status_S00000001", "001", "scope", "everything");
        refused("tch", L1 + "/periods/2026-10-05/2/copy", "status_S00000001", "000", "scope", "after");
        refused("tch", L1 + "/periods/2026-10-05/1/copy", "status_S00000001", "001", "targets", "9");
        refused("tch", L1 + "/periods/selected/delete", "periods", "2026-10-05:9", "periods", "bad", "pm", "https://evil.example");
        refused("tch", S1 + "/attendances", "a_2026-10-05_1_L000000002", "002");
        refused("tch", S1 + "/attendances", "a_2026-10-05_1_L000000001", "ZZZ", "a_2026-10-07_1_L000000001", "002");
        assertThat(dbFingerprint()).isEqualTo(before);
        // 月の値は、リダイレクト先に形を確かめてから使う（ほかのサイトに移さない）
        MvcResult result = postAs("tch", L1 + "/periods/selected/delete", "pm", "https://evil.example").andReturn();
        assertThat(result.getResponse().getRedirectedUrl()).isEqualTo(L1);
    }

    // ---------------------------------------------------------------------------------------------
    // 5. スクリプトの制限
    // ---------------------------------------------------------------------------------------------

    /**
     * スクリプトだけで止めていること：ファイルの大きさ（upload-size.js。送る前に 1 MB で止める）、コマ数の上限
     * （lecture-periods.js の max）、出席区分の排他（attendance-statuses.js）、外せないチェック（000 の「未入力として数える」）を越えて送っても、
     * サーバーが断る。DB は変わらない。
     */
    @Test
    void scriptRestrictionsAreCheckedByTheServer() throws Exception {
        Map<String, String> before = dbFingerprint();
        byte[] big = new byte[1024 * 1024 + 1];
        java.util.Arrays.fill(big, (byte) 'a');
        for (String url : List.of("/lectures/upload", "/students/upload", "/users/upload", L1 + "/attendances/upload",
                "/bulk/attendances/upload", S1 + "/attendances/upload")) {
            MvcResult result = mvc.perform(multipart(url).file(new MockMultipartFile("file", "big.csv", "text/csv", big))
                    .with(TestLogin.as("NEEC", "adm")).with(csrf())).andReturn();
            assertThat(result.getResponse().getStatus()).as("大きいファイル：%s", url).isLessThan(500);
            assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).as("大きいファイル：%s", url)
                    .contains("ファイルが大きすぎます");
        }
        refused("tch", L1 + "/periods", "lectureDate", "2026-10-20", "periodNo", "8", "periodCount", "4");
        refused("adm", "/settings/attendance-statuses/001", "statusName", "出席", "countsAsAttended", "true",
                "countsAsAbsent", "true", "displayOrder", "1");
        refused("adm", "/settings/attendance-statuses/001", "statusName", "出席", "countsAsLate", "true",
                "countsAsEarly", "true", "displayOrder", "1");
        refused("adm", "/settings/attendance-statuses", "statusCode", "009", "statusName", "x", "countsAsAttended", "true",
                "countsAsAbsent", "true", "displayOrder", "9");
        refused("adm", "/settings/attendance-statuses/000", "statusName", "未入力", "displayOrder", "0");
        refused("adm", "/settings/attendance-statuses/000", "statusName", "未入力", "countsAsUnrecorded", "false",
                "displayOrder", "0");
        assertThat(dbFingerprint()).isEqualTo(before);
    }

    // ---------------------------------------------------------------------------------------------
    // 6. 読み取りの制限（画面で必須にしている条件と、見せないリンク）
    // ---------------------------------------------------------------------------------------------

    /**
     * 読み取りの制限：時限出席リストと出席の一括ダウンロードで役割が必ず選ばせる属性は、画面の「作成」を通さずに CSV の URL を開いても
     * 省けない（400 か、ファイルを返さない）。見せないダウンロードのリンク（見るだけの役割、担当していない講義・学生）も、
     * URL を開くと 403・404。読み取りなので、DB の指紋ではなく応答で確かめる。
     */
    @Test
    void readRestrictionsAreCheckedByTheServer() throws Exception {
        // 一般教員（TEACHER）に、必ず選ぶ属性を付ける：学生別は学校・学科（attr_no 1〜2）、講義別と一括【講義ごと】は学校・学科（1〜4）
        jdbc.sql("""
                UPDATE t_user_roles SET required_attr_level_student_lists = 2, required_attr_level_lecture_lists = 4,
                       required_attr_level_bulk_download = 4, required_attr_level_bulk_download_students = 2
                 WHERE tenant_code = 'NEEC' AND role_code = 'TEACHER'
                """).update();
        for (String list : List.of("students-summary", "student-lectures")) {
            assertThat(status("tch", "/lists/" + list + "/csv")).as(list).isEqualTo(400);
            assertThat(status("tch", "/lists/" + list + "/csv?attr_01=K")).as(list).isEqualTo(400);
            assertThat(status("tch", "/lists/" + list + "/csv?attr_01=K&attr_02=D1")).as(list).isEqualTo(200);
        }
        for (String list : List.of("lectures-summary", "lecture-students")) {
            assertThat(status("tch", "/lists/" + list + "/csv")).as(list).isEqualTo(400);
            assertThat(status("tch", "/lists/" + list + "/csv?attr_03=K&attr_04=D1")).as(list).isEqualTo(200);
        }
        assertThat(contentType("tch", "/bulk/attendances/download/csv")).doesNotStartWith("text/csv");
        assertThat(contentType("tch", "/bulk/attendances/download/csv?attr_03=K")).doesNotStartWith("text/csv");
        assertThat(contentType("tch", "/bulk/attendances/download/students/csv")).doesNotStartWith("text/csv");
        // 見るだけの役割（レベル 6）は、担当の講義でも出席データ・一括ダウンロードを持ち出せない
        assertThat(status("v6", L1 + "/attendances/csv")).isEqualTo(403);
        assertThat(status("v6", "/bulk/attendances/download/csv")).isEqualTo(403);
        assertThat(status("v6", "/bulk/attendances/download/students/csv")).isEqualTo(403);
        assertThat(status("v6", S1 + "/attendances/csv")).isEqualTo(403);
        // 担当していない講義・その履修者は、あることも知らせない
        for (String url : List.of(L2, L2 + "/attendances", L2 + "/attendances/csv", L2 + "/attendances/upload/template",
                S3, S3 + "/attendances", S3 + "/attendances/csv")) {
            assertThat(status("tch", url)).as(url).isEqualTo(404);
        }
        // メニューに出さない画面
        for (String url : List.of("/users", "/users/tch", "/users/upload/data", "/settings/roles", "/settings/attributes",
                "/settings/attendance-statuses", "/lectures/new", "/lectures/upload/data", "/students/new")) {
            assertThat(status("tch", url)).as(url).isEqualTo(403);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 部品
    // ---------------------------------------------------------------------------------------------

    // テナントのすべての表（t_ で始まるもの）の中身の指紋：表ごとの行の数と、全行の全列の CRC32 の BIT_XOR。
    // リクエストのたびに書く最終アクセス・最終ログインの日時は入れない（ログインのセッションの表も入れない）
    // 断られること（決めた状態で返る）
    private void expectAll(String userId, List<Write> writes, int status) throws Exception {
        for (Write write : writes) {
            expect(userId, write, status);
        }
    }

    private void expect(String userId, Write write, int status) throws Exception {
        MvcResult result = mvc.perform(request(write).with(TestLogin.as("NEEC", userId)).with(csrf())).andReturn();
        assertThat(result.getResponse().getStatus()).as("%s：%s", userId, write.url()).isEqualTo(status);
    }

    private void refused(String userId, Write write) throws Exception {
        MvcResult result = mvc.perform(request(write).with(TestLogin.as("NEEC", userId)).with(csrf())).andReturn();
        assertThat(result.getResponse().getStatus()).as("%s：%s", userId, write.url()).isLessThan(500);
    }

    // 送った結果が 500 にならないこと（断ったかどうかは、呼び出し元が DB の指紋で確かめる）
    private void refused(String userId, String url, String... params) throws Exception {
        MvcResult result = postAs(userId, url, params).andReturn();
        assertThat(result.getResponse().getStatus()).as("%s：%s %s", userId, url, List.of(params)).isLessThan(500);
    }

    private AbstractMockHttpServletRequestBuilder<?> request(Write write) {
        if (write.file()) {
            return multipart(write.url()).file(new MockMultipartFile("file", "x.csv", "text/csv",
                    "講義コード\r\n".getBytes(StandardCharsets.UTF_8)));
        }
        MockHttpServletRequestBuilder request = post(write.url());
        for (int i = 0; i < write.params().length; i += 2) {
            request = request.param(write.params()[i], write.params()[i + 1]);
        }
        return request;
    }

    private int status(String userId, String url) throws Exception {
        return getAs(userId, url).andReturn().getResponse().getStatus();
    }

    private String contentType(String userId, String url) throws Exception {
        String type = getAs(userId, url).andReturn().getResponse().getContentType();
        return type == null ? "" : type;
    }

    // 管理者が見られるテンプレートファイルの中身（見本の行は、そのまま登録できる値）
    private String template(String url) {
        try {
            String body = mvc.perform(get(url).with(TestLogin.as("NEEC", "adm"))).andReturn().getResponse()
                    .getContentAsString(StandardCharsets.UTF_8);
            return body.startsWith("﻿") ? body.substring(1) : body;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // 講義ごとの出席の CSV（そのまま登録できる 1 行）
    private static String attendanceCsv(String lectureCode, String studentCode) {
        return "講義コード,実施日,時限,学籍番号,出席区分\r\n" + lectureCode + ",2026-10-05,1," + studentCode + ",002\r\n";
    }
}
