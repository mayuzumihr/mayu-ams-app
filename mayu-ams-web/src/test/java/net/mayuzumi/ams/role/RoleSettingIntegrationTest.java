package net.mayuzumi.ams.role;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.IntegrationTestBase;

/** 立場の設定（システム管理者だけ） */
class RoleSettingIntegrationTest extends IntegrationTestBase {

    // レベル 4〜6 に「講義担当者を操作できる」を付けたときの注意
    private static final String MANAGE_NOTE = " この役割は「講義担当者を操作できる」があるため、見られる講義に自分やほかの人を講義担当として足すことができます。"
            + "足された人は、その講義を担当の講義として扱えるので、権限レベル 4・5 の人なら出席なども変えられるようになります。";

    private static final String ROLES = "/settings/roles";

    private String row(String roleCode) {
        // 名前/権限レベル/講義担当者を操作できる/講義を担当することができる/表示順
        return jdbc.sql("SELECT CONCAT(role_name, '/', permission_level, '/', manages_instructors, '/', assignable_as_instructor,"
                + " '/', display_order)"
                + " FROM t_user_roles WHERE tenant_code = 'NEEC' AND role_code = ?")
                .param(roleCode).query(String.class).single();
    }

    @Test
    void adminManagesRoles() throws Exception {
        getAs("adm", ROLES).andExpect(status().isOk())
                .andExpect(content().string(containsString("事務職員")))
                .andExpect(content().string(containsString("form=\"f-STAFF\"")))
                .andExpect(content().string(not(containsString("他校の職員"))))
                // 権限レベルの選択肢と、できることの表（印は Role.can から作る）
                .andExpect(content().string(containsString(">1: すべてのメニュー</option>")))
                .andExpect(content().string(containsString(">6: 担当の講義を参照のみ</option>")))
                .andExpect(content().string(containsString("<option value=\"2\" selected=\"selected\">2: 講義・学生の追加・変更・削除</option>")))
                .andExpect(content().string(containsString("<th>4: 担当以外の講義を参照</th>")));
        String table = getAs("adm", ROLES).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)
                .replaceAll(">\\s+<", "><");
        assertThat(table).contains("担当以外の講義（出席・実施日と時限・履修者）</th>"
                + "<td>変更</td><td>変更</td><td>変更</td><td>参照</td><td>×</td><td>×</td>");
        assertThat(table).contains("担当の講義（出席・実施日と時限・履修者・出席の CSV）</th>"
                + "<td>変更</td><td>変更</td><td>変更</td><td>変更</td><td>変更</td><td>参照</td>");
        assertThat(table).contains("設定（属性・出席区分・役割）、ユーザーの管理、アクセスログ</th>"
                + "<td>○</td><td>×</td><td>×</td><td>×</td><td>×</td><td>×</td>");
        // 講義担当の追加・削除はレベルで決めないので、表に出さず、役割の一覧の列「講義担当者を操作できる」で決める
        assertThat(table).doesNotContain("講義担当の割り当て");
        assertThat(table).contains("<th class=\"flag\">講義担当者を操作できる</th><th class=\"flag\">講義を担当することができる</th>");
        assertThat(table).contains("aria-label=\"講義担当者を操作できる\"");

