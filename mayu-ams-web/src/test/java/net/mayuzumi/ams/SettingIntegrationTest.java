package net.mayuzumi.ams;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** システム管理者の設定（出席区分、属性の定義・選択肢・属性の木） */
class SettingIntegrationTest extends IntegrationTestBase {

    private static final String STATUSES = "/settings/attendance-statuses";
    private static final String ATTRIBUTES = "/settings/attributes";

    @Test
    void adminManagesAttendanceStatuses() throws Exception {
        // 行ごとの入力欄は、form 属性でその行の「変更」のフォームにつながる
        getAs("adm", STATUSES).andExpect(status().isOk())
                .andExpect(content().string(containsString("欠席")))
                .andExpect(content().string(containsString("form=\"f-002\"")))
                .andExpect(content().string(containsString("id=\"f-002\"")));

        postAs("adm", STATUSES, "statusCode", "003", "statusName", "遅刻", "countsAsAttended", "true",
                "countsAsRequired", "true", "displayOrder", "3")
                .andExpect(flash().attribute("message", "003 を追加しました。"));
        postAs("adm", STATUSES, "statusCode", "003", "statusName", "遅刻", "displayOrder", "3")
                .andExpect(flash().attribute("error", "出席区分コード 003 はすでにあります。"));
        // 大文字・小文字だけが違うコードも同じとみなす
        postAs("adm", STATUSES, "statusCode", "a-1", "statusName", "テスト", "displayOrder", "9")
                .andExpect(flash().attribute("message", "a-1 を追加しました。"));
        postAs("adm", STATUSES, "statusCode", "A-1", "statusName", "テスト", "displayOrder", "9")
                .andExpect(flash().attribute("error", "出席区分コード A-1 はすでにあります。"));
        for (String code : new String[] { "03", "0.3", "0003" }) {
            postAs("adm", STATUSES, "statusCode", code, "statusName", "遅刻", "displayOrder", "3")
                    .andExpect(flash().attribute("error", "出席区分コードは半角英数字と - _ の 3 文字で入力してください。"));
        }

        // 変更（チェックを外すと false）
        postAs("adm", STATUSES + "/003", "statusName", "遅刻（変更）", "countsAsRequired", "true", "displayOrder", "4");
        assertThat(jdbc.sql("SELECT CONCAT(status_name, '/', counts_as_attended, '/', counts_as_required, '/',"
                + " display_order) FROM t_attendance_statuses WHERE tenant_code = 'NEEC' AND status_code = '003'")
                .query(String.class).single()).isEqualTo("遅刻（変更）/0/1/4");

        // 削除：使っていない区分だけ。未入力（000）は削除できない
        // 一覧のチェックボックスで選んだものを、まとめて削除する。コードの大文字・小文字が違っても削除できる
        postAs("adm", STATUSES + "/selected/delete", "statusCodes", "003", "statusCodes", "A-1")
                .andExpect(flash().attribute("message", "2 件の出席区分を削除しました。"));
        postAs("adm", STATUSES + "/selected/delete", "statusCodes", "000")
                .andExpect(flash().attribute("message",
                        "0 件の出席区分を削除しました。 000 は、未入力の区分か、出席で使っているため、削除できませんでした。"));
        // DB が同じとみなす別の書き方（全角）の 000 も、未入力なので削除できない（出席で使っていなくても）
        assertThat(count("SELECT COUNT(*) FROM t_attendances WHERE tenant_code = 'NEEC' AND status_code = '000'")).isZero();
        postAs("adm", STATUSES + "/selected/delete", "statusCodes", "０００")
                .andExpect(flash().attribute("message",
                        "0 件の出席区分を削除しました。 ０００ は、未入力の区分か、出席で使っているため、削除できませんでした。"));
        assertThat(count("SELECT COUNT(*) FROM t_attendance_statuses WHERE tenant_code = 'NEEC' AND status_code = '000'"))
                .isEqualTo(1);
        // 何も選ばないと、何もしない
        postAs("adm", STATUSES + "/selected/delete")
                .andExpect(flash().attribute("message", "削除する出席区分を選んでください。"));
        postAs("adm", "/lectures/L000000001/periods", "lectureDate", "2026-10-05", "periodNo", "1");
        postAs("adm", "/lectures/L000000001/periods/2026-10-05/1", "status_S00000001", "002");
        postAs("adm", STATUSES + "/selected/delete", "statusCodes", "002")
                .andExpect(flash().attribute("message",
                        "0 件の出席区分を削除しました。 002 は、未入力の区分か、出席で使っているため、削除できませんでした。"));
        assertThat(count("SELECT COUNT(*) FROM t_attendance_statuses WHERE tenant_code = 'NEEC'")).isEqualTo(3);

        // 他のテナントの区分は変えられない
        postAs("adm", STATUSES + "/901", "statusName", "x", "displayOrder", "1").andExpect(status().isNotFound());
        postAs("adm", STATUSES + "/selected/delete", "statusCodes", "901")
                .andExpect(flash().attribute("message", "0 件の出席区分を削除しました。 901 は、ありません。"));
        assertThat(count("SELECT COUNT(*) FROM t_attendance_statuses WHERE status_code = '901'")).isEqualTo(1);
    }

