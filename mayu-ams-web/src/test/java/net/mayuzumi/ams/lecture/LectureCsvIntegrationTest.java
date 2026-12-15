package net.mayuzumi.ams.lecture;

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
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TestLogin;

/** 講義の CSV ファイルのアップロードとテンプレートファイル（事務職員・管理者だけ） */
class LectureCsvIntegrationTest extends IntegrationTestBase {

    // integration-data.sql の NEEC の講義の属性は 学校・学科
    private static final String HEADER = "講義コード,講義名,備考,年度,属性：学校,属性：学科";

    @Autowired
    private LectureRepository lectures;

    private ResultActions upload(String userId, byte[] bytes) throws Exception {
        return mvc.perform(multipart("/lectures/upload")
                .file(new MockMultipartFile("file", "lectures.csv", "text/csv", bytes))
                .with(TestLogin.as("NEEC", userId)).with(csrf()));
    }

    private ResultActions upload(String userId, String text) throws Exception {
        return upload(userId, text.getBytes(StandardCharsets.UTF_8));
    }

    private int fiscalYear() {
        return count("SELECT YEAR(CURDATE() - INTERVAL 3 MONTH)");
    }

    @Test
    void listShowsLinksToEditors() throws Exception {
        for (String userId : List.of("stf", "adm")) {
            getAs(userId, "/lectures")
                    .andExpect(content().string(containsString("講義を登録する")))
                    .andExpect(content().string(containsString("href=\"/lectures/upload\">CSV ファイルのアップロード</a>")))
                    .andExpect(content().string(
                            containsString("href=\"/lectures/upload/template\">テンプレートファイルのダウンロード</a>")));
        }
        getAs("tch", "/lectures").andExpect(content().string(not(containsString("/lectures/upload"))));
    }