        // 追加（追加の欄の権限レベルの初期値は 5）
        getAs("adm", ROLES).andExpect(content().string(containsString(
                "<option value=\"5\" selected=\"selected\">5: 担当の講義の出席を入力</option>")));
        postAs("adm", ROLES, "roleCode", "HR_TEACHER", "roleName", "担任", "permissionLevel", "5",
                "assignableAsInstructor", "true", "displayOrder", "4")
                .andExpect(flash().attribute("message", "HR_TEACHER を追加しました。"));
        assertThat(row("HR_TEACHER")).isEqualTo("担任/5/0/1/4");
        postAs("adm", ROLES, "roleCode", "HR_TEACHER", "roleName", "担任", "permissionLevel", "5", "displayOrder", "4")
                .andExpect(flash().attribute("message", "役割コード HR_TEACHER はすでにあります。"));
        postAs("adm", ROLES, "roleCode", "hr_teacher", "roleName", "担任", "permissionLevel", "5", "displayOrder", "4")
                .andExpect(flash().attribute("message", "役割コード hr_teacher はすでにあります。"));
        postAs("adm", ROLES, "roleCode", "HR-TEACHER", "roleName", "担任", "permissionLevel", "4",
                "managesInstructors", "true", "assignableAsInstructor", "true", "displayOrder", "4")
                // 担当以外の講義を変えられないレベル（4〜6）に「講義担当者を操作できる」を付けると、注意を出す（止めはしない）
                .andExpect(flash().attribute("message", "HR-TEACHER を追加しました。" + MANAGE_NOTE));
        // 講義担当者を操作できる：権限レベルとは別に、役割ごとに保存する
        assertThat(row("HR-TEACHER")).isEqualTo("担任/4/1/1/4");
        postAs("adm", ROLES, "roleCode", "HR.TEACHER", "roleName", "担任", "permissionLevel", "5", "displayOrder", "4")
                .andExpect(flash().attribute("message", "役割コードは半角英数字と - _ で 20 文字以内にしてください。"));
        // 1〜6 でない権限レベル・選んでいないものは拒む（確認制約 chk_user_roles_level と同じ）
        for (String bad : new String[] { "0", "7", "x", "" }) {
            postAs("adm", ROLES, "roleCode", "X1", "roleName", "x", "permissionLevel", bad, "displayOrder", "4")
                    .andExpect(flash().attribute("message", "権限レベルは 1〜6 で選んでください。"));
        }
        assertThat(count("SELECT COUNT(*) FROM t_user_roles WHERE role_code = 'X1'")).isZero();
        // 講義担当にできない役割で、担当以外の講義も見られない（レベル 5・6）と、見られる講義がないので注意を出す（止めはしない）
        postAs("adm", ROLES, "roleCode", "X3", "roleName", "x", "permissionLevel", "6", "displayOrder", "4")
                .andExpect(flash().attribute("message", "X3 を追加しました。 この役割は講義を担当することができないため、見られる講義がありません。"));
        assertThat(row("X3")).isEqualTo("x/6/0/0/4");
        postAs("adm", ROLES + "/X3", "roleName", "x", "permissionLevel", "4", "displayOrder", "4")
                .andExpect(flash().attribute("message", "X3 を変更しました。"));
        postAs("adm", ROLES + "/X3", "roleName", "x", "permissionLevel", "6", "managesInstructors", "true",
                "assignableAsInstructor", "true", "displayOrder", "4")
                .andExpect(flash().attribute("message", "X3 を変更しました。" + MANAGE_NOTE));
        // レベル 1〜3 はもとから担当以外の講義も変えられるので、注意を出さない
        postAs("adm", ROLES + "/X3", "roleName", "x", "permissionLevel", "3", "managesInstructors", "true",
                "assignableAsInstructor", "true", "displayOrder", "4")
                .andExpect(flash().attribute("message", "X3 を変更しました。"));
        postAs("adm", ROLES + "/selected/delete", "roleCodes", "X3")
                .andExpect(flash().attribute("message", "1 件の役割を削除しました。"));

        // 変更（チェックを外すと false）。ユーザーの登録画面の選択肢にも出る
        postAs("adm", ROLES + "/HR_TEACHER", "roleName", "クラス担任", "permissionLevel", "3", "displayOrder", "5")
                .andExpect(flash().attribute("message", "HR_TEACHER を変更しました。"));
        assertThat(row("HR_TEACHER")).isEqualTo("クラス担任/3/0/0/5");
        getAs("adm", "/users/new").andExpect(content().string(containsString("クラス担任")));

