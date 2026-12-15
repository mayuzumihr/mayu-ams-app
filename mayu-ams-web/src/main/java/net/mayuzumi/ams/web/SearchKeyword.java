package net.mayuzumi.ams.web;

/**
 * 一覧の検索のキーワードの処理。
 *
 * <p>講義・学生・ユーザーの一覧、出席率リスト、講義・学生・ユーザーのデータのダウンロード、講義担当の候補の検索で、
 * 画面から受け取ったキーワードを整え（{@link #of}）、SQL の LIKE の値にしたり、全角で登録されている名前に合わせたりする。
 */
public final class SearchKeyword {

    private SearchKeyword() {
    }

    /**
     * 画面から受け取ったキーワードを、検索と画面の表示に使う形にする。
     *
     * <p>制御文字（Unicode の Cc。NUL・改行・タブなど）と U+2028・U+2029 は空白にしてから、前後の空白を除く
     * （判定は {@link FormText#hasControl(String)} と同じ。NUL などを、そのまま検索の欄の値に出さないため）。
     * {@code null} は空の文字にする。
     *
     * @param raw 画面の入力（{@code q} など。なければ {@code null}）
     * @return 検索に使うキーワード（なければ空の文字）
     */
    public static String of(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        raw.codePoints().forEach(c -> {
            if (FormText.hasControl(Character.toString(c))) {
                sb.append(' ');
            } else {
                sb.appendCodePoint(c);
            }
        });
        return sb.toString().strip();
    }

    /**
     * キーワードを、LIKE の「含む」検索の値にする。
     *
     * <p>{@code %}・{@code _}・{@code \} は、LIKE の特殊文字ではなく、そのままの文字として探すように {@code \} を前に付ける
     * （MariaDB の LIKE の既定のエスケープ文字）。そのうえで前後に {@code %} を付ける。
     *
     * @param keyword 検索のキーワード（前後の空白は除いたもの）
     * @return LIKE の右辺に、パラメーターとして渡す値
     */
    public static String contains(String keyword) {
        String escaped = keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }

    /**
     * 半角の英数字・記号・空白を全角にする。
     *
     * <p>講義名などは全角で登録しているため、半角で入力されたキーワードでも見つかるように、全角にしたものでも探す。
     * 半角の空白は全角の空白に、{@code !}〜{@code ~} は対応する全角の文字にする。ほかの文字は変えない。
     *
     * @param text 変換する文字
     * @return 全角にした文字
     */
    public static String toFullWidth(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            if (c == ' ') {
                sb.append('\u3000');
            } else if (c >= '!' && c <= '~') {
                sb.append((char) (c + 0xFEE0));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
