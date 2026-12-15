package net.mayuzumi.ams.student;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesRegex;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/** 学生の管理（事務職員・管理者だけ） */
class StudentIntegrationTest extends IntegrationTestBase {

    @Test
    void staffManagesStudents() throws Exception {
        getAs("stf", "/students").andExpect(status().isOk())
                .andExpect(content().string(containsString("3 件")))
                .andExpect(content().string(not(containsString("SX0000001"))));
        getAs("stf", "/students?q=山田").andExpect(content().string(containsString("1 件")));
        getAs("stf", "/students/new").andExpect(status().isOk());

        // 追加
        postAs("stf", "/students", "studentCode", "S00000009", "familyName", " 高橋 ", "givenName", "次郎",
                "familyNameKana", "", "givenNameKana", " ", "note", "  ", "fiscalYear", "2026")
                .andExpect(redirectedUrl("/students"));
        assertThat(jdbc.sql("SELECT CONCAT_WS('/', family_name, given_name, COALESCE(family_name_kana, 'NULL'),"
                + " COALESCE(given_name_kana, 'NULL'), COALESCE(note, 'NULL'))"
                + " FROM t_students WHERE tenant_code = 'NEEC' AND student_code = 'S00000009'")
                .query(String.class).single()).isEqualTo("高橋/次郎/NULL/NULL/NULL");

        // 同じ学籍番号、形の正しくない学籍番号、氏名なしは登録しない
        postAs("stf", "/students", "studentCode", "S00000009", "familyName", "高橋", "givenName", "次郎",
                "fiscalYear", "2026")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("すでに登録されています")));
        // NEEC の学籍番号は 9 文字の固定長（t_tenants）
        for (String code : new String[] { "S.0000001", "S0000001", "S000000001" }) {
            postAs("stf", "/students", "studentCode", code, "familyName", "高橋", "givenName", "次郎",
                "fiscalYear", "2026")
                    .andExpect(content().string(containsString("学籍番号は半角英数字と - _ の 9 文字で入力してください。")));
        }
        postAs("stf", "/students", "studentCode", "S00000010", "familyName", " ", "givenName", "次郎",
                "fiscalYear", "2026")
                .andExpect(content().string(containsString("姓と名を入力してください")));

        // 基本情報（氏名・フリガナ・備考）の変更。備考の改行は CR LF でも LF にそろえて残す
        postAs("stf", "/students/S00000009", "familyName", "高橋", "givenName", "J 三郎",
                "familyNameKana", "たかはし", "givenNameKana", "じぇい さぶろう", "note", " 1 行目\r\n2 行目 ")
                .andExpect(flash().attribute("message", "基本情報を変更しました。"));
        assertThat(jdbc.sql("SELECT note FROM t_students WHERE tenant_code = 'NEEC' AND student_code = 'S00000009'")
                .query(String.class).single()).isEqualTo("1 行目\n2 行目");
        getAs("stf", "/students/S00000009").andExpect(content().string(containsString("高橋 J 三郎")))
                .andExpect(content().string(containsString("1 行目\n2 行目")))
                .andExpect(content().string(containsString("value=\"じぇい さぶろう\"")));
        // 編集できない立場（一般教員の担当の講義の履修者）にも、フリガナと備考を出す
        jdbc.sql("UPDATE t_students SET note = 'メモ' WHERE tenant_code = 'NEEC' AND student_code = 'S00000001'")
                .update();
        getAs("tch", "/students/S00000001").andExpect(status().isOk())
                .andExpect(content().string(containsString("やまだ たろう")))
                .andExpect(content().string(containsString("メモ")))
                .andExpect(content().string(not(containsString("name=\"note\""))));
        // 一覧にフリガナを出し、キーワードでフリガナも探す
        getAs("stf", "/students?q=さとう").andExpect(content().string(containsString("1 件")))
                .andExpect(content().string(containsString("さとう はなこ")));
        getAs("stf", "/students?q=たかはし じぇい").andExpect(content().string(containsString("1 件")));
        // 備考の制御文字（改行のほか）と長さ、フリガナの長さ
        postAs("stf", "/students/S00000009", "familyName", "高橋", "givenName", "三郎", "note", "a\tb")
                .andExpect(flash().attribute("message", "備考に、タブなどの制御文字は使えません（改行は使えます）。"));
        postAs("stf", "/students/S00000009", "familyName", "高橋", "givenName", "三郎", "note", "あ".repeat(1001))
                .andExpect(flash().attribute("message", "備考は 1000 文字までです。"));
        postAs("stf", "/students/S00000009", "familyName", "高橋", "givenName", "三郎",
                "familyNameKana", "か".repeat(101))
                .andExpect(flash().attribute("message", "フリガナは、それぞれ 100 文字までです。"));
        // 1000 文字の備考（改行は 1 文字で数える）は保存できる
        postAs("stf", "/students/S00000009", "familyName", "高橋", "givenName", "J 三郎",
                "note", "あ".repeat(499) + "\r\n" + "い".repeat(500))
                .andExpect(flash().attribute("message", "基本情報を変更しました。"));

        // 年度ごとの属性：木にある組み合わせだけ保存する
        postAs("stf", "/students/S00000009/years", "fiscalYear", "2026", "attr_01", "K", "attr_02", "D1")
                .andExpect(flash().attribute("message", "2026 年度の属性を保存しました。"));
        postAs("stf", "/students/S00000009/years", "fiscalYear", "2026", "attr_01", "K", "attr_02", "D2")
                .andExpect(flash().attribute("message", "属性の組み合わせが、属性の木にありません：蒲田 → 機械科"));
        postAs("stf", "/students/S00000009/years", "fiscalYear", "2026", "attr_01", "D1")
                .andExpect(flash().attribute("message", "学校 の選択肢にない値です：D1"));
        postAs("stf", "/students/S00000009/years", "fiscalYear", "2026", "attr_01", "OX")
                .andExpect(flash().attribute("message", "学校 の選択肢にない値です：OX"));
        assertThat(jdbc.sql("SELECT attr_02 FROM t_student_attributes WHERE student_code = 'S00000009'"
                + " AND fiscal_year = 2026").query(String.class).single()).isEqualTo("D1");
        // 置き換え（学科をなしにする）と、別の年度の追加
        postAs("stf", "/students/S00000009/years", "fiscalYear", "2026", "attr_01", "K", "attr_02", "");
        postAs("stf", "/students/S00000009/years", "fiscalYear", "2027", "attr_01", "H", "attr_02", "D2");
        assertThat(jdbc.sql("SELECT COALESCE(attr_02, 'NULL') FROM t_student_attributes"
                + " WHERE student_code = 'S00000009' AND fiscal_year = 2026").query(String.class).single())
                .isEqualTo("NULL");
        getAs("stf", "/students/S00000009").andExpect(status().isOk())
                .andExpect(content().string(containsString("2027 年度")));
        postAs("stf", "/students/S00000009/years/2027/delete")
                .andExpect(flash().attribute("message", "2027 年度の属性を削除しました。"));

        // 削除（属性もいっしょに消える）
        postAs("stf", "/students/S00000009/delete").andExpect(redirectedUrl("/students"));
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE student_code = 'S00000009'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM t_student_attributes WHERE student_code = 'S00000009'")).isZero();
    }

    @Test
    void staffFiltersStudentsByAttributes() throws Exception {
        // 学生の属性：attr_01 学校、attr_02 学科。S00000001 は 2025 年度に蒲田・情報処理科、2026 年度に北海道・機械科
        jdbc.sql("""
                INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02) VALUES
                  ('NEEC', 'S00000001', 2025, 'K', 'D1'),
                  ('NEEC', 'S00000001', 2026, 'H', 'D2'),
                  ('NEEC', 'S00000002', 2026, 'K', 'D1')
                ON DUPLICATE KEY UPDATE attr_01 = VALUES(attr_01), attr_02 = VALUES(attr_02)
                """).update();

        // 条件なし：属性のない学生（S00000003）も出す。属性はいちばん新しい年度のもの（選択肢名で出す）
        getAs("stf", "/students").andExpect(status().isOk())
                .andExpect(content().string(containsString("3 件")))
                .andExpect(content().string(containsString("<td>北海道</td>")))
                .andExpect(content().string(containsString("<td>機械科</td>")));
        // 蒲田：S00000001（2025 年度）と S00000002
        getAs("stf", "/students?attr_01=K").andExpect(content().string(containsString("2 件")))
                .andExpect(content().string(not(containsString("S00000003"))))
                .andExpect(content().string(not(containsString("<td>北海道</td>"))));
        getAs("stf", "/students?attr_01=H&attr_02=D2").andExpect(content().string(containsString("1 件")))
                .andExpect(content().string(containsString("S00000001")));
        // 年度の違う行どうしで条件を混ぜない（蒲田は 2025 年度、機械科は 2026 年度）
        getAs("stf", "/students?attr_01=K&attr_02=D2").andExpect(content().string(containsString("0 件")));
        // キーワードといっしょに
        getAs("stf", "/students?q=山田&attr_01=K").andExpect(content().string(containsString("1 件")));
        // 他のテナントの選択肢では何も出ない。定義のない属性の列は条件にしない
        getAs("stf", "/students?attr_01=OX").andExpect(content().string(containsString("0 件")));
        getAs("stf", "/students?attr_09=K").andExpect(content().string(containsString("3 件")));
    }

    @Test
    void enrolledStudentIsNotRemoved() throws Exception {
        // 履修している講義の属性は、選択肢名（t_attribute_values.value_name）で出す。期の名前をプログラムで作らない
        getAs("adm", "/students/S00000001").andExpect(status().isOk())
                .andExpect(content().string(containsString("プログラミング")))
                .andExpect(content().string(containsString("<td>蒲田</td>")))
                .andExpect(content().string(containsString("<td>情報処理科</td>")))
                .andExpect(content().string(not(containsString("後期"))));
        postAs("adm", "/students/S00000001/delete").andExpect(redirectedUrl("/students/S00000001"))
                .andExpect(flash().attribute("message",
                        "S00000001 は履修している講義があるため、削除できません。先に講義の履修者から削除してください。"));
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE student_code = 'S00000001'")).isEqualTo(1);
    }

    @Test
    void teacherSeesOnlyStudentsOfOwnLectures() throws Exception {
        // 一般教員（tch。L000000001 の担当で、履修者は S00000001・S00000002）は、担当の講義の履修者だけを見られる。
        // 「学生」のメニューは出す
        jdbc.sql("""
                INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on) VALUES
                  ('NEEC', 'S00000001', 'L000000002', 2026, '2026-10-01')
                """).update();
        getAs("tch", "/students").andExpect(status().isOk())
                .andExpect(content().string(containsString("2 件")))
                .andExpect(content().string(containsString("担当の講義の履修者だけを表示しています")))
                .andExpect(content().string(containsString("S00000001")))
                .andExpect(content().string(not(containsString("S00000003"))))
                .andExpect(content().string(not(containsString("学生を登録する"))))
                .andExpect(content().string(containsString("href=\"/students\"")));
        getAs("tch", "/students?q=S00000003").andExpect(content().string(containsString("0 件")));
        // 詳細は見られるが、変更の欄は出さない。履修している講義は、担当の講義だけを出す
        getAs("tch", "/students/S00000001").andExpect(status().isOk())
                .andExpect(content().string(containsString("L000000001")))
                .andExpect(content().string(not(containsString("L000000002"))))
                .andExpect(content().string(not(containsString("氏名を変更"))))
                .andExpect(content().string(not(containsString("この学生を削除"))));
        getAs("stf", "/students/S00000001").andExpect(content().string(containsString("L000000002")));
        // 担当の講義の履修者でない学生は、存在しないものとして 404
        getAs("tch", "/students/S00000003").andExpect(status().isNotFound());
        // 担当の講義がなければ、だれも見られない
        getAs("tch2", "/students").andExpect(content().string(containsString("0 件")));
        getAs("tch2", "/students/S00000001").andExpect(status().isNotFound());
        // 登録・変更・削除はできない（403）
        assertCannotEditStudents("tch");
    }

    @Test
    void managerSeesAllStudentsButCannotEdit() throws Exception {
        // 管理職教員（mgr）は、すべての学生を見られるが、登録・変更・削除はできない
        getAs("mgr", "/students").andExpect(status().isOk())
                .andExpect(content().string(containsString("3 件")))
                .andExpect(content().string(not(containsString("担当の講義の履修者だけ"))))
                .andExpect(content().string(not(containsString("学生を登録する"))));
        getAs("mgr", "/students/S00000003").andExpect(status().isOk())
                .andExpect(content().string(not(containsString("氏名を変更"))))
                .andExpect(content().string(not(containsString("年度を追加"))))
                .andExpect(content().string(not(containsString("この学生を削除"))));
        assertCannotEditStudents("mgr");
    }

    private void assertCannotEditStudents(String userId) throws Exception {
        getAs(userId, "/students/new").andExpect(status().isForbidden());
        postAs(userId, "/students", "studentCode", "S00000009", "familyName", "高橋", "givenName", "次郎",
                "fiscalYear", "2026").andExpect(status().isForbidden());
        postAs(userId, "/students/S00000001", "familyName", "変更", "givenName", "した").andExpect(status().isForbidden());
        postAs(userId, "/students/S00000001/years", "fiscalYear", "2026").andExpect(status().isForbidden());
        postAs(userId, "/students/S00000001/years/2026/delete").andExpect(status().isForbidden());
        postAs(userId, "/students/S00000003/delete").andExpect(status().isForbidden());
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE tenant_code = 'NEEC'")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE family_name = '変更'")).isZero();
    }

    @Test
    void otherTenantStudentIsNotFound() throws Exception {
        getAs("adm", "/students/SX0000001").andExpect(status().isNotFound());
        postAs("adm", "/students/SX0000001", "familyName", "変更", "givenName", "した").andExpect(status().isNotFound());
        postAs("adm", "/students/SX0000001/delete").andExpect(status().isNotFound());
        postAs("adm", "/students/SX0000001/years", "fiscalYear", "2026").andExpect(status().isNotFound());
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE student_code = 'SX0000001' AND family_name = '他校'"))
                .isEqualTo(1);
    }

    @Test
    void studentCodeRuleComesFromTenant() throws Exception {
        // 入力欄の説明と文字数の上限も、テナントのルールから作る。pattern は付けない（全角で入れても、サーバーで半角にするため）
        getAs("stf", "/students/new")
                .andExpect(content().string(containsString("半角英数字と - _ の 9 文字")))
                .andExpect(content().string(not(containsString("pattern="))))
                .andExpect(content().string(containsString("maxlength=\"9\"")));

        // ルールを変えると、次の入力からそのルールでチェックする
        jdbc.sql("UPDATE t_tenants SET student_code_lengths = '1,2,3,4,5,6,7,8,9,10,11,12'"
                + " WHERE tenant_code = 'NEEC'").update();
        getAs("stf", "/students/new")
                .andExpect(content().string(containsString("半角英数字と - _ の 12 文字以内")));
        // "new"・"upload" は詳細の画面の URL とぶつかるので使えない。全角の英数字は半角にしてから確かめる
        postAs("stf", "/students", "studentCode", "NEW", "familyName", "高橋", "givenName", "次郎",
                "fiscalYear", "2026")
                .andExpect(content().string(containsString("学籍番号「NEW」は、画面の URL に使うため使えません（new・upload）。")));
        // 先頭は半角英数字だけ
        postAs("stf", "/students", "studentCode", "-A2", "familyName", "高橋", "givenName", "次郎",
                "fiscalYear", "2026")
                .andExpect(content().string(containsString("学籍番号「-A2」は、先頭を半角英数字にしてください（記号では始められません）。")));
        postAs("stf", "/students", "studentCode", "Ａ２", "familyName", "高橋", "givenName", "次郎",
                "fiscalYear", "2026")
                .andExpect(redirectedUrl("/students"));
        postAs("stf", "/students", "studentCode", "A1", "familyName", "高橋", "givenName", "次郎",
                "fiscalYear", "2026")
                .andExpect(redirectedUrl("/students"));
        // "-" と "_" も使える
        postAs("stf", "/students", "studentCode", "A-1_2", "familyName", "高橋", "givenName", "次郎",
                "fiscalYear", "2026")
                .andExpect(redirectedUrl("/students"));
        getAs("stf", "/students/A-1_2").andExpect(status().isOk());
        postAs("stf", "/students", "studentCode", "A".repeat(12), "familyName", "高橋", "givenName", "次郎",
                "fiscalYear", "2026")
                .andExpect(redirectedUrl("/students"));
        postAs("stf", "/students", "studentCode", "A".repeat(13), "familyName", "高橋", "givenName", "次郎",
                "fiscalYear", "2026")
                .andExpect(content().string(containsString("学籍番号は半角英数字と - _ の 12 文字以内で入力してください。")));

        // 別のテナント（OTHER）は既定値の 30 文字までの可変長
        mvc.perform(post("/students").with(TestLogin.as("OTHER", "oadm")).with(csrf())
                .param("studentCode", "B".repeat(30)).param("familyName", "a").param("givenName", "b").param("fiscalYear", "2026"))
                .andExpect(redirectedUrl("/students"));
        mvc.perform(post("/students").with(TestLogin.as("OTHER", "oadm")).with(csrf())
                .param("studentCode", "B".repeat(31)).param("familyName", "a").param("givenName", "b").param("fiscalYear", "2026"))
                .andExpect(content().string(containsString("学籍番号は半角英数字と - _ の 30 文字以内で入力してください。")));
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE tenant_code = 'OTHER' AND CHAR_LENGTH(student_code) = 30"))
                .isEqualTo(1);
    }

    @Test
    void studentIsRegisteredWithAttributes() throws Exception {
        // 1 ページ目は学生の情報（学籍番号・氏名）だけ。年度・属性の欄は出さない
        getAs("stf", "/students/new").andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"studentCode\"")))
                .andExpect(content().string(not(containsString("name=\"fiscalYear\""))))
                .andExpect(content().string(not(containsString("name=\"attr_01\""))))
                .andExpect(content().string(containsString("次へ →")));
        // 「次へ」で 2 ページ目に、このテナントの学生の属性（学校・学科）の欄と年度の欄を出す。DB にはまだ書き込まない
        postAs("stf", "/students/new", "studentCode", "S00000009", "familyName", "高橋", "givenName", "次郎")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"fiscalYear\"")))
                .andExpect(content().string(containsString("name=\"attr_01\"")))
                .andExpect(content().string(containsString("name=\"attr_02\"")))
                .andExpect(content().string(not(containsString("name=\"attr_03\""))))
                .andExpect(content().string(containsString("情報処理科")))
                // 手順は「1. 基本情報」「2. 属性情報」。属性を選んでいなければ、登録の前に確かめる（confirm-attributes.js）
                .andExpect(content().string(containsString("2. 属性情報")))
                .andExpect(content().string(containsString("data-confirm-empty-attributes")))
                // 年度は属性ではないので、属性の欄（fieldset）の中には出さず、基本情報の下に出す
                .andExpect(content().string(matchesRegex("(?s).*</dl>\\s*<form.*")))
                .andExpect(content().string(matchesRegex("(?s).*<dd><input type=\"number\" id=\"fiscalYear\" name=\"fiscalYear\" form=\"new-[a-z]+-form\".*")))
                .andExpect(content().string(containsString("type=\"hidden\" name=\"studentCode\" value=\"S00000009\"")));
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE student_code = 'S00000009'")).isZero();

        // 2 ページ目の「登録」で、氏名と属性をいっしょに登録する
        postAs("stf", "/students", "studentCode", "S00000009", "familyName", "高橋", "givenName", "次郎",
                "fiscalYear", "2026", "attr_01", "K", "attr_02", "D1")
                .andExpect(redirectedUrl("/students"));
        assertThat(jdbc.sql("SELECT CONCAT(fiscal_year, '/', attr_01, '/', attr_02) FROM t_student_attributes"
                + " WHERE tenant_code = 'NEEC' AND student_code = 'S00000009'").query(String.class).single())
                .isEqualTo("2026/K/D1");
        getAs("stf", "/students/S00000009").andExpect(content().string(containsString("2026 年度")));

        // 属性を選ばなくても、年度の行は作る（属性は NULL）
        postAs("stf", "/students", "studentCode", "S00000010", "familyName", "高橋", "givenName", "三郎",
                "fiscalYear", "2027", "attr_01", "", "attr_02", "")
                .andExpect(redirectedUrl("/students"));
        assertThat(count("SELECT COUNT(*) FROM t_student_attributes WHERE student_code = 'S00000010'"
                + " AND fiscal_year = 2027 AND attr_01 IS NULL AND attr_02 IS NULL")).isEqualTo(1);

        // 年度なし・木にない組み合わせ・選択肢にない値は、学生も属性も登録せず、入力を残して出し直す
        postAs("stf", "/students", "studentCode", "S00000011", "familyName", "高橋", "givenName", "四郎",
                "fiscalYear", "", "attr_01", "K")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("年度は 2000〜2100 の数字で入力してください。")))
                .andExpect(content().string(containsString("value=\"S00000011\"")));
        postAs("stf", "/students", "studentCode", "S00000011", "familyName", "高橋", "givenName", "四郎",
                "fiscalYear", "2026", "attr_01", "K", "attr_02", "D2")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("属性の組み合わせが、属性の木にありません：蒲田 → 機械科")))
                .andExpect(content().string(containsString("value=\"2026\"")))
                .andExpect(content().string(containsString("<option value=\"K\" selected=\"selected\"")));
        postAs("stf", "/students", "studentCode", "S00000011", "familyName", "高橋", "givenName", "四郎",
                "fiscalYear", "2026", "attr_01", "OX")
                .andExpect(content().string(containsString("学校 の選択肢にない値です：OX")));
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE student_code = 'S00000011'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM t_student_attributes WHERE student_code = 'S00000011'")).isZero();

        // 同じ学籍番号なら、属性も入れない（もとの属性はそのまま）
        postAs("stf", "/students", "studentCode", "S00000009", "familyName", "高橋", "givenName", "次郎",
                "fiscalYear", "2028", "attr_01", "H")
                .andExpect(content().string(containsString("すでに登録されています")));
        assertThat(count("SELECT COUNT(*) FROM t_student_attributes WHERE student_code = 'S00000009'")).isEqualTo(1);
    }

    @Test
    void firstPageIsCheckedBeforeSecondPage() throws Exception {
        // 1 ページ目の項目が正しくなければ、2 ページ目に進ませない。すでにある学籍番号（大文字・小文字だけが違うものも）も
        for (String code : new String[] { "S00000001", "s00000001" }) {
            postAs("stf", "/students/new", "studentCode", code, "familyName", "高橋", "givenName", "次郎")
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("学籍番号 " + code + " はすでに登録されています。")))
                    .andExpect(content().string(not(containsString("name=\"attr_01\""))));
        }
        postAs("stf", "/students/new", "studentCode", "S00000011", "familyName", " ", "givenName", "次郎")
                .andExpect(content().string(containsString("姓と名を入力してください")));

        // 「← 戻る」で、1 ページ目の値と、2 ページ目の年度・属性を残して 1 ページ目に戻る。もう一度「次へ」で、そのまま 2 ページ目を出す
        postAs("stf", "/students/new/back", "studentCode", "S00000011", "familyName", "高橋", "givenName", "四郎",
                "fiscalYear", "2026", "attr_01", "K")
                .andExpect(content().string(containsString("次へ →")))
                .andExpect(content().string(containsString("value=\"S00000011\"")))
                .andExpect(content().string(containsString("type=\"hidden\" name=\"fiscalYear\" value=\"2026\"")))
                .andExpect(content().string(containsString("type=\"hidden\" name=\"attr_01\" value=\"K\"")));
        postAs("stf", "/students/new", "studentCode", "S00000011", "familyName", "高橋", "givenName", "四郎",
                "fiscalYear", "2026", "attr_01", "K")
                .andExpect(content().string(containsString("value=\"2026\"")))
                .andExpect(content().string(containsString("<option value=\"K\" selected=\"selected\"")));
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE student_code = 'S00000011'")).isZero();

        // 2 ページ目の hidden の値を書き換えて送っても、もう一度チェックして 1 ページ目に戻す
        postAs("stf", "/students", "studentCode", "S.1", "familyName", "高橋", "givenName", "四郎", "fiscalYear", "2026")
                .andExpect(content().string(containsString("学籍番号は")))
                .andExpect(content().string(containsString("次へ →")));
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE student_code = 'S.1'")).isZero();

        // 1 ページ目・2 ページ目は、事務職員・管理者だけ
        postAs("tch", "/students/new", "studentCode", "S00000011", "familyName", "高橋", "givenName", "四郎")
                .andExpect(status().isForbidden());
        postAs("tch", "/students/new/back", "studentCode", "S00000011").andExpect(status().isForbidden());
    }

    @Test
    void registrationFormFollowsEachTenantsAttributes() throws Exception {
        // OTHER は学生の属性を 3 つ（attr_02・attr_05・attr_07。木はない）にする。NEEC（2 つ）と同じコードで動く
        jdbc.sql("""
                INSERT INTO t_attribute_values (tenant_code, value_code, value_set_no, value_name, display_order) VALUES
                  ('OTHER', 'OA', 2, '他校の課程', 1),
                  ('OTHER', 'OB', 5, '他校の学年', 1),
                  ('OTHER', 'OC', 7, '他校のコース', 1)
                """).update();
        jdbc.sql("""
                INSERT INTO t_attribute_definitions (tenant_code, target_type, attr_no, attr_name, value_set_no, display_order) VALUES
                  ('OTHER', 'STUDENT', 2, '課程', 2, 1),
                  ('OTHER', 'STUDENT', 5, '学年', 5, 2),
                  ('OTHER', 'STUDENT', 7, 'コース', 7, 3)
                """).update();
        mvc.perform(post("/students/new").with(TestLogin.as("OTHER", "oadm")).with(csrf())
                .param("studentCode", "B1").param("familyName", "a").param("givenName", "b"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"attr_02\"")))
                .andExpect(content().string(containsString("name=\"attr_05\"")))
                .andExpect(content().string(containsString("name=\"attr_07\"")))
                .andExpect(content().string(not(containsString("name=\"attr_01\""))))
                .andExpect(content().string(containsString("他校のコース")))
                .andExpect(content().string(not(containsString("情報処理科"))));
        // 定義のない属性（attr_01）を送っても入れない。別のテナントの選択肢は使えない
        mvc.perform(post("/students").with(TestLogin.as("OTHER", "oadm")).with(csrf())
                .param("studentCode", "B1").param("familyName", "a").param("givenName", "b")
                .param("fiscalYear", "2026").param("attr_02", "OA").param("attr_05", "OB").param("attr_07", "K"))
                .andExpect(content().string(containsString("コース の選択肢にない値です：K")));
        mvc.perform(post("/students").with(TestLogin.as("OTHER", "oadm")).with(csrf())
                .param("studentCode", "B1").param("familyName", "a").param("givenName", "b")
                .param("fiscalYear", "2026").param("attr_01", "K").param("attr_02", "OA").param("attr_05", "OB")
                .param("attr_07", "OC"))
                .andExpect(redirectedUrl("/students"));
        assertThat(jdbc.sql("SELECT CONCAT_WS('/', fiscal_year, COALESCE(attr_01, '-'), attr_02, attr_05, attr_07)"
                + " FROM t_student_attributes WHERE tenant_code = 'OTHER' AND student_code = 'B1'")
                .query(String.class).single()).isEqualTo("2026/-/OA/OB/OC");
    }

    @Test
    void attributeCodesFromScreenAreStoredInRegisteredForm() throws Exception {
        // 選択肢のコードを小文字で送っても、登録されている形（K・D1）で保存する（登録と、年度の属性の保存）
        postAs("stf", "/students", "studentCode", "S00000009", "familyName", "高橋", "givenName", "次郎",
                "fiscalYear", "2026", "attr_01", "k", "attr_02", "d1")
                .andExpect(redirectedUrl("/students"));
        postAs("stf", "/students/S00000009/years", "fiscalYear", "2027", "attr_01", "h", "attr_02", "d2")
                .andExpect(flash().attribute("message", "2027 年度の属性を保存しました。"));
        assertThat(jdbc.sql("SELECT CONCAT_WS('/', fiscal_year, attr_01, attr_02) FROM t_student_attributes"
                + " WHERE tenant_code = 'NEEC' AND student_code = 'S00000009' ORDER BY fiscal_year")
                .query(String.class).list()).containsExactly("2026/K/D1", "2027/H/D2");
    }
}