        // 削除：ユーザーがいない立場だけ
        // 一覧のチェックボックスで選んだものを、まとめて削除する。コードの大文字・小文字が違っても削除できる。
        // ユーザーが使っている立場は飛ばして、理由を出す
        postAs("adm", ROLES + "/selected/delete", "roleCodes", "HR_TEACHER", "roleCodes", "hr-teacher",
                "roleCodes", "STAFF")
                .andExpect(flash().attribute("message",
                        "2 件の役割を削除しました。 STAFF は、ユーザーが使っているため、削除できませんでした。"));
        assertThat(count("SELECT COUNT(*) FROM t_user_roles WHERE tenant_code = 'NEEC'")).isEqualTo(4);
    }

    private String required(String roleCode) {
        // 学生別（①②）/講義別（③④）/一括ダウンロード【講義ごと】/【学生ごと】で指定する属性の範囲
        return jdbc.sql("SELECT CONCAT(required_attr_level_student_lists, '/', required_attr_level_lecture_lists, '/',"
                + " required_attr_level_bulk_download, '/', required_attr_level_bulk_download_students) FROM t_user_roles"
                + " WHERE tenant_code = 'NEEC' AND role_code = ?")
                .param(roleCode).query(String.class).single();
    }

    // 「講義担当者を操作できる」のチェックボックス（一覧の行と追加の欄）に、チェックしたときのダイアログの文と境目のレベル（3）を入れる（role-settings.js が出す）
    @Test
    void managesInstructorsCheckboxCarriesConfirmDialog() throws Exception {
        String html = getAs("adm", ROLES).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        int boxes = html.split("name=\"managesInstructors\"", -1).length - 1;
        assertThat(boxes).isGreaterThan(1);
        assertThat(html.split("data-manage-confirm-above=\"3\"", -1).length - 1).isEqualTo(boxes);
        assertThat(html).contains("data-manage-confirm=\"「講義担当者を操作できる」を付けると、この役割の人は、見られる講義に自分やほかの人を講義担当として足すことができます。")
                .contains("/js/role-settings.js");
    }

    @Test
    void requiredAttributesForLists() throws Exception {
        // 選択肢は属性の定義から attr_no の順に作る（学生別は学生、講義別は講義の属性。テストの講義の属性は attr_no 3・4）。
        // 欄は学生別・講義別の 2 つだけ（2026-12-02 に 4 つから変えた）
        getAs("adm", ROLES).andExpect(status().isOk())
                .andExpect(content().string(containsString("時限出席率リスト【学生別】の属性レベル")))
                .andExpect(content().string(containsString("時限出席率リスト【講義別】の属性レベル")))
                .andExpect(content().string(containsString("name=\"requiredAttrLevelStudentLists\"")))
                .andExpect(content().string(containsString("name=\"requiredAttrLevelLectureLists\"")))
                .andExpect(content().string(containsString("一括ダウンロード【講義ごと】の属性レベル")))
                .andExpect(content().string(containsString("name=\"requiredAttrLevelBulkDownload\"")))
                .andExpect(content().string(containsString("一括ダウンロード【学生ごと】の属性レベル")))
                .andExpect(content().string(containsString("name=\"requiredAttrLevelBulkDownloadStudents\"")))
                .andExpect(content().string(not(containsString("講義全体】の属性レベル"))))
                .andExpect(content().string(not(containsString("name=\"requiredAttrLevelLectureStudents\""))))
                .andExpect(content().string(containsString(">0: 指定なし</option>")))
                .andExpect(content().string(containsString(">1: 学校</option>")))
                .andExpect(content().string(containsString(">2: 学科（学校 / 学科）</option>")))
                .andExpect(content().string(containsString(">3: 学校</option>")))
                .andExpect(content().string(containsString(">4: 学科（学校 / 学科）</option>")))
                // 追加の欄の初期値は 1
                .andExpect(content().string(containsString("<option value=\"1\" selected=\"selected\">1: 学校</option>")));
        // テストのデータの立場は 0（列の既定値）
        assertThat(required("STAFF")).isEqualTo("0/0/0/0");

        // 変更
        postAs("adm", ROLES + "/STAFF", "roleName", "事務職員", "permissionLevel", "2",
                "requiredAttrLevelStudentLists", "2", "requiredAttrLevelLectureLists", "4",
                "requiredAttrLevelBulkDownload", "3", "requiredAttrLevelBulkDownloadStudents", "1", "displayOrder", "2")
                .andExpect(flash().attribute("message", "STAFF を変更しました。"));
        assertThat(required("STAFF")).isEqualTo("2/4/3/1");
        getAs("adm", ROLES).andExpect(content().string(containsString(
                "<option value=\"4\" selected=\"selected\">4: 学科（学校 / 学科）</option>")));

        // 0〜10 でないもの・数でないものは拒む（確認制約 chk_user_roles_required と同じ）
        for (String bad : new String[] { "11", "-1", "x" }) {
            postAs("adm", ROLES + "/STAFF", "roleName", "事務職員", "permissionLevel", "2",
                    "requiredAttrLevelLectureLists", bad, "displayOrder", "2")
                    .andExpect(flash().attribute("message", "リストで指定する属性は 0〜10 で選んでください。"));
        }
        assertThat(required("STAFF")).isEqualTo("2/4/3/1");

        // 属性の定義にない番号も受け付け、画面ではその番号を選んだまま出す（保存しても変わらない）
        postAs("adm", ROLES + "/STAFF", "roleName", "事務職員", "permissionLevel", "2",
                "requiredAttrLevelStudentLists", "7", "displayOrder", "2");
        assertThat(required("STAFF")).isEqualTo("7/0/0/0");
        getAs("adm", ROLES).andExpect(content().string(containsString(
                "<option value=\"7\" selected=\"selected\">7: 属性の定義なし</option>")));

        // 追加
        postAs("adm", ROLES, "roleCode", "X4", "roleName", "x", "permissionLevel", "5", "assignableAsInstructor", "true", "requiredAttrLevelStudentLists", "2",
                "requiredAttrLevelLectureLists", "10", "requiredAttrLevelBulkDownload", "4", "requiredAttrLevelBulkDownloadStudents", "2", "displayOrder", "4")
                .andExpect(flash().attribute("message", "X4 を追加しました。"));
        assertThat(required("X4")).isEqualTo("2/10/4/2");
    }

    @Test
    void cannotLockOutOrBreakInstructors() throws Exception {
        // 自分の立場の権限レベルは 1（すべてのメニュー）から変えられない
        postAs("adm", ROLES + "/ADMIN", "roleName", "管理者", "permissionLevel", "2", "displayOrder", "1")
                .andExpect(flash().attribute("message", "自分の役割の権限レベルは「1: すべてのメニュー」から変えられません。"));
        assertThat(row("ADMIN")).isEqualTo("システム管理者/1/1/0/1");
        // コードを小文字にしても同じ立場とみなす
        postAs("adm", ROLES + "/admin", "roleName", "管理者", "permissionLevel", "6", "displayOrder", "1")
                .andExpect(flash().attribute("message", "自分の役割の権限レベルは「1: すべてのメニュー」から変えられません。"));
        assertThat(row("ADMIN")).isEqualTo("システム管理者/1/1/0/1");
        // 1 のままなら、ほかの値は変えられる
        postAs("adm", ROLES + "/admin", "roleName", "管理者", "permissionLevel", "1", "displayOrder", "1")
                .andExpect(flash().attribute("message", "ADMIN を変更しました。"));
        assertThat(row("ADMIN")).isEqualTo("管理者/1/0/0/1");

        // 講義担当になっているユーザー（tch）がいるので、一般教員の「講義担当にできる」は外せない
        postAs("adm", ROLES + "/TEACHER", "roleName", "一般教員", "permissionLevel", "5", "displayOrder", "4")
                .andExpect(flash().attribute("message", "TEACHER には講義担当になっているユーザーがいるため、"
                        + "「講義を担当することができる」は外せません。先に講義担当から削除してください。"));
        assertThat(row("TEACHER")).isEqualTo("一般教員/5/0/1/4");
    }

    @Test
    void onlyAdminAndOwnTenant() throws Exception {
        for (String userId : new String[] { "stf", "mgr", "tch" }) {
            getAs(userId, ROLES).andExpect(status().isForbidden());
            postAs(userId, ROLES, "roleCode", "X1", "roleName", "x", "permissionLevel", "1", "displayOrder", "1")
                    .andExpect(status().isForbidden());
            postAs(userId, ROLES + "/STAFF", "roleName", "x", "permissionLevel", "1", "displayOrder", "1")
                    .andExpect(status().isForbidden());
        }
        assertThat(row("STAFF")).isEqualTo("事務職員/2/1/0/2");

        // 他のテナントにしかない立場コードは 404。OTHER の立場は変わらない
        jdbc.sql("INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level,"
                + " assignable_as_instructor, display_order)"
                + " VALUES ('OTHER', 'GUEST', '他校の来客', 6, FALSE, 3)").update();
        postAs("adm", ROLES + "/GUEST", "roleName", "x", "permissionLevel", "1", "displayOrder", "1").andExpect(status().isNotFound());
        postAs("adm", ROLES + "/selected/delete", "roleCodes", "GUEST")
                .andExpect(flash().attribute("message", "0 件の役割を削除しました。 GUEST は、ありません。"));
        assertThat(count("SELECT COUNT(*) FROM t_user_roles WHERE tenant_code = 'OTHER' AND role_name = '他校の来客'"))
                .isEqualTo(1);
    }
}
