package net.mayuzumi.ams.web;

import java.util.List;

import org.springframework.ui.Model;
import org.springframework.web.util.UriComponentsBuilder;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 一覧のページ分け（1 ページの行数・今のページ・ページ送りの URL）。
 *
 * <p>講義・学生・ユーザーの一覧と出席率リスト ①〜④ で共通に使う。1 ページの行数は URL の {@code size}
 * （{@link #SIZES} の 50・100・300・1000 のどれか。ほかの値・ないときは {@link #DEFAULT_SIZE} の 50）、ページは {@code page}（1 から）。
 * ページ送り・行数の切り替えの URL は、今のクエリー文字列を残して {@code page}・{@code size} だけを変える
 * （そのため、絞り込みの条件と行数は、ページ送りや {@link ListReturn} の戻り先にもそのまま残る）。
 *
 * <p>行数を変えたときは、今のページの先頭の行が入るページへ移る（例：50 行の 3 ページ目〈101 行目から〉で 100 行にすると 2 ページ目）。
 *
 * @param total   全体の件数
 * @param size    1 ページの行数
 * @param page    今のページ（1〜{@code pages}）
 * @param pages   ページの数（0 件でも 1）
 * @param prevUrl 前のページの URL（前がなければ {@code null}）
 * @param nextUrl 次のページの URL（次がなければ {@code null}）
 * @param sizes   行数の選択肢（{@link #SIZES} の順）
 */
public record Paging(int total, int size, int page, int pages, String prevUrl, String nextUrl, List<SizeChoice> sizes) {

    /** 1 ページの行数の URL の欄の名前。 */
    public static final String SIZE_PARAM = "size";

    /** ページの URL の欄の名前。 */
    public static final String PAGE_PARAM = "page";

    /** 選べる 1 ページの行数（画面のプルダウンの順）。 */
    public static final List<Integer> SIZES = List.of(50, 100, 300, 1000);

    /** 1 ページの行数の初期値（URL に {@code size} がないとき・選べない値のとき）。 */
    public static final int DEFAULT_SIZE = 50;

    /**
     * 行数の選択肢の 1 つ。
     *
     * @param size     行数
     * @param url      この行数に切り替えた一覧の URL
     * @param selected 今の行数か
     */
    public record SizeChoice(int size, String url, boolean selected) {
    }

    /**
     * 今のリクエストから、ページ分けを作る。
     *
     * <p>ページが数でない・範囲の外のときは、1 ページ目か最後のページにする。
     *
     * @param request 今のリクエスト（{@code size}・{@code page} とクエリー文字列を読む）
     * @param path    一覧のパス（{@code /lectures} など。プログラムで決めた値だけを渡す）
     * @param total   全体の件数
     * @return ページ分け
     */
    public static Paging of(HttpServletRequest request, String path, int total) {
        int size = size(request.getParameter(SIZE_PARAM));
        // 件数がとても多くてもあふれないよう、long で数える
        int pages = (int) Math.max(1, (Math.max(total, 0) + (long) size - 1) / size);
        int page = Math.min(Math.max(parsePage(request.getParameter(PAGE_PARAM)), 1), pages);
        String query = request.getQueryString();
        List<SizeChoice> sizes = SIZES.stream()
                .map(choice -> new SizeChoice(choice, sizeUrl(path, query, choice, (page - 1) * (long) size),
                        choice == size))
                .toList();
        return new Paging(total, size, page, pages,
                page > 1 ? pageUrl(path, query, page - 1) : null,
                page < pages ? pageUrl(path, query, page + 1) : null,
                sizes);
    }

    /**
     * URL の {@code size} の値を、1 ページの行数にする。
     *
     * @param value URL の {@code size} の値（{@code null} でもよい）
     * @return {@link #SIZES} のどれか。選べない値なら {@link #DEFAULT_SIZE}
     */
    public static int size(String value) {
        if (value == null) {
            return DEFAULT_SIZE;
        }
        try {
            int size = Integer.parseInt(value.strip());
            return SIZES.contains(size) ? size : DEFAULT_SIZE;
        } catch (NumberFormatException e) {
            return DEFAULT_SIZE;
        }
    }

    /**
     * 条件の欄から送り直すときに残す {@code size} の値を返す。
     *
     * <p>絞り込み・「作成」のフォームの hidden の欄と「条件をクリア」のリンクに付け、行数を変えずに一覧を出し直すのに使う。
     *
     * @param request 今のリクエスト
     * @return 初期値でない行数（文字）。初期値なら {@code null}（URL に付けない）
     */
    public static String sizeParam(HttpServletRequest request) {
        int size = size(request.getParameter(SIZE_PARAM));
        return size == DEFAULT_SIZE ? null : String.valueOf(size);
    }

    /**
     * 今のページの先頭の行が、全体の何行目かを返す（0 から）。
     *
     * @return リポジトリに渡す {@code OFFSET}
     */
    public int offset() {
        return (page - 1) * size;
    }

    /**
     * 画面のテンプレートが使う値をモデルに入れる。
     *
     * <p>{@code total}・{@code page}・{@code pages}・{@code prevUrl}・{@code nextUrl}（ページ送り {@code fragments/layout :: pager}）と、
     * {@code pageSizes}（行数のプルダウン {@code fragments/layout :: pageSize}）。
     *
     * @param model 画面の値を入れるモデル
     */
    public void addTo(Model model) {
        model.addAttribute("total", total);
        model.addAttribute("page", page);
        model.addAttribute("pages", pages);
        model.addAttribute("prevUrl", prevUrl);
        model.addAttribute("nextUrl", nextUrl);
        model.addAttribute("pageSizes", sizes);
    }

    private static int parsePage(String value) {
        if (value == null) {
            return 1;
        }
        try {
            return Integer.parseInt(value.strip());
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    // 今の条件を残したまま、ページだけを変えた URL
    private static String pageUrl(String path, String query, int page) {
        return UriComponentsBuilder.fromPath(path)
                .query(query)
                .replaceQueryParam(PAGE_PARAM, page)
                .build(true)
                .toUriString();
    }

    // 今の条件を残したまま、行数を変え、今のページの先頭の行（firstRow。0 から）が入るページにした URL。
    // 初期値の行数・1 ページ目は、URL に付けない
    private static String sizeUrl(String path, String query, int size, long firstRow) {
        int page = (int) (firstRow / size) + 1;
        UriComponentsBuilder builder = UriComponentsBuilder.fromPath(path).query(query);
        if (size == DEFAULT_SIZE) {
            builder.replaceQueryParam(SIZE_PARAM);
        } else {
            builder.replaceQueryParam(SIZE_PARAM, size);
        }
        if (page == 1) {
            builder.replaceQueryParam(PAGE_PARAM);
        } else {
            builder.replaceQueryParam(PAGE_PARAM, page);
        }
        return builder.build(true).toUriString();
    }
}
