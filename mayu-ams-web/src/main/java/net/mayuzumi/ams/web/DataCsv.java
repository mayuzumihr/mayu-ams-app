package net.mayuzumi.ams.web;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.ui.Model;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import net.mayuzumi.ams.tenant.TenantContext;

/**
 * 講義・学生・ユーザーのデータの CSV（一覧の上の「CSV ファイルのアップロード」「〇〇データのダウンロード」「テンプレートファイルのダウンロード」）。
 *
 * <p>3 つの流れは同じなので、流れはこのインターフェースの default のメソッドの 1 か所に置き（2026-12-14。前は 3 つのコントローラーに同じ形で書いていた）、
 * 対象ごとに違うところ（列・見本・チェック・登録・画面の説明）だけを、{@code LectureCsv}・{@code StudentCsv}・{@code UserCsv} が実装する。
 * コントローラーには、URL と権限が読めるように、{@code @GetMapping}・{@code @PostMapping} と権限の確かめだけを残す。
 *
 * <p>流れ（{@link CsvUpload}）：「1. ファイルの選択」→「2. 内容の確認」→「登録」。DB に書き込むのは「登録」だけで、
 * ファイルの文字は確認の画面の hidden の欄で持ち、「登録」でもう一度すべてをチェックする。1 行でもエラーがあれば 1 件も登録しない。
 *
 * @param <E> 登録する 1 件（チェックしたあとの値）
 */
public interface DataCsv<E> {

    /**
     * 画面に出す対象の名前を返す。
     *
     * @return 例：「講義」
     */
    String subject();

    /**
     * 一覧の URL を返す（アップロードの URL は、これに {@code /upload} を付けたもの）。
     *
     * @return 例：{@code /lectures}
     */
    String listPath();

    /**
     * ファイル名の先頭を返す（テンプレートファイルは {@code {名前}-template.csv}、データは {@code {名前}_{yyyyMMdd-HHmmss}.csv}）。
     *
     * @return 例：{@code lectures}
     */
    String fileName();

    /**
     * アップロードの上限（ファイルの大きさと行の数。{@code application.yaml} の {@code ams.csv.upload}）を返す。
     *
     * @return 上限
     */
    CsvUploadLimits.Limit limit();

    /**
     * CSV の列を作る。
     *
     * @param tenant ログインしている人のテナント
     * @return CSV の列
     */
    List<CsvUpload.Column> columns(TenantContext tenant);

    /**
     * テンプレートファイルの見本の 3 行を作る。
     *
     * @param tenant ログインしている人のテナント
     * @return 見本の行
     */
    List<List<String>> samples(TenantContext tenant);

    /**
     * ファイルの文字をチェックする（DB には書き込まない）。
     *
     * @param tenant ログインしている人のテナント
     * @param text   ファイルの文字
     * @return チェックの結果（エラーがなければ、登録する行と確認の画面の表）
     */
    CsvUpload.Checked<E> check(TenantContext tenant, String text);

    /**
     * アップロードの画面（手順 1：ファイルの選択）を出す。
     *
     * @param tenant ログインしている人のテナント
     * @param errors 前の送信のエラー（はじめて開いたときは空）
     * @param model  画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     */
    String showForm(TenantContext tenant, List<String> errors, Model model);

    /**
     * チェックした行を、1 つのトランザクションで登録する。
     *
     * <p>対象ごとに見分けられるエラー（ユーザーの ID サービスのアカウントの重複など）は、ここで受け止めて返す。
     * ほかの DB のエラー（外部キー・主キーの重複・デッドロック）は投げてよい（{@link #register} が受け止める）。
     *
     * @param tenant ログインしている人のテナント
     * @param rows   登録する行
     * @return 画面に出すエラー。登録できたら空
     */
    Optional<String> insertAll(TenantContext tenant, List<E> rows);

    /**
     * ファイルを読んでチェックし、エラーがなければ内容の確認の画面を出す（{@code POST /{一覧}/upload}）。DB には書き込まない。
     *
     * @param tenant ログインしている人のテナント
     * @param file   アップロードされたファイル（なければ {@code null}）
     * @param model  画面の値を入れるモデル
     * @return 内容の確認の画面のテンプレートの名前。エラーがあれば、エラーを出したファイルの選択の画面
     * @throws IOException ファイルを読めなかったとき
     */
    default String upload(TenantContext tenant, MultipartFile file, Model model) throws IOException {
        Optional<String> text = limit().text(file);
        if (text.isEmpty()) {
            return showForm(tenant, List.of(limit().fileError(file)), model);
        }
        CsvUpload.Checked<E> checked = check(tenant, text.get());
        if (!checked.errors().isEmpty()) {
            return showForm(tenant, checked.errors(), model);
        }
        return CsvUpload.showConfirm(model, subject(), listPath(), columns(tenant), checked.preview(), text.get());
    }

