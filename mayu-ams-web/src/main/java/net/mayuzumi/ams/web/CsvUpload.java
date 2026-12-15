package net.mayuzumi.ams.web;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.ui.Model;

import jakarta.servlet.http.HttpServletResponse;

/**
 * CSV ファイルのアップロード（講義・学生・ユーザー・出席）に共通の処理。
 *
 * <p>流れは「1. ファイルの選択 → 2. 内容の確認 → 登録」。DB に書き込むのは最後の「登録」だけ。
 * 確認の画面では、ファイルの文字を hidden の欄で持ち、「登録」でもう一度すべてをチェックする（セッションには入れない）。
 * 1 行でもエラーがあれば、1 件も登録しない。
 *
 * <p>1 行目は見出しで、テンプレートファイルと同じでなければ読まない（列のずれを防ぐ）。
 * 上限（ファイルの大きさ・行の数）は {@link CsvUploadLimits}（{@code application.yaml}）から読む。
 * 列の意味のチェックと登録は、それぞれの一覧の処理（{@code LectureCsv} など）が行い、ここは読み方と画面・ファイルの形をそろえる。
 */
public final class CsvUpload {

    private CsvUpload() {
    }

    /**
     * CSV の列の定義（見出しと、画面に出す書き方の説明）。
     *
     * @param name     見出しの文字（テンプレートファイルの 1 行目）
     * @param required 必ず入れる列か（画面の説明に出す）
     * @param note     書き方の説明（画面に出す）
     */
    public record Column(String name, boolean required, String note) {
    }

    /**
     * 画面の説明に出す、ある項目の選択肢のコードの一覧。
     *
     * @param name    項目の名前（属性「学校」など）
     * @param choices 選択肢（例：K 蒲田）
     */
    public record Choices(String name, List<Choice> choices) {
    }

    /**
     * 選択肢 1 つ。
     *
     * @param code CSV に書くコード
     * @param name 画面に出す名前
     */
    public record Choice(String code, String name) {
    }

    /**
     * CSV のデータの 1 行。
     *
     * @param lineNo 表計算ソフトで開いたときの行番号（見出しが 1 行目。エラーの「3 行目：…」に使う）
     * @param values 欄の値。見出しの列の数にそろえてある（足りない分は空文字）
     */
    public record Row(int lineNo, List<String> values) {

        /**
         * 列の値を返す。
         *
         * @param index 列の位置（0 から）
         * @return その列の値（前後の空白は除いていない）
         */
        public String get(int index) {
            return values.get(index);
        }
    }

    /**
     * ファイルを読んだ結果。
     *
     * @param rows   データの行。{@code errors} があれば空
     * @param errors 読めなかった理由（見出しの違い・行の数・列の数など）。読めたときは空
     */
    public record Read(List<Row> rows, List<String> errors) {
    }

    /**
     * 行の中身をチェックした結果。
     *
     * @param <T>     登録する行の型
     * @param rows    登録する行。{@code errors} が空のときだけ使う
     * @param preview 確認の画面に出す値（コードは登録する形に直し、属性・立場は名前にしたもの）
     * @param errors  エラー（「3 行目：…」の形）。空なら登録できる
     */
    public record Checked<T>(List<T> rows, List<List<String>> preview, List<String> errors) {
    }

    /**
     * CSV の文字を読み、形を確かめる。
     *
     * <p>1 行目がテンプレートの見出しと同じか（各欄の前後の空白は除いて比べる）、データの行が 1 行以上 {@code maxRows} 行以下か、
     * 各行の列が見出しより多くないかを確かめる。列が足りない行は、足りない分を空として読む（Excel は後ろの空の欄を書かないことがあるため）。
     *
     * @param text    CSV の文字
     * @param header  テンプレートファイルの見出し
     * @param maxRows データの行の数の上限（見出しを除く）
     * @return 読んだ結果。どれか 1 つでもエラーがあれば、行は返さない
     */
    public static Read read(String text, List<String> header, int maxRows) {
        Csv.Parsed parsed = Csv.parse(text);
        if (parsed.error().isPresent()) {
            return new Read(List.of(), List.of(parsed.error().get()));
        }
        List<List<String>> records = parsed.records();
        if (records.isEmpty() || !header.equals(records.getFirst().stream().map(String::strip).toList())) {
            return new Read(List.of(), List.of("1 行目の見出しが、テンプレートファイルと違います。"
                    + "テンプレートファイルの見出し（" + String.join(",", header) + "）のまま使ってください。"));
        }
        int count = records.size() - 1;
        if (count == 0) {
            return new Read(List.of(), List.of("登録するデータがありません（2 行目から書いてください）。"));
        }
        if (count > maxRows) {
            return new Read(List.of(), List.of("1 つのファイルで登録できるのは " + maxRows + " 行までです（"
                    + count + " 行ありました）。ファイルを分けてください。"));
        }
        List<Row> rows = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (int i = 1; i < records.size(); i++) {
            List<String> values = new ArrayList<>(records.get(i));
            // 表計算ソフトの行番号（飛ばした空の行も数える）
            int lineNo = parsed.lineNos().get(i);
            if (values.size() > header.size()) {
                errors.add(lineError(lineNo, "列が " + values.size() + " 個あります（見出しは " + header.size()
                        + " 個）。カンマを含む値は \" で囲んでください。"));
                continue;
            }
            while (values.size() < header.size()) {
                values.add("");
            }
            rows.add(new Row(lineNo, List.copyOf(values)));
        }
        return new Read(errors.isEmpty() ? rows : List.of(), errors);
    }