    @Test
    void templateHasHeaderAndThreeSamples() throws Exception {
        int year = fiscalYear();
        String template = getAs("stf", "/lectures/upload/template")
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/csv; charset=UTF-8"))
                .andExpect(header().string("Content-Disposition", containsString("lectures-template.csv")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        // 講義コードは NEEC のルール（10 文字までの可変長）に合う形。属性は木にある組み合わせ（蒲田 → 情報処理科、北海道 → 機械科）
        assertThat(template).isEqualTo("﻿" + HEADER + "\r\n"
                + "SAMPLE001,サンプル講義１,," + year + ",K,D1\r\n"
                + "SAMPLE002,サンプル講義２,," + year + ",H,D2\r\n"
                + "SAMPLE003,サンプル講義３,," + year + ",K,D1\r\n");

        // テンプレートファイルをそのままアップロードすると、見本の 3 行を確認の画面に出す（まだ登録しない）
        String confirm = upload("stf", template.getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("2. 内容の確認")))
                .andExpect(content().string(containsString("次の 3 件を登録します。")))
                .andExpect(content().string(containsString("サンプル講義３")))
                .andExpect(content().string(containsString("<td>情報処理科</td>")))
                .andExpect(content().string(containsString("name=\"csv\"")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code LIKE 'SAMPLE%'")).isZero();
        assertThat(confirm).contains("action=\"/lectures/upload/register\"");

        // 「登録」で 3 件を登録する
        postAs("stf", "/lectures/upload/register", "csv", template)
                .andExpect(redirectedUrl("/lectures"))
                .andExpect(flash().attribute("message", "CSV ファイルから 3 件の講義を登録しました。"));
        assertThat(jdbc.sql("SELECT CONCAT_WS('/', l.lecture_code, l.lecture_name, la.fiscal_year,"
                + " la.attr_03, la.attr_04) FROM t_lectures l JOIN t_lecture_attributes la"
                + " ON la.tenant_code = l.tenant_code AND la.lecture_code = l.lecture_code"
                + " WHERE l.tenant_code = 'NEEC' AND l.lecture_code LIKE 'SAMPLE%' ORDER BY l.lecture_code")
                .query(String.class).list()).containsExactly(
                        "SAMPLE001/サンプル講義１/" + year + "/K/D1",
                        "SAMPLE002/サンプル講義２/" + year + "/H/D2",
                        "SAMPLE003/サンプル講義３/" + year + "/K/D1");
        getAs("stf", "/lectures").andExpect(content().string(containsString("5 件")));
    }

    @Test
    void codesAreNormalizedAndShiftJisIsRead() throws Exception {
        // 全角の英数字は半角に、属性のコードの大文字・小文字は登録されている形に直す。属性は空でもよい（属性の行は作る）。
        // Excel の「CSV（コンマ区切り）」（Shift_JIS）でもよい
        String csv = HEADER + "\r\nＬ９,英語　会話,,２０２６,k,d1\r\nL10,\"数学,基礎\",,2027,,\r\n";
        upload("stf", csv.getBytes(Charset.forName("Windows-31J")))
                .andExpect(content().string(containsString("次の 2 件を登録します。")))
                .andExpect(content().string(containsString("<td>L9</td>")))
                .andExpect(content().string(containsString("<td>蒲田</td>")));
        postAs("stf", "/lectures/upload/register", "csv", csv).andExpect(redirectedUrl("/lectures"));
        assertThat(jdbc.sql("SELECT CONCAT_WS('/', l.lecture_code, l.lecture_name, la.fiscal_year,"
                + " COALESCE(la.attr_03, '-'), COALESCE(la.attr_04, '-')) FROM t_lectures l JOIN t_lecture_attributes la"
                + " ON la.tenant_code = l.tenant_code AND la.lecture_code = l.lecture_code"
                + " WHERE l.tenant_code = 'NEEC' AND l.lecture_code IN ('L9', 'L10') ORDER BY l.lecture_code")
                .query(String.class).list()).containsExactly("L10/数学,基礎/2027/-/-", "L9/英語　会話/2026/K/D1");
    }

    @Test
    void anyErrorRegistersNothing() throws Exception {
        String csv = HEADER + "\n"
                + "L000000020,正しい行,,2026,K,D1\n"
                // すでにある講義コード（大文字・小文字だけが違うものも）
                + "l000000001,既存,,2026,,\n"
                // ファイルの中で同じ講義コード
                + "l000000020,重複,,2026,,\n"
                // 学校の欄に学科のコード（DB の外部キーは通ってしまう）
                + "L000000021,別の属性,,2026,D1,\n"
                // 木にない組み合わせ
                + "L000000022,木にない,,2026,H,D1\n"
                + "L000000023,年度,,26,,\n"
                + "L000000024,ない選択肢,,2026,ZZ,\n"
                + "L.25,コード,,2026,,\n"
                // 詳細の画面の URL とぶつかるコード（大文字・小文字は問わない）
                + "NEW,予約,,2026,,\n"
                // 先頭が記号のコード
                + "-L26,記号,,2026,,\n";
        upload("stf", csv)
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("1. ファイルの選択")))
                .andExpect(content().string(containsString("次のエラーがあるため、1 件も登録していません。")))
                .andExpect(content().string(containsString("3 行目：講義コード「l000000001」は、すでに登録されています。")))
                .andExpect(content().string(containsString("4 行目：講義コード「l000000020」は、2 行目と同じです。")))
                .andExpect(content().string(containsString("5 行目：属性：学校「D1」は、この属性の選択肢にありません。")))
                .andExpect(content().string(containsString("6 行目：属性の組み合わせが、属性の木にありません：北海道 → 情報処理科")))
                .andExpect(content().string(containsString("7 行目：年度は 2000〜2100 の数字で入力してください。")))
                .andExpect(content().string(containsString("8 行目：属性：学校「ZZ」は、この属性の選択肢にありません。")))
                .andExpect(content().string(containsString("9 行目：講義コード「L.25」は、半角英数字と - _ の 10 文字以内で書いてください。")))
                .andExpect(content().string(containsString("11 行目：講義コード「-L26」は、先頭を半角英数字にしてください（記号では始められません）。")))
                .andExpect(content().string(containsString("10 行目：講義コード「NEW」は、画面の URL に使うため使えません（new・upload）。")))
                .andExpect(content().string(not(containsString("2 行目："))));
        // 「登録」でも、もう一度すべてをチェックする（確認の画面の値を書き換えて送っても、正しい行も登録しない）
        postAs("stf", "/lectures/upload/register", "csv", csv)
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("3 行目：講義コード「l000000001」は、すでに登録されています。")));
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE tenant_code = 'NEEC'")).isEqualTo(2);
        assertThat(jdbc.sql("SELECT lecture_name FROM t_lectures WHERE tenant_code = 'NEEC' AND lecture_code = 'L000000001'")
                .query(String.class).single()).isEqualTo("プログラミング");
    }

    @Test
    void fileProblemsAreShown() throws Exception {
        upload("stf", "講義コード,講義名\nL9,英語\n")
                .andExpect(content().string(containsString("1 行目の見出しが、テンプレートファイルと違います。")));
        upload("stf", HEADER + "\n")
                .andExpect(content().string(containsString("登録するデータがありません")));
        upload("stf", new byte[] { (byte) 0x82, (byte) 0xFF })
                .andExpect(content().string(containsString("ファイルの文字コードが読めません。")));
        upload("stf", new byte[0]).andExpect(content().string(containsString("CSV ファイルを選んでください。")));
        // 1 MB を超えるファイル（確認の画面から送られた文字も）
        String large = HEADER + "\n" + ("L9,英語,,2026,,\n").repeat(90_000);
        upload("stf", large).andExpect(content().string(containsString("ファイルが大きすぎます（1 MB まで）。")));
        postAs("stf", "/lectures/upload/register", "csv", large)
                .andExpect(content().string(containsString("ファイルが大きすぎます（1 MB まで）。")));
        // 画面の説明：列と、属性の選択肢のコード
        getAs("stf", "/lectures/upload").andExpect(status().isOk())
                .andExpect(content().string(containsString("enctype=\"multipart/form-data\"")))
                .andExpect(content().string(containsString("<td>属性：学科</td>")))
                .andExpect(content().string(containsString("<td>D2</td>")))
                .andExpect(content().string(containsString("<td>機械科</td>")))
                .andExpect(content().string(not(containsString("次のエラーがあるため"))));
    }

    @Test
    void onlyEditorsCanUpload() throws Exception {
        for (String userId : List.of("tch", "mgr")) {
            getAs(userId, "/lectures/upload").andExpect(status().isForbidden());
            getAs(userId, "/lectures/upload/template").andExpect(status().isForbidden());
            upload(userId, HEADER + "\nL9,英語,,2026,,\n").andExpect(status().isForbidden());
            postAs(userId, "/lectures/upload/register", "csv", HEADER + "\nL9,英語,,2026,,\n")
                    .andExpect(status().isForbidden());
        }
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code = 'L9'")).isZero();
    }

    @Test
    void insertAllRollsBackWhenDatabaseRejectsARow() {
        TenantContext neec = TestLogin.tenant("NEEC");
        LectureCsv.Entry ok = new LectureCsv.Entry("L9", "英語", null, 2026, Map.of(3, "K"));
        // チェックのあとで同じ講義コードが登録されたとき
        assertThatThrownBy(() -> lectures.insertAll(neec,
                List.of(ok, new LectureCsv.Entry("L000000001", "既存", null, 2026, Map.of()))))
                .isInstanceOf(DuplicateKeyException.class);
        // チェックのあとで選択肢が消されたとき（外部キーのエラー）
        assertThatThrownBy(() -> lectures.insertAll(neec,
                List.of(ok, new LectureCsv.Entry("L10", "数学", null, 2026, Map.of(3, "ZZ")))))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE lecture_code IN ('L9', 'L10')")).isZero();
        assertThat(count("SELECT COUNT(*) FROM t_lecture_attributes WHERE lecture_code IN ('L9', 'L10')")).isZero();
    }

    @Test
    void errorLinesMatchSpreadsheetRowsAndControlCharactersAreRejected() throws Exception {
        // 3 行目は空の行、4 行目はカンマだけの行（どちらも読み飛ばすが、行番号には数える）
        String csv = HEADER + "\n"
                + "L9,正しい行,,2026,,\n"
                + "\n"
                + ",,,,,\n"
                + "L000000001,既存,,2026,,\n"
                // " で囲んだ欄の中の改行は、表計算ソフトでは 1 つのマスなので、行番号に数えない
                + "L10,\"改行の\nある名前\",,2026,,\n"
                + "L11,タブの\tある名前,,2026,,\n"
                + "L12,NUL の" + (char) 0 + "ある名前,,2026,,\n"
                + "L000000002,既存,,2026,,\n";
        upload("stf", csv)
                .andExpect(content().string(containsString("次のエラーがあるため、1 件も登録していません。")))
                .andExpect(content().string(containsString("5 行目：講義コード「L000000001」は、すでに登録されています。")))
                .andExpect(content().string(containsString("6 行目：講義名に、改行・タブなどの制御文字は使えません。")))
                .andExpect(content().string(containsString("7 行目：講義名に、改行・タブなどの制御文字は使えません。")))
                .andExpect(content().string(containsString("8 行目：講義名に、改行・タブなどの制御文字は使えません。")))
                .andExpect(content().string(containsString("9 行目：講義コード「L000000002」は、すでに登録されています。")))
                .andExpect(content().string(not(containsString("2 行目："))));
        postAs("stf", "/lectures/upload/register", "csv", csv)
                .andExpect(content().string(containsString("6 行目：講義名に、改行・タブなどの制御文字は使えません。")));
        assertThat(count("SELECT COUNT(*) FROM t_lectures WHERE tenant_code = 'NEEC'")).isEqualTo(2);
        // 画面の登録でも同じ（1 ページ目の「次へ」で止める）
        postAs("stf", "/lectures/new", "lectureCode", "L13", "lectureName", "タブの\tある名前")
                .andExpect(content().string(containsString("講義名に、改行・タブなどの制御文字は使えません。")));
    }

    @Test
    void uploadFormsStopTooLargeFilesBeforeSending() throws Exception {
        // 4 つのアップロードの画面に、送る前に大きさを確かめる部品と、サーバーと同じ上限・文を入れる
        for (String url : List.of("/lectures/upload", "/students/upload", "/users/upload",
                "/lectures/L000000001/attendances/upload")) {
            getAs("adm", url).andExpect(status().isOk())
                    .andExpect(content().string(containsString("data-max-bytes=\"1048576\"")))
                    .andExpect(content().string(containsString("data-too-large=\"ファイルが大きすぎます（1 MB まで）。ファイルを分けてください。\"")))
                    .andExpect(content().string(containsString("<p class=\"error\" data-size-error hidden></p>")))
                    .andExpect(content().string(containsString("src=\"/js/upload-size.js\"")));
        }
        getAs("adm", "/js/upload-size.js").andExpect(status().isOk());
    }
}
