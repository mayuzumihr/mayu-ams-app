package net.mayuzumi.ams.lecture;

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

/** 講義の登録・変更・削除（事務職員・管理者だけ） */
class LectureRegistrationIntegrationTest extends IntegrationTestBase {

    @Test
    void staffRegistersLectureWithAttributes() throws Exception {
        // 一覧に登録の画面へのリンクを出す
        getAs("stf", "/lectures").andExpect(content().string(containsString("href=\"/lectures/new\"")));
        // 1 ページ目は講義の情報（講義コード・講義名）だけ。年度と属性の欄は出さない（期の欄はない。期は属性で入れる）
        getAs("stf", "/lectures/new").andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"lectureCode\"")))
                .andExpect(content().string(containsString("name=\"lectureName\"")))
                .andExpect(content().string(not(containsString("name=\"fiscalYear\""))))
                .andExpect(content().string(not(containsString("name=\"termNo\""))))
                .andExpect(content().string(not(containsString("name=\"attr_03\""))))
                .andExpect(content().string(containsString("次へ →")));
        // 「次へ」で 2 ページ目に、年度と、このテナントの講義の属性（学校・学科）の欄を出す。1 ページ目の項目は hidden で持つ。
        // DB にはまだ書き込まない
        postAs("stf", "/lectures/new", "lectureCode", "L000000009", "lectureName", " 英語 ")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("type=\"number\" id=\"fiscalYear\" name=\"fiscalYear\"")))
                .andExpect(content().string(not(containsString("name=\"termNo\""))))
                .andExpect(content().string(containsString("name=\"attr_03\"")))
                .andExpect(content().string(containsString("name=\"attr_04\"")))
                // 手順は「1. 基本情報」「2. 属性情報」。属性を選んでいなければ、登録の前に確かめる（confirm-attributes.js）
                .andExpect(content().string(containsString("2. 属性情報")))
                .andExpect(content().string(containsString("data-confirm-empty-attributes")))
                .andExpect(content().string(not(containsString("name=\"attr_01\""))))
                // 年度は属性ではないので、属性の欄（fieldset）の中には出さず、基本情報の下に出す
                .andExpect(content().string(matchesRegex("(?s).*</dl>\\s*<form.*")))
                .andExpect(content().string(matchesRegex("(?s).*<dd><input type=\"number\" id=\"fiscalYear\" name=\"fiscalYear\" form=\"new-[a-z]+-form\".*")))
                .andExpect(content().string(containsString("情報処理科")))
                .andExpect(content().string(containsString("type=\"hidden\" name=\"lectureCode\" value=\"L000000009\"")))
                .andExpect(content().string(containsString("type=\"hidden\" name=\"lectureName\" value=\"英語\"")));
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code = 'L000000009'")).isZero();

        // 2 ページ目の「登録」で、講義と属性をいっしょに登録する
        postAs("stf", "/lectures", "lectureCode", "L000000009", "lectureName", " 英語 ",
                "fiscalYear", "2026", "attr_03", "K", "attr_04", "D1")
                .andExpect(redirectedUrl("/lectures"))
                .andExpect(flash().attribute("message", "L000000009 を登録しました。"));
        assertThat(jdbc.sql("SELECT CONCAT_WS('/', l.lecture_name, la.fiscal_year, la.attr_03, la.attr_04)"
                + " FROM t_lectures l JOIN t_lecture_attributes la"
                + " ON la.tenant_code = l.tenant_code AND la.lecture_code = l.lecture_code"
                + " WHERE l.tenant_code = 'NEEC' AND l.lecture_code = 'L000000009'")
                .query(String.class).single()).isEqualTo("英語/2026/K/D1");
        getAs("stf", "/lectures/L000000009").andExpect(status().isOk())
                .andExpect(content().string(containsString("英語")))
                .andExpect(content().string(containsString("情報処理科")));

        // 属性を選ばなくても、属性の行は作る（年度はこの行に入る。属性は NULL）
        postAs("adm", "/lectures", "lectureCode", "L000000010", "lectureName", "体育",
                "fiscalYear", "2027", "attr_03", "", "attr_04", "")
                .andExpect(redirectedUrl("/lectures"));
        assertThat(count("SELECT COUNT(*) FROM t_lecture_attributes WHERE tenant_code = 'NEEC'"
                + " AND lecture_code = 'L000000010' AND fiscal_year = 2027 AND attr_03 IS NULL AND attr_04 IS NULL"))
                .isEqualTo(1);
    }

    @Test
    void noteIsCarriedThroughTwoPagesAndShownToEveryone() throws Exception {
        // 1 ページ目の備考（改行あり）は、2 ページ目で隠した textarea に持ち、「← 戻る」でも残る
        String note = "1 行目\r\n<b>2 行目</b>";
        postAs("stf", "/lectures/new", "lectureCode", "L000000009", "lectureName", "英語", "note", note)
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(
                        "<textarea name=\"note\" hidden>1 行目\n&lt;b&gt;2 行目&lt;/b&gt;</textarea>")));
        postAs("stf", "/lectures/new/back", "lectureCode", "L000000009", "lectureName", "英語",
                "note", "1 行目\n<b>2 行目</b>")
                .andExpect(content().string(containsString(">1 行目\n&lt;b&gt;2 行目&lt;/b&gt;</textarea>")));
        postAs("stf", "/lectures", "lectureCode", "L000000009", "lectureName", "英語", "note", note,
                "fiscalYear", "2026")
                .andExpect(redirectedUrl("/lectures"));
        assertThat(jdbc.sql("SELECT note FROM t_lectures WHERE tenant_code = 'NEEC' AND lecture_code = 'L000000009'")
                .query(String.class).single()).isEqualTo("1 行目\n<b>2 行目</b>");
        // 備考が長すぎれば 1 ページ目に戻す
        postAs("stf", "/lectures/new", "lectureCode", "L000000011", "lectureName", "英語", "note", "あ".repeat(1001))
                .andExpect(content().string(containsString("備考は 1000 文字までです。")));

        // 詳細の画面で変える（空にすると NULL）
        postAs("stf", "/lectures/L000000001", "lectureName", "プログラミング", "note", "教室：A101",
                "fiscalYear", "2026", "attr_03", "K", "attr_04", "D1")
                .andExpect(flash().attribute("message", "講義の情報を変更しました。"));
        // 講義の情報を変えられない人（担当の教員）にも、備考を出す（欄は出さない）
        getAs("tch", "/lectures/L000000001").andExpect(status().isOk())
                .andExpect(content().string(containsString("<dd class=\"note-text\">教室：A101</dd>")))
                .andExpect(content().string(not(containsString("name=\"note\""))));
        postAs("stf", "/lectures/L000000001", "lectureName", "プログラミング", "note", " ",
                "fiscalYear", "2026", "attr_03", "K", "attr_04", "D1");
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE tenant_code = 'NEEC' AND lecture_code = 'L000000001'"
                + " AND note IS NULL")).isEqualTo(1);
        getAs("tch", "/lectures/L000000001")
                .andExpect(content().string(containsString("<dd class=\"note-text\">（なし）</dd>")));
    }

    @Test
    void reservedCodesAreRejectedAndFullWidthIsNormalized() throws Exception {
        // "new"・"upload" は詳細の画面の URL（/lectures/new など）とぶつかるので使えない（大文字・小文字は問わない）
        for (String code : new String[] { "new", "Upload" }) {
            postAs("stf", "/lectures/new", "lectureCode", code, "lectureName", "英語", "fiscalYear", "2026")
                    .andExpect(content().string(containsString(
                            "講義コード「" + code + "」は、画面の URL に使うため使えません（new・upload）。")))
                    .andExpect(content().string(containsString("次へ →")));
        }
        // 全角の英数字は半角にしてから確かめる（CSV と同じ）。入力欄には pattern を付けない（ブラウザーが全角を止めないように）
        getAs("stf", "/lectures/new").andExpect(content().string(not(containsString("pattern="))));
        postAs("stf", "/lectures/new", "lectureCode", "Ｌ０００００００８", "lectureName", "英語", "fiscalYear", "2026")
                .andExpect(content().string(containsString("type=\"hidden\" name=\"lectureCode\" value=\"L00000008\"")));
        postAs("stf", "/lectures", "lectureCode", "Ｌ０００００００８", "lectureName", "英語", "fiscalYear", "2026")
                .andExpect(redirectedUrl("/lectures"));
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code IN ('new', 'upload')")).isZero();
    }

    @Test
    void firstPageIsCheckedBeforeSecondPage() throws Exception {
        // 1 ページ目の項目が正しくなければ、2 ページ目に進ませない。すでにある講義コード（大文字・小文字だけが違うものも）も
        for (String code : new String[] { "L000000001", "l000000001" }) {
            postAs("stf", "/lectures/new", "lectureCode", code, "lectureName", "英語", "fiscalYear", "2026")
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("講義コード " + code + " はすでに登録されています。")))
                    .andExpect(content().string(not(containsString("name=\"attr_03\""))));
        }
        postAs("stf", "/lectures/new", "lectureCode", "L9", "lectureName", " ")
                .andExpect(content().string(containsString("講義名を入力してください（100 文字まで）。")))
                .andExpect(content().string(containsString("次へ →")));

        // 「← 戻る」で、1 ページ目の値と、2 ページ目で入れていた年度・属性を残して 1 ページ目に戻る
        postAs("stf", "/lectures/new/back", "lectureCode", "L9", "lectureName", "英語", "fiscalYear", "2026",
                "attr_03", "K", "attr_04", "D1")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("次へ →")))
                .andExpect(content().string(containsString("value=\"L9\"")))
                .andExpect(content().string(containsString("type=\"hidden\" name=\"fiscalYear\" value=\"2026\"")))
                .andExpect(content().string(containsString("type=\"hidden\" name=\"attr_03\" value=\"K\"")));
        // もう一度「次へ」で、選んでいた属性を選んだまま 2 ページ目を出す
        postAs("stf", "/lectures/new", "lectureCode", "L9", "lectureName", "英語", "fiscalYear", "2026",
                "attr_03", "K", "attr_04", "D1")
                .andExpect(content().string(containsString("<option value=\"K\" selected=\"selected\"")));
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code = 'L9'")).isZero();

        // 2 ページ目の hidden の値を書き換えて送っても、もう一度チェックして 1 ページ目に戻す
        postAs("stf", "/lectures", "lectureCode", "L9", "lectureName", " ", "fiscalYear", "2026",
                "attr_03", "K")
                .andExpect(content().string(containsString("講義名を入力してください（100 文字まで）。")))
                .andExpect(content().string(containsString("次へ →")));
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code = 'L9'")).isZero();

        // 1 ページ目・2 ページ目は、事務職員・管理者だけ
        postAs("tch", "/lectures/new", "lectureCode", "L9", "lectureName", "英語", "fiscalYear", "2026")
                .andExpect(status().isForbidden());
        postAs("tch", "/lectures/new/back", "lectureCode", "L9").andExpect(status().isForbidden());
    }

    @Test
    void invalidLectureIsNotRegistered() throws Exception {
        // 同じ講義コード（大文字・小文字だけが違うものも同じ）は登録しない。もとの講義はそのまま
        for (String code : new String[] { "L000000001", "l000000001" }) {
            postAs("stf", "/lectures", "lectureCode", code, "lectureName", "別の講義",
                    "fiscalYear", "2026", "attr_03", "H")
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("講義コード " + code + " はすでに登録されています。")));
        }
        assertThat(jdbc.sql("SELECT CONCAT_WS('/', l.lecture_name, la.attr_03) FROM t_lectures l"
                + " JOIN t_lecture_attributes la ON la.tenant_code = l.tenant_code AND la.lecture_code = l.lecture_code"
                + " WHERE l.tenant_code = 'NEEC' AND l.lecture_code = 'L000000001'")
                .query(String.class).single()).isEqualTo("プログラミング/K");

        // NEEC の講義コードは 10 文字までの可変長（t_tenants）
        for (String code : new String[] { "L.1", "L0000000001", "" }) {
            postAs("stf", "/lectures", "lectureCode", code, "lectureName", "英語", "fiscalYear", "2026")
                    .andExpect(content().string(containsString("講義コードは半角英数字と - _ の 10 文字以内で入力してください。")));
        }
        // 先頭は半角英数字だけ（"-" で始まると、CSV ファイルに書くときに先頭に ' が付くため）
        for (String code : new String[] { "-L9", "_L9" }) {
            postAs("stf", "/lectures", "lectureCode", code, "lectureName", "英語", "fiscalYear", "2026")
                    .andExpect(content().string(containsString(
                            "講義コード「" + code + "」は、先頭を半角英数字にしてください（記号では始められません）。")));
        }
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code LIKE '%L9'")).isZero();
        postAs("stf", "/lectures", "lectureCode", "L9", "lectureName", " ", "fiscalYear", "2026")
                .andExpect(content().string(containsString("講義名を入力してください（100 文字まで）。")));
        postAs("stf", "/lectures", "lectureCode", "L9", "lectureName", "あ".repeat(101), "fiscalYear", "2026")
                .andExpect(content().string(containsString("講義名を入力してください（100 文字まで）。")));
        // 年度が正しくなければ、2 ページ目に戻す（年度を管理しないテナントの 0 も、NEEC では入れられない）
        for (String year : new String[] { "", "0", "1999", "2101", "a" }) {
            postAs("stf", "/lectures", "lectureCode", "L9", "lectureName", "英語", "fiscalYear", year)
                    .andExpect(content().string(containsString("年度は 2000〜2100 の数字で入力してください。")))
                    .andExpect(content().string(containsString("2. 属性情報")))
                    .andExpect(content().string(containsString("← 戻る")));
        }

        // 木にない組み合わせ・選択肢にない値は、講義も属性も登録せず、入力を残して出し直す
        postAs("stf", "/lectures", "lectureCode", "L9", "lectureName", "英語", "fiscalYear", "2026",
                "attr_03", "K", "attr_04", "D2")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("属性の組み合わせが、属性の木にありません：蒲田 → 機械科")))
                .andExpect(content().string(containsString("value=\"L9\"")))
                .andExpect(content().string(containsString("value=\"英語\"")))
                .andExpect(content().string(containsString("value=\"2026\"")))
                .andExpect(content().string(containsString("<option value=\"K\" selected=\"selected\"")));
        postAs("stf", "/lectures", "lectureCode", "L9", "lectureName", "英語", "fiscalYear", "2026",
                "attr_03", "OX")
                .andExpect(content().string(containsString("学校 の選択肢にない値です：OX")));
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code = 'L9'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM t_lecture_attributes WHERE lecture_code = 'L9'")).isZero();
    }

    @Test
    void teacherCannotRegisterLecture() throws Exception {
        getAs("tch", "/lectures").andExpect(content().string(not(containsString("href=\"/lectures/new\""))));
        getAs("tch", "/lectures/new").andExpect(status().isForbidden());
        postAs("tch", "/lectures", "lectureCode", "L000000009", "lectureName", "英語", "fiscalYear", "2026")
                .andExpect(status().isForbidden());
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code = 'L000000009'")).isZero();
    }

    @Test
    void lectureCodeRuleComesFromTenant() throws Exception {
        // 入力欄の説明と文字数の上限も、テナントのルールから作る（pattern は付けない）
        getAs("stf", "/lectures/new")
                .andExpect(content().string(containsString("半角英数字と - _ の 10 文字以内")))
                .andExpect(content().string(containsString("maxlength=\"10\"")));

        // ルールを変えると、次の入力からそのルールでチェックする
        jdbc.sql("UPDATE t_tenants SET lecture_code_lengths = '4'"
                + " WHERE tenant_code = 'NEEC'").update();
        getAs("stf", "/lectures/new").andExpect(content().string(containsString("半角英数字と - _ の 4 文字。")));
        postAs("stf", "/lectures", "lectureCode", "A-1_", "lectureName", "英語", "fiscalYear", "2026")
                .andExpect(redirectedUrl("/lectures"));
        postAs("stf", "/lectures", "lectureCode", "A12", "lectureName", "英語", "fiscalYear", "2026")
                .andExpect(content().string(containsString("講義コードは半角英数字と - _ の 4 文字で入力してください。")));

        // 文字数はとびとびでもよい（8 と 10 だけ）。入力欄の上限はいちばん大きい文字数
        jdbc.sql("UPDATE t_tenants SET lecture_code_lengths = '10；８' WHERE tenant_code = 'NEEC'").update();
        getAs("stf", "/lectures/new")
                .andExpect(content().string(containsString("半角英数字と - _ の 8・10 文字。")))
                .andExpect(content().string(containsString("maxlength=\"10\"")));
        postAs("stf", "/lectures/new", "lectureCode", "L23456789", "lectureName", "英語")
                .andExpect(content().string(containsString("講義コードは半角英数字と - _ の 8・10 文字で入力してください。")));
        postAs("stf", "/lectures", "lectureCode", "L2345678", "lectureName", "英語", "fiscalYear", "2026")
                .andExpect(redirectedUrl("/lectures"));

        // すべて（1〜30 文字）
        jdbc.sql("UPDATE t_tenants SET lecture_code_lengths = 'すべて' WHERE tenant_code = 'NEEC'").update();
        getAs("stf", "/lectures/new")
                .andExpect(content().string(containsString("半角英数字と - _ の 30 文字以内。")))
                .andExpect(content().string(containsString("maxlength=\"30\"")));
        postAs("stf", "/lectures", "lectureCode", "L".repeat(30), "lectureName", "英語", "fiscalYear", "2026")
                .andExpect(redirectedUrl("/lectures"));

        // 設定が正しくなければ、どのコードも通さない（範囲の "8-11" は書けない）
        jdbc.sql("UPDATE t_tenants SET lecture_code_lengths = '8-11' WHERE tenant_code = 'NEEC'").update();
        getAs("stf", "/lectures/new")
                .andExpect(content().string(containsString("文字数の設定が正しくありません")));
        postAs("stf", "/lectures", "lectureCode", "L2345679", "lectureName", "英語", "fiscalYear", "2026")
                .andExpect(content().string(containsString("文字数の設定が正しくありません")));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM t_lectures WHERE lecture_code = 'L2345679'")
                .query(Integer.class).single()).isZero();
    }

    @Test
    void registrationFormFollowsEachTenantsAttributes() throws Exception {
        // OTHER は講義の属性を 2 つ（attr_02・attr_06。木はない）にする。NEEC（2 つ・木あり）と同じコードで動く
        jdbc.sql("""
                INSERT INTO t_attribute_values (tenant_code, value_code, value_set_no, value_name, display_order) VALUES
                  ('OTHER', 'OA', 2, '他校の課程', 1),
                  ('OTHER', 'OC', 6, '他校のコース', 1)
                """).update();
        jdbc.sql("""
                INSERT INTO t_attribute_definitions (tenant_code, target_type, attr_no, attr_name, value_set_no, display_order) VALUES
                  ('OTHER', 'LECTURE', 2, '課程', 2, 1),
                  ('OTHER', 'LECTURE', 6, 'コース', 6, 2)
                """).update();
        mvc.perform(post("/lectures/new").with(TestLogin.as("OTHER", "oadm")).with(csrf())
                .param("lectureCode", "L000000001").param("lectureName", "他校の英語")
                .param("fiscalYear", "2026"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"attr_02\"")))
                .andExpect(content().string(containsString("name=\"attr_06\"")))
                .andExpect(content().string(not(containsString("name=\"attr_03\""))))
                .andExpect(content().string(containsString("他校のコース")))
                .andExpect(content().string(not(containsString("情報処理科"))));
        // 別のテナントの選択肢は使えない
        mvc.perform(post("/lectures").with(TestLogin.as("OTHER", "oadm")).with(csrf())
                .param("lectureCode", "L000000001").param("lectureName", "他校の英語")
                .param("fiscalYear", "2026").param("attr_02", "OA").param("attr_06", "K"))
                .andExpect(content().string(containsString("コース の選択肢にない値です：K")));
        // NEEC と同じ講義コードでも、別のテナントなら登録できる。定義のない属性（attr_03）は入れない
        mvc.perform(post("/lectures").with(TestLogin.as("OTHER", "oadm")).with(csrf())
                .param("lectureCode", "L000000001").param("lectureName", "他校の英語")
                .param("fiscalYear", "2026").param("attr_02", "OA").param("attr_06", "OC")
                .param("attr_03", "K"))
                .andExpect(redirectedUrl("/lectures"));
        assertThat(jdbc.sql("SELECT CONCAT_WS('/', l.lecture_name, COALESCE(la.attr_03, '-'), la.attr_02, la.attr_06)"
                + " FROM t_lectures l JOIN t_lecture_attributes la"
                + " ON la.tenant_code = l.tenant_code AND la.lecture_code = l.lecture_code"
                + " WHERE l.tenant_code = 'OTHER' AND l.lecture_code = 'L000000001'")
                .query(String.class).single()).isEqualTo("他校の英語/-/OA/OC");
        // NEEC の講義はそのまま
        assertThat(jdbc.sql("SELECT lecture_name FROM t_lectures WHERE tenant_code = 'NEEC'"
                + " AND lecture_code = 'L000000001'").query(String.class).single()).isEqualTo("プログラミング");
    }

    @Test
    void staffUpdatesLecture() throws Exception {
        // 詳細の画面に、今の値を入れた変更の欄を出す
        getAs("stf", "/lectures/L000000001").andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"プログラミング\"")))
                .andExpect(content().string(containsString("data-parents=\"K\" selected=\"selected\">情報処理科")))
                .andExpect(content().string(containsString("この講義を削除")));

        // 期の欄はない（期は属性で入れる）
        getAs("stf", "/lectures/L000000001").andExpect(content().string(not(containsString("name=\"termNo\""))))
                .andExpect(content().string(containsString("name=\"fiscalYear\" value=\"2026\"")));

        // 講義名・属性を変える
        postAs("stf", "/lectures/L000000001", "lectureName", " プログラミング２ ", "fiscalYear", "2026",
                "attr_03", "H", "attr_04", "D2")
                .andExpect(redirectedUrl("/lectures/L000000001"))
                .andExpect(flash().attribute("message", "講義の情報を変更しました。"));
        assertThat(lecture("L000000001")).isEqualTo("プログラミング２/2026/H/D2");

        // 履修者がいる講義（L000000001）の年度は変えられない（履修が外部キーで講義の年度を指している）。ほかの項目も変えない
        postAs("stf", "/lectures/L000000001", "lectureName", "年度を変える", "fiscalYear", "2027",
                "attr_03", "K", "attr_04", "D1")
                .andExpect(redirectedUrl("/lectures/L000000001"))
                .andExpect(flash().attribute("message",
                        "履修者がいるため、年度は変えられません。年度を変えるときは、先に履修者を削除してください。"));
        assertThat(lecture("L000000001")).isEqualTo("プログラミング２/2026/H/D2");

        // 履修者がいない講義（L000000002）は年度も変えられる。選ばなかった属性は NULL にする。属性の行は 1 つの講義に 1 行のまま
        postAs("adm", "/lectures/L000000002", "lectureName", "数学", "fiscalYear", "2027",
                "attr_03", "K", "attr_04", "")
                .andExpect(flash().attribute("message", "講義の情報を変更しました。"));
        assertThat(count("SELECT COUNT(*) FROM t_lecture_attributes WHERE tenant_code = 'NEEC'"
                + " AND lecture_code = 'L000000002' AND fiscal_year = 2027 AND attr_03 = 'K' AND attr_04 IS NULL"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM t_lecture_attributes WHERE tenant_code = 'NEEC'"
                + " AND lecture_code = 'L000000002'")).isEqualTo(1);

        // 属性の行がない講義（SQL で直接入れたときなど）には、変更のときに行を作る
        jdbc.sql("INSERT INTO t_lectures (tenant_code, lecture_code, lecture_name) VALUES ('NEEC', 'L000000007', '行なし')")
                .update();
        postAs("adm", "/lectures/L000000007", "lectureName", "行なし", "fiscalYear", "2026", "attr_03", "", "attr_04", "")
                .andExpect(flash().attribute("message", "講義の情報を変更しました。"));
        assertThat(lecture("L000000007")).isEqualTo("行なし/2026");

        // 正しくない入力は変えない
        postAs("stf", "/lectures/L000000001", "lectureName", " ", "fiscalYear", "2026")
                .andExpect(flash().attribute("message", "講義名を入力してください（100 文字まで）。"));
        postAs("stf", "/lectures/L000000001", "lectureName", "英語", "fiscalYear", "1999")
                .andExpect(flash().attribute("message", "年度は 2000〜2100 の数字で入力してください。"));
        postAs("stf", "/lectures/L000000001", "lectureName", "英語", "fiscalYear", "2026",
                "attr_03", "K", "attr_04", "D2")
                .andExpect(flash().attribute("message", "属性の組み合わせが、属性の木にありません：蒲田 → 機械科"));
        assertThat(lecture("L000000001")).isEqualTo("プログラミング２/2026/H/D2");
    }

    // 講義名/年度/学校/学科（選んでいない属性は出さない）
    private String lecture(String lectureCode) {
        return jdbc.sql("SELECT CONCAT_WS('/', l.lecture_name, la.fiscal_year, la.attr_03, la.attr_04)"
                + " FROM t_lectures l JOIN t_lecture_attributes la"
                + " ON la.tenant_code = l.tenant_code AND la.lecture_code = l.lecture_code"
                + " WHERE l.tenant_code = 'NEEC' AND l.lecture_code = :code")
                .param("code", lectureCode).query(String.class).single();
    }

    @Test
    void staffRemovesLecture() throws Exception {
        // 履修者がいる講義（L000000001）は削除しない
        postAs("stf", "/lectures/L000000001/delete")
                .andExpect(redirectedUrl("/lectures/L000000001"))
                .andExpect(flash().attribute("message", "L000000001 は履修者か実施日・時限があるため、削除できません。"
                        + "先に実施日・時限と履修者を削除してください。"));
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code = 'L000000001'")).isEqualTo(1);

        // 実施日・時限だけがある講義も削除しない
        jdbc.sql("INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)"
                + " VALUES ('NEEC', 'L000000002', '2026-10-05', 1)").update();
        postAs("stf", "/lectures/L000000002/delete")
                .andExpect(redirectedUrl("/lectures/L000000002"));
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code = 'L000000002'")).isEqualTo(1);
        jdbc.sql("DELETE FROM t_lecture_periods WHERE lecture_code = 'L000000002'").update();

        // 講義担当と属性はいっしょに削除する。削除したあとは、最後に表示した一覧と同じ条件の一覧へ
        postAs("stf", "/lectures", "lectureCode", "L000000009", "lectureName", "英語", "fiscalYear", "2026",
                "attr_03", "K");
        postAs("stf", "/lectures/L000000009/instructors", "userIds", "tch");
        assertThat(count("SELECT COUNT(*) FROM t_lecture_instructors WHERE lecture_code = 'L000000009'")).isEqualTo(1);
        postAs("stf", "/lectures/L000000009/delete")
                .andExpect(redirectedUrl("/lectures"))
                .andExpect(flash().attribute("message", "L000000009 を削除しました。"));
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code = 'L000000009'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM t_lecture_attributes WHERE lecture_code = 'L000000009'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM t_lecture_instructors WHERE lecture_code = 'L000000009'")).isZero();
        getAs("stf", "/lectures/L000000009").andExpect(status().isNotFound());
        postAs("stf", "/lectures/L000000009/delete").andExpect(status().isNotFound());
    }

    @Test
    void teacherCannotUpdateOrRemoveLecture() throws Exception {
        // 担当の講義（L000000001）でも、講義の情報の変更と削除はできない。変更の欄も出さない
        getAs("tch", "/lectures/L000000001").andExpect(status().isOk())
                .andExpect(content().string(not(containsString("name=\"lectureName\""))))
                .andExpect(content().string(not(containsString("この講義を削除"))))
                .andExpect(content().string(containsString("情報処理科")));
        postAs("tch", "/lectures/L000000001", "lectureName", "英語", "fiscalYear", "2026")
                .andExpect(status().isForbidden());
        postAs("tch", "/lectures/L000000002/delete").andExpect(status().isForbidden());
        assertThat(jdbc.sql("SELECT lecture_name FROM t_lectures WHERE tenant_code = 'NEEC'"
                + " AND lecture_code = 'L000000001'").query(String.class).single()).isEqualTo("プログラミング");
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code = 'L000000002'")).isEqualTo(1);
    }

    @Test
    void otherTenantLectureIsNotUpdatedOrRemoved() throws Exception {
        // 別のテナントの講義は、存在しないものとして 404
        postAs("stf", "/lectures/LX00000001", "lectureName", "英語", "fiscalYear", "2026")
                .andExpect(status().isNotFound());
        postAs("stf", "/lectures/LX00000001/delete").andExpect(status().isNotFound());
        assertThat(jdbc.sql("SELECT lecture_name FROM t_lectures WHERE tenant_code = 'OTHER'"
                + " AND lecture_code = 'LX00000001'").query(String.class).single()).isEqualTo("他校の講義");
    }

    @Test
    void attributeCodesFromScreenAreStoredInRegisteredForm() throws Exception {
        // 選択肢のコードを小文字で送っても、登録されている形（K・D1）で保存する（登録と変更）
        postAs("stf", "/lectures", "lectureCode", "L9", "lectureName", "英語", "fiscalYear", "2026",
                "attr_03", "k", "attr_04", "d1")
                .andExpect(redirectedUrl("/lectures"));
        postAs("stf", "/lectures/L000000002", "lectureName", "数学", "fiscalYear", "2026",
                "attr_03", "h", "attr_04", "d2")
                .andExpect(flash().attribute("message", "講義の情報を変更しました。"));
        assertThat(jdbc.sql("SELECT CONCAT_WS('/', lecture_code, attr_03, attr_04) FROM t_lecture_attributes"
                + " WHERE tenant_code = 'NEEC' AND lecture_code IN ('L9', 'L000000002') ORDER BY lecture_code")
                .query(String.class).list()).containsExactly("L000000002/H/D2", "L9/K/D1");
        // 2 ページ目に戻したときも、登録されている形で選ばれている
        postAs("stf", "/lectures/new", "lectureCode", "L10", "lectureName", "英語", "fiscalYear", "2026",
                "attr_03", "k")
                .andExpect(content().string(containsString("<option value=\"K\" selected=\"selected\"")));
        // ほかの属性のコードは、大文字・小文字に関係なく登録しない
        postAs("stf", "/lectures", "lectureCode", "L10", "lectureName", "英語", "fiscalYear", "2026",
                "attr_03", "d1")
                .andExpect(content().string(containsString("学校 の選択肢にない値です：d1")));
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code = 'L10'")).isZero();
    }
}