    /**
     * 行のエラーの文を作る。
     *
     * @param lineNo  行番号（{@link Row#lineNo()}）
     * @param message エラーの内容
     * @return 「3 行目：…」の形の文
     */
    public static String lineError(int lineNo, String message) {
        return lineNo + " 行目：" + message;
    }

    /**
     * コードの欄の値を整える（{@link FormText#code(String)} と同じ）。
     *
     * @param value 欄の値
     * @return 全角の英数字・記号を半角にし（NFKC）、前後の空白を除いた値
     */
    public static String code(String value) {
        return FormText.code(value);
    }

    /**
     * アップロードの画面（手順 1：ファイルの選択）を出す。
     *
     * <p>エラーは先頭から {@code ams.csv.upload.max-errors-shown} 個までを出し、残りは数だけを出す。
     *
     * @param model    画面の値を入れるモデル
     * @param subject  対象の名前（「講義」など。見出しに出す）
     * @param basePath 一覧の URL（{@code /lectures} など。送信先と戻り先に使う）
     * @param columns  CSV の列（画面に説明を出す）
     * @param notes    その一覧だけの説明（画面に出す）
     * @param choices  画面に出す選択肢のコード
     * @param errors   前の送信のエラー（はじめて開いたときは空）
     * @param limits   アップロードの上限（画面に出すエラーの数）
     * @param limit    その画面の対象の上限（画面の説明と、送る前のブラウザーのチェックに使う。{@link CsvUploadLimits#lectures()} など）
     * @return 画面のテンプレートの名前
     */
    public static String showForm(Model model, String subject, String basePath, List<Column> columns,
            List<String> notes, List<Choices> choices, List<String> errors, CsvUploadLimits limits, CsvUploadLimits.Limit limit) {
        model.addAttribute("subject", subject);
        model.addAttribute("notes", notes);
        model.addAttribute("basePath", basePath);
        model.addAttribute("columns", columns);
        model.addAttribute("choices", choices);
        CsvUploadLimits.addTo(model, limit);
        limits.addErrorsTo(model, errors);
        return "upload/form";
    }

    /**
     * 内容の確認の画面（手順 2：内容の確認）を出す。
     *
     * @param model    画面の値を入れるモデル
     * @param subject  対象の名前（「講義」など）
     * @param basePath 一覧の URL
     * @param columns  CSV の列（表の見出しに出す）
     * @param preview  確認の画面に出す行（{@link Checked#preview()}）
     * @param text     ファイルの文字（hidden の欄に入れ、「登録」でもう一度チェックする）
     * @return 画面のテンプレートの名前
     */
    public static String showConfirm(Model model, String subject, String basePath, List<Column> columns,
            List<List<String>> preview, String text) {
        model.addAttribute("subject", subject);
        model.addAttribute("basePath", basePath);
        model.addAttribute("header", columns.stream().map(Column::name).toList());
        model.addAttribute("preview", preview);
        model.addAttribute("csv", text);
        return "upload/confirm";
    }

    /**
     * テンプレートファイル（見出しと見本の行）をダウンロードさせる。
     *
     * @param response 応答
     * @param name     ファイル名の前の部分（{@code lectures} など）。ファイル名は {@code {name}-template.csv}
     * @param columns  CSV の列
     * @param samples  見本の行
     * @throws IOException 書き込めなかったとき
     */
    public static void writeTemplate(HttpServletResponse response, String name, List<Column> columns,
            List<List<String>> samples) throws IOException {
        writeCsv(response, name + "-template.csv", columns, samples);
    }

    /**
     * テンプレートファイルと同じ形（見出しの行と、データの行）の CSV ファイルをダウンロードさせる（UTF-8・BOM 付き）。
     *
     * <p>出席データのダウンロードにも使う（ダウンロードしたファイルを直して、そのままアップロードできる）。
     *
     * @param response 応答
     * @param fileName ダウンロードのファイル名
     * @param columns  CSV の列（1 行目の見出し）
     * @param rows     データの行
     * @throws IOException 書き込めなかったとき
     */
    public static void writeCsv(HttpServletResponse response, String fileName, List<Column> columns,
            List<List<String>> rows) throws IOException {
        attachmentHeaders(response, fileName);
        Writer out = response.getWriter();
        Csv.writeBom(out);
        Csv.writeLine(out, columns.stream().map(Column::name).toList());
        for (List<String> row : rows) {
            Csv.writeLine(out, row);
        }
        out.flush();
    }

    /**
     * CSV ファイルとしてダウンロードさせる応答のヘッダーを付ける（{@code text/csv}・UTF-8、ファイル名）。
     *
     * <p>CSV のダウンロード（テンプレートファイル・データ・出席データと、出席率リスト）はすべてこれを使う。
     *
     * @param response 応答
     * @param fileName ダウンロードのファイル名
     */
    public static void attachmentHeaders(HttpServletResponse response, String fileName) {
        response.setContentType("text/csv; charset=UTF-8");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(fileName)
                .build().toString());
    }

    /**
     * 登録のときに書き込めなかったときの文を返す。
     *
     * <p>チェックのあとで DB の中身が変わり、外部キー・主キーの重複・デッドロックで書き込めなかったときに使う
     * （トランザクションごと取り消し、自動ではやり直さない）。
     *
     * @return 画面に出す文
     */
    public static String changedError() {
        return "チェックのあとで登録されている内容や設定が変わったため、1 件も登録しませんでした。"
                + "もう一度ファイルをアップロードしてください。";
    }
}
