package net.mayuzumi.ams.web;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.ui.Model;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

/**
 * CSV ファイルのアップロードの上限（{@code application.yaml} の {@code ams.csv.upload}）。
 *
 * <p>対象（講義・学生・ユーザー・出席の講義ごと・出席の一括）ごとに、1 つのファイルの大きさと行の数の上限（{@link Limit}）を持つ。
 * 値はコードに書かず、設定から読む（Cloud Run では環境変数 {@code AMS_CSV_UPLOAD_LECTURES_MAXBYTES} などで上書きできる）。
 * {@code spring.servlet.multipart}・{@code server.tomcat.max-http-form-post-size} の上限との関係は {@link CsvUploadLimitsCheck} が起動のときに確かめる。
 *
 * @param lectures       講義（{@code /lectures/upload}）
 * @param students       学生（{@code /students/upload}）
 * @param users          ユーザー（{@code /users/upload}）
 * @param attendances    出席（講義ごと・一括）
 * @param maxErrorsShown チェックのエラーを画面に出す数（超えた分は件数だけを出す。対象に共通）
 */
@ConfigurationProperties("ams.csv.upload")
public record CsvUploadLimits(Limit lectures, Limit students, Limit users, Attendances attendances, int maxErrorsShown) {

    private static final String PREFIX = "ams.csv.upload.";

    /**
     * オブジェクトの生成（Spring が {@code application.yaml} から呼び出す、テストでは値を決めて呼ぶ）。
     *
     * @param lectures       講義の上限
     * @param students       学生の上限
     * @param users          ユーザーの上限
     * @param attendances    出席の上限
     * @param maxErrorsShown チェックのエラーを画面に出す数
     * @throws CsvUploadLimitsException 値がないか、0 以下のとき（設定の間違いで起動を止める）
     */
    public CsvUploadLimits {
        check("lectures", lectures);
        check("students", students);
        check("users", users);
        if (attendances == null) {
            throw new CsvUploadLimitsException(PREFIX + "attendances の lecture・bulk を書いてください。");
        }
        check("attendances.lecture", attendances.lecture());
        check("attendances.bulk", attendances.bulk());
        if (maxErrorsShown <= 0) {
            throw new CsvUploadLimitsException(PREFIX + "max-errors-shown は、書いて、1 以上にしてください（今の値：" + maxErrorsShown
                    + "。書いていなければ 0）。");
        }
    }

    // 対象の上限が書いてあり、どちらも 1 以上かを確かめる
    private static void check(String name, Limit limit) {
        if (limit == null || limit.maxBytes() == null || limit.maxBytes().toBytes() <= 0 || limit.maxRows() <= 0) {
            throw new CsvUploadLimitsException(PREFIX + name + " の max-bytes・max-rows は、どちらも書いて、1 以上にしてください"
                    + "（今の値：max-bytes=" + (limit == null || limit.maxBytes() == null ? "なし" : label(limit.maxBytes()))
                    + "、max-rows=" + (limit == null ? 0 : limit.maxRows()) + "。書いていない行の数は 0）。");
        }
    }

    /**
     * 出席の上限（{@code ams.csv.upload.attendances}）。
     *
     * @param lecture 講義ごと（講義の詳細の画面からのアップロード）
     * @param bulk    一括（ファイル操作の {@code /bulk/attendances/upload}）
     */
    public record Attendances(Limit lecture, Limit bulk) {
    }

    /**
     * 1 つの対象の上限（1 つのファイルの大きさと行の数）。
     *
     * @param maxBytes 1 つのファイルの大きさの上限
     * @param maxRows  1 つのファイルで登録できる行の数（見出しを除く）
     */
    public record Limit(DataSize maxBytes, int maxRows) {

        /**
         * ファイルの大きさの上限を、画面に出す形にする。
         *
         * @return 「1 MB」「512 KB」「1000 バイト」の形
         */
        public String sizeLabel() {
            return label(maxBytes);
        }