    @Test
    void attendanceStatusFlagsAreSavedInScreenOrder() throws Exception {
        // 画面：6 つのフラグの列を、出席すべき時限 → 出席 → 欠席 → 遅刻 → 早退 → 未入力 の順に出す（一覧と追加の欄）
        String flags = "出席すべき時限に数える.*出席として数える.*欠席として数える.*遅刻として数える.*早退として数える.*未入力として数える";
        getAs("adm", STATUSES).andExpect(status().isOk())
                .andExpect(content().string(matchesPattern(
                        "(?s).*<thead>.*" + flags + ".*<th>表示色</th>.*</thead>.*<h2>出席区分を追加</h2>.*" + flags + ".*")))
                .andExpect(content().string(containsString("name=\"countsAsUnrecorded\"")));

        // 追加：チェックしたものだけ TRUE
        postAs("adm", STATUSES, "statusCode", "003", "statusName", "遅刻", "countsAsRequired", "true",
                "countsAsAttended", "true", "countsAsLate", "true", "displayOrder", "3")
                .andExpect(flash().attribute("message", "003 を追加しました。"));
        assertThat(flags("003")).isEqualTo("1/1/0/1/0/0");
        postAs("adm", STATUSES, "statusCode", "004", "statusName", "全部", "countsAsRequired", "true",
                "countsAsAbsent", "true", "countsAsEarly", "true", "countsAsUnrecorded", "true", "displayOrder", "4");
        assertThat(flags("004")).isEqualTo("1/0/1/0/1/1");

        // 出席と欠席、遅刻と早退は両方には付けられない（追加も変更も、保存しない）
        String attendedAbsent = "「出席として数える」と「欠席として数える」は、どちらか一方だけにチェックを入れてください。";
        String lateEarly = "「遅刻として数える」と「早退として数える」は、どちらか一方だけにチェックを入れてください。";
        postAs("adm", STATUSES, "statusCode", "005", "statusName", "両方", "countsAsAttended", "true",
                "countsAsAbsent", "true", "displayOrder", "5").andExpect(flash().attribute("error", attendedAbsent));
        postAs("adm", STATUSES, "statusCode", "005", "statusName", "両方", "countsAsLate", "true",
                "countsAsEarly", "true", "displayOrder", "5").andExpect(flash().attribute("error", lateEarly));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM t_attendance_statuses WHERE tenant_code = 'NEEC' AND status_code = '005'")
                .query(Integer.class).single()).isZero();
        postAs("adm", STATUSES + "/004", "statusName", "全部", "countsAsAttended", "true", "countsAsAbsent", "true",
                "displayOrder", "4").andExpect(flash().attribute("error", attendedAbsent));
        postAs("adm", STATUSES + "/004", "statusName", "全部", "countsAsLate", "true", "countsAsEarly", "true",
                "displayOrder", "4").andExpect(flash().attribute("error", lateEarly));
        assertThat(flags("004")).isEqualTo("1/0/1/0/1/1");
        // 画面：組になるチェックボックスに印（片方を入れたらもう片方を外すスクリプト）
        getAs("adm", STATUSES).andExpect(content().string(containsString(
                        "name=\"countsAsAbsent\" value=\"true\" data-exclusive=\"attended-absent\"")))
                .andExpect(content().string(containsString(
                        "name=\"countsAsEarly\" value=\"true\" data-exclusive=\"late-early\"")))
                .andExpect(content().string(containsString("/js/attendance-statuses.js")));