    /**
     * 内容の確認の画面の「登録」（{@code POST /{一覧}/upload/register}）。
     *
     * <p>ファイルの文字をもう一度チェックして、すべての行を 1 つのトランザクションで登録する。
     * チェックのあとで DB が変わって書き込めなければ（同じコードの登録、選択肢の削除による外部キーのエラーなど）、
     * 1 件も登録せず「もう一度アップロードしてください」と出す（自動ではやり直さない）。
     *
     * @param tenant   ログインしている人のテナント
     * @param text     ファイルの文字（確認の画面の hidden の欄 {@code csv}）
     * @param model    画面の値を入れるモデル（エラーのとき）
     * @param redirect 登録したときのメッセージを渡す
     * @return 登録したら一覧へのリダイレクト、エラーがあればファイルの選択の画面のテンプレートの名前
     */
    default String register(TenantContext tenant, String text, Model model, RedirectAttributes redirect) {
        if (limit().text(text).isEmpty()) {
            return showForm(tenant, List.of(limit().tooLargeError()), model);
        }
        CsvUpload.Checked<E> checked = check(tenant, text);
        if (!checked.errors().isEmpty()) {
            return showForm(tenant, checked.errors(), model);
        }
        Optional<String> error;
        try {
            error = insertAll(tenant, checked.rows());
        } catch (DataIntegrityViolationException | ConcurrencyFailureException e) {
            error = Optional.of(CsvUpload.changedError());
        }
        if (error.isPresent()) {
            return showForm(tenant, List.of(error.get()), model);
        }
        redirect.addFlashAttribute("message",
                "CSV ファイルから " + checked.rows().size() + " 件の" + subject() + "を登録しました。");
        return "redirect:" + listPath();
    }

    /**
     * テンプレートファイル（見出しと見本の 3 行）をダウンロードさせる（{@code GET /{一覧}/upload/template}、{@code {名前}-template.csv}）。
     *
     * @param tenant   ログインしている人のテナント
     * @param response 応答
     * @throws IOException 書き込めなかったとき
     */
    default void writeTemplate(TenantContext tenant, HttpServletResponse response) throws IOException {
        CsvUpload.writeTemplate(response, fileName(), columns(tenant), samples(tenant));
    }

    /**
     * データ（一覧と同じ条件のすべての行）をダウンロードさせる（{@code GET /{一覧}/upload/data}）。列はテンプレートファイルと同じ。
     *
     * @param tenant       ログインしている人のテナント
     * @param downloadTime ダウンロードの日時（{@code yyyyMMdd-HHmmss}。DB の {@code NOW()}）
     * @param records      CSV の行
     * @param response     応答
     * @throws IOException 書き込めなかったとき
     */
    default void writeData(TenantContext tenant, String downloadTime, List<List<String>> records,
            HttpServletResponse response) throws IOException {
        CsvUpload.writeCsv(response, fileName() + "_" + downloadTime + ".csv", columns(tenant), records);
    }

    /**
     * 今の一覧の条件で、データをダウンロードする URL を作る（ページ・行数・記憶のチェック・{@code clear} は付けない）。
     *
     * <p>URL を {@code /{一覧}/upload/data} にしているのは、詳細の URL（{@code /{一覧}/{コード}}）とぶつけないため。
     *
     * @param request 一覧のリクエスト（条件のクエリー）
     * @return アプリの中のパス
     */
    default String dataUrl(HttpServletRequest request) {
        return UriComponentsBuilder.fromPath(listPath() + "/upload/data")
                .query(request.getQueryString())
                .replaceQueryParam(Paging.PAGE_PARAM)
                .replaceQueryParam(Paging.SIZE_PARAM)
                .replaceQueryParam(RememberedConditions.REMEMBER_ATTRS)
                .replaceQueryParam(RememberedConditions.CLEAR)
                .build(true)
                .toUriString();
    }
}