        /**
         * アップロードされたファイルの文字を読む。
         *
         * @param file アップロードされたファイル
         * @return ファイルの文字。ファイルがないか、{@link #maxBytes()} より大きいか、文字コードが読めなければ空（理由は {@link #fileError(MultipartFile)}）
         * @throws IOException ファイルの中身を読めなかったとき
         */
        public Optional<String> text(MultipartFile file) throws IOException {
            if (file == null || file.isEmpty() || file.getSize() > maxBytes.toBytes()) {
                return Optional.empty();
            }
            return Csv.decode(file.getBytes());
        }

        /**
         * 確認の画面から送られた、ファイルの文字を受け取る。
         *
         * @param csv 送られた文字
         * @return 送られた文字。{@link #maxBytes()} の数の文字を超えれば空（アップロードでチェックしたものなので、ふつうは超えない）
         */
        public Optional<String> text(String csv) {
            return csv.length() > maxBytes.toBytes() ? Optional.empty() : Optional.of(csv);
        }

        /**
         * ファイルが読めなかった理由を、画面に出す文にする（{@link #text(MultipartFile)} が空のときに使う）。
         *
         * @param file アップロードされたファイル
         * @return ファイルがない・大きすぎる・文字コードが読めない、のどれかを知らせる文
         */
        public String fileError(MultipartFile file) {
            if (file == null || file.isEmpty()) {
                return "CSV ファイルを選んでください。";
            }
            if (file.getSize() > maxBytes.toBytes()) {
                return tooLargeError();
            }
            return "ファイルの文字コードが読めません。UTF-8 か Shift_JIS で保存した CSV ファイルにしてください。";
        }

        /**
         * ファイルが大きすぎるときの文を返す。
         *
         * @return 画面に出す文
         */
        public String tooLargeError() {
            return "ファイルが大きすぎます（" + sizeLabel() + " まで）。ファイルを分けてください。";
        }
    }

    /**
     * 大きさを、画面やログに出す形にする。
     *
     * @param size 大きさ
     * @return 「1 MB」「512 KB」「1000 バイト」の形
     */
    public static String label(DataSize size) {
        long bytes = size.toBytes();
        if (bytes != 0 && bytes % DataSize.ofMegabytes(1).toBytes() == 0) {
            return bytes / DataSize.ofMegabytes(1).toBytes() + " MB";
        }
        if (bytes != 0 && bytes % DataSize.ofKilobytes(1).toBytes() == 0) {
            return bytes / DataSize.ofKilobytes(1).toBytes() + " KB";
        }
        return bytes + " バイト";
    }

    /**
     * すべての対象のうち、いちばん大きいファイルの大きさの上限を返す（multipart の上限と比べるのに使う）。
     *
     * @return いちばん大きい {@code max-bytes}
     */
    public DataSize largestMaxBytes() {
        return Stream.of(lectures, students, users, attendances.lecture(), attendances.bulk())
                .map(Limit::maxBytes)
                .max((a, b) -> Long.compare(a.toBytes(), b.toBytes()))
                .orElseThrow();
    }

    /**
     * ファイルの選択の画面に、上限の値を入れる。
     *
     * <p>{@code maxRows}・{@code maxSize}（画面の説明）と、{@code maxBytes}・{@code tooLarge}（送る前にブラウザーで止める {@code upload-size.js}）。
     *
     * @param model 画面の値を入れるモデル
     * @param limit その画面の対象の上限（{@link #lectures()} など）
     */
    public static void addTo(Model model, Limit limit) {
        model.addAttribute("maxRows", limit.maxRows());
        model.addAttribute("maxSize", limit.sizeLabel());
        model.addAttribute("maxBytes", limit.maxBytes().toBytes());
        model.addAttribute("tooLarge", limit.tooLargeError());
    }

    /**
     * ファイルの選択の画面に、前の送信のエラーを入れる（先頭から {@link #maxErrorsShown()} 個まで。残りは数だけ）。
     *
     * @param model  画面の値を入れるモデル
     * @param errors 前の送信のエラー（はじめて開いたときは空）
     */
    public void addErrorsTo(Model model, List<String> errors) {
        model.addAttribute("errors", errors.stream().limit(maxErrorsShown).toList());
        model.addAttribute("moreErrors", Math.max(0, errors.size() - maxErrorsShown));
    }
}