        // 変更：チェックを外すと FALSE。ほかの組み合わせ（出席と遅刻など）は確かめない
        postAs("adm", STATUSES + "/004", "statusName", "全部", "countsAsAttended", "true", "countsAsLate", "true",
                "displayOrder", "4").andExpect(flash().attribute("message", "004 を変更しました。"));
        assertThat(flags("004")).isEqualTo("0/1/0/1/0/0");
        // 未入力 000：ほかのフラグは変えられる（「未入力として数える」を付けて送る）
        postAs("adm", STATUSES + "/000", "statusName", "未入力", "countsAsAbsent", "true", "countsAsUnrecorded", "true",
                "displayOrder", "0").andExpect(flash().attribute("message", "000 を変更しました。"));
        assertThat(flags("000")).isEqualTo("0/0/1/0/0/1");
        // 「未入力として数える」を外して送ると、保存しない（ほかのフラグ・名前も変わらない）
        String locked = "未入力（000）の「未入力として数える」は外せません。";
        postAs("adm", STATUSES + "/000", "statusName", "未入力X", "displayOrder", "0")
                .andExpect(flash().attribute("error", locked));
        // 登録されている形と違う書き方の URL（全角）でも、すり抜けない
        postAs("adm", STATUSES + "/０００", "statusName", "未入力X", "displayOrder", "0")
                .andExpect(flash().attribute("error", locked));
        assertThat(flags("000")).isEqualTo("0/0/1/0/0/1");
        assertThat(jdbc.sql("SELECT status_name FROM t_attendance_statuses WHERE tenant_code = 'NEEC' AND status_code = '000'")
                .query(String.class).single()).isEqualTo("未入力");
        // ほかの区分は外せる
        postAs("adm", STATUSES + "/004", "statusName", "全部", "countsAsUnrecorded", "true", "displayOrder", "4");
        postAs("adm", STATUSES + "/004", "statusName", "全部", "displayOrder", "4")
                .andExpect(flash().attribute("message", "004 を変更しました。"));
        assertThat(flags("004")).isEqualTo("0/0/0/0/0/0");
        // 画面：000 のチェックボックスは押せる（disabled にしない）が、外せない印（data-locked）と理由が付く。ほかの区分には付かない
        getAs("adm", STATUSES).andExpect(content().string(matchesPattern(
                "(?s).*name=\"countsAsUnrecorded\"(?=[^>]*form=\"f-000\")(?=[^>]*data-locked=\"" + locked + "\")(?=[^>]*checked=\"checked\")[^>]*>.*")))
                .andExpect(content().string(not(containsString("disabled"))))
                .andExpect(content().string(not(matchesPattern("(?s).*form=\"f-004\"[^>]*data-locked.*"))))
                .andExpect(content().string(not(matchesPattern("(?s).*data-locked[^>]*form=\"f-004\".*"))))
                .andExpect(content().string(containsString("未入力（<span>000</span>）は出席の初期値なので削除できません。「未入力として数える」も外せません。")));
    }

    private String flags(String statusCode) {
        return jdbc.sql("SELECT CONCAT_WS('/', counts_as_required, counts_as_attended, counts_as_absent, counts_as_late,"
                + " counts_as_early, counts_as_unrecorded) FROM t_attendance_statuses"
                + " WHERE tenant_code = 'NEEC' AND status_code = :code")
                .param("code", statusCode).query(String.class).single();
    }

    @Test
    void attendanceStatusColorIsChosenFromThePaletteOrLeftEmpty() throws Exception {
        // 画面：表示色の列、色の欄（パレットの見本は datalist）、「色なし」、札に色を付けるスクリプト
        getAs("adm", STATUSES).andExpect(status().isOk())
                .andExpect(content().string(containsString("<th>表示色</th><th>表示順</th>")))
                .andExpect(content().string(containsString("<datalist id=\"status-colors\">")))
                .andExpect(content().string(containsString("<option value=\"#d9f2dc\">")))
                .andExpect(content().string(containsString("name=\"noColor\"")))
                .andExpect(content().string(containsString("/js/status-colors.js")));

        // 追加：ブラウザーは小文字で送ってくるので、大文字にそろえて保存する。「色なし」・色の欄がないときは NULL
        postAs("adm", STATUSES, "statusCode", "003", "statusName", "遅刻", "displayColor", "#fff1bf",
                "displayOrder", "3").andExpect(flash().attribute("message", "003 を追加しました。"));
        postAs("adm", STATUSES, "statusCode", "004", "statusName", "早退", "displayColor", "#ffe0c2", "noColor", "true",
                "displayOrder", "4").andExpect(flash().attribute("message", "004 を追加しました。"));
        postAs("adm", STATUSES, "statusCode", "005", "statusName", "公欠", "displayOrder", "5")
                .andExpect(flash().attribute("message", "005 を追加しました。"));
        assertThat(colors()).isEqualTo("000:-/001:-/002:-/003:#FFF1BF/004:-/005:-");
        // 色が付いた区分は、色の欄にその色（小文字）を入れ、「色なし」のチェックを外して出す
        getAs("adm", STATUSES).andExpect(content().string(containsString("value=\"#fff1bf\"")));

        // 変更：色を付ける・変える・外す
        postAs("adm", STATUSES + "/002", "statusName", "欠席", "countsAsRequired", "true", "displayColor", "#FBD9D9",
                "displayOrder", "2").andExpect(flash().attribute("message", "002 を変更しました。"));
        postAs("adm", STATUSES + "/003", "statusName", "遅刻", "displayColor", " #e6e6e6 ", "displayOrder", "3");
        postAs("adm", STATUSES + "/005", "statusName", "公欠", "displayColor", "#d6e6fb", "displayOrder", "5");
        postAs("adm", STATUSES + "/005", "statusName", "公欠", "displayColor", "#d6e6fb", "noColor", "true",
                "displayOrder", "5");
        assertThat(colors()).isEqualTo("000:-/001:-/002:#FBD9D9/003:#E6E6E6/004:-/005:-");

        // #RRGGBB の形でなければ、追加も変更もしない
        for (String bad : new String[] { "red", "#fff", "#12345G", "#1234567", "rgb(1,2,3)", "＃ＦＦＦＦＦＦ" }) {
            postAs("adm", STATUSES + "/002", "statusName", "欠席", "displayColor", bad, "displayOrder", "2")
                    .andExpect(flash().attribute("error", "表示色は #RRGGBB の形（例：#D9F2DC）で選んでください。"));
            postAs("adm", STATUSES, "statusCode", "009", "statusName", "x", "displayColor", bad, "displayOrder", "9")
                    .andExpect(flash().attribute("error", "表示色は #RRGGBB の形（例：#D9F2DC）で選んでください。"));
        }
        assertThat(colors()).isEqualTo("000:-/001:-/002:#FBD9D9/003:#E6E6E6/004:-/005:-");

        // DB の確認制約でも、形の違う色は入らない
        assertThatThrownBy(() -> jdbc.sql("UPDATE t_attendance_statuses SET display_color = 'red'"
                + " WHERE tenant_code = 'NEEC' AND status_code = '002'").update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // NEEC の出席区分の表示色（コード順。色なしは -）
    private String colors() {
        return jdbc.sql("SELECT GROUP_CONCAT(status_code, ':', COALESCE(display_color, '-') ORDER BY status_code"
                + " SEPARATOR '/') FROM t_attendance_statuses WHERE tenant_code = 'NEEC'").query(String.class).single();
    }

    @Test
    void adminManagesAttributeDefinitionsAndValues() throws Exception {
        getAs("adm", ATTRIBUTES).andExpect(status().isOk())
                .andExpect(content().string(containsString("情報処理科")));

        // 定義：追加・変更・削除
        postAs("adm", ATTRIBUTES + "/definitions", "targetType", "LECTURE", "attrNo", "5", "attrName", "コース",
                "displayOrder", "3", "valueSetNo", "5")
                .andExpect(flash().attribute("message", "属性を追加しました。"));
        postAs("adm", ATTRIBUTES + "/definitions", "targetType", "LECTURE", "attrNo", "5", "attrName", "コース",
                "displayOrder", "3", "valueSetNo", "5")
                .andExpect(flash().attribute("message", "講義の属性 5 はすでにあります。"));
        postAs("adm", ATTRIBUTES + "/definitions/LECTURE/5", "attrName", "コース名", "displayOrder", "4",
                "valueSetNo", "6")
                .andExpect(flash().attribute("message", "属性を変更しました。"));
        postAs("adm", ATTRIBUTES + "/definitions/selected/delete", "definitions", "LECTURE:5")
                .andExpect(flash().attribute("message", "1 件の属性を削除しました。"));
        // データがある属性（講義の 3 学校）は、削除も選択肢の属性番号の変更もできない
        postAs("adm", ATTRIBUTES + "/definitions/selected/delete", "definitions", "LECTURE:3")
                .andExpect(flash().attribute("message",
                        "0 件の属性を削除しました。 講義の属性 3 は、データがあるため、削除できませんでした。"));
        postAs("adm", ATTRIBUTES + "/definitions/LECTURE/3", "attrName", "学校", "displayOrder", "1",
                "valueSetNo", "7")
                .andExpect(flash().attribute("message", "データがある属性は、選択肢の属性番号を変えられません。"));
        // 名前の変更はできる
        postAs("adm", ATTRIBUTES + "/definitions/LECTURE/3", "attrName", "校舎", "displayOrder", "1",
                "valueSetNo", "3")
                .andExpect(flash().attribute("message", "属性を変更しました。"));
        // 対象・属性番号の形が正しくない値は、何もしない
        postAs("adm", ATTRIBUTES + "/definitions/selected/delete", "definitions", "TEACHER:3", "definitions", "LECTURE:11")
                .andExpect(flash().attribute("message", "0 件の属性を削除しました。"));
        // 同じ対象の別の属性と、選択肢の属性番号は重ねられない（講義の 4 学科が 4 を使っている）
        String taken = "講義の別の属性が、選択肢の属性番号 4 を使っています（同じ対象の属性どうしで、同じ番号は使えません）。";
        postAs("adm", ATTRIBUTES + "/definitions", "targetType", "LECTURE", "attrNo", "6", "attrName", "コース",
                "displayOrder", "3", "valueSetNo", "4")
                .andExpect(flash().attribute("message", taken));
        postAs("adm", ATTRIBUTES + "/definitions", "targetType", "LECTURE", "attrNo", "6", "attrName", "コース",
                "displayOrder", "3", "valueSetNo", "8")
                .andExpect(flash().attribute("message", "属性を追加しました。"));
        postAs("adm", ATTRIBUTES + "/definitions/LECTURE/6", "attrName", "コース", "displayOrder", "3",
                "valueSetNo", "4")
                .andExpect(flash().attribute("message", taken));
        assertThat(count("SELECT value_set_no FROM t_attribute_definitions"
                + " WHERE tenant_code = 'NEEC' AND target_type = 'LECTURE' AND attr_no = 6")).isEqualTo(8);
        // 学生と講義では、同じ番号を使える
        postAs("adm", ATTRIBUTES + "/definitions", "targetType", "STUDENT", "attrNo", "6", "attrName", "コース",
                "displayOrder", "3", "valueSetNo", "8")
                .andExpect(flash().attribute("message", "属性を追加しました。"));

        // 選択肢：追加・変更・削除。"_" は使えない
        postAs("adm", ATTRIBUTES + "/values", "valueCode", "D4", "valueSetNo", "4", "valueName", "電気科",
                "displayOrder", "4")
                .andExpect(flash().attribute("message", "D4 を追加しました。"));
        postAs("adm", ATTRIBUTES + "/values", "valueCode", "D_5", "valueSetNo", "4", "valueName", "x", "displayOrder", "5")
                .andExpect(flash().attribute("message",
                        "選択肢コードは半角英数字で 30 文字以内にしてください（- や _ は使えません）。"));
        postAs("adm", ATTRIBUTES + "/values", "valueCode", "OX", "valueSetNo", "3", "valueName", "x", "displayOrder", "5")
                .andExpect(flash().attribute("message", "OX を追加しました。"));
        postAs("adm", ATTRIBUTES + "/values/D4", "valueName", "電気電子科", "displayOrder", "5");
        assertThat(jdbc.sql("SELECT value_name FROM t_attribute_values WHERE tenant_code = 'NEEC' AND value_code = 'D4'")
                .query(String.class).single()).isEqualTo("電気電子科");
        postAs("adm", ATTRIBUTES + "/values/selected/delete", "valueCodes", "D4")
                .andExpect(flash().attribute("message", "1 件の選択肢を削除しました。"));
        // 講義のデータ・属性の木で使っている選択肢は削除できない
        postAs("adm", ATTRIBUTES + "/values/selected/delete", "valueCodes", "D1")
                .andExpect(flash().attribute("message",
                        "0 件の選択肢を削除しました。 D1 は、講義・学生のデータか属性の木で使っているため、削除できませんでした。"));
        assertThat(count("SELECT COUNT(*) FROM t_attribute_values WHERE value_code = 'D1'")).isEqualTo(1);
        // 他のテナントの選択肢（OX は OTHER にもある）は消さない
        postAs("adm", ATTRIBUTES + "/values/selected/delete", "valueCodes", "OX")
                .andExpect(flash().attribute("message", "1 件の選択肢を削除しました。"));
        assertThat(count("SELECT COUNT(*) FROM t_attribute_values WHERE value_code = 'OX'")).isEqualTo(1);
    }

    @Test
    void adminManagesAttributeTree() throws Exception {
        getAs("adm", ATTRIBUTES + "/tree").andExpect(status().isOk())
                .andExpect(content().string(containsString("K-D1")));

        postAs("adm", ATTRIBUTES + "/tree", "parentNodeCode", "K", "valueCode", "D3", "displayOrder", "2")
                .andExpect(flash().attribute("message", "K-D3 を追加しました。"));
        postAs("adm", ATTRIBUTES + "/tree", "parentNodeCode", "K", "valueCode", "D3", "displayOrder", "2")
                .andExpect(flash().attribute("message", "K-D3 はすでにあります。"));
        postAs("adm", ATTRIBUTES + "/tree", "parentNodeCode", "", "valueCode", "K", "displayOrder", "1")
                .andExpect(flash().attribute("message", "K はすでにあります。"));
        postAs("adm", ATTRIBUTES + "/tree", "parentNodeCode", "X", "valueCode", "D3", "displayOrder", "1")
                .andExpect(flash().attribute("message", "親のノードか選択肢がありません。"));
        postAs("adm", ATTRIBUTES + "/tree", "parentNodeCode", "K", "valueCode", "OX", "displayOrder", "1")
                .andExpect(flash().attribute("message", "親のノードか選択肢がありません。"));
        postAs("adm", ATTRIBUTES + "/tree/K-D3", "displayOrder", "9");
        assertThat(count("SELECT COUNT(*) FROM t_attribute_nodes WHERE node_code = 'K-D3' AND display_order = 9"))
                .isEqualTo(1);

        // 下にノードがあるノードは削除できない
        postAs("adm", ATTRIBUTES + "/tree/selected/delete", "nodeCodes", "K")
                .andExpect(flash().attribute("message", "0 件のノードを削除しました。"
                        + " K は、下にノードがあるため、削除できませんでした。先に下のノードを削除してください。"));
        postAs("adm", ATTRIBUTES + "/tree/selected/delete", "nodeCodes", "K-D3")
                .andExpect(flash().attribute("message", "1 件のノードを削除しました。"));
        assertThat(count("SELECT COUNT(*) FROM t_attribute_nodes WHERE tenant_code = 'NEEC'")).isEqualTo(4);
    }

    @Test
    void nodeUsedByDataIsKeptAndOutsideCombinationsAreShown() throws Exception {
        // 講義 L000000001 は 蒲田 → 情報処理科（K-D1。講義の属性 3・4）、学生 S00000001 は 北海道 → 機械科（H-D2。学生の属性 1・2）。
        // 講義と学生で属性番号が違っても、木の経路で数える
        jdbc.sql("UPDATE t_student_attributes SET attr_01 = 'H', attr_02 = 'D2'"
                + " WHERE tenant_code = 'NEEC' AND student_code = 'S00000001' AND fiscal_year = 2026").update();
        getAs("adm", ATTRIBUTES + "/tree").andExpect(status().isOk())
                .andExpect(content().string(containsString("ありません（すべての講義・学生の属性の組み合わせが、木にあります）。")))
                // データが使っているノードには、削除のチェックボックスを出さない
                .andExpect(content().string(not(containsString("form=\"delete-nodes\" value=\"K-D1\""))))
                .andExpect(content().string(not(containsString("form=\"delete-nodes\" value=\"H-D2\""))));
        postAs("adm", ATTRIBUTES + "/tree/selected/delete", "nodeCodes", "K-D1", "nodeCodes", "h-d2")
                .andExpect(flash().attribute("message", "0 件のノードを削除しました。 K-D1, h-d2 は、"
                        + "講義・学生のデータがこの組み合わせを使っているため、削除できませんでした。先にデータの属性を変えてください。"));
        assertThat(count("SELECT COUNT(*) FROM t_attribute_nodes WHERE node_code IN ('K-D1', 'H-D2')")).isEqualTo(2);

        // 木にない組み合わせ（SQL で直接入れたときなど）は、木の画面に一覧で出す
        jdbc.sql("UPDATE t_lecture_attributes SET attr_04 = 'D3' WHERE lecture_code = 'L000000001'").update();
        jdbc.sql("UPDATE t_student_attributes SET attr_02 = 'D3' WHERE student_code = 'S00000001'").update();
        getAs("adm", ATTRIBUTES + "/tree")
                .andExpect(content().string(containsString("次の組み合わせは属性の木にありません。")))
                .andExpect(content().string(containsString("蒲田 → 使っていない学科")))
                .andExpect(content().string(containsString("北海道 → 使っていない学科")))
                // 使わなくなったノードは削除できる
                .andExpect(content().string(containsString("form=\"delete-nodes\" value=\"K-D1\"")));

        // 講義の詳細：今の値を選択肢に残して注意を出す。属性を変えずに保存すれば、そのまま残る。変えたら木で確かめる
        getAs("stf", "/lectures/L000000001")
                .andExpect(content().string(containsString(
                        "この講義の属性の組み合わせ（蒲田 → 使っていない学科）は、属性の木にありません。")))
                .andExpect(content().string(containsString(
                        "<option value=\"D3\" selected=\"selected\">使っていない学科（属性の木にない値）</option>")));
        postAs("stf", "/lectures/L000000001", "lectureName", "名前を変えた", "fiscalYear", "2026",
                "attr_03", "K", "attr_04", "D3")
                .andExpect(flash().attribute("message", "講義の情報を変更しました。"));
        assertThat(jdbc.sql("SELECT CONCAT_WS('/', l.lecture_name, la.attr_03, la.attr_04) FROM t_lectures l"
                + " JOIN t_lecture_attributes la ON la.tenant_code = l.tenant_code AND la.lecture_code = l.lecture_code"
                + " WHERE l.tenant_code = 'NEEC' AND l.lecture_code = 'L000000001'").query(String.class).single())
                .isEqualTo("名前を変えた/K/D3");
        postAs("stf", "/lectures/L000000001", "lectureName", "名前を変えた", "fiscalYear", "2026",
                "attr_03", "H", "attr_04", "D3")
                .andExpect(flash().attribute("message", "属性の組み合わせが、属性の木にありません：北海道 → 使っていない学科"));

        // 学生の詳細（年度ごとの属性）も同じ
        getAs("stf", "/students/S00000001")
                .andExpect(content().string(containsString(
                        "この年度の属性の組み合わせ（北海道 → 使っていない学科）は、属性の木にありません。")));
        postAs("stf", "/students/S00000001/years", "fiscalYear", "2026", "attr_01", "H", "attr_02", "D3")
                .andExpect(flash().attribute("message", "2026 年度の属性を保存しました。"));
        postAs("stf", "/students/S00000001/years", "fiscalYear", "2026", "attr_01", "K", "attr_02", "D3")
                .andExpect(flash().attribute("message", "属性の組み合わせが、属性の木にありません：蒲田 → 使っていない学科"));
        // 新しい年度は、今までどおりすべてを確かめる
        postAs("stf", "/students/S00000001/years", "fiscalYear", "2027", "attr_01", "H", "attr_02", "D3")
                .andExpect(flash().attribute("message", "属性の組み合わせが、属性の木にありません：北海道 → 使っていない学科"));
    }

    @Test
    void attributeTreeUsesHyphenAsSeparator() throws Exception {
        // ノードコードは選択肢コードを "-" でつないだもの。そのため選択肢コードには "-" を使えない
        postAs("adm", ATTRIBUTES + "/values", "valueCode", "C-1", "valueSetNo", "5", "valueName", "ＩＴカレッジ",
                "displayOrder", "1")
                .andExpect(flash().attribute("message",
                        "選択肢コードは半角英数字で 30 文字以内にしてください（- や _ は使えません）。"));
        postAs("adm", ATTRIBUTES + "/values", "valueCode", "C1", "valueSetNo", "5", "valueName", "ＩＴカレッジ",
                "displayOrder", "1")
                .andExpect(flash().attribute("message", "C1 を追加しました。"));
        postAs("adm", ATTRIBUTES + "/values", "valueCode", "D9", "valueSetNo", "6", "valueName", "情報処理科",
                "displayOrder", "1")
                .andExpect(flash().attribute("message", "D9 を追加しました。"));
        postAs("adm", ATTRIBUTES + "/tree", "parentNodeCode", "K", "valueCode", "C1", "displayOrder", "2")
                .andExpect(flash().attribute("message", "K-C1 を追加しました。"));
        postAs("adm", ATTRIBUTES + "/tree", "parentNodeCode", "K-C1", "valueCode", "D9", "displayOrder", "1")
                .andExpect(flash().attribute("message", "K-C1-D9 を追加しました。"));
        getAs("adm", ATTRIBUTES + "/tree")
                .andExpect(content().string(containsString("/settings/attributes/tree/selected/delete\"")))
                .andExpect(content().string(containsString("form=\"delete-nodes\" value=\"K-C1-D9\"")));

        postAs("adm", ATTRIBUTES + "/tree/K-C1-D9", "displayOrder", "5")
                .andExpect(flash().attribute("message", "K-C1-D9 の表示順を変更しました。"));
        // 親と子をいっしょに選ぶと、子から削除する（親を先に選んでも）
        postAs("adm", ATTRIBUTES + "/tree/selected/delete", "nodeCodes", "K-C1", "nodeCodes", "K-C1-D9")
                .andExpect(flash().attribute("message", "2 件のノードを削除しました。"));
        postAs("adm", ATTRIBUTES + "/values/selected/delete", "valueCodes", "D9")
                .andExpect(flash().attribute("message", "1 件の選択肢を削除しました。"));
        assertThat(count("SELECT COUNT(*) FROM t_attribute_values WHERE value_code IN ('C1', 'D9')")).isEqualTo(1);
    }

    @Test
    void onlyAdminManagesSettings() throws Exception {
        for (String userId : new String[] { "stf", "tch" }) {
            getAs(userId, STATUSES).andExpect(status().isForbidden());
            postAs(userId, STATUSES, "statusCode", "009", "statusName", "x", "displayOrder", "9")
                    .andExpect(status().isForbidden());
            // 変更も 403（000 の「未入力として数える」を外す送信でも、決まりの判定より先に断る）
            postAs(userId, STATUSES + "/001", "statusName", "x", "displayOrder", "1").andExpect(status().isForbidden());
            postAs(userId, STATUSES + "/000", "statusName", "x", "displayOrder", "0").andExpect(status().isForbidden());
            postAs(userId, STATUSES + "/selected/delete", "statusCodes", "001").andExpect(status().isForbidden());
            getAs(userId, ATTRIBUTES).andExpect(status().isForbidden());
            getAs(userId, ATTRIBUTES + "/tree").andExpect(status().isForbidden());
            postAs(userId, ATTRIBUTES + "/values", "valueCode", "Z", "valueSetNo", "3", "valueName", "x",
                    "displayOrder", "1").andExpect(status().isForbidden());
            postAs(userId, ATTRIBUTES + "/tree/selected/delete", "nodeCodes", "K-D1").andExpect(status().isForbidden());
        }
        assertThat(count("SELECT COUNT(*) FROM t_attendance_statuses WHERE tenant_code = 'NEEC'")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM t_attribute_values WHERE value_code = 'Z'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM t_attribute_nodes WHERE node_code = 'K-D1'")).isEqualTo(1);
    }
}
